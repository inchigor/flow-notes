package com.flownotes.android.sync

import com.flownotes.android.data.MAX_IMAGE
import com.flownotes.android.data.hashImage
import com.flownotes.android.data.imageIdPattern
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val MAX_DOCUMENT = 8 * 1024 * 1024
internal val operationIdPattern = Regex("[0-9a-f]{32}")
private val random = SecureRandom()
private val millisRange = -62_135_596_800_000L..253_402_300_799_999L

internal data class SyncNote(
    val text: String,
    val createdMs: Long,
    val updatedMs: Long,
    val favorite: Boolean,
    val remindMs: Long?,
    val image: String? = null,
) {
    fun sameContent(other: SyncNote) =
        image == other.image && text == other.text && favorite == other.favorite && remindMs == other.remindMs

    fun encode(): JSONObject = JSONObject().put("text", text).put("createdMs", createdMs)
        .put("updatedMs", updatedMs).put("favorite", favorite).put("remindMs", remindMs ?: JSONObject.NULL)
        .apply { image?.let { put("image", it) } }
}

internal data class SyncOperation(
    val id: String,
    val noteId: String,
    val parents: List<String>,
    val note: SyncNote?,
    val version: Int = 1,
) {
    fun validate() {
        require(version in 1..2 && operationIdPattern.matches(id) && noteId.isNotEmpty() &&
            noteId.toByteArray(Charsets.UTF_8).size <= 1024 && '\u0000' !in noteId &&
            parents.all { operationIdPattern.matches(it) && it != id } &&
            parents.zipWithNext().all { (left, right) -> left < right } &&
            (note == null || ((if (version == 1) note.image == null && note.text.isNotBlank()
                else note.image?.let(imageIdPattern::matches) == true) && note.createdMs in millisRange &&
                note.updatedMs in millisRange && (note.remindMs == null || note.remindMs in millisRange)))) {
            "Invalid sync operation"
        }
    }

    fun encode(): JSONObject = JSONObject().put("version", version).put("id", id).put("noteId", noteId)
        .put("parents", JSONArray(parents)).put("note", note?.encode() ?: JSONObject.NULL)

    fun conflictCopy(): SyncOperation = SyncOperation(
        id = digest("Flow Notes sync conflict v1:", id.toByteArray(Charsets.UTF_8)).copyOf(16).hex(),
        noteId = "sync-conflict-$id",
        parents = emptyList(),
        note = note,
        version = version,
    )

    companion object {
        fun decode(document: JSONObject): SyncOperation {
            val version = document.exactLong("version")
            require(document.length() == 5 && version in 1L..2L)
            val note = if (document.isNull("note")) {
                require(document.has("note"))
                null
            } else {
                val data = document.getJSONObject("note")
                require(data.length() == if (version == 1L) 5 else 6)
                require(data.has("remindMs"))
                SyncNote(
                    text = data.get("text") as String,
                    createdMs = data.exactLong("createdMs"),
                    updatedMs = data.exactLong("updatedMs"),
                    favorite = data.get("favorite") as Boolean,
                    remindMs = if (data.isNull("remindMs")) null else data.exactLong("remindMs"),
                    image = if (version == 2L) data.get("image") as String else null,
                )
            }
            val parents = document.getJSONArray("parents")
            return SyncOperation(
                id = document.get("id") as String,
                noteId = document.get("noteId") as String,
                parents = List(parents.length()) { parents.get(it) as String },
                note = note,
                version = version.toInt(),
            ).also(SyncOperation::validate)
        }
    }
}

internal class SyncVault private constructor(private val seed: ByteArray) {
    val id = digest("Flow Notes sync vault v1:", seed).copyOf(16).hex()
    val prefix = "fn1-$id-"

    val imagePrefix = "fni1-$id-"
    val blobPrefix = "fnb1-$id-"

    fun operationName(op: SyncOperation) = (if (op.version == 2) imagePrefix else prefix) + op.id

    fun blobName(image: String): String =
        blobPrefix + digest("Flow Notes sync image name v1:", seed + image.toByteArray(Charsets.UTF_8)).copyOf(16).hex()

    fun encryptImage(image: String, data: ByteArray): ByteArray {
        require(data.size in 1..MAX_IMAGE && hashImage(data) == image)
        return seal(blobName(image), data, ByteArray(12).also(random::nextBytes))
    }

    fun decryptImage(image: String, name: String, data: ByteArray): ByteArray {
        require(imageIdPattern.matches(image) && name == blobName(image))
        return open(name, data, MAX_IMAGE).also { require(it.isNotEmpty() && hashImage(it) == image) }
    }

    fun recoveryKey(): String = "fn1-${Base64.getUrlEncoder().withoutPadding().encodeToString(seed)}"

    fun marker() = SyncOperation(
        id = digest("Flow Notes sync marker v1:", id.toByteArray(Charsets.UTF_8)).copyOf(16).hex(),
        noteId = "sync-vault-marker-$id",
        parents = emptyList(),
        note = null,
    )

    fun encrypt(op: SyncOperation, nonce: ByteArray = ByteArray(12).also(random::nextBytes)): ByteArray {
        op.validate()
        require(nonce.size == 12)
        val plain = op.encode().toString().toByteArray(Charsets.UTF_8)
        require(plain.size <= MAX_DOCUMENT) { "A note is too large to synchronize" }
        return seal(operationName(op), plain, nonce)
    }

    private fun seal(name: String, plain: ByteArray, nonce: ByteArray): ByteArray {
        val data = ByteArray(plain.size + 29)
        data[0] = 1
        nonce.copyInto(data, 1)
        cipher(Cipher.ENCRYPT_MODE, nonce, name).doFinal(plain, 0, plain.size, data, 13)
        return data
    }

    fun decrypt(name: String, data: ByteArray): SyncOperation {
        val plain = open(name, data, MAX_DOCUMENT)
        val op = SyncOperation.decode(JSONObject(plain.decodeToString(throwOnInvalidSequence = true)))
        require(name == operationName(op))
        return op
    }

    private fun open(name: String, data: ByteArray, limit: Int): ByteArray {
        require(data.size in 29..(limit + 29) && data[0] == 1.toByte())
        return cipher(Cipher.DECRYPT_MODE, data.copyOfRange(1, 13), name)
            .doFinal(data, 13, data.size - 13)
    }

    private fun cipher(mode: Int, nonce: ByteArray, name: String): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(digest("Flow Notes sync encryption v1:", seed), "AES"), GCMParameterSpec(128, nonce))
            updateAAD(name.toByteArray(Charsets.UTF_8))
        }

    companion object {
        fun create() = SyncVault(ByteArray(32).also(random::nextBytes))

        fun parse(key: String): SyncVault {
            val value = key.trim()
            require(value.startsWith("fn1-") && value.length == 47) { "Invalid recovery key" }
            val seed = Base64.getUrlDecoder().decode(value.substring(4))
            require(seed.size == 32)
            return SyncVault(seed).also { require(it.recoveryKey() == value) }
        }
    }
}

private fun JSONObject.exactLong(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> error("Invalid sync date or version")
}

private fun digest(domain: String, data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
    update(domain.toByteArray(Charsets.UTF_8))
    digest(data)
}

private fun ByteArray.hex(): String {
    val digits = "0123456789abcdef"
    return buildString(size * 2) {
        for (byte in this@hex) {
            val value = byte.toInt() and 0xff
            append(digits[value ushr 4])
            append(digits[value and 0x0f])
        }
    }
}
