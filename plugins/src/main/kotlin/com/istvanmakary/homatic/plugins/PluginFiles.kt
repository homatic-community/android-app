package com.istvanmakary.homatic.plugins

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Small file helpers for the plugin host's state (the iOS `.atomic` writes). */
object PluginFiles {
    /** Writes `bytes` to a temp file next to `file`, then moves it over (never leaves a half-written file). */
    fun writeAtomic(file: File, bytes: ByteArray) {
        file.absoluteFile.parentFile?.mkdirs()
        val tmp = File(file.absoluteFile.parentFile, "${file.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(bytes)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }
}
