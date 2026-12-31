package com.example.ankiglasses

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

internal class G2Diagnostics(context: Context) {
    data class Disconnect(val time: Long, val reason: String)
    data class Reconnect(val time: Long, val attempts: Int, val successful: Boolean)

    private val prefs = context.getSharedPreferences("g2_diagnostics", Context.MODE_PRIVATE)
    var lastDisconnect by mutableStateOf(prefs.getString("disconnect_reason", null)?.let {
        Disconnect(prefs.getLong("disconnect_time", 0), it)
    })
        private set
    var lastReconnect by mutableStateOf(prefs.getInt("reconnect_attempts", 0).takeIf { it > 0 }?.let {
        Reconnect(prefs.getLong("reconnect_time", 0), it, prefs.getBoolean("reconnect_success", false))
    })
        private set
    var lastDisplayEvent by mutableStateOf(readEvent("display"))
        private set
    var lastLeftFailure by mutableStateOf(readEvent("left"))
        private set

    private fun readEvent(kind: String) = prefs.getString("${kind}_reason", null)?.let {
        Disconnect(prefs.getLong("${kind}_time", 0), it)
    }

    private fun recordEvent(kind: String, reason: String): Disconnect {
        val entry = Disconnect(System.currentTimeMillis(), reason)
        prefs.edit().putLong("${kind}_time", entry.time).putString("${kind}_reason", reason).apply()
        return entry
    }

    fun displayEvent(reason: String) {
        lastDisplayEvent = recordEvent("display", reason)
    }

    fun leftFailure(reason: String) {
        lastLeftFailure = recordEvent("left", reason)
    }

    fun disconnected(reason: String) {
        val entry = Disconnect(System.currentTimeMillis(), reason)
        lastDisconnect = entry
        prefs.edit().putLong("disconnect_time", entry.time).putString("disconnect_reason", reason).apply()
    }

    fun reconnected(attempts: Int, successful: Boolean) {
        if (attempts == 0) return
        val entry = Reconnect(System.currentTimeMillis(), attempts, successful)
        lastReconnect = entry
        prefs.edit().putLong("reconnect_time", entry.time).putInt("reconnect_attempts", attempts)
            .putBoolean("reconnect_success", successful).apply()
    }
}

internal data class ForegroundG2State(
    val resumed: Boolean, val active: Boolean, val scanning: Boolean, val disconnectObserved: Boolean
)

internal suspend fun Flow<ForegroundG2State>.awaitForegroundG2Recovery() {
    first { it.resumed && !it.active && !it.scanning && it.disconnectObserved }
}
