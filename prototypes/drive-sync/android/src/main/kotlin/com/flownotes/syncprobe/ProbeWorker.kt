package com.flownotes.syncprobe

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal fun driveAuthorization(): AuthorizationRequest = AuthorizationRequest.builder()
    .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
    .setOptOutIncludingGrantedScopes(true)
    .build()

internal fun AuthorizationResult.probeToken(): String? {
    if (hasResolution() || grantedScopes.toSet() != setOf(DRIVE_SCOPE)) return null
    return accessToken?.takeIf(String::isNotBlank)
}

class ProbeWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        if (ProbeActivity.visible) return failed("Open app detected. Queue again and leave it in the background.")
        val runId = inputData.getString("run")?.let(::parseRunId) ?: return failed("Invalid probe UUID.")
        val auth = Identity.getAuthorizationClient(applicationContext)
        return try {
            val authorized = Tasks.await(auth.authorize(driveAuthorization()), 30, TimeUnit.SECONDS)
            val previous = authorized.probeToken()
                ?: return failed("Initial silent authorization unavailable. Grant Drive access in the app.")
            val clear = ClearTokenRequest.builder().setToken(previous).build()
            Tasks.await(auth.clearToken(clear), 30, TimeUnit.SECONDS)
            val renewed = Tasks.await(auth.authorize(driveAuthorization()), 30, TimeUnit.SECONDS)
            val current = renewed.probeToken()
            val freshToken = current != null && current != previous
            val renewal = when {
                current == null -> "NOT VERIFIED: fresh token requires consent or lacks the exact scope."
                !freshToken -> "NOT VERIFIED: Google returned the same token after cache eviction."
                else -> "PASS: distinct token obtained in the background without consent."
            }
            if (ProbeActivity.visible) return failed("App reopened before token renewal completed. Queue again.")

            // Report transfer independently if Google reuses the bearer.
            val drive = ProbeDrive(current ?: previous, runId)
            if (!drive.verify(Writer.MACOS)) return failed("The macOS probe file is not visible.\n$renewal")
            drive.writeAndroidReply()
            if (!drive.verify(Writer.ANDROID)) return failed("Android reply is not visible yet.\n$renewal")
            val transfer = "PASS: macOS payload verified; Android reply uploaded and read back."
            val outcome = "$transfer\n$renewal"
            if (freshToken) Result.success(workDataOf("outcome" to outcome)) else failed(outcome)
        } catch (error: ExecutionException) {
            val code = (error.cause as? ApiException)?.statusCode
            failed(if (code == null) "Google Identity call failed." else "Google Identity status: $code.")
        } catch (_: TimeoutException) {
            failed("Google Identity call timed out.")
        } catch (error: DriveHttpException) {
            failed("Drive ${error.operation} HTTP ${error.status}.")
        } catch (_: IOException) {
            failed("Drive network request failed.")
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            failed("Probe was interrupted.")
        } catch (_: Exception) {
            failed("Unexpected Google Identity or Drive response.")
        }
    }

    private fun failed(message: String): Result = Result.failure(workDataOf("outcome" to message))
}
