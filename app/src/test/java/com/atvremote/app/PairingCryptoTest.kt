package com.atvremote.app

import com.atvremote.app.adb.Aes128GcmSequence
import com.atvremote.app.adb.HkdfSha256
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCryptoTest {

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(text: String): ByteArray =
        ByteArray(text.length / 2) { i ->
            ((Character.digit(text[i * 2], 16) shl 4) or Character.digit(text[i * 2 + 1], 16)).toByte()
        }

    @Test
    fun hkdfMatchesRfc5869TestCase1() {
        val ikm = unhex("0b".repeat(22))
        val salt = unhex("000102030405060708090a0b0c")
        val info = unhex("f0f1f2f3f4f5f6f7f8f9")
        val okm = HkdfSha256.derive(ikm, salt, info, 42)
        assertEqualsHex(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
            okm
        )
    }

    @Test
    fun hkdfNullSaltUsesZeros() {
        val ikm = unhex("0b".repeat(22))
        val withNull = HkdfSha256.derive(ikm, null, unhex("f0f1f2f3"), 16)
        val withZeros = HkdfSha256.derive(ikm, ByteArray(32), unhex("f0f1f2f3"), 16)
        assertArrayEquals(withZeros, withNull)
    }

    @Test
    fun aesGcmSequenceRoundTripsAndNoncesDiffer() {
        val key = ByteArray(16) { (it * 7).toByte() }
        val sender = Aes128GcmSequence(key)
        val receiver = Aes128GcmSequence(key)
        val plaintext = ByteArray(8192) { (it % 251).toByte() }

        val first = sender.encrypt(plaintext)
        assertEqualsInt(8192 + 16, first.size) // ciphertext + GCM tag
        assertArrayEquals(plaintext, receiver.decrypt(first))

        // Second message uses the next sequence nonce -> different ciphertext,
        // and still decrypts in order.
        val second = sender.encrypt(plaintext)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plaintext, receiver.decrypt(second))

        // Out-of-order decryption (wrong nonce) must fail the tag check.
        var failed = false
        try {
            val fresh = Aes128GcmSequence(key)
            fresh.decrypt(second)
        } catch (e: Exception) {
            failed = true
        }
        assertTrue(failed)
    }

    private fun assertEqualsHex(expected: String, actual: ByteArray) {
        assertTrue("expected $expected but was ${hex(actual)}", expected == hex(actual))
    }

    private fun assertEqualsInt(expected: Int, actual: Int) {
        assertTrue("expected $expected but was $actual", expected == actual)
    }
}
