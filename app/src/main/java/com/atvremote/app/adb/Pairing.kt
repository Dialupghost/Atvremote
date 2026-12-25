package com.atvremote.app.adb

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/** Thrown when wireless-debugging pairing fails; the message is user-friendly. */
class PairingException(message: String) : IOException(message)

/**
 * Pairs this phone with a TV using the 6-digit code from Android 11+
 * Wireless debugging, following AOSP's `pairing_connection` protocol:
 *
 * 1. TLS 1.3 to the TV's pairing port (both sides present certificates).
 * 2. Export 64 bytes of TLS keying material and append it to the code —
 *    this binds the PAKE to this exact TLS session.
 * 3. SPAKE2 exchange (we are Alice), then derive an AES-128-GCM key via HKDF.
 * 4. Send our encrypted PeerInfo (type ADB_RSA_PUB_KEY + our public key,
 *    which the TV stores as authorized; this is what lets later TLS
 *    connections authenticate).
 * 5. Read the TV's encrypted PeerInfo (type ADB_DEVICE_GUID + its GUID).
 *
 * Blocking; call from a background thread.
 */
class AdbPairer(private val key: AndroidKey) {

    /** Returns the TV's device GUID on success. */
    fun pair(host: String, port: Int, code: String): String {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty() || cleanCode.length > 64) {
            throw PairingException("Enter the 6-digit pairing code shown on the TV.")
        }

        val plainSocket = Socket()
        plainSocket.tcpNoDelay = true
        plainSocket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        plainSocket.soTimeout = IO_TIMEOUT_MS

        val sslSocket = try {
            val factory = AdbTls.sslSocketFactory(key)
            val ssl = factory.createSocket(plainSocket, host, port, true) as SSLSocket
            AdbTls.requireTls13(ssl)
            try {
                ssl.startHandshake()
            } catch (t: Throwable) {
                throw PairingException(
                    "Could not start a secure connection to the TV for pairing " +
                        "(${AdbTls.describeFailure(t)}). Make sure you used the *pairing* port " +
                        "shown on the TV's \"Pair with code\" screen, and that the phone and TV " +
                        "share a Wi-Fi network."
                )
            }
            ssl
        } catch (e: PairingException) {
            plainSocket.close()
            throw e
        } catch (t: Throwable) {
            plainSocket.close()
            throw PairingException(
                "Could not set up the secure pairing connection (${AdbTls.describeFailure(t)})."
            )
        }

