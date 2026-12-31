package com.example.ankiglasses

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.util.Log
import java.util.UUID

internal object G2TemplePair {
    private val namePattern = Regex("^(?:Even )?G2_(\\d+)_([RL])_", RegexOption.IGNORE_CASE)

    fun matchesLeft(right: String?, left: String?): Boolean {
        val r = right?.let(namePattern::find)?.groupValues ?: return false
        val l = left?.let(namePattern::find)?.groupValues ?: return false
        return r[2].equals("R", true) && l[2].equals("L", true) && r[1] == l[1]
    }
}

@SuppressLint("MissingPermission")
internal class G2LeftLink(private val context: Context, private val handler: Handler, private val writeUuid: UUID,
                          private val diagnostic: (String) -> Unit) {
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var sequence = 0
    private var writing = false
    private val deadline = Runnable { fail("GATT operation timed out") }

    fun open(target: BluetoothDevice) {
        close()
        try {
            gatt = target.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) fail("Could not open GATT") else handler.postDelayed(deadline, 15_000L)
        } catch (error: SecurityException) {
            fail("Bluetooth permission unavailable")
        }
    }

    @Suppress("DEPRECATION")
    fun sendSync(nextToken: () -> Int) {
        val connection = gatt ?: return
        val characteristic = writer ?: return
        if (writing) return
        val request = G2Protocol.linkSync(nextToken())
        val frame = G2Protocol.frames(request, sequence++, 20).single()
        try {
            writing = if (Build.VERSION.SDK_INT >= 33) {
                connection.writeCharacteristic(characteristic, frame,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                characteristic.setValue(frame) && connection.writeCharacteristic(characteristic)
            }
            if (writing) handler.postDelayed(deadline, 2_000L)
            else fail("Android rejected synchronization write")
        } catch (error: SecurityException) {
            fail("Bluetooth permission unavailable")
        }
    }

    fun close() {
        handler.removeCallbacks(deadline)
        val connection = gatt
        gatt = null
        writer = null
        writing = false
        sequence = 0
        try {
            connection?.close()
        } catch (error: SecurityException) {
            Log.w(TAG, "Permission revoked while closing left GATT", error)
        }
    }

    private fun fail(reason: String) {
        Log.w(TAG, "Left G2: $reason")
        diagnostic(reason)
        close()
    }

    private fun handle(connection: BluetoothGatt, action: () -> Unit) {
        handler.post {
            if (connection !== gatt) return@post
            try {
                action()
            } catch (error: SecurityException) {
                fail("Bluetooth permission unavailable")
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(connection: BluetoothGatt, status: Int, newState: Int) =
            handle(connection) {
                if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("GATT disconnected ($status)")
                } else if (newState == BluetoothProfile.STATE_CONNECTED && !connection.discoverServices()) {
                    fail("Could not discover services")
                }
            }

        override fun onServicesDiscovered(connection: BluetoothGatt, status: Int) = handle(connection) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("Service discovery failed ($status)")
            } else {
                writer = connection.services.asSequence().flatMap { it.characteristics.asSequence() }.firstOrNull {
                    it.uuid == writeUuid && it.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
                }
                handler.removeCallbacks(deadline)
                if (writer == null) fail("Synchronization characteristic missing")
                else Log.d(TAG, "Left G2 link ready")
            }
        }

        override fun onCharacteristicWrite(connection: BluetoothGatt, characteristic: BluetoothGattCharacteristic,
                                           status: Int) = handle(connection) {
            if (!writing || characteristic.uuid != writeUuid) return@handle
            writing = false
            handler.removeCallbacks(deadline)
            if (status == BluetoothGatt.GATT_SUCCESS) Log.d(TAG, "Left G2 synchronization write completed")
            else fail("Synchronization write failed ($status)")
        }
    }

    private companion object {
        const val TAG = "AnkiGlassesG2"
    }
}
