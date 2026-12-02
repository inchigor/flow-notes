package com.flownotes.android.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SyncSecrets(context: Context) {
    private val preferences = context.getSharedPreferences("sync-secrets", Context.MODE_PRIVATE)
    private val alias = "${context.packageName}.sync-vault.v1"

    fun store(vault: SyncVault) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey(create = true))
        check(cipher.iv.size == 12)
        val wrapped = cipher.iv + cipher.doFinal(vault.recoveryKey().toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString("wrapped", Base64.getEncoder().encodeToString(wrapped)).commit())
    }

    fun read(id: String): SyncVault {
        val wrapped = preferences.getString("wrapped", null) ?: throw SyncFailure("Recovery key is unavailable")
        val data = Base64.getDecoder().decode(wrapped)
        check(data.size >= 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(create = false), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        val value = cipher.doFinal(data, 12, data.size - 12).decodeToString(throwOnInvalidSequence = true)
        return SyncVault.parse(value).also { check(it.id == id) { "Recovery key does not match the journal" } }
    }

    private fun keystoreKey(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null || !create) return existing ?: error("Android Keystore key is unavailable")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }
}