        try {
            return pairOverTls(sslSocket, cleanCode)
        } catch (e: PairingException) {
            throw e
        } catch (t: Throwable) {
            // Never let an unexpected Error (native linkage, reflection, ...)
            // escape and crash the app: turn it into a diagnosable message.
            throw PairingException(
                "Pairing failed unexpectedly (${AdbTls.describeFailure(t)}). " +
                    "Please try again; if it repeats, this exact text helps diagnose it."
            )
        } finally {
            try {
                sslSocket.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun pairOverTls(ssl: SSLSocket, code: String): String {
        val out: OutputStream = ssl.outputStream
        val input: InputStream = ssl.inputStream

        val exported = AdbTls.exportKeyingMaterial(ssl, EXPORTED_KEY_SIZE)
        val password = code.toByteArray(Charsets.UTF_8) + exported
        val spake = Spake2Alice(password)

        // --- SPAKE2 message exchange ---------------------------------------
        writePacket(out, TYPE_SPAKE2_MSG, spake.message)
        val (peerType1, peerMsg) = readPacket(input)
        if (peerType1 != TYPE_SPAKE2_MSG) {
            throw PairingException("The TV sent an unexpected reply while pairing. Try again.")
        }
        val keyMaterial = try {
            spake.processPeerMessage(peerMsg)
        } catch (e: Exception) {
            throw PairingException("The TV didn't understand the pairing reply. Try again with a fresh code.")
        }
        val aesKey = HkdfSha256.derive(keyMaterial, salt = null, info = HKDF_INFO, length = 16)
        val cipher = Aes128GcmSequence(aesKey)

        // --- PeerInfo exchange ---------------------------------------------
        val peerInfo = ByteArray(PEER_INFO_SIZE)
        peerInfo[0] = PEER_INFO_TYPE_RSA_PUB_KEY
        val userKey = key.publicKeyUserString("atvremote@phone").toByteArray(Charsets.UTF_8)
        require(userKey.size < PEER_INFO_SIZE - 1) { "Public key too large for pairing packet" }
        userKey.copyInto(peerInfo, 1)

        val encrypted = cipher.encrypt(peerInfo)
        writePacket(out, TYPE_PEER_INFO, encrypted)

        val (peerType2, encryptedReply) = readPacket(input)
        if (peerType2 != TYPE_PEER_INFO) {
            throw PairingException("The TV sent an unexpected reply while pairing. Try again.")
        }
        val reply = try {
            cipher.decrypt(encryptedReply)
        } catch (e: Exception) {
            throw PairingException(
                "Wrong pairing code, or the code expired. On the TV reopen " +
                    "Settings → Network → Wireless debugging → Pair with code " +
                    "and enter the fresh 6-digit code quickly."
            )
        }
        if (reply.size != PEER_INFO_SIZE) {
            throw PairingException("The TV sent an unexpected pairing reply. Try again.")
        }
        if (reply[0] != PEER_INFO_TYPE_DEVICE_GUID) {
            throw PairingException("Pairing succeeded but the TV replied in an unexpected way. Try connecting now.")
        }
        var end = 1
        while (end < reply.size && reply[end] != 0.toByte()) end++
        return reply.copyOfRange(1, end).toString(Charsets.UTF_8)
    }

    private fun writePacket(out: OutputStream, type: Int, payload: ByteArray) {
        val header = ByteArray(6)
        header[0] = PACKET_VERSION.toByte()
        header[1] = type.toByte()
        header[2] = ((payload.size ushr 24) and 0xFF).toByte()
        header[3] = ((payload.size ushr 16) and 0xFF).toByte()
        header[4] = ((payload.size ushr 8) and 0xFF).toByte()
        header[5] = (payload.size and 0xFF).toByte()
        out.write(header)
        out.write(payload)
        out.flush()
    }

    private fun readPacket(input: InputStream): Pair<Int, ByteArray> {
        val header = ByteArray(6)
        readFully(input, header)
        val version = header[0].toInt() and 0xFF
        if (version != PACKET_VERSION) {
            throw PairingException("The TV speaks a different pairing protocol (version $version).")
        }
        val type = header[1].toInt() and 0xFF
        val length = ((header[2].toInt() and 0xFF) shl 24) or
            ((header[3].toInt() and 0xFF) shl 16) or
            ((header[4].toInt() and 0xFF) shl 8) or
            (header[5].toInt() and 0xFF)
        if (length !in 1..MAX_PAYLOAD_SIZE) {
            throw PairingException("The TV sent an invalid pairing packet. Try again.")
        }
        val payload = ByteArray(length)
        readFully(input, payload)
        return type to payload
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n == -1) throw PairingException("The TV closed the pairing connection. Try again.")
            read += n
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val IO_TIMEOUT_MS = 15_000

        const val PACKET_VERSION: Int = 1
        const val TYPE_SPAKE2_MSG = 0
        const val TYPE_PEER_INFO = 1

        const val PEER_INFO_SIZE = 8192
        const val MAX_PAYLOAD_SIZE = PEER_INFO_SIZE * 2
        const val PEER_INFO_TYPE_RSA_PUB_KEY: Byte = 0
        const val PEER_INFO_TYPE_DEVICE_GUID: Byte = 1

        const val EXPORTED_KEY_SIZE = 64
        val HKDF_INFO: ByteArray = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)
    }
}

/** HKDF-SHA256 (RFC 5869). A null/empty salt means HashLen zero bytes, per spec. */
internal object HkdfSha256 {

    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int): ByteArray {
        val extractSalt = if (salt == null || salt.isEmpty()) ByteArray(32) else salt
        val extractMac = Mac.getInstance("HmacSHA256")
        extractMac.init(SecretKeySpec(extractSalt, "HmacSHA256"))
        val prk = extractMac.doFinal(ikm)

        val expandMac = Mac.getInstance("HmacSHA256")
        expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream(length)
        var previous: ByteArray = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            expandMac.reset()
            expandMac.update(previous)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            previous = expandMac.doFinal()
            out.write(previous)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }
}

/**
 * AES-128-GCM with the counter nonces AOSP uses for pairing traffic:
 * the 12-byte nonce is the little-endian 64-bit sequence number (zero padded),
 * incremented per message, with separate counters per direction.
 */
internal class Aes128GcmSequence(keyBytes: ByteArray) {

    private val keySpec = SecretKeySpec(keyBytes, "AES")
    private var encryptSequence = 0L
    private var decryptSequence = 0L

    fun encrypt(data: ByteArray): ByteArray = crypt(Cipher.ENCRYPT_MODE, data, encryptSequence++)

    fun decrypt(data: ByteArray): ByteArray = crypt(Cipher.DECRYPT_MODE, data, decryptSequence++)

    private fun crypt(mode: Int, data: ByteArray, sequence: Long): ByteArray {
        val nonce = ByteArray(12)
        var remaining = sequence
        for (i in 0 until 8) {
            nonce[i] = (remaining and 0xFF).toByte()
            remaining = remaining ushr 8
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, keySpec, GCMParameterSpec(128, nonce))
        return cipher.doFinal(data)
    }
}
