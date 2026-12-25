package com.istvanmakary.homatic.plugins.install

import java.io.ByteArrayOutputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/**
 * Reads a plugin package (.tgz) into memory – nothing touches the disk until every entry passed.
 *
 * Accepts only plain ustar regular files named `manifest.json`, `plugin.bundle.js` or `assets/<name>`
 * (name: lowercase [a-z0-9._-], NFC, no control or bidi characters). Rejects `..`, absolute paths, symlinks,
 * hardlinks, devices, directories, pax/GNU headers, duplicates, and anything over the size / count caps
 * (decompression stops at the cap, so a zip bomb costs at most `maxTotal` bytes).
 */
object TarGzReader {
    enum class Failure { corrupt, badPath, badEntryType, duplicate, tooLarge, tooManyFiles, missingFile }

    class Error(val failure: Failure) : Exception(failure.name) {
        override fun equals(other: Any?) = other is Error && other.failure == failure
        override fun hashCode() = failure.hashCode()
    }

    data class Limits(val maxTotal: Int = 4 shl 20, val maxFile: Int = 512 shl 10, val maxFiles: Int = 32)

    private fun fail(f: Failure): Nothing = throw Error(f)

    fun read(gz: ByteArray, limits: Limits = Limits()): Map<String, ByteArray> {
        val tar = gunzip(gz, limits.maxTotal + 1024 * 3)
        val out = LinkedHashMap<String, ByteArray>()
        var off = 0
        while (true) {
            if (off + 512 > tar.size) fail(Failure.corrupt)
            if ((off until off + 512).all { tar[it] == 0.toByte() }) break
            if (!checksumOK(tar, off)) fail(Failure.corrupt)
            val type = tar[off + 156].toInt()
            if (type != '0'.code && type != 0) fail(Failure.badEntryType)
            // ustar prefix (345..<500) must be empty: names are short, a prefix only hides traversal
            if (!(off + 345 until off + 500).all { tar[it] == 0.toByte() }) fail(Failure.badPath)
            val name = field(tar, off, 0, 100) ?: fail(Failure.corrupt)
            val size = octal(tar, off, 124, 12) ?: fail(Failure.corrupt)
            if (size < 0 || size > limits.maxFile) fail(Failure.tooLarge)
            check(name)
            if (out.containsKey(name)) fail(Failure.duplicate)
            if (out.size >= limits.maxFiles) fail(Failure.tooManyFiles)
            val start = off + 512
            if (start + size > tar.size) fail(Failure.corrupt)
            out[name] = tar.copyOfRange(start, start + size)
            if (out.values.sumOf { it.size } > limits.maxTotal) fail(Failure.tooLarge)
            off = start + (size + 511) / 512 * 512
        }
        if (!out.containsKey("manifest.json") || !out.containsKey("plugin.bundle.js")) fail(Failure.missingFile)
        return out
    }

    private val ASSET = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")

    fun check(name: String) {
        if (Normalizer.normalize(name, Normalizer.Form.NFC) != name) fail(Failure.badPath)
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            i += Character.charCount(cp)
            if (cp < 0x20 || cp == 0x7F || cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp == 0x200E || cp == 0x200F) fail(Failure.badPath)
        }
        if (name == "manifest.json" || name == "plugin.bundle.js") return
        if (!name.startsWith("assets/")) fail(Failure.badPath)
        val rest = name.substring(7)
        if (!ASSET.matches(rest) || ".." in rest) fail(Failure.badPath)
    }

    private fun field(b: ByteArray, h: Int, o: Int, n: Int): String? {
        var end = h + o + n
        for (i in h + o until h + o + n) if (b[i] == 0.toByte()) { end = i; break }
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try { decoder.decode(java.nio.ByteBuffer.wrap(b, h + o, end - (h + o))).toString() } catch (e: CharacterCodingException) { null }
    }

    private fun octal(b: ByteArray, h: Int, o: Int, n: Int): Int? {
        val s = field(b, h, o, n)?.trim(' ', '\t') ?: return null
        if (s.isEmpty() || s.length > 11) return null
        if (!s.all { it in '0'..'7' }) return null
        return s.toLongOrNull(8)?.toInt()
    }

    private fun checksumOK(b: ByteArray, h: Int): Boolean {
        val want = octal(b, h, 148, 8) ?: return false
        var sum = 0
        for (i in 0 until 512) sum += if (i in 148 until 156) 32 else b[h + i].toInt() and 0xFF
        return sum == want
    }

    /**
     * gzip → tar bytes, stopping past `cap`. Exactly one gzip member (like iOS): trailing data after it – a second
     * member or garbage, which `GZIPInputStream` would silently read on – is corrupt, and so is a wrong ISIZE / CRC.
     */
    fun gunzip(d: ByteArray, cap: Int): ByteArray {
        if (d.size < 18 || d[0] != 0x1f.toByte() || d[1] != 0x8b.toByte() || d[2].toInt() != 8) fail(Failure.corrupt)
        val flags = d[3].toInt()
        var p = 10
        if (flags and 4 != 0) { if (p + 2 > d.size) fail(Failure.corrupt); p += 2 + ((d[p].toInt() and 0xFF) or ((d[p + 1].toInt() and 0xFF) shl 8)) }
        if (flags and 8 != 0) { while (p < d.size && d[p] != 0.toByte()) p++; p++ }
        if (flags and 16 != 0) { while (p < d.size && d[p] != 0.toByte()) p++; p++ }
        if (flags and 2 != 0) p += 2
        if (p >= d.size - 8) fail(Failure.corrupt)
        val bodyEnd = d.size - 8
        fun le(o: Int) = (d[o].toLong() and 0xFF) or ((d[o + 1].toLong() and 0xFF) shl 8) or ((d[o + 2].toLong() and 0xFF) shl 16) or ((d[o + 3].toLong() and 0xFF) shl 24)
        val crc = le(bodyEnd)
        val isize = le(bodyEnd + 4)
        val out = ByteArrayOutputStream()
        val inflater = java.util.zip.Inflater(true)
        try {
            inflater.setInput(d, p, bodyEnd - p)
            val buf = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) fail(Failure.corrupt)
                out.write(buf, 0, n)
                if (out.size() > cap) fail(Failure.tooLarge)
            }
            // Deflate data ended before the trailer: something sits between (a second member, garbage).
            if (inflater.remaining != 0) fail(Failure.corrupt)
        } catch (e: java.util.zip.DataFormatException) {
            fail(Failure.corrupt)
        } finally {
            inflater.end()
        }
        val bytes = out.toByteArray()
        if (bytes.size.toLong() and 0xFFFFFFFFL != isize) fail(Failure.corrupt)
        if (java.util.zip.CRC32().apply { update(bytes) }.value != crc) fail(Failure.corrupt)
        return bytes
    }
}
