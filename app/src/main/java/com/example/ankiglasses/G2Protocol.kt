package com.example.ankiglasses

import java.io.ByteArrayOutputStream

// Protocol reference: even-g2-js (MIT; see app/G2-NOTICE.txt).
internal object G2Protocol {
    const val DISPLAY = 0xe0
    data class Request(
        val service: Int,
        val token: Int,
        val payload: ByteArray,
        val flag: Int = 0x20,
        val timeoutMs: Long = 4_000,
        val optionalReply: Boolean = false
    )

    fun startup(epochSeconds: Long, listName: String, initialLabel: String = "AnkiGlasses"): List<Request> {
        fun query(token: Int) = Request(0x80, token, proto {
            uint(1, 4)
            uint(2, token)
            message(3) { uint(1, 1); uint(2, 4) }
        }, flag = 0, timeoutMs = 1_000, optionalReply = true)

        fun setting(token: Int, setting: Int) = Request(0x80, token, proto {
            uint(1, 5)
            uint(2, token)
            message(4) { uint(1, setting) }
        }, timeoutMs = 1_000, optionalReply = true)

        fun clock(token: Int) = Request(0x80, token, proto {
            uint(1, 128)
            uint(2, token)
            message(128) { uint(1, epochSeconds); uint(2, -24L) }
        }, timeoutMs = 1_000, optionalReply = true)

        val launch = Request(1, 156, byteArrayOf(
            0x08, 0x02, 0x10, 0x9c.toByte(), 0x01, 0x22, 0x0a, 0x1a,
            0x08, 0x12, 0x06, 0x12, 0x04, 0x08, 0x00, 0x10, 0x00
        ))
        val create = display(0, 100, 3) {
            uint(1, 1)
            message(2) {
                uint(3, 576); uint(4, 288); uint(9, 1); text(10, listName)
                message(11) { uint(1, 1); uint(3, 1); text(4, initialLabel) }
                uint(12, 1)
            }
            uint(5, 10_000)
        }.copy(optionalReply = true)
        return listOf(
            query(12), setting(14, 2), clock(15), query(16), query(17),
            setting(18, 1), clock(19), launch, create
        )
    }

    fun rebuild(token: Int, name: String, content: String) = display(7, token, 7) {
        uint(1, 1)
        message(3) {
            uint(1, 240); uint(2, 108); uint(3, 96); uint(4, 80)
            uint(9, 1); text(10, name); uint(11, 1); text(12, content)
        }
    }

    fun update(token: Int, name: String, content: String, id: Int = 1) = display(5, token, 9) {
        uint(1, id); text(2, name); uint(4, content.encodeToByteArray().size); text(5, content)
    }

    fun heartbeat(token: Int) = display(12, token, 14) {}.copy(optionalReply = true)

    fun reviewPage(token: Int, name: String, page: LensPage) = display(7, token, 7) {
        uint(1, page.cells.size + LensImageSlot.entries.count { page.image(it) != null })
        page.cells.forEachIndexed { index, cell ->
            message(3) {
                uint(1, cell.x); uint(2, cell.y); uint(3, cell.width); uint(4, cell.height)
                uint(5, cell.borderWidth); uint(6, 9); uint(8, cell.padding)
                uint(9, index + 1); text(10, "$name$index")
                uint(11, if (index == page.cells.lastIndex) 1 else 0)
                text(12, cell.text)
            }
        }
        for (slot in LensImageSlot.entries) {
            val image = page.image(slot) ?: continue
            message(4) {
                uint(1, slot.x); uint(2, slot.y)
                uint(3, image.preview.width); uint(4, image.preview.height)
                uint(5, slot.id); text(6, name + slot.suffix)
            }
        }
    }

    fun imageFragment(
        token: Int, name: String, slot: LensImageSlot, session: Int, size: Int, index: Int, bytes: ByteArray
    ) = display(3, token, 5) {
        uint(1, slot.id); text(2, name + slot.suffix); uint(3, session); uint(4, size)
        uint(5, 2) // Stock G2 LZ4 block, not an LZ4 frame.
        uint(6, index); uint(7, bytes.size); raw(8, bytes)
    }.copy(timeoutMs = 6_000)

    private fun display(command: Int, token: Int, field: Int, body: Proto.() -> Unit) =
        Request(DISPLAY, token, proto {
            uint(1, command); uint(2, token); message(field, body)
        })

    fun frames(request: Request, sequence: Int, maxWrite: Int): List<ByteArray> {
        val chunk = minOf(200, maxWrite - 8)
        require(chunk > 0)
        val crc = crc16(request.payload)
        val body = request.payload + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        val count = (body.size + chunk - 1) / chunk
        return List(count) { i ->
            val piece = body.copyOfRange(i * chunk, minOf((i + 1) * chunk, body.size))
            byteArrayOf(
                0xaa.toByte(), 0x21, sequence.toByte(), piece.size.toByte(),
                count.toByte(), (i + 1).toByte(), request.service.toByte(), request.flag.toByte()
            ) + piece
        }
    }

