package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.plugins.PluginFiles
import com.istvanmakary.homatic.plugins.capabilities.SemVer
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.registry.Canonical
import com.istvanmakary.homatic.plugins.registry.PluginSignature
import java.io.File

/**
 * Cached first paint: the last rendered tree (and height) of one card, shown at once on the next mount and
 * replaced by the live tree. It holds entity states, so: the app's cache dir, keyed by HA server + plugin + version +
 * config, wiped on logout / server switch / plugin removal.
 */
class PluginTreeCache(directory: File, pluginID: String, version: SemVer, config: JSON) {
    private val file: File
    @Volatile var tree: JSON? = null; private set
    @Volatile var height: Double? = null; private set

    init {
        val canonical = runCatching { Canonical.encode(config) }.getOrDefault("")
        val key = PluginSignature.sha256Hex("$pluginID@$version\n$canonical".encodeToByteArray())
        file = File(File(directory, pluginID), "${key.take(32)}.json")
        runCatching { parseJson(file.readText()) }.getOrNull()?.let { j ->
            tree = j["tree"]
            height = j["height"].double
        }
    }

    fun save(tree: JSON, height: Double) {
        this.tree = tree
        this.height = height
        val bytes = jsonOf("tree" to tree, "height" to height).compact().encodeToByteArray()
        runCatching { PluginFiles.writeAtomic(file, bytes) }
    }
}
