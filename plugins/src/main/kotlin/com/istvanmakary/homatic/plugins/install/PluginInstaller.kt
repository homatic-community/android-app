package com.istvanmakary.homatic.plugins.install

import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.jsonEquals
import com.istvanmakary.homatic.plugins.registry.PluginSignature
import com.istvanmakary.homatic.plugins.registry.RegistryChannel
import com.istvanmakary.homatic.plugins.registry.RegistryEntry
import com.istvanmakary.homatic.plugins.registry.RegistryTransport
import com.istvanmakary.homatic.plugins.registry.TrustedKeys
import com.istvanmakary.homatic.plugins.render.PrimitiveSchema
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Download → verify → extract → install, in that order; any failure leaves nothing behind.
 *
 * 1. Size-capped download of the entry's artifact (exact size from the signed index).
 * 2. sha256 and Ed25519 signature checked **before** the archive is opened.
 * 3. [TarGzReader] unpacks into memory with path / type / size rules.
 * 4. The manifest must match the index entry (id, version, card types, and permissions exactly – consent
 *    integrity) and its `sdk` range must include this app's runtime.
 * 5. Written into a fresh temp dir, then moved atomically to `bundles/<id>/<version>/`.
 */
object PluginInstaller {
    sealed class Failure(message: String) : Exception(message) {
        class Download(val detail: String) : Failure("download: $detail")
        data object SizeMismatch : Failure("sizeMismatch")
        data object ShaMismatch : Failure("shaMismatch")
        data object BadSignature : Failure("badSignature")
        class Archive(val reason: TarGzReader.Failure) : Failure("archive: $reason") {
            override fun equals(other: Any?) = other is Archive && other.reason == reason
            override fun hashCode() = reason.hashCode()
        }
        class ManifestMismatch(val detail: String) : Failure("manifestMismatch: $detail")
        class Incompatible(val detail: String) : Failure("incompatible: $detail")
        class Io(val detail: String) : Failure("io: $detail")
    }

    class Result(val directory: File, val bundleSHA256: String, val manifest: PluginManifest)

    suspend fun install(entry: RegistryEntry, channel: RegistryChannel, transport: RegistryTransport, into: File): Result {
        if (entry.size <= 0 || entry.size > PrimitiveSchema.bundled.limits.maxPackageBytes) throw Failure.SizeMismatch
        val data = try { transport.fetch(entry.path, entry.size) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            throw Failure.Download(e.message ?: e::class.simpleName ?: "error")
        }
        return verifyAndInstall(data, entry, channel, into)
    }

    fun verify(data: ByteArray, entry: RegistryEntry, channel: RegistryChannel): Map<String, ByteArray> {
        if (data.size != entry.size) throw Failure.SizeMismatch
        if (PluginSignature.sha256Hex(data) != entry.sha256) throw Failure.ShaMismatch
        val key = TrustedKeys.keys(channel)[entry.kid]
        if (key == null || !PluginSignature.verify(
                PluginSignature.artifactPayload(entry.id, entry.version.toString(), entry.sha256, entry.size, entry.kid), entry.sig, key)) throw Failure.BadSignature
        val files = try { TarGzReader.read(data) } catch (e: TarGzReader.Error) { throw Failure.Archive(e.failure) }
        val mData = files["manifest.json"]
        val m = mData?.let { runCatching { PluginManifest(parseJson(it.decodeToString())) }.getOrNull() } ?: throw Failure.ManifestMismatch("manifest unreadable")
        if (m.id != entry.id || SemVer(m.version) != entry.version) throw Failure.ManifestMismatch("id/version")
        if (m.cardTypes.toSet() != entry.cardTypes.toSet() || m.rowTypes.toSet() != entry.rowTypes.toSet() ||
            m.featureTypes.toSet() != entry.featureTypes.toSet()) throw Failure.ManifestMismatch("card types")
        if (!jsonEquals(m.permissions, entry.permissions)) throw Failure.ManifestMismatch("permissions differ from the index")
        if (!PluginHost.runtimeVersion.satisfies(m.sdk) || m.sdk != entry.sdk) throw Failure.Incompatible(m.sdk)
        if ((files["plugin.bundle.js"]?.size ?: 0) > PrimitiveSchema.bundled.limits.maxBundleBytes) throw Failure.Archive(TarGzReader.Failure.tooLarge)
        return files
    }

    fun verifyAndInstall(data: ByteArray, entry: RegistryEntry, channel: RegistryChannel, into: File): Result {
        val files = verify(data, entry, channel)
        into.mkdirs()
        val tmp = File(into, ".install-${UUID.randomUUID()}")
        try {
            if (!tmp.mkdir()) throw Failure.Io("temp dir")
            for ((name, d) in files) {
                val f = File(tmp, name)
                f.parentFile.mkdirs()
                f.writeBytes(d)
            }
            val dest = File(File(into, entry.id), entry.version.toString())
            dest.parentFile.mkdirs()
            if (dest.exists()) dest.deleteRecursively()
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
            val m = PluginManifest(parseJson(files.getValue("manifest.json").decodeToString()))
            return Result(dest, PluginSignature.sha256Hex(files.getValue("plugin.bundle.js")), m)
        } catch (e: Failure) {
            throw e
        } catch (e: Exception) {
            throw Failure.Io(e.message ?: e::class.simpleName ?: "error")
        } finally {
            tmp.deleteRecursively()
        }
    }
}
