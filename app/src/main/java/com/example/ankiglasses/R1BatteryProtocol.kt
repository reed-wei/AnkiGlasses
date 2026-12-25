package com.example.ankiglasses

// Stock R1 EUS system messages, limited to phone-role selection and battery status.
internal object R1BatteryProtocol {
    const val PHONE_ROLE = 8
    const val DEVICE_STATUS = 1

    fun phoneRole(serial: Int) = request(serial, PHONE_ROLE, byteArrayOf(1))
    fun deviceStatus(serial: Int) = request(serial, DEVICE_STATUS, byteArrayOf())

    private fun request(serial: Int, command: Int, payload: ByteArray): ByteArray {
        val model = byteArrayOf(100, 1, 100, serial.toByte(), (serial shr 8).toByte(),
            0, 0, command.toByte(), (12 + payload.size).toByte(), 0, 0, 0) + payload
        val compact = byteArrayOf(model[0], model[1], model[2], model[3], model[5],
            model[6], model[7], model[8], 0) + payload
        var crc = 0xffff
        for (byte in compact) {
            crc = crc xor (byte.u shl 8)
            repeat(8) { crc = ((crc shl 1) xor if (crc and 0x8000 != 0) 0x1021 else 0) and 0xffff }
        }
        model[10] = crc.toByte()
        model[11] = (crc shr 8).toByte()
        val outer = crc32(model)
        return ByteArray(5) { if (it == 0) 0 else (outer ushr (8 * (it - 1))).toByte() } + model
    }

    fun response(packet: ByteArray, serial: Int, command: Int): ByteArray? {
        // The device status response is 24 bytes, so the reader negotiates a larger MTU.
        if (packet.size < 17 || packet[0].u != 0) return null
        val model = packet.copyOfRange(5, packet.size)
        val outer = crc32(model)
        if ((0..3).any { packet[it + 1].u != (outer ushr (8 * it) and 255) }) return null
        if (model[0].u != 100 || model[1].u != 1 || model[6].u != 0 || model[7].u != command ||
            model[3].u + (model[4].u shl 8) != serial || model[5].u != 3 ||
            model[8].u + (model[9].u shl 8) != model.size) return null
        var crc = 0xffff
        for (i in model.indices) {
            crc = crc xor if (i in 10..11) 0 else model[i].u
            repeat(8) { crc = (crc ushr 1) xor if (crc and 1 != 0) 0xa001 else 0 }
        }
        if (crc != model[10].u + (model[11].u shl 8)) return null
        return model.copyOfRange(12, model.size)
    }

    fun percentage(payload: ByteArray): Int? =
        if (payload.size == 7 && payload[1].u in 1..3 && payload[2].u == 1)
            payload[0].u.takeIf { it in 0..100 } else null

    private fun crc32(bytes: ByteArray): Int {
        var crc = 0
        for (byte in bytes) {
            crc = crc xor (byte.u shl 24)
            repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x1edc6f41 else 0 }
        }
        return crc
    }

    private val Byte.u get() = toInt() and 255
}
