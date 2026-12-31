package com.example.ankiglasses

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class G2Session private constructor(private val context: Context) {
    var state by mutableStateOf(G2Connection.State())
        private set
    var battery by mutableStateOf<Int?>(null)
        private set
    var uiVisible by mutableStateOf(false)
    var retained by mutableStateOf(false)
        private set
    var waitingForLockedRecovery = false
        set(value) {
            field = value
            if (!value && !state.active) retained = false
        }
    var onReviewInput: ((G2Protocol.InputEvent) -> Unit)? = null
    val diagnostics = G2Diagnostics(context)
    val connection = G2Connection(context, { battery = it }, diagnostics::disconnected,
        diagnostics::displayEvent, diagnostics::leftFailure) {
        state = it
        if (!it.active && !waitingForLockedRecovery) retained = false
    }

    fun dispatchReviewInput(event: G2Protocol.InputEvent) {
        onReviewInput?.invoke(event)
    }

    fun retainIfActive() {
        if (!state.active || retained) return
        try {
            context.startForegroundService(Intent(context, G2ConnectionService::class.java))
            retained = true
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Could not start G2 foreground service", error)
        } catch (error: SecurityException) {
            Log.w(TAG, "Could not start G2 foreground service", error)
        }
    }

    companion object {
        private var instance: G2Session? = null
        fun get(context: Context): G2Session =
            instance ?: G2Session(context.applicationContext).also { instance = it }
    }
}

class G2ConnectionService : Service() {
    private val session by lazy { G2Session.get(this) }
    private var observer: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.g2_service_channel), NotificationManager.IMPORTANCE_LOW
        ))
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_g2_service)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.g2_service_notification))
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        try {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (error: SecurityException) {
            Log.w(TAG, "G2 foreground service lost Bluetooth permission", error)
            if (session.retained) session.connection.close()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        observer?.cancel()
        observer = CoroutineScope(Dispatchers.Main.immediate).launch {
            snapshotFlow { session.retained to session.uiVisible }.collect { (retained, visible) ->
                keepCpuAwake(retained && !visible)
                if (!retained) stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun keepCpuAwake(enabled: Boolean) {
        if (enabled && wakeLock == null) {
            // G2 needs periodic application-level heartbeats even when the display is off.
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:G2Heartbeat")
                .also { it.acquire() }
        } else if (!enabled) {
            wakeLock?.release()
            wakeLock = null
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (session.retained) {
            session.waitingForLockedRecovery = false
            session.connection.close()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        observer?.cancel()
        keepCpuAwake(false)
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "g2_connection"
        const val NOTIFICATION = 1
    }
}

private const val TAG = "AnkiGlassesG2Service"
