package com.atvremote.app

import com.atvremote.app.adb.Edwards25519
import com.atvremote.app.adb.Spake2Alice
import com.atvremote.app.adb.Spake2Bob
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class Spake2Test {

    private val random = SecureRandom()

    private fun random64(): ByteArray = ByteArray(64).also { random.nextBytes(it) }

    @Test
    fun aliceAndBobDeriveSameKey() {
        repeat(5) {
            // Real pairing password shape: 6-digit code + 64 exported bytes.
            val password = "482916".toByteArray(Charsets.UTF_8) + random64()
            val alice = Spake2Alice(password, random64())
            val bob = Spake2Bob(password, random64())
            assertArrayEquals(alice.processPeerMessage(bob.message), bob.processPeerMessage(alice.message))
        }
    }

    @Test
    fun wrongPasswordDerivesDifferentKey() {
        val password = "482916".toByteArray(Charsets.UTF_8) + random64()
        val wrong = "000000".toByteArray(Charsets.UTF_8) + password.copyOfRange(6, password.size)
        val alice = Spake2Alice(password, random64())
        val bob = Spake2Bob(wrong, random64())
        assertFalse(alice.processPeerMessage(bob.message).contentEquals(bob.processPeerMessage(alice.message)))
    }

    @Test
    fun basePointEncodingIsStandard() {
        val encoded = Edwards25519.encode(Edwards25519.BASE)
        val expected = Edwards25519.hexToBytes("58" + "66".repeat(31))
        assertArrayEquals(expected, encoded)
    }

    @Test
    fun spakePointsRoundTrip() {
        for (hex in listOf(
            "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778",
            "5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"
        )) {
            val point = Edwards25519.decode(Edwards25519.hexToBytes(hex))
            assertArrayEquals(Edwards25519.hexToBytes(hex), Edwards25519.encode(point))
        }
    }

    @Test
    fun invalidPointIsRejected() {
        // y = 2 has no square root for x on this curve, so it must be rejected.
        val bogus = ByteArray(32).also { it[0] = 2 }
        var rejected = false
        try {
            Edwards25519.decode(bogus)
        } catch (e: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun scalarMultIdentityHolds() {
        val pt = Edwards25519.scalarMult(Edwards25519.BASE, Edwards25519.L)
        // L * B should be the identity encoding (01 followed by zeros).
        val encoded = Edwards25519.encode(pt)
        val expected = ByteArray(32).also { it[0] = 1 }
        assertArrayEquals(expected, encoded)
    }
}
