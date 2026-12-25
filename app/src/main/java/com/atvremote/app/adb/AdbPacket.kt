package com.atvremote.app.adb

import java.io.InputStream
import java.util.zip.CRC32

/**
 * Wire constants and (de)serialisation for the ADB protocol.
 *
 * Every packet on the wire is a 24-byte little-endian header followed by a
 * payload:
 * ```
 * | command | arg0 | arg1 | data_length | data_crc32 | magic | payload |
 * ```
 * where `magic = command xor 0xFFFFFFFF` and `data_crc32` is the CRC-32
 * (IEEE, as in zlib) of the payload.
 *
 * This file deliberately has no Android dependencies so the framing can be
 * unit-tested on a plain JVM (see AdbPacketTest).
 */
object AdbCommands {
    const val AUTH: Int = 0x48545541  // "AUTH"
    const val CLSE: Int = 0x45534c43  // "CLSE"
    const val CNXN: Int = 0x4e584e43  // "CNXN"
    const val OKAY: Int = 0x59414b4f  // "OKAY"
    const val OPEN: Int = 0x4e45504f  // "OPEN"
    const val WRTE: Int = 0x45545257  // "WRTE"
    const val STLS: Int = 0x534C5453  // "STLS" (wireless debugging: switch to TLS)
    const val FAIL: Int = 0x4c494146  // "FAIL" (adbd sends this to reject a handshake/stream)

    /** AUTH arg0 values. */
    const val AUTH_TOKEN: Int = 1
    const val AUTH_SIGNATURE: Int = 2
    const val AUTH_RSA_PUBLIC: Int = 3
}

class AdbPacket(
    val command: Int,
    val arg0: Int,
    val arg1: Int,
    val payload: ByteArray
)

object AdbPacketCodec {
    const val HEADER_SIZE: Int = 24

    /** Sanity cap so a corrupt stream can never make us try to allocate gigabytes. */
    private const val MAX_PAYLOAD_SIZE: Int = 4 * 1024 * 1024

    fun encode(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val out = ByteArray(HEADER_SIZE + payload.size)
        writeIntLE(out, 0, command)
        writeIntLE(out, 4, arg0)
        writeIntLE(out, 8, arg1)
        writeIntLE(out, 12, payload.size)
        writeIntLE(out, 16, crc32(payload))
        writeIntLE(out, 20, command xor 0xFFFFFFFF.toInt())
        payload.copyInto(out, HEADER_SIZE)
        return out
    }

    /**
     * Reads one packet. Returns null on a clean EOF before a new packet.
     * Throws if the stream ends mid-packet or the header is invalid.
     */
    fun readPacket(input: InputStream): AdbPacket? {
        val header = ByteArray(HEADER_SIZE)
        val first = input.read()
        if (first == -1) return null
        header[0] = first.toByte()
        readFully(input, header, 1, HEADER_SIZE - 1)

        val command = readIntLE(header, 0)
        val arg0 = readIntLE(header, 4)
        val arg1 = readIntLE(header, 8)
        val length = readIntLE(header, 12)
        val crc = readIntLE(header, 16)
        val magic = readIntLE(header, 20)

        require(length in 0..MAX_PAYLOAD_SIZE) { "Invalid ADB payload length: $length" }
        require(magic == (command xor 0xFFFFFFFF.toInt())) { "Invalid ADB packet magic" }

        val payload = ByteArray(length)
        if (length > 0) readFully(input, payload, 0, length)
        require(crc32(payload) == crc) { "ADB packet CRC mismatch" }

        return AdbPacket(command, arg0, arg1, payload)
    }

    fun crc32(data: ByteArray): Int {
        val crc = CRC32()
        crc.update(data)
        return crc.value.toInt()
    }

    private fun readFully(input: InputStream, buffer: ByteArray, offset: Int, length: Int) {
        var read = 0
        while (read < length) {
            val n = input.read(buffer, offset + read, length - read)
            if (n == -1) throw java.io.EOFException("ADB stream ended mid-packet")
            read += n
        }
    }

    internal fun writeIntLE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    internal fun readIntLE(source: ByteArray, offset: Int): Int {
        return (source[offset].toInt() and 0xFF) or
            ((source[offset + 1].toInt() and 0xFF) shl 8) or
            ((source[offset + 2].toInt() and 0xFF) shl 16) or
            ((source[offset + 3].toInt() and 0xFF) shl 24)
    }
}
