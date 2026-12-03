package com.flownotes.android.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.flownotes.android.FlowNotesApplication
import com.flownotes.android.data.NoteImages
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val PERIODIC_CHANNEL = "flownotes-drive-sync"

internal enum class SyncSetup { NEW, JOIN, RECONNECT }

internal data class SyncStatus(
    val linked: Boolean = false,
    val enabled: Boolean = false,
    val lastSuccess: Long? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

internal fun syncAuthorization(selectAccount: Boolean = false): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(SCOPE)))
    .setOptOutIncludingGrantedScopes(true)
    .apply {
        if (selectAccount) setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
    }
    .build()

internal fun AuthorizationResult.syncToken(): String? =
    if (!hasResolution() && grantedScopes.toSet() == setOf(SCOPE)) accessToken?.takeIf(String::isNotBlank) else null

internal class SyncManager(
    private val app: FlowNotesApplication,
    private val journal: SyncJournal,
) {
    private val secrets = SyncSecrets(app)
    private val gate = Mutex()
    private val schedule = SyncSchedule()
    private val mutableStatus = MutableStateFlow(SyncStatus())
    val status = mutableStatus.asStateFlow()

    fun noteChanged() = schedule.changed()

    fun opened() = schedule.opened()

    suspend fun runScheduled() {
        while (true) {
            try {
                sync(schedule.nextTrigger())
            } catch (_: SyncFailure) {
                // The shared schedule carries the retry deadline.
            }
        }
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        gate.withLock {
            refreshStatus()
            if (status.value.enabled) schedule()
        }
    }

    suspend fun configure(mode: SyncSetup, recoveryKey: String?, authorization: AuthorizationResult) = action {
        val token = authorization.syncToken() ?: throw SyncFailure("Grant Drive app data access to continue")
        val linked = journal.state().vault
        val vault = when (mode) {
            SyncSetup.NEW -> {
                if (linked != null) throw SyncFailure("A vault is already linked")
                SyncVault.create()
            }
            SyncSetup.JOIN -> {
                if (linked != null) throw SyncFailure("A vault is already linked")
                runCatching { SyncVault.parse(recoveryKey.orEmpty()) }
                    .getOrElse { throw SyncFailure("Invalid recovery key") }
            }
            SyncSetup.RECONNECT -> secrets.read(linked ?: throw SyncFailure("Set up sync first"))
        }
        val drive = SyncDrive(token)
        if (mode == SyncSetup.NEW) {
            val marker = vault.marker()
            drive.upload(vault.prefix + marker.id, vault.encrypt(marker))
        } else {
            verifyMarker(drive, vault, drive.list(vault.prefix))
        }
        secrets.store(vault)
        journal.enable(vault.id)
        schedule()
        transfer(journal, drive, vault, app.images, ::applyNotes)
        schedule.finished(retryable = false, more = journal.hasPending())
    }

    suspend fun setEnabled(enable: Boolean) = action {
        if (enable) {
            journal.enable(journal.state().vault ?: throw SyncFailure("Set up sync first"))
            schedule()
            opened()
            noteChanged()
        } else {
            journal.disable()
            schedule.reset()
            WorkManager.getInstance(app).cancelUniqueWork(PERIODIC_CHANNEL)
        }
    }

    suspend fun recoveryKey(): String = withContext(Dispatchers.IO) {
        gate.withLock {
            val linked = journal.state().vault ?: throw SyncFailure("Set up sync first")
            secrets.read(linked).recoveryKey()
        }
    }

    suspend fun syncNow() = sync(SyncTrigger.MANUAL)

    suspend fun syncPeriodically() = sync(SyncTrigger.PERIODIC)

    private suspend fun sync(trigger: SyncTrigger) = action(trigger) {
        val state = journal.state()
        val vault = secrets.read(state.vault ?: throw SyncFailure("Set up sync first"))
        val client = Identity.getAuthorizationClient(app.applicationContext)
        val request = syncAuthorization()
        var token = authorizeBounded { client.authorize(request).await() }.syncToken()
            ?: throw SyncFailure("Google access needs attention. Reconnect in Sync settings.")
        repeat(2) { attempt ->
            try {
                transfer(journal, SyncDrive(token), vault, app.images, ::applyNotes)
                return@action
            } catch (failure: SyncFailure) {
                if (attempt != 0 || !failure.unauthorized) throw failure
                authorizeBounded {
                    client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
                    token = client.authorize(request).await().syncToken()
                        ?: throw SyncFailure("Google access needs attention. Reconnect in Sync settings.")
                }
            }
        }
    }

    private suspend fun applyNotes(
        changes: List<Pair<String, SyncOperation>>, contains: ((String) -> Boolean)?,
    ): Set<String> = app.reminders.mutate(cancelledNotes = { it }) { journal.applyVerified(changes, contains) }

    suspend fun collectImages() = app.images.gate.withLock {
        app.images.collect(journal.imageIds(includePending = true) + app.images.undo.values)
    }

    private suspend fun action(trigger: SyncTrigger? = null, operation: suspend () -> Unit) =
        withContext(Dispatchers.IO) {
            gate.withLock {
                try {
                    if (trigger != null && !shouldSync(trigger)) return@withLock
                    mutableStatus.value = mutableStatus.value.copy(busy = true, error = null)
                    operation()
                    if (trigger != null) schedule.finished(retryable = false, more = journal.hasPending())
                    refreshStatus()
                } catch (error: CancellationException) {
                    mutableStatus.value = mutableStatus.value.copy(busy = false)
                    throw error
                } catch (error: Exception) {
                    val failure = when (error) {
                        is SyncFailure -> error
                        is ApiException -> SyncFailure(
                            "Google authorization failed. Check the connection or reconnect in Sync settings.",
                            retryable = error.statusCode in setOf(CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT),
                        )
                        is IOException -> SyncFailure("Google Drive could not reach the network", retryable = true)
                        else -> SyncFailure("Could not verify or store sync data")
                    }
                    if (trigger != null) schedule.finished(retryable = failure.retryable)
                    mutableStatus.value = mutableStatus.value.copy(busy = false, error = failure.message)
                    try {
                        refreshStatus(failure.message)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A failed status read must not stop scheduled sync.
                    }
                    throw failure
                }
            }
        }

    private suspend fun shouldSync(trigger: SyncTrigger): Boolean {
        val state = journal.state()
        if (!state.enabled) {
            schedule.reset()
            return false
        }
        if (trigger != SyncTrigger.MANUAL && schedule.backedOff()) return false
        val age = state.lastSuccess?.let { System.currentTimeMillis() - it }
        return when (trigger) {
            SyncTrigger.DIRTY -> journal.hasPending()
            SyncTrigger.OPEN -> age == null || age < 0 || age > 60_000
            SyncTrigger.PERIODIC -> age == null || age < 0 || age > 60_000 || journal.hasPending()
            SyncTrigger.RETRY -> schedule.retryDue()
            SyncTrigger.MANUAL -> true
        }
    }

    private suspend fun refreshStatus(error: String? = null) {
        val state = journal.state()
        mutableStatus.value = SyncStatus(state.vault != null, state.enabled, state.lastSuccess, error = error)
    }

    private fun schedule() {
        val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val work = PeriodicWorkRequestBuilder<NotesSyncWorker>(15L, TimeUnit.MINUTES)
            .setConstraints(network).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC_CHANNEL, ExistingPeriodicWorkPolicy.KEEP, work)
    }
}

class NotesSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        (applicationContext as FlowNotesApplication).sync.syncPeriodically()
        Result.success()
    } catch (failure: SyncFailure) {
        if (failure.retryable) Result.retry() else Result.failure()
    }
}

internal suspend fun transfer(
    journal: SyncJournal,
    storage: SyncStorage,
    vault: SyncVault,
    images: NoteImages? = null,
    apply: suspend (List<Pair<String, SyncOperation>>, ((String) -> Boolean)?) -> Set<String> = journal::applyVerified,
) {
    val context = kotlin.coroutines.coroutineContext
    val known = journal.seen()
    val files = storage.list(vault.prefix)
    val marker = verifyMarker(storage, vault, files)
    val textChanges = downloadOperations(storage, vault, known, vault.prefix, files.filterNot { it.name == marker })
    if (textChanges.isNotEmpty()) apply(textChanges, null)
    for (op in journal.pending()) {
        context.ensureActive()
        uploadOperation(journal, storage, vault, op)
    }

    if (images != null) {
        val changes = downloadOperations(storage, vault, known, vault.imagePrefix, storage.list(vault.imagePrefix))
        var blobs: List<RemoteFile>? = null
        suspend fun blobList(): List<RemoteFile> = blobs ?: storage.list(vault.blobPrefix).also { blobs = it }

        try {
            images.gate.withLock { apply(changes, images::contains) }
        } catch (missing: MissingImages) {
            val entries = blobList()
            for (id in missing.ids) {
                context.ensureActive()
                val data = downloadImage(storage, vault, entries, id)
                images.gate.withLock { data.inputStream().use { images.install(it, id) } }
            }
            images.gate.withLock { apply(changes, images::contains) }
        }

        val verified = mutableSetOf<String>()
        for (op in journal.pending(2)) {
            context.ensureActive()
            val id = op.note?.image
            if (id != null && verified.add(id)) {
                val name = vault.blobName(id)
                val entries = blobList()
                if (entries.none { it.name == name }) {
                    val bytes = images.gate.withLock { images.bytes(id) }
                    storage.upload(name, vault.encryptImage(id, bytes))
                } else {
                    downloadImage(storage, vault, entries, id)
                }
            }
            uploadOperation(journal, storage, vault, op)
        }
    }

    journal.recordSuccess()
}

