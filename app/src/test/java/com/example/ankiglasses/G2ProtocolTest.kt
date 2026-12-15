package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class G2ProtocolTest {
    @Test
    fun launchMatchesRecordedWireFrame() {
        val launch = G2Protocol.startup(1_800_000_000L, "list").single { it.service == 1 }
        val frame = G2Protocol.frames(launch, 0x92, 244).single()
        assertEquals("aa219213010101200802109c01220a1a081206120408001000a142", frame.hex())
    }

    @Test
    fun fragmentedReplyRetainsItsTokenAndRejectsBadChecksum() {
        val response = G2Protocol.Request(G2Protocol.DISPLAY, 101,
            byteArrayOf(0x10, 101, 0x52, 2, 8, 9), flag = 0)
        val parts = G2Protocol.frames(response, 0x41, 12)
        val decoder = G2Protocol.Replies()
        assertNull(decoder.accept(parts[0]))
        assertEquals(G2Protocol.Reply(G2Protocol.DISPLAY, 101, true), decoder.accept(parts[1]))
        val invalid = parts[1].copyOf().apply { this[lastIndex] = 0 }
        assertNull(decoder.accept(parts[0]))
        assertNull(decoder.accept(invalid))
    }

    @Test
    fun updateEncodesTypedCharacterAndContainer() {
        val update = G2Protocol.update(101, "aka", "a")
        assertEquals("080510654a0c08011203616b6120012a0161", update.payload.hex())
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}
