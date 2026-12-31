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
        val optionalReply: Boolean = false,
        val bestEffortWrite: Boolean = false,
        val brightnessRead: Boolean = false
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
        return listOf(
            query(12), setting(14, 2), clock(15), query(16), query(17),
            setting(18, 1), clock(19), launch, createPage(100, listName, initialLabel)
        )
    }

    fun createPage(token: Int, listName: String, initialLabel: String) =
        display(0, token, 3) {
            uint(1, 1)
            message(2) {
                uint(3, 576); uint(4, 288); uint(9, 1); text(10, listName)
                message(11) { uint(1, 1); uint(3, 1); text(4, initialLabel) }
                uint(12, 1)
            }
            uint(5, 10_000)
        }.copy(optionalReply = true)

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

    fun linkSync(token: Int): Request {
        require(token in 0..255)
        return Request(0x80, token, proto {
            uint(1, 14)
            uint(2, token)
            message(13) {}
        }, flag = 0, timeoutMs = 1_000, optionalReply = true, bestEffortWrite = true)
    }

    fun brightness(token: Int, level: Int): Request {
        require(level in 1..100)
        return Request(0x09, token, proto {
            uint(1, 1)
            uint(2, token)
            message(3) { message(1) { uint(1, 2); uint(2, level) } }
        }, timeoutMs = 2_500, optionalReply = true)
    }

    fun readBrightness(token: Int) = Request(0x09, token, proto {
        uint(1, 2)
        uint(2, token)
        message(4) { uint(1, 1) }
    }, timeoutMs = 2_500, optionalReply = true, brightnessRead = true)

    fun readBattery(token: Int) = Request(0x09, token, proto {
        uint(1, 2); uint(2, token)
    }, timeoutMs = 2_500, optionalReply = true)

    fun reviewPage(token: Int, name: String, page: LensPage) = display(7, token, 7) {
        val layerZoom = page.cells.singleOrNull() == LensZoom.capture
        val hasSeparateCapture = page.cells.size > 1
        val layered = hasSeparateCapture || layerZoom
        val captureCount = if (hasSeparateCapture) 1 else 0
        uint(1, page.cells.size + captureCount + LensImageSlot.entries.count { page.imageGeometry(it) != null })
        fun Proto.writeImage(slot: LensImageSlot) {
            val bounds = page.imageGeometry(slot) ?: return
            message(4) {
                uint(1, bounds.x); uint(2, bounds.y)
                uint(3, bounds.width); uint(4, bounds.height)
                uint(5, slot.id); text(6, name + slot.suffix)
                // Even's native EvenHub codec uses field 7 for image zOrderIndex.
                if (layered) uint(7, captureCount + when (slot) {
                    LensImageSlot.CARD -> 1
                    LensImageSlot.CONTROLS_TOP -> 2
                    LensImageSlot.CONTROLS_BOTTOM -> 3
                    LensImageSlot.CARD_BOTTOM -> 4
                })
            }
        }
        page.cells.forEachIndexed { index, cell ->
            message(3) {
                uint(1, cell.x); uint(2, cell.y); uint(3, cell.width); uint(4, cell.height)
                uint(5, cell.borderWidth); uint(6, 9)
                if (cell.borderRadius > 0) uint(7, cell.borderRadius)
                uint(8, cell.padding)
                uint(9, index + 1); text(10, "$name$index")
                if (!hasSeparateCapture && index == page.cells.lastIndex) uint(11, 1)
                text(12, cell.text)
                if (layered) uint(13, if (layerZoom) 0 else 6 + index)
            }
        }
        if (hasSeparateCapture) {
            // Capture gestures on a non-scrolling blank container behind the controls.
            message(3) {
                if (page.textControls) {
                    // Keep the blank receiver away from the list and leave room for firmware edge bounce.
                    uint(1, page.cells[1].x)
                    uint(3, 32); uint(4, 64)
                } else {
                    uint(2, LensPage.STATUS_HEIGHT)
                    uint(3, 32); uint(4, 32)
                }
                uint(9, page.cells.size + 1); text(10, "${name}input")
                uint(11, 1); text(12, " "); uint(13, 1)
            }
        }
        LensImageSlot.entries.forEach { writeImage(it) }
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
        val imageError: Int? = null, val rebuildError: Int? = null, val brightness: Int? = null,
        val battery: Int? = null
    )

    data class InputEvent(val type: Int, val source: Int?, val channel: String)

    class Replies(private val onInput: ((InputEvent) -> Unit)? = null) {
        private val fragments = mutableMapOf<Int, Array<ByteArray?>>()

        fun accept(frame: ByteArray, brightnessToken: Int? = null): Reply? {
            if (frame.size < 8 || frame[0].u != 0xaa) return null
            val eventFrame = onInput != null && frame[6].u == DISPLAY &&
                frame[1].u in listOf(0x12, 0x14, 0x15) && (frame[7].u and 0xde) == 0
            val batteryFrame = frame[6].u == 0x09 && frame[1].u in listOf(0x12, 0x14, 0x15) &&
                frame[7].u in 0..1
            val replyFrame = (frame[7].u != 1 && frame[1].u in listOf(0x12, 0x21)) || batteryFrame
            if (!eventFrame && !batteryFrame && !replyFrame) return null
            val size = frame[3].u
            val count = frame[4].u
            val index = frame[5].u
            val frameEnd = 8 + size
            if (index !in 1..count || frame.size < frameEnd ||
                (!eventFrame && !batteryFrame && frame.size != frameEnd)) return null
            val service = frame[6].u
            val piece = frame.copyOfRange(8, frameEnd)
            val body = if (count == 1) piece else {
                val key = (service shl 24) or (frame[1].u shl 16) or (frame[7].u shl 8) or frame[2].u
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
            if (eventFrame && onInput != null) {
                inputEvent(payload)?.let {
                    onInput.invoke(it)
                    return null
                }
                if (!replyFrame || frameEnd != frame.size) return null
            }
            val fields = fields(payload) ?: return null
            if (service == 0x09 && brightnessToken != null && fields.token == brightnessToken) {
                return Reply(service, brightnessToken, false, brightness = fields.brightness)
            }
            if (batteryFrame && fields.battery != null) {
                return Reply(service, fields.token ?: -1, false, battery = fields.battery)
            }
            if (!replyFrame || frameEnd != frame.size) return null
            return Reply(service, fields.token ?: return null, fields.rejected, fields.imageError, fields.rebuildError,
                battery = fields.battery.takeIf { service == 0x09 })
        }

        private fun inputEvent(payload: ByteArray): InputEvent? {
            val root = inputFields(payload) ?: return null
            if (root[1] != 2L) return null
            val body = (root[13] as? ByteArray)?.let(::inputFields) ?: return null
            val branch = body.keys.singleOrNull() ?: return null
            val event = (body[branch] as? ByteArray)?.let(::inputFields) ?: return null
            val typeField = when (branch) { 1 -> 5; 2 -> 3; 3 -> 1; else -> return null }
            val type = if (typeField in event) event[typeField] as? Long ?: return null else 0L
            if (type !in 0..Int.MAX_VALUE.toLong() || type == 8L) return null // IMU samples are not gestures.
            val source = if (branch == 3) (event[2] as? Long)?.takeIf { it in 1..3 }?.toInt() else null
            return InputEvent(type.toInt(), source, when (branch) { 1 -> "list"; 2 -> "text"; else -> "system" })
        }

        private fun inputFields(bytes: ByteArray): Map<Int, Any>? {
            var offset = 0
            fun varint(): Long? {
                var result = 0L
                for (shift in 0..63 step 7) {
                    if (offset >= bytes.size) return null
                    val value = bytes[offset++].u
                    if (shift == 63 && value > 1) return null
                    result = result or ((value and 127).toLong() shl shift)
                    if (value < 128) return result
                }
                return null
            }
            val result = mutableMapOf<Int, Any>()
            while (offset < bytes.size) {
                val key = varint() ?: return null
                if (key !in 8..0xffffffffL) return null
                val value: Any = when ((key and 7).toInt()) {
                    0 -> varint() ?: return null
                    2 -> {
                        val length = varint() ?: return null
                        if (length !in 0..(bytes.size - offset).toLong()) return null
                        bytes.copyOfRange(offset, offset + length.toInt()).also { offset += it.size }
                    }
                    else -> return null
                }
                if (result.put((key ushr 3).toInt(), value) != null) return null
            }
            return result
        }
    }

    private data class Fields(
        val token: Int?, val rejected: Boolean, val result: Int?,
        val imageError: Int?, val rebuildError: Int?, val brightness: Int?, val battery: Int?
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
        var brightness: Int? = null
        var battery: Int? = null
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
                            4L -> {
                                val detail = payload.copyOfRange(index, end)
                                battery = fields(detail, 12)?.result?.takeIf { it in 0..100 }
                                brightness = fields(detail, 2)?.result?.takeIf { it in 1..100 }
                            }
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
        return Fields(token, rejected, result, imageError, rebuildError, brightness, battery)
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
