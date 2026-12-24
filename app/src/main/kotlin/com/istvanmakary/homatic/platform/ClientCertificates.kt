package com.istvanmakary.homatic.platform

import android.app.Activity
import android.content.Context
import android.security.KeyChain
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import com.istvanmakary.homatic.core.ClientCertificate
import com.istvanmakary.homatic.core.Http
import com.istvanmakary.homatic.core.tr
import java.io.ByteArrayInputStream
import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import javax.net.ssl.X509KeyManager

/**
 * mTLS client certificate for a server behind a proxy that asks for one. Two sources, the key never leaves either:
 *  - the system credential store ([KeyChain.choosePrivateKeyAlias]): Homatic only remembers the alias;
 *  - an imported PKCS#12: its key + chain are moved into the Android Keystore, the file and password are not kept.
 * Only [Http.ha] (the HA server's client) presents it; plugin registries, tiles, feedback never see it.
 */
class ClientCertificates(private val context: Context) {
    data class Info(val name: String, val expires: Instant?)

    sealed class ImportError(message: String) : Exception(message) {
        class WrongPassword : ImportError(tr("Wrong certificate password"))
        class Unreadable : ImportError(tr("The file has no certificate with a private key (.p12 / .pfx)"))
    }

    private val prefs = context.getSharedPreferences("client_cert", Context.MODE_PRIVATE)

    /** Installs the key manager for the saved certificate (call at startup and after every change). */
    fun apply() {
        val km = when (prefs.getString(KEY_SOURCE, null)) {
            SOURCE_KEYCHAIN -> prefs.getString(KEY_ALIAS, null)?.let { SystemKeyChainManager(context.applicationContext, it) }
            SOURCE_KEYSTORE -> if (keystore().containsAlias(KEYSTORE_ALIAS)) KeystoreManager() else null
            else -> null
        }
        ClientCertificate.isSet = km != null
        Http.setClientKeyManager(km)
    }

    val info: Info?
        get() = runCatching {
            val chain = when (prefs.getString(KEY_SOURCE, null)) {
                SOURCE_KEYCHAIN -> prefs.getString(KEY_ALIAS, null)?.let { KeyChain.getCertificateChain(context, it) }
                SOURCE_KEYSTORE -> (keystore().getCertificateChain(KEYSTORE_ALIAS))?.map { it as X509Certificate }?.toTypedArray()
                else -> null
            }
            chain?.firstOrNull()?.let { Info(commonName(it), it.notAfter.toInstant()) }
        }.getOrNull()

    /**
     * Key + chain for a WebView client-certificate request (`ClientCertRequest.proceed`). Blocking (KeyChain): call off
     * the main thread. Null without a certificate.
     */
    fun keyAndChain(): Pair<PrivateKey, Array<X509Certificate>>? = runCatching {
        when (prefs.getString(KEY_SOURCE, null)) {
            SOURCE_KEYCHAIN -> prefs.getString(KEY_ALIAS, null)?.let { a ->
                val key = KeyChain.getPrivateKey(context, a) ?: return@let null
                val chain = KeyChain.getCertificateChain(context, a) ?: return@let null
                key to chain
            }
            SOURCE_KEYSTORE -> {
                val ks = keystore()
                val key = ks.getKey(KEYSTORE_ALIAS, null) as? PrivateKey
                val chain = ks.getCertificateChain(KEYSTORE_ALIAS)?.map { it as X509Certificate }?.toTypedArray()
                if (key != null && chain != null) key to chain else null
            }
            else -> null
        }
    }.getOrNull()

    /** System picker (installed user certificates). Result arrives on a binder thread; [onDone] gets the info or null. */
    fun chooseFromSystem(activity: Activity, host: String?, port: Int, onDone: (Info?) -> Unit) {
        KeyChain.choosePrivateKeyAlias(activity, { alias ->
            if (alias != null) {
                prefs.edit().putString(KEY_SOURCE, SOURCE_KEYCHAIN).putString(KEY_ALIAS, alias).apply()
                runCatching { keystore().deleteEntry(KEYSTORE_ALIAS) }
                apply()
            }
            onDone(if (alias != null) info else null)
        }, arrayOf("RSA", "EC"), null, host, port, prefs.getString(KEY_ALIAS, null))
    }

