package com.istvanmakary.homatic.plugins.capabilities

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.PluginFiles
import com.istvanmakary.homatic.plugins.PluginFiles.writeAtomic
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.runtime.PluginError
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * `useStorage`: a plugin's small key/value data, per HA server, capped by the manifest (`permissions.storage`).
 * Lives in the app's private files dir (backed up, unlike the bundles, which can be downloaded again).
 */
class PluginStorage(directory: File, val cap: Int) {
    private val file = File(directory, "storage.json")
    @Volatile var data: Map<String, JSON> = runCatching { parseJson(file.readText()).obj }.getOrNull().orEmpty()
        private set

    /** `value` null deletes. Throws [PluginError.Limit] when the result would exceed the cap. */
    @Synchronized
    fun set(key: String, value: JSON) {
        if (key.isEmpty() || PluginText.count(key) > 128) throw PluginError.Invalid("key")
        val next = LinkedHashMap(data)
        if (value.isNull) next.remove(key) else next[key] = value
        val bytes = JsonObject(next).compact().encodeToByteArray()
        if (bytes.size > cap) throw PluginError.Limit("storage over $cap bytes")
        data = next
        writeAtomic(file, bytes)
    }

    @Synchronized
    fun clear() {
        data = emptyMap()
        file.delete()
    }
}
