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
internal class G2Connection(private val context: Context, private val batteryChanged: (Int?) -> Unit = {},
                            private val changed: (State) -> Unit) {
    data class Device(val address: String, val name: String)
    data class State(
        val status: Int = R.string.g2_idle,
        val scanning: Boolean = false,
        val active: Boolean = false,
        val devices: List<Device> = emptyList()
    )

    private val handler = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val reconnectPrefs = context.getSharedPreferences("g2_connection", Context.MODE_PRIVATE)
    private var connectingAddress: String? = null
    private var connectionResult: ((Boolean) -> Unit)? = null
    private var scan: ScanCallback? = null
    private val devices = linkedMapOf<Device, BluetoothDevice>()
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var batteryCharacteristic: BluetoothGattCharacteristic? = null
    private var batteryReadPending = false
    private var protocolBatteryPending = false
    private var nextBatteryReadAt = 0L
    private var setup = G2Setup()
    private var timeout: Runnable? = null
    private val maxWrite get() = setup.maxWrite
    private var sequence = 0x40
    private var token = 100
    private var replies = G2Protocol.Replies()
    private var inputMonitor: ((G2Protocol.InputEvent) -> Unit)? = null
    private var latest = "-"
    private var lastSent: String? = null
    private var startup = ArrayDeque<G2Protocol.Request>()
    private var pageReady = false
    private var alternate = false
    private var pageName = ""
    private var heartbeatDue = false
    private var pending: Pending? = null
    private var imageMode = false
    private var latestPage: LensPage? = null
    private var sentPage: LensPage? = null
    private val sentImages = mutableMapOf<LensImageSlot, LensImage>()
    private var reviewPageName = ""
    private var warmedUp = false
    private var imageSession = 0
    private var transfer: ImageTransfer? = null
    private data class BrightnessRequest(val level: Int?, val delta: Int?, val result: (Int?) -> Unit)
    private var brightnessChange: BrightnessRequest? = null
    private var brightnessPending: ((Int?) -> Unit)? = null

    fun brightness(level: Int?, delta: Int?, onResult: (Int?) -> Unit) {
        if (!pageReady || gatt == null || brightnessChange != null || brightnessPending != null) {
            onResult(null)
            return
        }
        brightnessChange = BrightnessRequest(level, delta, onResult)
        pump()
    }

    private data class ImageTransfer(
        val slot: LensImageSlot, val image: LensImage, val session: Int, val name: String, var offset: Int = 0
    )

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

    fun connect(device: Device, review: Boolean = false, onInput: ((G2Protocol.InputEvent) -> Unit)? = null) {
        val target = devices[device] ?: return
        connectTarget(target, review, onInput)
    }

    fun reconnectTarget(): BluetoothDevice? {
        val bluetooth = adapter?.takeIf { it.isEnabled } ?: return null
        val address = reconnectPrefs.getString("last_ready_address", null)
        return if (address != null && android.bluetooth.BluetoothAdapter.checkBluetoothAddress(address)) {
            bluetooth.getRemoteDevice(address)
        } else {
            bluetooth.bondedDevices.singleOrNull { RIGHT_TEMPLE.containsMatchIn(it.name.orEmpty()) }
        }
    }

    fun reconnect(target: BluetoothDevice, onInput: (G2Protocol.InputEvent) -> Unit, result: (Boolean) -> Unit) {
        connectTarget(target, review = true, onInput = onInput, result = result)
    }

    private fun connectTarget(target: BluetoothDevice, review: Boolean,
                              onInput: ((G2Protocol.InputEvent) -> Unit)?, result: ((Boolean) -> Unit)? = null) {
        close()
        connectingAddress = target.address
        connectionResult = result
        imageMode = review
        inputMonitor = onInput
        replies = G2Protocol.Replies(onInput)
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

    fun showReview(page: LensPage?) {
        latestPage = page
        if (imageMode) pump()
    }

    fun close() {
        connectingAddress = null
        connectionResult = null
        val queuedBrightness = brightnessChange
        val activeBrightness = brightnessPending
        brightnessChange = null
        brightnessPending = null
        clearDeadline()
        stopScan()
        devices.clear()
        handler.removeCallbacks(heartbeat)
        pending = null
        imageMode = false
        warmedUp = false
        sentPage = null
        sentImages.clear()
        transfer = null
        startup.clear()
        writer = null
        batteryCharacteristic = null
        batteryReadPending = false
        protocolBatteryPending = false
        nextBatteryReadAt = 0L
        batteryChanged(null)
        setup = G2Setup()
        pageReady = false
        lastSent = null
        heartbeatDue = false
        alternate = false
        sequence = 0x40
        token = 100
        replies = G2Protocol.Replies()
        inputMonitor = null
        val connection = gatt
        gatt = null
        try {
            connection?.close()
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while closing GATT", error)
        }
        changed(State())
        queuedBrightness?.result?.invoke(null)
        activeBrightness?.invoke(null)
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
                } else if (newState == BluetoothProfile.STATE_CONNECTED && setup.connected()) {
                    discoverServices(connection)
                }
            }

        override fun onMtuChanged(connection: BluetoothGatt, mtu: Int, status: Int) =
            handle(connection) {
                // The glasses can negotiate MTU before our client requests it.
                if (setup.mtuChanged(mtu.takeIf { status == BluetoothGatt.GATT_SUCCESS })) {
                    startSession()
                }
            }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) =
            handle(connection) {
                if (!setup.servicesDiscovered()) return@handle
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
                batteryCharacteristic = connection.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL)
                    ?.takeIf { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
                val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                }
                if (!connection.setCharacteristicNotification(notify, true) ||
                    !enableNotifications(connection, descriptor, value)
                ) {
                    fail("Could not enable notifications", R.string.g2_notifications_failed)
                    return@handle
                }
                deadline(10_000) { fail("Notification setup timed out", R.string.g2_notifications_timeout) }
            }

        override fun onDescriptorWrite(
            connection: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) = handle(connection) {
            if (setup.stage != G2Setup.Stage.NOTIFICATIONS || descriptor.uuid != CCCD ||
                descriptor.characteristic.uuid != NOTIFY
            ) return@handle
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Notification setup failed ($status)", R.string.g2_notifications_failed)
                return@handle
            }
            if (!setup.notificationsEnabled()) return@handle
            if (setup.stage == G2Setup.Stage.READY) {
                startSession()
            } else if (connection.requestMtu(247)) {
                deadline(10_000) { fail("MTU negotiation timed out", R.string.g2_mtu_timeout) }
            } else if (setup.finishMtu()) {
                Log.d(TAG, "MTU request did not start; using the default BLE packet size")
                startSession()
            }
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

        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                          value: ByteArray, status: Int) =
            handleBatteryRead(connection, characteristic, value, status)

        @Deprecated("Compatibility callback for Android 12 and earlier")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                          status: Int) =
            handleBatteryRead(connection, characteristic, characteristic.value?.copyOf(), status)

        override fun onCharacteristicChanged(
            connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
        ) {
            if (characteristic.uuid == NOTIFY) receive(connection, value.copyOf())
        }

        private fun handleBatteryRead(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                      value: ByteArray?, status: Int) = handle(connection) {
            if (characteristic !== batteryCharacteristic || !batteryReadPending) return@handle
            clearDeadline()
            batteryReadPending = false
            val level = value?.firstOrNull()?.toInt()?.and(0xff)?.takeIf { it in 0..100 }
            if (status == BluetoothGatt.GATT_SUCCESS && level != null) {
                batteryChanged(level)
                pump()
            } else {
                readProtocolBattery()
            }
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

    private fun startSession() {
        clearDeadline()
        val suffix = (System.nanoTime() and 0xffffff).toString(16)
        pageName = "ak$suffix"
        startup = ArrayDeque(
            G2Protocol.startup(System.currentTimeMillis() / 1000, "al$suffix",
                if (imageMode) context.getString(R.string.review_lens_ready) else "AnkiGlasses")
        )
        pump()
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
        val reply = replies.accept(value) ?: return@handle
        if (reply.battery != null) {
            batteryChanged(reply.battery)
            Log.d(TAG, "G2 battery level received: ${reply.battery}%")
            if (!protocolBatteryPending) return@handle
        }
        val current = pending ?: return@handle
        if (reply.service != current.request.service ||
            (reply.token != current.request.token && !(protocolBatteryPending && reply.battery != null))) {
            return@handle
        }
        if (current.written) finish(current, reply) else current.reply = reply
    }

    private fun pump() {
        if (pending != null || batteryReadPending || gatt == null || writer == null) return
        val request = startup.removeFirstOrNull()
        if (request != null) {
            send(request) {
                if (startup.isNotEmpty()) pump()
                else if (imageMode) {
                    pageReady = true
                    handler.postDelayed(heartbeat, 5_000)
                    pump()
                }
                else rebuild(latest)
            }
        } else if (pageReady && brightnessChange != null) {
            val (level, delta, onResult) = checkNotNull(brightnessChange)
            brightnessChange = null
            brightnessPending = onResult
            fun done(value: Int?) {
                brightnessPending = null
                onResult(value)
                pump()
            }
            fun set(value: Int) = send(G2Protocol.brightness(nextToken(), value)) { reply ->
                done(value.takeIf { reply != null })
            }
            if (level != null) set(level)
            else send(G2Protocol.readBrightness(nextToken())) { reply ->
                val current = reply?.brightness
                if (current != null && delta != null) set((current + delta).coerceIn(1, 100))
                else done(current)
            }
        } else if (pageReady && heartbeatDue) {
            heartbeatDue = false
            send(G2Protocol.heartbeat(nextToken())) { pump() }
        } else if (pageReady && imageMode && sentPage != null && tryReadBattery()) {
            return
        } else if (pageReady && imageMode) {
            updateReview()
        } else if (pageReady && !imageMode && latest != lastSent) {
            val key = latest
            send(G2Protocol.update(nextToken(), textName(), key)) { reply ->
                if (reply == null || reply.updateRejected) rebuild(latest) else delivered(key)
            }
        }
    }

    private fun tryReadBattery(): Boolean {
        if (transfer != null) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextBatteryReadAt) return false
        nextBatteryReadAt = now + 60_000
        val characteristic = batteryCharacteristic
        if (characteristic == null || gatt?.readCharacteristic(characteristic) != true) {
            readProtocolBattery()
            return true
        }
        batteryReadPending = true
        deadline(2_000) {
            batteryReadPending = false
            batteryCharacteristic = null
            nextBatteryReadAt = 0
            Log.d(TAG, "Optional battery level read timed out")
            pump()
        }
        return true
    }

    private fun readProtocolBattery() {
        protocolBatteryPending = true
        send(G2Protocol.readBattery(nextToken())) { reply ->
            protocolBatteryPending = false
            if (reply?.battery == null) Log.d(TAG, "G2 device info did not return a battery level")
            pump()
        }
    }

    private fun openReviewPage(page: LensPage) {
        alternate = !alternate
        val name = textName()
        send(G2Protocol.reviewPage(nextToken(), name, page)) { reply ->
            if (reply == null || reply.rebuildError?.let { it != 6 } == true) {
                fail("G2 did not confirm the review layout (status ${reply?.rebuildError})", R.string.g2_connection_failed)
            } else {
                reviewPageName = name
                sentPage = page
                sentImages.clear()
                warmedUp = false
                recordConnectionReady()
                if (LensImageSlot.entries.none { page.image(it) != null }) {
                    changed(State(R.string.g2_frame_sent, active = true))
                }
                pump()
            }
        }
    }

    private fun reportReviewFrameSent() {
        val latest = latestPage ?: return
        if (latest.cells == sentPage?.cells && LensImageSlot.entries.none {
                val desired = latest.imageToSend(it, sentImages[it])
                desired != null && !desired.hasSamePixelsAs(sentImages[it])
            }) changed(State(R.string.g2_frame_sent, active = true))
    }

    private fun updateReview() {
        val page = latestPage ?: return
        val sent = sentPage
        if (sent == null || !sent.hasSameLayoutAs(page)) {
            transfer = null
            openReviewPage(page)
            return
        }
        // Finish any started bitmap before switching updates, including a card clear.
        val clearingCard = LensImageSlot.entries.firstOrNull {
            it.isCard && page.image(it) == null && page.imageToSend(it, sentImages[it]) != null
        }
        val index = if (transfer != null || clearingCard != null) null
            else page.cells.indices.firstOrNull { page.cells[it].text != sent.cells[it].text }
        if (index != null) {
            val cell = page.cells[index]
            send(G2Protocol.update(nextToken(), "$reviewPageName$index", cell.text, index + 1)) { reply ->
                if (reply == null || reply.updateRejected) {
                    transfer = null
                    openReviewPage(latestPage ?: page)
                } else {
                    sentPage = sent.copy(cells = sent.cells.toMutableList().apply { set(index, cell) })
                    reportReviewFrameSent()
                    pump()
                }
            }
            return
        }
        val slot = transfer?.slot ?: clearingCard ?: LensImageSlot.entries.firstOrNull {
            val image = page.imageToSend(it, sentImages[it])
            image != null && !image.hasSamePixelsAs(sentImages[it])
        } ?: return
        val image = transfer?.image ?: checkNotNull(page.imageToSend(slot, sentImages[slot]))
        val current = transfer ?: run {
            imageSession = (imageSession + 1) and 255
            ImageTransfer(slot, image, imageSession, reviewPageName).also {
                transfer = it
                changed(State(R.string.g2_sending_frame, active = true))
            }
        }
        val bytes = current.image.compressed
        // Keep the application fragment within the one-byte BLE fragment count, even at MTU 23.
        val fragmentSize = minOf(4_096, (minOf(200, maxWrite - 8) * 255) - 64)
        val end = minOf(current.offset + fragmentSize, bytes.size)
        val request = G2Protocol.imageFragment(
            nextToken(), current.name, current.slot, current.session, bytes.size,
            current.offset / fragmentSize, bytes.copyOfRange(current.offset, end)
        )
        send(request) { reply ->
            if (reply == null || reply.imageError?.let { it != 4 } == true) {
                if (slot.isCard && image === LensImage.blankCard) {
                    Log.w(TAG, "G2 did not confirm card image clear (status ${reply?.imageError}); rebuilding")
                    transfer = null
                    openReviewPage(latestPage ?: page)
                } else {
                    fail("G2 did not confirm compressed image, status ${reply?.imageError}", R.string.g2_image_failed)
                }
            } else {
                current.offset = end
                if (end == bytes.size) {
                    if (warmedUp) {
                        sentImages[slot] = image
                        reportReviewFrameSent()
                    } else {
                        warmedUp = true
                    }
                    transfer = null
                }
                pump()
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
            recordConnectionReady()
            handler.postDelayed(heartbeat, 5_000)
        }
        pump()
    }

    private fun recordConnectionReady() {
        val address = connectingAddress ?: return
        connectingAddress = null
        reconnectPrefs.edit().putString("last_ready_address", address).apply()
        val result = connectionResult
        connectionResult = null
        result?.invoke(true)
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
                !current.written -> fail("Timed out writing G2 service ${request.service}",
                    if (imageMode) R.string.g2_image_failed else R.string.g2_connection_failed)
                request.optionalReply || request.service == G2Protocol.DISPLAY -> finish(current, null)
                else -> fail("G2 display session acknowledgement timed out (${request.service}:${request.token})",
                    R.string.g2_session_timeout)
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
        val result = connectionResult
        close()
        changed(State(status))
        result?.invoke(false)
    }

    private fun permissionLost(error: SecurityException) {
        Log.w(TAG, "Bluetooth permission missing", error)
        val result = connectionResult
        close()
        changed(State(R.string.g2_permission))
        result?.invoke(false)
    }

    private companion object {
        const val TAG = "AnkiGlassesG2"
        val RIGHT_TEMPLE = Regex("^(?:Even )?G2_\\d+_R_", RegexOption.IGNORE_CASE)
        val WRITE: UUID = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5401")
        val NOTIFY: UUID = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5402")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val BATTERY_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    }
}
