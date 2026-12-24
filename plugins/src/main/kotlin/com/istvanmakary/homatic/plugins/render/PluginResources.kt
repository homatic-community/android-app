package com.istvanmakary.homatic.plugins.render

import java.io.File

/**
 * The runtime assets the plugin host needs as text: `primitives.schema.json` and `homatic-runtime.js` (pinned by
 * `runtime.lock.json`). The app installs [source] (from its assets) at startup; the default reads the
 * `homatic.pluginResources` directory (tests) or the classpath.
 */
object PluginResources {
    /** File name → text, or null when missing. */
    @Volatile var source: (String) -> String? = { name ->
        System.getProperty("homatic.pluginResources")?.let { File(it, name) }?.takeIf { it.isFile }?.readText()
            ?: PluginResources::class.java.getResourceAsStream("/$name")?.use { it.readBytes().decodeToString() }
    }

    fun text(name: String): String? = source(name)

    val schemaText: String get() = text("primitives.schema.json") ?: error("primitives.schema.json missing (run scripts/sync-runtime.mjs)")

    /** The bundled runtime prelude, or null when it is missing. */
    val prelude: String? by lazy { text("homatic-runtime.js") }
}
