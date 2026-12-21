package com.atvremote.app

import com.atvremote.app.adb.AdbCommands
import com.atvremote.app.adb.AdbPacketCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class AdbPacketTest {

    @Test
    fun roundTripPreservesHeaderAndPayload() {
        val payload = "shell:\u0000".toByteArray()
        val encoded = AdbPacketCodec.encode(AdbCommands.OPEN, 1001, 0, payload)

        assertEquals(24 + payload.size, encoded.size)
        val packet = AdbPacketCodec.readPacket(ByteArrayInputStream(encoded))!!
        assertEquals(AdbCommands.OPEN, packet.command)
        assertEquals(1001, packet.arg0)
        assertEquals(0, packet.arg1)
        assertArrayEquals(payload, packet.payload)
    }

    @Test
    fun emptyPayloadAndCrcAreCorrect() {
        val encoded = AdbPacketCodec.encode(AdbCommands.OKAY, 7, 9)
        val packet = AdbPacketCodec.readPacket(ByteArrayInputStream(encoded))!!
        assertEquals(0, packet.payload.size)
        assertEquals(0, AdbPacketCodec.crc32(ByteArray(0)))
    }

    @Test
    fun magicIsComplementOfCommand() {
        val encoded = AdbPacketCodec.encode(AdbCommands.WRTE, 1, 2, byteArrayOf(1, 2, 3))
        val magic = AdbPacketCodec.readIntLE(encoded, 20)
        assertEquals(AdbCommands.WRTE xor 0xFFFFFFFF.toInt(), magic)
    }

    @Test
    fun corruptedPayloadFailsCrc() {
        val encoded = AdbPacketCodec.encode(AdbCommands.WRTE, 1, 2, "hello".toByteArray())
        encoded[24] = (encoded[24].toInt() xor 0xFF).toByte()
        assertThrows(IllegalArgumentException::class.java) {
            AdbPacketCodec.readPacket(ByteArrayInputStream(encoded))
        }
    }

    @Test
    fun cleanEofReturnsNull() {
        assertNull(AdbPacketCodec.readPacket(ByteArrayInputStream(ByteArray(0))))
    }
}