private suspend fun downloadOperations(
    storage: SyncStorage,
    vault: SyncVault,
    known: Map<String, String>,
    prefix: String,
    files: List<RemoteFile>,
): List<Pair<String, SyncOperation>> {
    val context = kotlin.coroutines.coroutineContext
    val downloaded = mutableListOf<Pair<String, SyncOperation>>()
    val ids = mutableMapOf<String, String>()
    for (file in files) {
        context.ensureActive()
        if (!file.name.startsWith(prefix)) throw SyncFailure("Unexpected sync filename")
        val expected = file.name.removePrefix(prefix)
        val previous = ids.put(file.id, expected)
        if (previous != null) {
            if (previous != expected) throw SyncFailure("Conflicting Drive file metadata")
            continue
        }
        if (known[file.id] == expected) continue
        downloaded.add(file.id to vault.decrypt(file.name, storage.download(file)))
    }
    return downloaded
}

private fun downloadImage(storage: SyncStorage, vault: SyncVault, entries: List<RemoteFile>, id: String): ByteArray {
    val name = vault.blobName(id)
    var error: Exception = SyncFailure("An image is waiting for its encrypted original", retryable = true)
    for (file in entries.filter { it.name == name }) {
        try {
            return vault.decryptImage(id, name, storage.download(file))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure
        }
    }
    throw error
}

private suspend fun uploadOperation(journal: SyncJournal, storage: SyncStorage, vault: SyncVault, op: SyncOperation) {
    val file = storage.upload(vault.operationName(op), vault.encrypt(op))
    journal.recordUpload(op, file)
}

private fun verifyMarker(storage: SyncStorage, vault: SyncVault, files: List<RemoteFile>): String {
    val marker = vault.marker()
    val name = vault.prefix + marker.id
    val file = files.firstOrNull { it.name == name }
        ?: throw SyncFailure("No matching sync vault. Check the recovery key and Google account.")
    if (vault.decrypt(name, storage.download(file)) != marker) throw SyncFailure("Could not verify the remote sync vault")
    return name
}

private suspend fun <T : Any> authorizeBounded(action: suspend () -> T): T =
    withTimeoutOrNull(30_000) { action() }
        ?: throw SyncFailure("Google authorization timed out", retryable = true)

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { task ->
        if (task.isCanceled) continuation.cancel()
        else if (task.isSuccessful) continuation.resume(task.result)
        else continuation.resumeWithException(task.exception ?: SyncFailure("Google authorization failed"))
    }
}