    /** What the file holds (checks the password), without saving it. */
    fun inspect(p12: ByteArray, password: String): Info {
        val (_, chain) = parse(p12, password)
        return Info(commonName(chain.first()), chain.first().notAfter.toInstant())
    }

    /** Checks the file and password, then moves the key into the Keystore (replacing any saved certificate). */
    fun install(p12: ByteArray, password: String): Info {
        val (key, chain) = parse(p12, password)
        val ks = keystore()
        ks.deleteEntry(KEYSTORE_ALIAS)
        ks.setEntry(
            KEYSTORE_ALIAS, KeyStore.PrivateKeyEntry(key, chain),
            KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                .build(),
        )
        prefs.edit().putString(KEY_SOURCE, SOURCE_KEYSTORE).remove(KEY_ALIAS).apply()
        apply()
        return Info(commonName(chain.first()), chain.first().notAfter.toInstant())
    }

    /** `unlessReplaced`: an info read earlier; a certificate set up since is kept. */
    fun remove(unlessReplaced: Info? = null) {
        if (unlessReplaced != null && info != unlessReplaced) return
        runCatching { keystore().deleteEntry(KEYSTORE_ALIAS) }
        prefs.edit().clear().apply()
        apply()
    }

    private fun parse(p12: ByteArray, password: String): Pair<PrivateKey, Array<X509Certificate>> {
        val ks = KeyStore.getInstance("PKCS12")
        try { ks.load(ByteArrayInputStream(p12), password.toCharArray()) }
        catch (e: java.io.IOException) { throw if (e.cause is java.security.UnrecoverableKeyException || e.message?.contains("password", true) == true) ImportError.WrongPassword() else ImportError.Unreadable() }
        for (alias in ks.aliases()) {
            if (!ks.isKeyEntry(alias)) continue
            val key = ks.getKey(alias, password.toCharArray()) as? PrivateKey ?: continue
            val chain = ks.getCertificateChain(alias)?.map { it as X509Certificate }?.toTypedArray() ?: continue
            if (chain.isNotEmpty()) return key to chain
        }
        throw ImportError.Unreadable()
    }

    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun commonName(c: X509Certificate): String =
        c.subjectX500Principal.name.split(",").map { it.trim() }.firstOrNull { it.startsWith("CN=") }?.removePrefix("CN=")
            ?: c.subjectX500Principal.name

    /** The system credential store: the private key stays there; KeyChain hands out a handle for signing. */
    private class SystemKeyChainManager(private val context: Context, private val alias: String) : X509KeyManager {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias
        override fun getCertificateChain(alias: String?) = runCatching { KeyChain.getCertificateChain(context, this.alias) }.getOrNull()
        override fun getPrivateKey(alias: String?) = runCatching { KeyChain.getPrivateKey(context, this.alias) }.getOrNull()
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(alias)
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null
    }

    /** The imported certificate, from the Android Keystore. */
    private inner class KeystoreManager : X509KeyManager {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = KEYSTORE_ALIAS
        override fun getCertificateChain(alias: String?) = keystore().getCertificateChain(KEYSTORE_ALIAS)?.map { it as X509Certificate }?.toTypedArray()
        override fun getPrivateKey(alias: String?) = keystore().getKey(KEYSTORE_ALIAS, null) as? PrivateKey
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(KEYSTORE_ALIAS)
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null
    }

    private companion object {
        const val KEY_SOURCE = "source"
        const val KEY_ALIAS = "alias"
        const val SOURCE_KEYCHAIN = "keychain"
        const val SOURCE_KEYSTORE = "keystore"
        const val KEYSTORE_ALIAS = "homatic.client-cert"
    }
}