    data class Reply(
        val service: Int, val token: Int, val updateRejected: Boolean,
        val imageError: Int? = null, val rebuildError: Int? = null
    )

    class Replies {
        private val fragments = mutableMapOf<Int, Array<ByteArray?>>()

        fun accept(frame: ByteArray): Reply? {
            if (frame.size < 8 || frame[0].u != 0xaa || frame[1].u !in listOf(0x12, 0x21) ||
                frame[7].u == 1
            ) return null
            val size = frame[3].u
            val count = frame[4].u
            val index = frame[5].u
            if (index !in 1..count || frame.size != 8 + size) return null
            val service = frame[6].u
            val piece = frame.copyOfRange(8, frame.size)
            val body = if (count == 1) piece else {
                val key = (service shl 8) or frame[2].u
                if (index == 1) {
                    if (fragments.size >= 8) fragments.clear()
                    fragments[key] = arrayOfNulls(count)
                }
                val parts = fragments[key]?.takeIf { it.size == count } ?: return null
                parts[index - 1] = piece
                if (parts.any { it == null }) return null
                fragments.remove(key)
                ByteArrayOutputStream().apply { parts.filterNotNull().forEach { write(it) } }
                    .toByteArray()
            }
            if (body.size < 2) return null
            val payload = body.copyOf(body.size - 2)
            val checksum = body[body.size - 2].u or (body.last().u shl 8)
            if (crc16(payload) != checksum) return null
            val fields = fields(payload) ?: return null
            return Reply(service, fields.token ?: return null, fields.rejected, fields.imageError, fields.rebuildError)
        }
    }

    private data class Fields(
        val token: Int?, val rejected: Boolean, val result: Int?,
        val imageError: Int?, val rebuildError: Int?
    )

    private fun fields(payload: ByteArray, resultField: Long? = null): Fields? {
        var index = 0
        fun readVarint(): Long? {
            var value = 0L
            for (shift in 0..63 step 7) {
                if (index >= payload.size) return null
                val byte = payload[index++].u
                value = value or ((byte and 127).toLong() shl shift)
                if (byte < 128) return value
            }
            return null
        }
        var token: Int? = null
        var rejected = false
        var result: Int? = null
        var imageError: Int? = null
        var rebuildError: Int? = null
        while (index < payload.size) {
            val key = readVarint() ?: return null
            val field = key ushr 3
            when ((key and 7).toInt()) {
                0 -> {
                    val value = readVarint() ?: return null
                    if (field == 2L) token = value.toInt()
                    if (field == resultField) result = value.toInt()
                }
                2 -> {
                    val length = readVarint() ?: return null
                    if (length !in 0L..(payload.size - index).toLong()) return null
                    val end = index + length.toInt()
                    if (resultField == null) {
                        when (field) {
                            6L -> imageError = fields(payload.copyOfRange(index, end), 8)?.result
                            8L -> rebuildError = fields(payload.copyOfRange(index, end), 1)?.result
                            10L -> rejected = fields(payload.copyOfRange(index, end), 1)?.result == 9
                        }
                    }
                    index = end
                }
                1 -> index += 8
                5 -> index += 4
                else -> return null
            }
            if (index > payload.size) return null
        }
        return Fields(token, rejected, result, imageError, rebuildError)
    }

    private val Byte.u: Int get() = toInt() and 255

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0xffff
        for (byte in bytes) {
            crc = crc xor (byte.u shl 8)
            repeat(8) {
                val polynomial = if (crc and 0x8000 != 0) 0x1021 else 0
                crc = ((crc shl 1) xor polynomial) and 0xffff
            }
        }
        return crc
    }

    private fun proto(block: Proto.() -> Unit) = Proto().apply(block).bytes.toByteArray()

    private class Proto {
        val bytes = ByteArrayOutputStream()

        fun uint(field: Int, value: Int) = uint(field, value.toLong())

        fun uint(field: Int, value: Long) {
            if (value == 0L) return
            varint(field.toLong() shl 3)
            varint(value)
        }

        fun text(field: Int, value: String) = raw(field, value.encodeToByteArray())

        fun message(field: Int, block: Proto.() -> Unit) = raw(field, proto(block))

        fun raw(field: Int, value: ByteArray) {
            varint((field.toLong() shl 3) or 2)
            varint(value.size.toLong())
            bytes.write(value)
        }

        private fun varint(number: Long) {
            var value = number
            while (value ushr 7 != 0L) {
                bytes.write((value.toInt() and 127) or 128)
                value = value ushr 7
            }
            bytes.write(value.toInt())
        }
    }
}
