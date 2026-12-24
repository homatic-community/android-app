package com.istvanmakary.homatic.plugins.registry

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.jsonEquals
import com.istvanmakary.homatic.plugins.render.PluginText
import kotlinx.serialization.json.JsonObject
import java.net.URI
import java.time.Instant

/**
 * One published plugin version, as signed into the index. What the consent sheet shows comes from here, and must
 * equal the manifest inside the verified artifact exactly.
 */
class RegistryEntry private constructor(
    val id: String,
    val version: SemVer,
    val name: String,
    val description: String,
    val author: String,
    val license: String,
    val source: String,
    val catalog: String?,
    val cardTypes: List<String>,
    /** SDK 0.2 mount points: entities-card rows and tile features this plugin renders. */
    val rowTypes: List<String>,
    val featureTypes: List<String>,
    val sdk: String,
    val permissions: JSON,
    val path: String,
    val sha256: String,
    val size: Int,
    val kid: String,
    val sig: String,
) {
    val key: String get() = "$id@$version"

    /** Host of the source URL, shown verbatim in the consent sheet. */
    val sourceHost: String get() = runCatching { URI(source).host }.getOrNull() ?: source

    override fun equals(other: Any?) = other is RegistryEntry && key == other.key && sha256 == other.sha256 && sig == other.sig &&
        jsonEquals(permissions, other.permissions)
    override fun hashCode() = key.hashCode()

    companion object {
        operator fun invoke(j: JSON): RegistryEntry? {
            val id = j["id"].string ?: return null
            val v = j["version"].string?.let { SemVer(it) } ?: return null
            val name = j["name"].string ?: return null
            val path = j["path"].string ?: return null
            val sha = j["sha256"].string ?: return null
            val size = j["size"].int ?: return null
            val kid = j["kid"].string ?: return null
            val sig = j["sig"].string ?: return null
            val sdk = j["sdk"].string ?: return null
            if (sha.length != 64) return null
            // Artifacts live at a fixed place; an index can't point the app anywhere else.
            if (path != "plugins/$id/$v/plugin.tgz") return null
            return RegistryEntry(
                id, v, PluginText.sanitize(name, 40, keepNewlines = false), PluginText.sanitize(j["description"].string ?: "", 280),
                PluginText.sanitize(j["author"]["name"].string ?: "?", 60, keepNewlines = false),
                PluginText.sanitize(j["license"].string ?: "?", 40, keepNewlines = false),
                j["source"].string ?: "", j["catalog"].string,
                j["cardTypes"].array.orEmpty().mapNotNull { it.string }, j["rowTypes"].array.orEmpty().mapNotNull { it.string },
                j["featureTypes"].array.orEmpty().mapNotNull { it.string }, sdk, j["permissions"] ?: JsonObject(emptyMap()), path, sha, size, kid, sig,
            )
        }
    }
}

class Revocation(val id: String, /** A version or "*". */ val version: String, val reason: String) {
    fun matches(id: String, version: SemVer) = this.id == id && (this.version == "*" || this.version == version.toString())
}

class RegistryIndex(j: JSON) {
    val channel: String
    val sequence: Int
    val expires: Instant
    val plugins: Map<String, List<RegistryEntry>>
    val revoked: List<Revocation>

    init {
        val ch = j["channel"].string
        val seq = j["sequence"].int
        val exp = j["expires"].string?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (j["format"].int != 1 || ch == null || seq == null || exp == null) throw RegistryError.Malformed
        channel = ch
        sequence = seq
        expires = exp
        plugins = j["plugins"].obj.orEmpty().mapValues { (id, v) ->
            v["versions"].array.orEmpty().mapNotNull { RegistryEntry(it) }.filter { it.id == id }.sortedBy { it.version }
        }
        revoked = j["revoked"].array.orEmpty().mapNotNull { r ->
            val id = r["id"].string ?: return@mapNotNull null
            val v = r["version"].string ?: return@mapNotNull null
            Revocation(id, v, PluginText.sanitize(r["reason"].string ?: "", 200, keepNewlines = false))
        }
    }

    fun entries(forCardType: String): List<RegistryEntry> = plugins.values.flatten().filter { forCardType in it.cardTypes }
}

sealed class RegistryError(message: String) : Exception(message) {
    data object Malformed : RegistryError("malformed")
    data object BadSignature : RegistryError("badSignature")
    data object UnknownKid : RegistryError("unknownKid")
    data object Expired : RegistryError("expired")
    data object Rollback : RegistryError("rollback")
    data object WrongChannel : RegistryError("wrongChannel")
    data object Unreachable : RegistryError("unreachable")
    data object TooLarge : RegistryError("tooLarge")
}

/** Index checks (pure; [RegistryClient] and the tests use it). */
object RegistryVerifier {
    fun verifyIndex(
        bytes: ByteArray, sigBytes: ByteArray, channel: RegistryChannel, now: Instant, minSequence: Int?,
        keys: Map<String, ByteArray>? = null,
    ): RegistryIndex {
        val sig = runCatching { parseJson(sigBytes.decodeToString()) }.getOrNull()
        val kid = sig["kid"].string
        val s = sig["sig"].string
        if (kid == null || s == null) throw RegistryError.Malformed
        val key = (keys ?: TrustedKeys.keys(channel))[kid] ?: throw RegistryError.UnknownKid
        if (!PluginSignature.verify(bytes, s, key)) throw RegistryError.BadSignature
        val j = runCatching { parseJson(bytes.decodeToString()) }.getOrNull() ?: throw RegistryError.Malformed
        val index = RegistryIndex(j)
        if (index.channel != channel.name) throw RegistryError.WrongChannel
        if (!index.expires.isAfter(now)) throw RegistryError.Expired
        if (minSequence != null && index.sequence < minSequence) throw RegistryError.Rollback
        return index
    }
}
