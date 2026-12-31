package com.example.ankiglasses

internal class DeviceBatteryReading(private val changed: (Int?) -> Unit) {
    private var address: String? = null
    private var level: Int? = null

    fun select(address: String) {
        if (address != this.address) {
            this.address = address
            level = null
        }
        changed(level)
    }

    fun update(level: Int?) {
        if (address != null && level != null && level in 0..100) {
            this.level = level
            changed(level)
        }
    }

    fun hide() = changed(null)
}
