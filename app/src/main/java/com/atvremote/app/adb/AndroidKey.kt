package com.atvremote.app.adb

import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.security.Signature

/**
 * Holds the RSA key pair this phone presents to TV boxes when pairing over ADB.
 *
 * The first time the phone connects to a box, the box shows the familiar
 * "Allow USB / network debugging?" prompt. Accepting it stores our public key
 * on the box, so later connections are automatic.
 *
 * The public-key blob format is the one `adbd` expects in an AUTH packet
 * (see AOSP's `RSA_to_pubkey`):
 * ```
 * uint32 num_words        (little endian, 64 for a 2048-bit key)
 * uint32 n0inv            (little endian)
 * uint32 n[64]            (little endian words)
 * uint32 rr[64]           (little endian words, rr = 2^4096 mod n)
 * uint32 exponent         (little endian)
 * ```
 * The whole struct is base64-encoded and sent as `<base64> <username>\0`.
 *
 * Pure JVM (java.util.Base64 is available on Android API 26+) so it can be
 * unit-tested without a device.
 */
class AndroidKey private constructor(
    private val privateKey: RSAPrivateKey,
    private val publicExponent: BigInteger
) {

    private val publicKey: RSAPublicKey
        get() = keyFactoryGeneratePublic(privateKey, publicExponent)

    /** Signs an authentication token exactly the way adbd verifies it (SHA1withRSA). */
    fun sign(token: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA1withRSA")
        signer.initSign(privateKey)
        signer.update(token)
        return signer.sign()
    }

    /** Signs with SHA256withRSA (used for the wireless-debugging TLS certificate). */
    fun signSha256(data: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(data)
        return signer.sign()
    }

    /** The persisted RSA private key (for building TLS credentials). */
    val rsaPrivateKey: RSAPrivateKey get() = privateKey

    /** The RSA public half matching [rsaPrivateKey]. */
    val rsaPublicKey: RSAPublicKey get() = publicKey

    /** Returns `<base64 struct> <userName>` (no trailing NUL) as AOSP formats it. */
    fun publicKeyUserString(userName: String): String {
        val pub = publicKey
        val blob = buildPublicKeyBlob(pub.modulus, pub.publicExponent)
        val base64 = Base64.getEncoder().encodeToString(blob)
        return "$base64 $userName"
    }

    /** Returns `<base64 struct> <userName>` ready to embed in an AUTH payload. */
    fun publicKeyPayload(userName: String): ByteArray {
        return "${publicKeyUserString(userName)}\u0000".toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val FILE_NAME = "adbkey.der"
        private const val EXP_FILE_NAME = "adbkey.exp"
        private val DEFAULT_EXPONENT: BigInteger = BigInteger.valueOf(65537)
        private const val KEY_SIZE_BITS = 2048

        /** Loads the persisted private key, generating and storing one on first run. */
        fun loadOrCreate(keyDir: File): AndroidKey {
            val file = File(keyDir, FILE_NAME)
            if (file.exists() && file.length() > 0) {
                try {
                    val spec = PKCS8EncodedKeySpec(file.readBytes())
                    val key = KeyFactory.getInstance("RSA").generatePrivate(spec) as RSAPrivateKey
                    val exponent = readPersistedExponent(keyDir)
                    return AndroidKey(key, exponent)
                } catch (e: Exception) {
                    // Corrupt/unreadable key file: fall through and regenerate.
                    file.delete()
                }
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(KEY_SIZE_BITS, SecureRandom())
            val pair = generator.generateKeyPair()
            val encoded = pair.private.encoded // PKCS#8 DER
            file.writeBytes(encoded)
            val publicExponent = (pair.public as RSAPublicKey).publicExponent
            // RSAPrivateKey does not expose the public exponent, so persist
            // it next to the private key for rebuilding the public half.
            try {
                File(keyDir, EXP_FILE_NAME).writeText(publicExponent.toString())
            } catch (_: Exception) {
            }
            return AndroidKey(pair.private as RSAPrivateKey, publicExponent)
        }

        /** Builds the 524-byte public key struct adbd expects (for a 2048-bit key). */
        internal fun buildPublicKeyBlob(modulus: BigInteger, exponent: BigInteger): ByteArray {
            val sizeBytes = (modulus.bitLength() + 7) / 8
            val sizeWords = sizeBytes / 4
            val rr = BigInteger.ONE.shiftLeft(sizeBytes * 16).mod(modulus) // 2^4096 mod n for 2048-bit
            val n0inv = n0Inverse(modulus)

            val out = ByteArray(4 + 4 + sizeBytes + sizeBytes + 4)
            var offset = 0
            fun putInt(value: BigInteger) {
                // Only low 32 bits are meaningful for these fields.
                val v = value.toInt()
                out[offset] = (v and 0xFF).toByte()
                out[offset + 1] = ((v shr 8) and 0xFF).toByte()
                out[offset + 2] = ((v shr 16) and 0xFF).toByte()
                out[offset + 3] = ((v shr 24) and 0xFF).toByte()
                offset += 4
            }
            putInt(BigInteger.valueOf(sizeWords.toLong()))
            putInt(n0inv)
            val nLittle = toLittleEndian(modulus, sizeBytes)
            nLittle.copyInto(out, offset); offset += sizeBytes
            val rrLittle = toLittleEndian(rr, sizeBytes)
            rrLittle.copyInto(out, offset); offset += sizeBytes
            putInt(exponent)
            return out
        }

        /** n0inv = -n[0^-1] (mod 2^32), where n[0] is the low word of the modulus. */
        internal fun n0Inverse(modulus: BigInteger): BigInteger {
            val two32 = BigInteger.ONE.shiftLeft(32)
            val lowWord = modulus.mod(two32)
            val inverse = lowWord.modInverse(two32)
            return two32.subtract(inverse).mod(two32)
        }

        internal fun toLittleEndian(value: BigInteger, sizeBytes: Int): ByteArray {
            val bigEndian = value.toByteArray() // two's complement, may include sign byte
            val out = ByteArray(sizeBytes)
            var srcIndex = bigEndian.size - 1
            var dstIndex = 0
            while (srcIndex >= 0 && dstIndex < sizeBytes) {
                out[dstIndex] = bigEndian[srcIndex]
                srcIndex--
                dstIndex++
            }
            return out
        }

        private fun readPersistedExponent(keyDir: File): BigInteger {
            return try {
                val expFile = File(keyDir, EXP_FILE_NAME)
                if (expFile.exists()) BigInteger(expFile.readText().trim()) else DEFAULT_EXPONENT
            } catch (_: Exception) {
                DEFAULT_EXPONENT
            }
        }

        private fun keyFactoryGeneratePublic(privateKey: RSAPrivateKey, exponent: BigInteger): RSAPublicKey {
            val spec = java.security.spec.RSAPublicKeySpec(privateKey.modulus, exponent)
            return KeyFactory.getInstance("RSA").generatePublic(spec) as RSAPublicKey
        }
    }
}
