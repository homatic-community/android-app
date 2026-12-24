package com.istvanmakary.homatic.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.CredentialStore
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAJson
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Credentials (addresses + the secret) in one file under `filesDir/secure/`, sealed with an AES-GCM key that lives in
 * the Android Keystore and never leaves it (the iOS Keychain item, ThisDeviceOnly). `secure/` is excluded from cloud
 * backup and device transfer, and the Keystore key isn't backed up either, so a restored copy can't be opened.
 * Not EncryptedSharedPreferences (deprecated). Widgets, tiles and services share it: same process.
 */
class SecureCredentialStore(context: Context) : CredentialStore {
    private val file = File(context.filesDir, "secure/credentials.bin")

    @Serializable
    private data class Stored(
        val local: String? = null,
        val remote: String? = null,
        val homeSSIDs: List<String> = emptyList(),
        val viaVPN: Boolean = false,
        val auth: Credentials.Auth,
    )

    @Synchronized
    override fun load(): Credentials? {
        if (!file.exists()) return null
        return try {
            val s = HAJson.decodeFromString(Stored.serializer(), open(file.readBytes()).decodeToString())
            Credentials(s.local?.toHttpUrlOrNull(), s.remote?.toHttpUrlOrNull(), s.homeSSIDs, s.viaVPN, s.auth)
                .takeIf { it.localURL != null || it.remoteURL != null }
        } catch (e: Exception) {
            // Key gone (restored to another device, keystore reset): unreadable, so it's as good as signed out.
            AppLog.connection.error("credentials unreadable: ${e::class.simpleName}")
            null
        }
    }

    @Synchronized
    override fun save(c: Credentials) {
        val s = Stored(c.localURL?.toString(), c.remoteURL?.toString(), c.homeSSIDs, c.viaVPN, c.auth)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "credentials.tmp")
        tmp.writeBytes(seal(HAJson.encodeToString(Stored.serializer(), s).encodeToByteArray()))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized
    override fun clear() {
        file.delete()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    /** version byte | 12-byte IV | ciphertext+tag. */
    private fun seal(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        c.updateAAD(AAD)
        return byteArrayOf(1) + c.iv + c.doFinal(plain)
    }

    private fun open(blob: ByteArray): ByteArray {
        require(blob.size > 13 && blob[0] == 1.toByte()) { "bad blob" }
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 1, 12))
        c.updateAAD(AAD)
        return c.doFinal(blob, 13, blob.size - 13)
    }

    private companion object {
        const val ALIAS = "homatic.credentials.v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
        val AAD = "homatic-credentials".encodeToByteArray()
    }
}
