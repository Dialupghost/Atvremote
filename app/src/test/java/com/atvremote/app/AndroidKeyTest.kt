package com.atvremote.app

import com.atvremote.app.adb.AndroidKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

class AndroidKeyTest {

    @Test
    fun publicKeyBlobHasAdbLayout() {
        val dir = Files.createTempDirectory("adbkey-test").toFile()
        try {
            val key = AndroidKey.loadOrCreate(dir)
            val payload = key.publicKeyPayload("atvremote").toString(Charsets.UTF_8)
            val parts = payload.trim('\u0000').split(" ")
            assertEquals(2, parts.size)
            assertEquals("atvremote", parts[1])

            val blob = Base64.getDecoder().decode(parts[0])
            // 4 (words) + 4 (n0inv) + 256 (n) + 256 (rr) + 4 (exponent)
            assertEquals(524, blob.size)
            val numWords = littleEndianInt(blob, 0)
            assertEquals(64, numWords)
            val exponent = littleEndianInt(blob, blob.size - 4)
            assertEquals(65537, exponent)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun signatureVerifiesWithPersistedKey() {
        val dir = Files.createTempDirectory("adbkey-test").toFile()
        try {
            val key = AndroidKey.loadOrCreate(dir)
            val token = ByteArray(20) { it.toByte() }
            val signature = key.sign(token)
            assertEquals(256, signature.size)

            // Reload from disk and verify the signature with the public half.
            val reloaded = AndroidKey.loadOrCreate(dir)
            val der = File(dir, "adbkey.der").readBytes()
            val exponent = BigInteger(File(dir, "adbkey.exp").readText().trim())
            val privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(der)) as java.security.interfaces.RSAPrivateKey
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(
                RSAPublicKeySpec(privateKey.modulus, exponent)
            )
            val verifier = Signature.getInstance("SHA1withRSA")
            verifier.initVerify(publicKey)
            verifier.update(token)
            assertTrue(verifier.verify(signature))

            // Re-signing with the reloaded key produces a valid signature too.
            val sig2 = reloaded.sign(token)
            val verifier2 = Signature.getInstance("SHA1withRSA")
            verifier2.initVerify(publicKey)
            verifier2.update(token)
            assertTrue(verifier2.verify(sig2))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
    }
}
