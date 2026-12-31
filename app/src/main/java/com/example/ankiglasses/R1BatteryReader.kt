package com.example.ankiglasses

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID

@SuppressLint("MissingPermission") // The caller checks the app's Bluetooth permissions.
internal class R1BatteryReader(private val context: Context, changed: (Int?) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val battery = DeviceBatteryReading(changed)
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var standard: BluetoothGattCharacteristic? = null
    private var stage = Stage.IDLE
    private var serial = 0x4000
    private enum class Stage { IDLE, CONNECTING, SERVICES, STANDARD, MTU, SUBSCRIBE, ROLE, STATUS }
    private val timeout = Runnable { finish(null, "Timed out during $stage") }

    fun read() {
        if (stage != Stage.IDLE) return
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
            if (!adapter.isEnabled) { battery.hide(); return }
            val target = adapter.bondedDevices.singleOrNull { RING_NAME.containsMatchIn(it.name.orEmpty()) }
            if (target == null) {
                Log.d(TAG, "No unique bonded Even R1")
                battery.hide()
                return
            }
            battery.select(target.address)
            stage = Stage.CONNECTING
            gatt = target.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) finish(null, "Could not open GATT") else handler.postDelayed(timeout, 15_000)
        } catch (error: SecurityException) {
            finish(null, "Bluetooth permission unavailable: ${error.javaClass.simpleName}")
        }
    }

    fun close() {
        handler.removeCallbacks(timeout)
        val connection = gatt
        gatt = null
        stage = Stage.IDLE
        writer = null
        standard = null
        try {
            connection?.close()
        } catch (error: SecurityException) {
            Log.d(TAG, "Bluetooth permission lost during close", error)
        }
    }

    private fun finish(level: Int?, reason: String? = null) {
        if (reason != null) Log.d(TAG, reason)
        else Log.d(TAG, "Battery level received: $level%")
        close()
        battery.update(level)
    }

    private fun handle(connection: BluetoothGatt, action: () -> Unit) {
        handler.post {
            if (connection !== gatt) return@post
            try {
                action()
            } catch (error: SecurityException) {
                finish(null, "Bluetooth permission lost: ${error.javaClass.simpleName}")
            }
        }
    }

    private fun startVendor(connection: BluetoothGatt) {
        stage = Stage.MTU
        if (!connection.requestMtu(64)) finish(null, "Could not request ring MTU")
    }

    @Suppress("DEPRECATION")
    private fun write(connection: BluetoothGatt, bytes: ByteArray) {
        val characteristic = checkNotNull(writer)
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            connection.writeCharacteristic(characteristic, bytes,
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            characteristic.setValue(bytes) && connection.writeCharacteristic(characteristic)
        }
        if (!ok) finish(null, "Ring rejected $stage write")
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) =
            handle(connection) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    finish(null, "GATT disconnected ($status)")
                } else if (newState == BluetoothProfile.STATE_CONNECTED && stage == Stage.CONNECTING) {
                    stage = Stage.SERVICES
                    if (!connection.discoverServices()) finish(null, "Could not discover ring services")
                }
            }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) = handle(connection) {
            if (stage != Stage.SERVICES) return@handle
            if (status != BluetoothGatt.GATT_SUCCESS) {
                finish(null, "Service discovery failed ($status)")
                return@handle
            }
            standard = connection.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)
                ?.takeIf { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            val characteristic = standard
            if (characteristic != null) {
                stage = Stage.STANDARD
                if (connection.readCharacteristic(characteristic)) return@handle
            }
            startVendor(connection)
        }

        @Suppress("DEPRECATION")
        override fun onMtuChanged(connection: BluetoothGatt, mtu: Int, status: Int) = handle(connection) {
            if (stage != Stage.MTU) return@handle
            val service = connection.getService(RING_SERVICE)
            writer = service?.getCharacteristic(RING_WRITE)
            val notify = service?.getCharacteristic(RING_NOTIFY)
            val descriptor = notify?.getDescriptor(CCCD)
            if (status != BluetoothGatt.GATT_SUCCESS || mtu < 27 || writer == null || notify == null ||
                descriptor == null || !connection.setCharacteristicNotification(notify, true)) {
                finish(null, "Ring status channel unavailable (MTU $mtu, status $status)")
                return@handle
            }
            stage = Stage.SUBSCRIBE
            val enabled = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val ok = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeDescriptor(descriptor, enabled) == BluetoothStatusCodes.SUCCESS
            } else descriptor.setValue(enabled) && connection.writeDescriptor(descriptor)
            if (!ok) finish(null, "Could not subscribe to ring status")
        }

        override fun onDescriptorWrite(connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            handle(connection) {
                if (stage != Stage.SUBSCRIBE || descriptor.uuid != CCCD ||
                    descriptor.characteristic.uuid != RING_NOTIFY) return@handle
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finish(null, "Ring status subscription failed ($status)")
                    return@handle
                }
                stage = Stage.ROLE
                serial = (serial + 1) and 0xffff
                write(connection, R1BatteryProtocol.phoneRole(serial))
            }

        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                          value: ByteArray, status: Int) =
            readStandard(connection, characteristic, value.copyOf(), status)

        @Deprecated("Compatibility callback for Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                          status: Int) =
            readStandard(connection, characteristic, characteristic.value?.copyOf(), status)

        override fun onCharacteristicChanged(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                             value: ByteArray) {
            if (characteristic.uuid == RING_NOTIFY) receive(connection, value.copyOf())
        }

        @Deprecated("Compatibility callback for Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == RING_NOTIFY) characteristic.value?.copyOf()?.let { receive(connection, it) }
        }
    }

    private fun readStandard(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                             value: ByteArray?, status: Int) = handle(connection) {
        if (stage != Stage.STANDARD || characteristic !== standard) return@handle
        val level = value?.singleOrNull()?.toInt()?.and(255)?.takeIf { it in 0..100 }
        if (status == BluetoothGatt.GATT_SUCCESS && level != null) finish(level) else startVendor(connection)
    }

    private fun receive(connection: BluetoothGatt, value: ByteArray) = handle(connection) {
        when (stage) {
            Stage.ROLE -> {
                val body = R1BatteryProtocol.response(value, serial, R1BatteryProtocol.PHONE_ROLE) ?: return@handle
                if (!body.contentEquals(byteArrayOf(0))) {
                    finish(null, "Ring did not accept the phone role")
                    return@handle
                }
                stage = Stage.STATUS
                serial = (serial + 1) and 0xffff
                write(connection, R1BatteryProtocol.deviceStatus(serial))
            }
            Stage.STATUS -> {
                val body = R1BatteryProtocol.response(value, serial, R1BatteryProtocol.DEVICE_STATUS) ?: return@handle
                val level = R1BatteryProtocol.percentage(body)
                finish(level, if (level == null) "Ring returned invalid battery status" else null)
            }
            else -> Unit
        }
    }

    private companion object {
        const val TAG = "AnkiGlassesR1"
        val RING_NAME = Regex("^Even R1(?:_|\\s|$)", RegexOption.IGNORE_CASE)
        val RING_SERVICE: UUID = UUID.fromString("bae80001-4f05-4503-8e65-3af1f7329d1f")
        val RING_WRITE: UUID = UUID.fromString("bae80012-4f05-4503-8e65-3af1f7329d1f")
        val RING_NOTIFY: UUID = UUID.fromString("bae80013-4f05-4503-8e65-3af1f7329d1f")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    }
}
