package com.example.ankiglasses

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceBatteryReadingTest {
    @Test
    fun retainsValidLevelOnFailedReadAndSameDeviceReconnect() {
        val values = mutableListOf<Int?>()
        val battery = DeviceBatteryReading { values.add(it) }
        battery.select("device")
        battery.update(74)
        battery.update(null)
        battery.update(101)
        battery.hide()
        battery.select("device")
        assertEquals(listOf(null, 74, null, 74), values)
    }

    @Test
    fun neverShowsTheOldDevicesReadingForANewDevice() {
        val values = mutableListOf<Int?>()
        val battery = DeviceBatteryReading { values.add(it) }
        battery.select("first")
        battery.update(74)
        battery.select("second")
        battery.update(0)
        assertEquals(listOf(null, 74, null, 0), values)
    }
}
