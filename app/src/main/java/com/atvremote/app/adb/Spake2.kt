package com.atvremote.app.adb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SPAKE2 password-authenticated key exchange over Edwards25519, exactly as
 * implemented by BoringSSL (`crypto/curve25519/spake25519.cc`) and used by
 * Android's wireless-debugging pairing (`pairing_auth`).
 *
 * This is a faithful BigInteger re-implementation of that algorithm, including
 * its quirks:
 *  - ephemeral scalars are reduced mod L and multiplied by 8 (cofactor),
 *  - the password scalar gets the "multiple-of-L" fixup so its low 3 bits are
 *    zero (checks run on the mutating value, as in the C code),
 *  - Alice masks with point M, Bob with point N, and vice versa to unmask,
 *  - the key-derivation transcript is SHA-512 over length-prefixed fields
 *    (8-byte little-endian lengths) in role-specific order.
 *
 * Pure JVM (no Android APIs) so it can be unit-tested with Alice/Bob parties.
 */
internal object Edwards25519 {

    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.TWO)
    val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))

    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val I: BigInteger =
        BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P)
    private val POW_P3_8: BigInteger =
        P.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8))

    data class Point(val x: BigInteger, val y: BigInteger)

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE)

    val BASE: Point by lazy {
        val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        Point(recoverX(by, 0), by)
    }

    /** SPAKE2 "N" point (BoringSSL kSpakeN encoded form). */
    val N: Point by lazy {
        decode(hexToBytes("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))
    }

    /** SPAKE2 "M" point (BoringSSL kSpakeM encoded form). */
    val M: Point by lazy {
        decode(hexToBytes("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))
    }

    fun add(a: Point, b: Point): Point {
        val t = D.multiply(a.x).mod(P).multiply(b.x).mod(P)
            .multiply(a.y).mod(P).multiply(b.y).mod(P)
        val xNum = a.x.multiply(b.y).add(b.x.multiply(a.y)).mod(P)
        val yNum = a.y.multiply(b.y).add(a.x.multiply(b.x)).mod(P)
        val xDen = BigInteger.ONE.add(t).mod(P)
        val yDen = BigInteger.ONE.subtract(t).mod(P)
        return Point(
            xNum.multiply(xDen.modInverse(P)).mod(P),
            yNum.multiply(yDen.modInverse(P)).mod(P)
        )
    }

    fun negate(pt: Point): Point = Point(pt.x.negate().mod(P), pt.y)

    fun subtract(a: Point, b: Point): Point = add(a, negate(b))

    fun scalarMult(pt: Point, scalar: BigInteger): Point {
        var result = IDENTITY
        var addend = pt
        var k = scalar
        while (k.signum() > 0) {
            if (k.testBit(0)) result = add(result, addend)
            addend = add(addend, addend)
            k = k.shiftRight(1)
        }
        return result
    }

    /** Standard Ed25519 encoding: little-endian y, top bit = parity of x. */
    fun encode(pt: Point): ByteArray {
        val out = ByteArray(32)
        val be = pt.y.mod(P).toByteArray()
        for (i in 0 until 32) {
            val srcIndex = be.size - 1 - i
            out[i] = if (srcIndex >= 0) be[srcIndex] else 0
        }
        if (pt.x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    /** Decodes a point; throws [IllegalArgumentException] if not on the curve. */
    fun decode(bytes: ByteArray): Point {
        require(bytes.size == 32) { "Edwards25519 point must be 32 bytes" }
        val sign = (bytes[31].toInt() ushr 7) and 1
        val be = ByteArray(32)
        for (i in 0 until 32) be[i] = bytes[31 - i]
        be[0] = (be[0].toInt() and 0x7F).toByte()
        var y = BigInteger(1, be)
        if (y >= P) y = y.mod(P)
        return Point(recoverX(y, sign), y)
    }

    private fun recoverX(y: BigInteger, sign: Int): BigInteger {
        val y2 = y.multiply(y).mod(P)
        val xx = y2.subtract(BigInteger.ONE)
            .multiply(D.multiply(y2).add(BigInteger.ONE).mod(P).modInverse(P)).mod(P)
        var x = xx.modPow(POW_P3_8, P)
        if (x.multiply(x).mod(P) != xx) {
            x = x.multiply(I).mod(P)
        }
        if (x.multiply(x).mod(P) != xx) {
            throw IllegalArgumentException("Point is not on the Edwards25519 curve")
        }
        val xOdd = if (x.testBit(0)) 1 else 0
        if (xOdd != sign) {
            x = P.subtract(x)
        }
        return x.mod(P)
    }

    /** BoringSSL x25519_sc_reduce: little-endian 64-byte value reduced mod L. */
    fun scReduce64(bytes: ByteArray): BigInteger {
        require(bytes.size == 64)
        val be = ByteArray(64)
        for (i in 0 until 64) be[i] = bytes[63 - i]
        return BigInteger(1, be).mod(L)
    }

    internal fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}

/** Common SPAKE2 party logic shared by the client (Alice) and the test-only Bob. */
internal abstract class Spake2Party(
    password: ByteArray,
    privateKeyOverride: ByteArray?,
    /** True for Alice (the pairing client); false for Bob (the TV). */
    private val isAlice: Boolean,
    private val myName: ByteArray,
    private val theirName: ByteArray
) {

    private val passwordHash: ByteArray =
        MessageDigest.getInstance("SHA-512").digest(password)
    private val passwordScalar: BigInteger = computePasswordScalar(passwordHash)
    private val privateScalar: BigInteger

    /** Our 32-byte SPAKE2 message to send to the peer. */
    val message: ByteArray

    init {
        val raw = privateKeyOverride ?: ByteArray(64).also { SecureRandom().nextBytes(it) }
        require(raw.size == 64) { "SPAKE2 ephemeral key material must be 64 bytes" }
        // sc_reduce, then multiply by the cofactor 8 (BoringSSL left_shift_3).
        privateScalar = Edwards25519.scReduce64(raw).multiply(BigInteger.valueOf(8))

        val maskPoint = if (isAlice) Edwards25519.M else Edwards25519.N
        val ephemeral = Edwards25519.scalarMult(Edwards25519.BASE, privateScalar)
        val mask = Edwards25519.scalarMult(maskPoint, passwordScalar)
        message = Edwards25519.encode(Edwards25519.add(ephemeral, mask))
    }

    /**
     * Processes the peer's message and returns the 64-byte key material both
     * sides derive. Throws [IllegalArgumentException] if the peer's point is
     * not on the curve.
     */
    fun processPeerMessage(peerMsg: ByteArray): ByteArray {
        require(peerMsg.size == 32) { "SPAKE2 peer message must be 32 bytes" }
        val qStar = Edwards25519.decode(peerMsg)
        val maskPoint = if (isAlice) Edwards25519.N else Edwards25519.M
        val peersMask = Edwards25519.scalarMult(maskPoint, passwordScalar)
        val q = Edwards25519.subtract(qStar, peersMask)
        val shared = Edwards25519.encode(Edwards25519.scalarMult(q, privateScalar))

        val sha = MessageDigest.getInstance("SHA-512")
        fun updateLengthPrefixed(data: ByteArray) {
            sha.update(le64(data.size))
            sha.update(data)
        }
        if (isAlice) {
            updateLengthPrefixed(myName)
            updateLengthPrefixed(theirName)
            updateLengthPrefixed(message)
            updateLengthPrefixed(peerMsg)
        } else {
            updateLengthPrefixed(theirName)
            updateLengthPrefixed(myName)
            updateLengthPrefixed(peerMsg)
            updateLengthPrefixed(message)
        }
        updateLengthPrefixed(shared)
        updateLengthPrefixed(passwordHash)
        return sha.digest()
    }

    companion object {
        /**
         * BoringSSL's password-scalar fixup: reduce SHA-512(password) mod L,
         * then add L / 2L / 4L based on the *current* low bits so the result
         * is a multiple of 8 (clearing the cofactor). The bit checks must run
         * sequentially on the mutating value to match the device exactly.
         */
        private fun computePasswordScalar(passwordHash: ByteArray): BigInteger {
            var s = Edwards25519.scReduce64(passwordHash)
            if (s.testBit(0)) s = s.add(Edwards25519.L)
            if (s.testBit(1)) s = s.add(Edwards25519.L.shiftLeft(1))
            if (s.testBit(2)) s = s.add(Edwards25519.L.shiftLeft(2))
            return s
        }

        private fun le64(value: Int): ByteArray {
            val out = ByteArray(8)
            for (i in 0 until 8) out[i] = ((value ushr (i * 8)) and 0xFF).toByte()
            return out
        }
    }
}

/**
 * SPAKE2 client role used for Android wireless-debugging pairing. The AOSP
 * names are passed with `sizeof`, i.e. including the trailing NUL byte.
 */
class Spake2Alice(
    password: ByteArray,
    privateKeyOverride: ByteArray? = null
) : Spake2Party(
    password,
    privateKeyOverride,
    isAlice = true,
    myName = "adb pair client\u0000".toByteArray(Charsets.UTF_8),
    theirName = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
)

/** SPAKE2 server role (the TV). Only used by unit tests to prove interop. */
internal class Spake2Bob(
    password: ByteArray,
    privateKeyOverride: ByteArray? = null
) : Spake2Party(
    password,
    privateKeyOverride,
    isAlice = false,
    myName = "adb pair server\u0000".toByteArray(Charsets.UTF_8),
    theirName = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
)
