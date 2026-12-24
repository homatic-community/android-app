package com.istvanmakary.homatic.plugins.registry

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Ed25519 signature verification (registry index and artifact signatures; the iOS `Curve25519.Signing.PublicKey`). */
interface Ed25519Verifier {
    /** `publicKey`: the raw 32 bytes; `signature`: 64 bytes. False for anything malformed. */
    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean
}

/** The platform's own Ed25519 (JDK 15+, Android API 33+). */
object JdkEd25519 : Ed25519Verifier {
    private val SPKI_PREFIX = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        return try {
            val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(SPKI_PREFIX + publicKey))
            Signature.getInstance("Ed25519").run { initVerify(key); update(message); verify(signature) }
        } catch (e: java.security.GeneralSecurityException) {
            false
        }
    }

    /** Whether this runtime can do Ed25519 at all (JDK < 15, Android < 33: no). */
    val isAvailable: Boolean by lazy { runCatching { KeyFactory.getInstance("Ed25519"); Signature.getInstance("Ed25519") }.isSuccess }
}

/**
 * RFC 8032 §5.1.7 verification in plain `BigInteger` arithmetic: for devices below Android 13 (API 33), which have no
 * Ed25519 provider. Everything it touches is public (keys, signatures, signed bytes), so it needn't be constant-time;
 * a verification takes a few milliseconds.
 */
object PureEd25519 : Ed25519Verifier {
    private val TWO = BigInteger.valueOf(2)
    private val P = TWO.pow(255) - BigInteger.valueOf(19)
    private val L = TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P) pmod P
    private val D2 = D * TWO pmod P
    private val SQRT_M1 = TWO.modPow((P - BigInteger.ONE) / BigInteger.valueOf(4), P)

    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    private val BASE = run {
        val x = BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202")
        val y = BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")
        Point(x, y, BigInteger.ONE, x * y pmod P)
    }

    private fun add(a: Point, b: Point): Point {
        val aa = (a.y - a.x) * (b.y - b.x) pmod P
        val bb = (a.y + a.x) * (b.y + b.x) pmod P
        val cc = a.t * D2 * b.t pmod P
        val dd = a.z * TWO * b.z pmod P
        val e = bb - aa; val f = dd - cc; val g = dd + cc; val h = bb + aa
        return Point(e * f pmod P, g * h pmod P, f * g pmod P, e * h pmod P)
    }

    private fun mul(p: Point, k: BigInteger): Point {
        var r = IDENTITY
        var q = p
        for (i in 0 until k.bitLength()) {
            if (k.testBit(i)) r = add(r, q)
            q = add(q, q)
        }
        return r
    }

    private fun le(b: ByteArray, off: Int = 0, len: Int = b.size - off): BigInteger = BigInteger(1, b.copyOfRange(off, off + len).reversedArray())

    private fun encode(p: Point): ByteArray {
        val zi = p.z.modInverse(P)
        val x = p.x * zi pmod P
        val y = p.y * zi pmod P
        val out = ByteArray(32)
        val yb = y.toByteArray().reversedArray()
        for (i in 0 until minOf(32, yb.size)) out[i] = yb[i]
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    private fun decode(b: ByteArray): Point? {
        if (b.size != 32) return null
        val sign = (b[31].toInt() ushr 7) and 1
        val c = b.copyOf().also { it[31] = (it[31].toInt() and 0x7f).toByte() }
        val y = le(c)
        if (y >= P) return null
        val y2 = y * y pmod P
        val u = (y2 - BigInteger.ONE) pmod P
        val v = (D * y2 + BigInteger.ONE) pmod P
        var x = u * v.pow(3) * (u * v.pow(7)).modPow((P - BigInteger.valueOf(5)) / BigInteger.valueOf(8), P) pmod P
        val vx2 = v * x * x pmod P
        if (vx2 != u) {
            if (vx2 == (P - u) pmod P) x = x * SQRT_M1 pmod P else return null
        }
        if (x == BigInteger.ZERO && sign == 1) return null
        if (x.testBit(0) != (sign == 1)) x = P - x
        return Point(x, y, BigInteger.ONE, x * y pmod P)
    }

    override fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val a = decode(publicKey) ?: return false
        val r = decode(signature.copyOfRange(0, 32)) ?: return false
        val s = le(signature, 32, 32)
        if (s >= L) return false
        val sha = MessageDigest.getInstance("SHA-512")
        sha.update(signature, 0, 32); sha.update(publicKey); sha.update(message)
        val h = le(sha.digest()) pmod L
        val lhs = mul(BASE, s)
        val rhs = add(r, mul(a, h))
        return encode(lhs).contentEquals(encode(rhs))
    }

    private infix fun BigInteger.pmod(m: BigInteger): BigInteger = this.mod(m)
}

object Ed25519 {
    /** What the host verifies with: the platform's where it has one, else [PureEd25519]. The app/tests may replace it (e.g. with Tink). */
    @Volatile var verifier: Ed25519Verifier = if (JdkEd25519.isAvailable) JdkEd25519 else PureEd25519

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray) = verifier.verify(publicKey, message, signature)

    fun base64(s: String): ByteArray? = runCatching { Base64.getDecoder().decode(s) }.getOrNull()
}
