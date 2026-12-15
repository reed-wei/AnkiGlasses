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
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.UUID

@SuppressLint("MissingPermission") // The activity requests scan/connect permissions before use.
internal class G2Connection(private val context: Context, private val changed: (State) -> Unit) {
    data class Device(val address: String, val name: String)
    data class State(
        val status: Int = R.string.g2_idle,
        val scanning: Boolean = false,
        val active: Boolean = false,
        val devices: List<Device> = emptyList()
    )

    private val handler = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var scan: ScanCallback? = null
    private val devices = linkedMapOf<Device, BluetoothDevice>()
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var timeout: Runnable? = null
    private var maxWrite = 20
    private var sequence = 0x40
    private var token = 100
    private var replies = G2Protocol.Replies()
    private var latest = "-"
    private var lastSent: String? = null
    private var startup = ArrayDeque<G2Protocol.Request>()
    private var pageReady = false
    private var alternate = false
    private var pageName = ""
    private var heartbeatDue = false
    private var pending: Pending? = null

    private class Pending(
        val request: G2Protocol.Request,
        val frames: Iterator<ByteArray>,
        val done: (G2Protocol.Reply?) -> Unit,
        var written: Boolean = false,
        var reply: G2Protocol.Reply? = null
    )

    fun discover() {
        close()
        try {
            val scanner = adapter?.bluetoothLeScanner
            if (scanner == null) {
                changed(State(R.string.g2_enable_bluetooth))
                return
            }
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    handler.post {
                        if (scan !== this) return@post
                        try {
                            val name = result.scanRecord?.deviceName ?: result.device.name ?: return@post
                            if (!RIGHT_TEMPLE.containsMatchIn(name)) return@post
                            val device = Device(result.device.address, name)
                            if (devices.put(device, result.device) == null) {
                                changed(State(R.string.g2_select, scanning = true, devices = devices.keys.toList()))
                            }
                        } catch (error: SecurityException) {
                            permissionLost(error)
                        }
                    }
                }

                override fun onScanFailed(errorCode: Int) {
                    handler.post {
                        if (scan === this) fail("Scan failed ($errorCode)", R.string.g2_scan_failed)
                    }
                }
            }
            scan = callback
            scanner.startScan(emptyList(), ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            changed(State(R.string.g2_scanning, scanning = true))
            deadline(10_000) {
                stopScan()
                val found = devices.keys.toList()
                changed(State(if (found.isEmpty()) R.string.g2_not_found else R.string.g2_select, devices = found))
            }
        } catch (error: SecurityException) {
            permissionLost(error)
        }
    }

    fun connect(device: Device) {
        val target = devices[device] ?: return
        close()
        try {
            gatt = target.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                fail("connectGatt returned no connection")
                return
            }
            changed(State(R.string.g2_connecting, active = true))
            deadline(15_000) { fail("GATT connection timed out") }
        } catch (error: SecurityException) {
            permissionLost(error)
        }
    }

    fun showKey(key: String) {
        latest = key
        pump()
    }

    fun close() {
        clearDeadline()
        stopScan()
        devices.clear()
        handler.removeCallbacks(heartbeat)
        pending = null
        startup.clear()
        writer = null
        pageReady = false
        lastSent = null
        heartbeatDue = false
        alternate = false
        maxWrite = 20
        sequence = 0x40
        token = 100
        replies = G2Protocol.Replies()
        val connection = gatt
        gatt = null
        try {
            connection?.close()
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while closing GATT", error)
        }
        changed(State())
    }

    private fun stopScan() {
        val callback = scan ?: return
        scan = null
        try {
            adapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while stopping scan", error)
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) =
            handle(connection) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("GATT disconnected ($status)")
                } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (connection.requestMtu(247)) {
                        deadline(10_000) { fail("MTU negotiation timed out") }
                    } else {
                        discoverServices(connection)
                    }
                }
            }

        override fun onMtuChanged(connection: BluetoothGatt, mtu: Int, status: Int) =
            handle(connection) {
                if (status == BluetoothGatt.GATT_SUCCESS) maxWrite = (mtu - 3).coerceAtLeast(20)
                discoverServices(connection)
            }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) =
            handle(connection) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("Service discovery failed ($status)")
                    return@handle
                }
                val characteristics = connection.services.flatMap { it.characteristics }
                val write = characteristics.firstOrNull {
                    it.uuid == WRITE && it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
                }
                val notify = characteristics.firstOrNull { it.uuid == NOTIFY }
                val descriptor = notify?.getDescriptor(CCCD)
                if (write == null || notify == null || descriptor == null) {
                    fail("Required G2 characteristics missing", R.string.g2_incompatible)
                    return@handle
                }
                writer = write
                val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                }
                if (!connection.setCharacteristicNotification(notify, true) ||
                    !enableNotifications(connection, descriptor, value)
                ) {
                    fail("Could not enable notifications")
                    return@handle
                }
                deadline(10_000) { fail("Notification setup timed out") }
            }

        override fun onDescriptorWrite(
            connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) = handle(connection) {
            if (descriptor.uuid != CCCD) return@handle
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Notification setup failed ($status)")
                return@handle
            }
            clearDeadline()
            val suffix = (System.nanoTime() and 0xffffff).toString(16)
            pageName = "ak$suffix"
            startup = ArrayDeque(G2Protocol.startup(System.currentTimeMillis() / 1000, "al$suffix"))
            pump()
        }

        override fun onCharacteristicWrite(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) = handle(connection) {
            val current = pending ?: return@handle
            if (characteristic.uuid != WRITE || current.written) return@handle
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("GATT write failed ($status)")
            } else if (current.frames.hasNext()) {
                writeFrame(current)
            } else {
                current.written = true
                if (current.reply != null) finish(current, current.reply)
            }
        }

        override fun onCharacteristicChanged(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (characteristic.uuid == NOTIFY) receive(connection, value.copyOf())
        }

        @Deprecated("Compatibility callback for Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == NOTIFY) characteristic.value?.copyOf()?.let { receive(connection, it) }
        }
    }

    private fun handle(connection: BluetoothGatt, block: () -> Unit) {
        handler.post {
            if (gatt !== connection) return@post
            try {
                block()
            } catch (error: SecurityException) {
                permissionLost(error)
            }
        }
    }

    private fun discoverServices(connection: BluetoothGatt) {
        if (connection.discoverServices()) {
            deadline(10_000) { fail("Service discovery timed out") }
        } else {
            fail("Could not start service discovery")
        }
    }

    @Suppress("DEPRECATION")
    private fun enableNotifications(
        connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, value: ByteArray
    ): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        connection.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
    } else {
        descriptor.setValue(value) && connection.writeDescriptor(descriptor)
    }

    private fun receive(connection: BluetoothGatt, value: ByteArray) = handle(connection) {
        val current = pending ?: return@handle
        val reply = replies.accept(value) ?: return@handle
        if (reply.token != current.request.token || reply.service != current.request.service) return@handle
        if (current.written) finish(current, reply) else current.reply = reply
    }

    private fun pump() {
        if (pending != null || gatt == null || writer == null) return
        val request = startup.removeFirstOrNull()
        if (request != null) {
            send(request) {
                if (startup.isEmpty()) rebuild(latest) else pump()
            }
        } else if (pageReady && heartbeatDue) {
            heartbeatDue = false
            send(G2Protocol.heartbeat(nextToken())) { pump() }
        } else if (pageReady && latest != lastSent) {
            val key = latest
            send(G2Protocol.update(nextToken(), textName(), key)) { reply ->
                if (reply == null || reply.updateRejected) rebuild(latest) else delivered(key)
            }
        }
    }

    private fun rebuild(key: String) {
        alternate = !alternate
        send(G2Protocol.rebuild(nextToken(), textName(), key)) { reply ->
            if (reply != null && !reply.updateRejected) {
                delivered(key)
            } else {
                fail("G2 did not confirm the text page")
            }
        }
    }

    private fun delivered(key: String) {
        lastSent = key
        if (!pageReady) {
            pageReady = true
            changed(State(R.string.g2_connected, active = true))
            handler.postDelayed(heartbeat, 5_000)
        }
        pump()
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            heartbeatDue = true
            handler.postDelayed(this, 5_000)
            pump()
        }
    }

    private fun nextToken(): Int {
        token = if (token >= 255) 101 else token + 1
        return token
    }

    private fun textName() = pageName + if (alternate) "a" else "b"

    private fun send(request: G2Protocol.Request, done: (G2Protocol.Reply?) -> Unit) {
        val current = Pending(request, G2Protocol.frames(request, sequence++, maxWrite).iterator(), done)
        pending = current
        deadline(request.timeoutMs) {
            when {
                !current.written -> fail("Timed out writing G2 service ${request.service}")
                request.optionalReply || request.service == G2Protocol.DISPLAY -> finish(current, null)
                else -> fail("G2 did not accept the display session")
            }
        }
        writeFrame(current)
    }

    @Suppress("DEPRECATION")
    private fun writeFrame(current: Pending) {
        val connection = gatt ?: return
        val characteristic = writer ?: return
        val bytes = current.frames.next()
        try {
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeCharacteristic(characteristic, bytes,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                characteristic.setValue(bytes) && connection.writeCharacteristic(characteristic)
            }
            if (!accepted) fail("Android rejected G2 write")
        } catch (error: SecurityException) {
            permissionLost(error)
        }
    }

    private fun finish(current: Pending, reply: G2Protocol.Reply?) {
        clearDeadline()
        pending = null
        current.done(reply)
    }

    private fun deadline(ms: Long, block: () -> Unit) {
        clearDeadline()
        timeout = Runnable(block).also { handler.postDelayed(it, ms) }
    }

    private fun clearDeadline() {
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
    }

    private fun fail(reason: String, status: Int = R.string.g2_connection_failed) {
        Log.w(TAG, reason)
        close()
        changed(State(status))
    }

    private fun permissionLost(error: SecurityException) {
        Log.w(TAG, "Bluetooth permission missing", error)
        close()
        changed(State(R.string.g2_permission))
    }

    private companion object {
        const val TAG = "AnkiGlassesG2"
        val RIGHT_TEMPLE = Regex("^(?:Even )?G2_\\d+_R_", RegexOption.IGNORE_CASE)
        val WRITE: UUID = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5401")
        val NOTIFY: UUID = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5402")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
