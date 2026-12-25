package com.istvanmakary.homatic.location

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.istvanmakary.homatic.BuildConfig
import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.HAJson
import com.istvanmakary.homatic.core.HAQuickClient
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.location.MobileAppRegistration
import com.istvanmakary.homatic.core.push.PushContent
import com.istvanmakary.homatic.core.string
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A file sealed with an AES-GCM key from the Android Keystore (like `SecureCredentialStore`, its own key): the `mobile_app`
 * webhook id fires events in Home Assistant without any other credential, so it is never in plain preferences or files.
 */
class SealedFile(private val file: File, private val alias: String, private val aad: String) {
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore().getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build(),
        )
        return gen.generateKey()
    }

    @Synchronized
    fun read(): ByteArray? {
        if (!file.exists()) return null
        return try {
            val blob = file.readBytes()
            require(blob.size > 13 && blob[0] == 1.toByte()) { "bad blob" }
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 1, 12))
            c.updateAAD(aad.encodeToByteArray())
            c.doFinal(blob, 13, blob.size - 13)
        } catch (e: Exception) {
            AppLog.connection.error("sealed file unreadable: ${e::class.simpleName}") // key gone (restored device): as good as absent
            null
        }
    }

    @Synchronized
    fun write(plain: ByteArray) {
        file.parentFile?.mkdirs()
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        c.updateAAD(aad.encodeToByteArray())
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(byteArrayOf(1) + c.iv + c.doFinal(plain))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    @Synchronized
    fun delete() { file.delete(); runCatching { keyStore().deleteEntry(alias) } }

    private companion object { const val TRANSFORM = "AES/GCM/NoPadding" }
}

/**
 * The app's `mobile_app` registration in Home Assistant, sealed in `filesDir/secure/mobile_app.bin` (iOS: the shared
 * Keychain item). Location registers it without a push token; push later fills `pushToken` in the same registration.
 */
class MobileAppStore(context: Context) {
    private val context = context.applicationContext
    private val sealed = SealedFile(File(this.context.filesDir, "secure/mobile_app.bin"), "homatic.mobileapp.v1", "homatic-mobile-app")

    fun load(): MobileAppRegistration? = sealed.read()?.let {
        runCatching { HAJson.decodeFromString(MobileAppRegistration.serializer(), it.decodeToString()) }.getOrNull()
    }

    fun save(r: MobileAppRegistration) = sealed.write(HAJson.encodeToString(MobileAppRegistration.serializer(), r).encodeToByteArray())

    fun clear() = sealed.delete()

    /** A stable id for this install (HA's `device_id`); not secret. */
    private fun deviceID(): String {
        val p = context.getSharedPreferences("mobile_app", Context.MODE_PRIVATE)
        return p.getString("device_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("device_id", it).apply() }
    }

    /** The registration location reports to: the existing one, or a new one without a push token. */
    suspend fun ensure(userName: String): MobileAppRegistration = load() ?: register(userName, null)

    /** A new device in HA named after the HA user; with a push token HA can notify it (`notify.<service>`). */
    suspend fun register(userName: String, pushToken: String?): MobileAppRegistration {
        val name = MobileAppRegistration.deviceName(userName, Build.MODEL)
        val body = MobileAppRegistration.registerBody(deviceID(), BuildConfig.APPLICATION_ID.removeSuffix(".debug"), name, BuildConfig.VERSION_NAME,
            Build.MANUFACTURER.replaceFirstChar { it.uppercase() }, Build.MODEL, Build.VERSION.RELEASE, PushContent.appData(pushToken))
        val reply: JSON = HAQuickClient.post("api/mobile_app/registrations", json(body))
        val id = reply["webhook_id"].string ?: throw HAError.Server("mobile_app: no webhook_id")
        return MobileAppRegistration(id, pushToken, MobileAppRegistration.service(name)).also(::save)
    }

    /** A new push token (or none: HA stops pushing) for the existing registration. HTTP 410: deleted in HA. */
    suspend fun updatePushToken(r: MobileAppRegistration, pushToken: String?): MobileAppRegistration {
        val info = MobileAppRegistration.deviceInfo(BuildConfig.VERSION_NAME, Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            Build.MODEL, Build.VERSION.RELEASE, PushContent.appData(pushToken))
        HAQuickClient.post("api/webhook/${r.webhookID}", json(mapOf("type" to "update_registration", "data" to info)))
        return r.copy(pushToken = pushToken).also(::save)
    }
}
