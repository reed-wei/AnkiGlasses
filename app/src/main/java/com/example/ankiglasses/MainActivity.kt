package com.example.ankiglasses

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlin.coroutines.resume
import java.util.Locale

private const val LAST_KEY = "last_key"
private const val HARDWARE_TEST = "hardware_test"
private const val ANKI_SETTINGS_NEEDED = "anki_settings_needed"
private const val MEDIA_SETTINGS_NEEDED = "media_settings_needed"

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        val language = newBase.getSharedPreferences("lens_configuration", MODE_PRIVATE)
            .getString("language", "en") ?: "en"
        val localized = android.content.res.Configuration(newBase.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
        }
        super.attachBaseContext(newBase.createConfigurationContext(localized))
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastKey by mutableStateOf<String?>(null)
    private var speechStatus by mutableStateOf<Int?>(R.string.speech_starting)
    private lateinit var speech: TextToSpeech
    private var speechReady = false
    private var utteranceId = 0L
    private val g2Session by lazy { G2Session.get(this) }
    private val glassesState get() = g2Session.state
    private val glasses get() = g2Session.connection
    private var bluetoothPermissionDenied by mutableStateOf(false)
    private var bluetoothGranted by mutableStateOf(false)
    private var ringBattery by mutableStateOf<Int?>(null)
    private lateinit var ringBatteryReader: R1BatteryReader
    private var ringBatteryJob: Job? = null
    private var reconnectAttempt by mutableStateOf(0)
    private var reconnectJob: Job? = null
    private var lockedRecoveryJob: Job? = null
    private var foregroundRecoveryWatcher: Job? = null
    private var reconnectAfterPermission = false
    private var syncHandoff: Job? = null
    private var exiting = false
    private var stopped = false
    private var resumed by mutableStateOf(false)
    private val keepBackgroundReview get() = !exiting && g2Session.retained && glassesState.ready
    private val isForeground get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    private var startupReconnectStarted = false
    private lateinit var reviewMedia: ReviewMedia
    private lateinit var reviewSource: AnkiReview
    private var hardwareTest by mutableStateOf(false)
    private var ringTest by mutableStateOf(false)
    private var onControllerSignal: ((ControllerSignal) -> Boolean)? = null
    private var pocketMode = false
    private var previousSystemBarsBehavior: Int? = null
    private var captureControllerInput: ((ControllerSignal) -> Unit)? = null
    private lateinit var configuration: ReviewConfiguration
    private val controllerAxes = ControllerAxes()
    private val handledControllerKeys = mutableSetOf<Pair<Int, Int>>()
    private var ringEvents by mutableStateOf(emptyList<Pair<String, G2Protocol.InputEvent>>())
    private var ankiDecks by mutableStateOf(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.CHECKING))
    private var ankiSettingsNeeded by mutableStateOf(false)
    private var mediaSettingsNeeded by mutableStateOf(false)
    private var mediaGranted by mutableStateOf(false)
    private var ankiCheck: Job? = null
    private val requestAnkiAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        ankiSettingsNeeded = !granted && !shouldShowRequestPermissionRationale(AnkiDroidAccess.PERMISSION)
        refreshAnkiStatus()
    }
    private val requestMediaAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        mediaGranted = granted
        mediaSettingsNeeded = !granted && !shouldShowRequestPermissionRationale(AnkiDroidAccess.MEDIA_PERMISSION)
    }
    private val requestBluetooth = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        bluetoothGranted = hasBluetoothPermissions()
        bluetoothPermissionDenied = !bluetoothGranted
        val reconnect = reconnectAfterPermission
        reconnectAfterPermission = false
        if (!bluetoothPermissionDenied) {
            if (reconnect) reconnectLastGlasses() else findGlasses()
        }
    }

    private fun bluetoothPermissions() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun hasBluetoothPermissions() =
        bluetoothPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun findGlasses() {
        foregroundRecoveryWatcher?.cancel()
        if (hasBluetoothPermissions()) {
            bluetoothPermissionDenied = false
            glasses.discover()
        } else {
            requestBluetooth.launch(bluetoothPermissions())
        }
    }

    private fun reconnectLastGlasses() {
        foregroundRecoveryWatcher?.cancel()
        if (hasBluetoothPermissions()) {
            bluetoothPermissionDenied = false
            startRememberedReconnect(manual = true)
        } else {
            reconnectAfterPermission = true
            requestBluetooth.launch(bluetoothPermissions())
        }
    }

    private fun dispatchReviewInput(event: G2Protocol.InputEvent) {
        if (exiting) return
        val signal = ControllerSignal.fromRing(event) ?: return
        if (isForeground && !isScreenLocked()) {
            dispatchControllerSignal(signal)
        } else if (keepBackgroundReview) {
            onControllerSignal?.invoke(signal)
        }
    }

    private fun isScreenLocked() = !getSystemService(PowerManager::class.java).isInteractive ||
        getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun dispatchControllerSignal(signal: ControllerSignal): Boolean {
        captureControllerInput?.let { it(signal); return true }
        return onControllerSignal?.invoke(signal) == true
    }

    private fun tryAutomaticReconnect(returningFromBackground: Boolean) {
        if (hardwareTest || ringTest) return
        if (startupReconnectStarted && !returningFromBackground) return
        startupReconnectStarted = true
        if (returningFromBackground && glassesState.ready) {
            val previousDisconnect = g2Session.diagnostics.lastDisconnect
            foregroundRecoveryWatcher = lifecycleScope.launch {
                snapshotFlow {
                    ForegroundG2State(resumed, glassesState.active, glassesState.scanning,
                        g2Session.diagnostics.lastDisconnect !== previousDisconnect)
                }.awaitForegroundG2Recovery()
                startRememberedReconnect()
            }
        } else {
            startRememberedReconnect()
        }
    }

    private fun startRememberedReconnect(manual: Boolean = false) {
        if (exiting || stopped || hardwareTest || ringTest || glassesState.active || glassesState.scanning ||
            reconnectJob?.isActive == true) return
        reconnectJob = lifecycleScope.launch { reconnectRemembered(manual) { !stopped } }
    }

    @SuppressLint("MissingPermission")
    private suspend fun reconnectRemembered(manual: Boolean = false, isAllowed: () -> Boolean): Boolean {
        if (!hasBluetoothPermissions() || !isAllowed()) return false
        val target = try {
            glasses.reconnectTarget()
        } catch (error: SecurityException) {
            android.util.Log.w("AnkiGlasses", "Bluetooth access lost before automatic reconnect", error)
            null
        } ?: run {
            if (manual) glasses.showReconnectUnavailable()
            return false
        }
        var attempts = 0
        try {
            val successful = reconnectTwice { attempt ->
                if (attempt > 1) delay(750)
                if (!hasBluetoothPermissions() || !isAllowed()) return@reconnectTwice false
                reconnectAttempt = attempt
                attempts++
                val ready = withTimeoutOrNull(40_000L) {
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        glasses.reconnect(target, g2Session::dispatchReviewInput) {
                            if (continuation.isActive) continuation.resume(it)
                        }
                        g2Session.retainIfActive()
                    }
                }
                if (ready == null) glasses.close()
                ready == true
            }
            g2Session.diagnostics.reconnected(attempts, successful)
            return successful
        } finally {
            reconnectAttempt = 0
        }
    }

    private fun cancelStartupReconnect() {
        foregroundRecoveryWatcher?.cancel()
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
    }

    private fun watchForLockedDisconnect() {
        g2Session.waitingForLockedRecovery = true
        lockedRecoveryJob = lifecycleScope.launch {
            try {
                while (true) {
                    snapshotFlow { !glassesState.active || !g2Session.retained }.first { it }
                    if (!reconnectRemembered { g2Session.retained && isScreenLocked() }) break
                }
            } finally {
                if (lockedRecoveryJob == coroutineContext[Job]) g2Session.waitingForLockedRecovery = false
            }
        }
    }

    private fun stopLockedRecovery() {
        if (lockedRecoveryJob == null) return
        lockedRecoveryJob?.cancel()
        lockedRecoveryJob = null
        g2Session.waitingForLockedRecovery = false
        if (glassesState.active && !glassesState.ready) glasses.close()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        hardwareTest = savedInstanceState?.getBoolean(HARDWARE_TEST) ?: false
        ringTest = savedInstanceState?.getBoolean("ring_test") ?: false
        ankiSettingsNeeded = savedInstanceState?.getBoolean(ANKI_SETTINGS_NEEDED) ?: false
        mediaSettingsNeeded = savedInstanceState?.getBoolean(MEDIA_SETTINGS_NEEDED) ?: false
        lastKey = savedInstanceState?.getString(LAST_KEY)
        ringBatteryReader = R1BatteryReader(this) { ringBattery = it }
        reviewMedia = ReviewMedia(applicationContext)
        reviewSource = AnkiReview(contentResolver, AnkiDroidAccess.root)
        configuration = ReviewConfiguration(this)
        val initialLanguage = configuration.language
        lastKey?.let(glasses::showKey)
        enableEdgeToEdge()
        speech = TextToSpeech(this) { result ->
            // Post even on the main thread: initialization can fail inside the constructor.
            mainHandler.post {
                if (!isDestroyed) initializeSpeech(result)
            }
        }
        setReviewContent {
            AnkiGlassesTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val contentModifier = Modifier.padding(innerPadding)
                    if (ringTest) {
                        BackHandler(onBack = ::leaveRingTest)
                        RingTestScreen(
                            events = ringEvents,
                            onClear = { ringEvents = emptyList() },
                            onBack = ::leaveRingTest,
                            modifier = contentModifier
                        ) {
                            GlassesControls(glassesState, ::findGlasses, { device ->
                                ringEvents = emptyList()
                                glasses.connect(device, review = true) { event ->
                                    val time = android.text.format.DateFormat.getTimeFormat(this)
                                        .format(java.util.Date())
                                    ringEvents = (listOf(time to event) + ringEvents).take(100)
                                }
                                glasses.showReview(LensPage.ready(getString(R.string.ring_test)))
                            }, glasses::close)
                        }
                    } else if (hardwareTest) {
                        BackHandler(onBack = ::leaveHardwareTest)
                        KeyboardScreen(
                            lastKey = lastKey,
                            speechStatus = speechStatus,
                            glassesState = glassesState,
                            onFindGlasses = ::findGlasses,
                            onSelectGlasses = { glasses.connect(it) },
                            onDisconnect = glasses::close,
                            onBack = ::leaveHardwareTest,
                            modifier = contentModifier
                        )
                    } else {
                        ReviewPrototype(
                            onExitApp = ::exitApp,
                            ankiDecks = ankiDecks,
                            reviewSource = reviewSource,
                            reviewMedia = reviewMedia,
                            ankiSettingsNeeded = ankiSettingsNeeded,
                            onAnkiAction = ::handleAnkiAction,
                            ankiMediaGranted = mediaGranted,
                            mediaSettingsNeeded = mediaSettingsNeeded,
                            onRequestAnkiMedia = ::handleMediaAction,
                            glassesPanel = {
                                if (reconnectAttempt > 0) {
                                    Text(stringResource(R.string.g2_reconnecting, reconnectAttempt))
                                } else {
                                    GlassesControls(glassesState, ::findGlasses, { device ->
                                        glasses.connect(device, review = true, onInput = g2Session::dispatchReviewInput)
                                        g2Session.retainIfActive()
                                    }, onDisconnect = {
                                        foregroundRecoveryWatcher?.cancel()
                                        glasses.close()
                                    }, onReconnect = ::reconnectLastGlasses)
                                }
                                GlassesDiagnostics()
                            },
                            onLensPage = glasses::showReview,
                            onDeckListShown = ::refreshAnkiStatus,
                            setControllerSignalHandler = { onControllerSignal = it },
                            onPocketModeChanged = ::setPocketMode,
                            setInputCapture = { captureControllerInput = it },
                            onBrightness = glasses::brightness,
                            reviewUpdatesEnabled = resumed || keepBackgroundReview,
                            canDispatchSync = resumed,
                            onSync = sync@{
                                if (!isForeground || isScreenLocked()) return@sync false
                                try {
                                    val sent = openExternal(
                                        Intent("com.ichi2.anki.DO_SYNC").setPackage(AnkiDroidAccess.PACKAGE)
                                    )
                                    if (sent) {
                                        // AnkiDroid briefly takes focus while the lens notice is still visible.
                                        syncHandoff?.cancel()
                                        syncHandoff = lifecycleScope.launch {
                                            delay(2_500)
                                            syncHandoff = null
                                            if (stopped && !g2Session.retained) glasses.close()
                                        }
                                    }
                                    sent
                                } catch (error: SecurityException) {
                                    android.util.Log.w("AnkiGlasses", "AnkiDroid refused the sync request", error)
                                    false
                                }
                            },
                            configuration = configuration,
                            glassesBattery = g2Session.battery,
                            glassesConnected = glassesState.ready,
                            bluetoothGranted = bluetoothGranted,
                            ringBattery = ringBattery,
                            onConfigurationClosed = { if (configuration.language != initialLanguage) recreate() },
                            modifier = contentModifier
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun GlassesControls(
        state: G2Connection.State, onFind: () -> Unit,
        onSelect: (G2Connection.Device) -> Unit, onDisconnect: () -> Unit,
        onReconnect: (() -> Unit)? = null
    ) {
        Text(stringResource(g2Status(if (bluetoothPermissionDenied) R.string.g2_permission else state.status)))
        for (device in state.devices) {
            Button(onClick = { onSelect(device) }) { Text(device.name) }
        }
        if (state.active || state.scanning) {
            TextButton(onClick = onDisconnect) {
                Text(stringResource(if (state.active) R.string.g2_disconnect else R.string.g2_cancel))
            }
        } else {
            if (onReconnect != null && glasses.hasRememberedDevice()) {
                Button(onClick = onReconnect) { Text(stringResource(R.string.g2_reconnect_last)) }
                TextButton(onClick = onFind) { Text(stringResource(R.string.g2_find)) }
            } else {
                Button(onClick = onFind) { Text(stringResource(R.string.g2_find)) }
            }
        }
    }

    @Composable
    private fun GlassesDiagnostics() {
        val format = android.text.format.DateFormat.getMediumDateFormat(this)
        val clock = android.text.format.DateFormat.getTimeFormat(this)
        fun timestamp(time: Long) = java.util.Date(time).let { "${format.format(it)} ${clock.format(it)}" }
        g2Session.diagnostics.lastDisconnect?.let {
            Text(stringResource(R.string.g2_last_disconnect, timestamp(it.time), it.reason),
                style = MaterialTheme.typography.bodySmall)
        }
        g2Session.diagnostics.lastLeftFailure?.let {
            Text(stringResource(R.string.g2_last_left_failure, timestamp(it.time), it.reason),
                style = MaterialTheme.typography.bodySmall)
        }
        g2Session.diagnostics.lastDisplayEvent?.let {
            Text(stringResource(R.string.g2_last_display_event, timestamp(it.time), it.reason),
                style = MaterialTheme.typography.bodySmall)
        }
        g2Session.diagnostics.lastReconnect?.let {
            Text(stringResource(if (it.successful) R.string.g2_last_reconnect_success else R.string.g2_last_reconnect_failed,
                timestamp(it.time), it.attempts), style = MaterialTheme.typography.bodySmall)
        }
    }

    private fun setPocketMode(enabled: Boolean) {
        if (pocketMode == enabled) return
        pocketMode = enabled
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            previousSystemBarsBehavior = controller.systemBarsBehavior
            hidePocketModeBars()
        } else {
            previousSystemBarsBehavior?.let { controller.systemBarsBehavior = it }
            previousSystemBarsBehavior = null
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun hidePocketModeBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pocketMode) hidePocketModeBars()
    }

    override fun onResume() {
        super.onResume()
        if (exiting) return
        bluetoothGranted = hasBluetoothPermissions()
        stopLockedRecovery()
        resumed = true
        g2Session.uiVisible = true
        g2Session.onReviewInput = ::dispatchReviewInput
        val returningFromBackground = stopped
        stopped = false
        tryAutomaticReconnect(returningFromBackground)
        if (ringBatteryJob?.isActive != true) {
            ringBatteryJob = lifecycleScope.launch {
                try {
                    while (!stopped || g2Session.retained) {
                        if (!stopped || keepBackgroundReview) {
                            if (hasBluetoothPermissions()) ringBatteryReader.read()
                            else ringBattery = null
                        }
                        delay(60_000)
                    }
                } finally {
                    ringBatteryReader.close()
                }
            }
        }
        mediaGranted = checkSelfPermission(AnkiDroidAccess.MEDIA_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (mediaGranted) mediaSettingsNeeded = false
        refreshAnkiStatus()
    }

    private fun handleMediaAction() {
        if (mediaSettingsNeeded) {
            openExternal(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            requestMediaAccess.launch(AnkiDroidAccess.MEDIA_PERMISSION)
        }
    }

    private fun refreshAnkiStatus() {
        ankiCheck?.cancel()
        ankiCheck = lifecycleScope.launch {
            if (ankiDecks.status != AnkiDroidAccess.Status.READY) {
                ankiDecks = ankiDecks.copy(status = AnkiDroidAccess.Status.CHECKING)
            }
            ankiDecks = withContext(Dispatchers.IO) { AnkiDroidAccess.loadDecks(applicationContext) }
            if (ankiDecks.status == AnkiDroidAccess.Status.READY ||
                ankiDecks.status == AnkiDroidAccess.Status.NOT_INSTALLED
            ) ankiSettingsNeeded = false
        }
    }

    private fun handleAnkiAction() {
        when (ankiDecks.status) {
            AnkiDroidAccess.Status.NOT_INSTALLED -> openExternal(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${AnkiDroidAccess.PACKAGE}"))
            )
            AnkiDroidAccess.Status.NEEDS_PERMISSION -> if (ankiSettingsNeeded) {
                openExternal(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } else {
                requestAnkiAccess.launch(AnkiDroidAccess.PERMISSION)
            }
            AnkiDroidAccess.Status.UNAVAILABLE -> refreshAnkiStatus()
            else -> Unit
        }
    }

    private fun openExternal(intent: Intent): Boolean =
        try {
            startActivity(intent)
            true
        } catch (error: ActivityNotFoundException) {
            android.util.Log.w("AnkiGlasses", "No activity for ${intent.action}", error)
            Toast.makeText(this, R.string.review_anki_cannot_open, Toast.LENGTH_SHORT).show()
            false
        }

    @SuppressLint("RestrictedApi") // Keep ComponentActivity's normal dispatch for unhandled keys.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.deviceId to event.keyCode
        if (event.action == KeyEvent.ACTION_UP && handledControllerKeys.remove(key)) return true
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount > 0 && key in handledControllerKeys) return true
            if (event.repeatCount == 0 && !hardwareTest &&
                ControllerSignal.fromKey(event)?.let(::dispatchControllerSignal) == true) {
                handledControllerKeys.add(key)
                return true
            }
        }
        if (hardwareTest && event.action == KeyEvent.ACTION_DOWN &&
            event.isFromSource(InputDevice.SOURCE_KEYBOARD) &&
            event.device?.isVirtual == false &&
            !event.isCtrlPressed && !event.isMetaPressed
        ) {
            val character = event.unicodeChar
            if (character in 'A'.code..'Z'.code || character in 'a'.code..'z'.code ||
                character in '0'.code..'9'.code
            ) {
                if (event.repeatCount == 0) {
                    val key = character.toChar()
                    val text = key.toString()
                    lastKey = text
                    glasses.showKey(text)
                    speakKey(key)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val signals = controllerAxes.signals(event)
        if (!hardwareTest && signals.any(::dispatchControllerSignal)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    private fun initializeSpeech(result: Int) {
        speechReady = result == TextToSpeech.SUCCESS &&
            speech.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE
        speechStatus = if (speechReady) null else R.string.speech_unavailable
        if (!speechReady) return

        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = Unit

            @Deprecated("Deprecated in Android; required by UtteranceProgressListener")
            override fun onError(utteranceId: String) {
                mainHandler.post {
                    if (!isDestroyed && utteranceId == this@MainActivity.utteranceId.toString()) {
                        speechStatus = R.string.speech_failed
                    }
                }
            }
        })
    }

    private fun speakKey(key: Char) {
        if (!speechReady) return

        val letterOrDigit = key.uppercaseChar()
        // "A" on its own can be pronounced as the article rather than the letter.
        val spoken = if (letterOrDigit == 'A') "ay" else letterOrDigit.toString()
        val result = speech.speak(spoken, TextToSpeech.QUEUE_ADD, null, (++utteranceId).toString())
        speechStatus = if (result == TextToSpeech.SUCCESS) null else R.string.speech_failed
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(LAST_KEY, lastKey)
        outState.putBoolean(HARDWARE_TEST, hardwareTest)
        outState.putBoolean("ring_test", ringTest)
        outState.putBoolean(ANKI_SETTINGS_NEEDED, ankiSettingsNeeded)
        outState.putBoolean(MEDIA_SETTINGS_NEEDED, mediaSettingsNeeded)
        super.onSaveInstanceState(outState)
    }

    private fun stopSpeech() {
        utteranceId++
        speech.stop()
    }

    private fun leaveHardwareTest() {
        stopSpeech()
        glasses.close()
        hardwareTest = false
    }

    private fun leaveRingTest() {
        glasses.showReview(null)
        glasses.close()
        ringEvents = emptyList()
        ringTest = false
    }

    override fun onPause() {
        resumed = false
        handledControllerKeys.clear()
        reviewMedia.stop()
        stopSpeech()
        super.onPause()
    }

    @Composable
    private fun RingTestScreen(
        events: List<Pair<String, G2Protocol.InputEvent>>,
        onClear: () -> Unit,
        onBack: () -> Unit,
        modifier: Modifier,
        connection: @Composable () -> Unit
    ) {
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) {
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
        Column(
            modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.ring_test), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.ring_test_hint))
            connection()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onClear, enabled = events.isNotEmpty()) { Text(stringResource(R.string.ring_test_clear)) }
                TextButton(onClick = onBack) { Text(stringResource(R.string.review_back_to_setup)) }
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                if (events.isEmpty()) item { Text(stringResource(R.string.ring_test_waiting)) }
                items(events.size) { index ->
                    val (time, event) = events[index]
                    val gesture = when (event.type) {
                        0 -> "CLICK"
                        1 -> "SCROLL_TOP"
                        2 -> "SCROLL_BOTTOM"
                        3 -> "DOUBLE_CLICK"
                        9 -> "LONG_PRESS"
                        10 -> "LONG_PRESS_RELEASE"
                        else -> "EVENT"
                    }
                    val source = when (event.source) {
                        2 -> "R1 (2)"
                        1 -> "G2 R (1)"
                        3 -> "G2 L (3)"
                        else -> stringResource(R.string.ring_test_unknown)
                    }
                    Text("$time  $gesture (${event.type})\n$source · ${event.channel}", Modifier.padding(vertical = 5.dp))
                }
            }
        }
    }

    private fun exitApp() {
        if (exiting) return
        exiting = true
        g2Session.onReviewInput = null
        cancelStartupReconnect()
        stopLockedRecovery()
        syncHandoff?.cancel()
        syncHandoff = null
        ringBatteryJob?.cancel()
        ringBatteryJob = null
        ringBatteryReader.close()
        reviewMedia.stop()
        lifecycleScope.launch {
            try {
                val displayed = withTimeoutOrNull(5_000L) {
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        glasses.showExit(getString(R.string.review_exiting)) {
                            if (continuation.isActive) continuation.resume(it)
                        }
                    }
                }
                if (displayed == true) delay(1_250L)
                if (displayed == null) android.util.Log.w("AnkiGlasses", "Timed out waiting for G2 exit display")
            } finally {
                glasses.close()
                glasses.showReview(null)
                stopService(Intent(this@MainActivity, G2ConnectionService::class.java))
                if (!isDestroyed) finishAndRemoveTask()
            }
        }
    }

    override fun onStop() {
        stopped = true
        if (exiting) {
            g2Session.uiVisible = false
            super.onStop()
            return
        }
        foregroundRecoveryWatcher?.cancel()
        g2Session.uiVisible = false
        if (!keepBackgroundReview) {
            ringBatteryJob?.cancel()
            ringBatteryJob = null
        }
        val keepConnection = keepBackgroundReview
        if (keepConnection && isScreenLocked()) watchForLockedDisconnect()
        if (!keepConnection) {
            g2Session.onReviewInput = null
            cancelStartupReconnect()
            if (syncHandoff == null) glasses.close()
        }
        super.onStop()
    }

    override fun onDestroy() {
        stopLockedRecovery()
        g2Session.onReviewInput = null
        syncHandoff?.cancel()
        if (isFinishing || !g2Session.retained) glasses.close()
        speech.shutdown()
        super.onDestroy()
    }
}

private fun g2Status(status: Int) =
    if (status == R.string.g2_permission && Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        R.string.g2_permission_legacy else status

@Composable
private fun KeyboardScreen(
    lastKey: String?,
    speechStatus: Int?,
    glassesState: G2Connection.State,
    onFindGlasses: () -> Unit,
    onSelectGlasses: (G2Connection.Device) -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = stringResource(R.string.last_key), style = MaterialTheme.typography.titleMedium)
        Text(
            text = lastKey ?: stringResource(R.string.no_key_yet),
            style = MaterialTheme.typography.displayLarge
        )
        Text(
            text = stringResource(R.string.keyboard_hint),
            textAlign = TextAlign.Center
        )
        if (speechStatus != null) {
            Text(text = stringResource(speechStatus), textAlign = TextAlign.Center)
        }
        Text(text = stringResource(g2Status(glassesState.status)), textAlign = TextAlign.Center)
        for (device in glassesState.devices) {
            Button(onClick = { onSelectGlasses(device) }) { Text(device.name) }
        }
        if (glassesState.active || glassesState.scanning) {
            Button(onClick = onDisconnect) {
                Text(stringResource(if (glassesState.active) R.string.g2_disconnect else R.string.g2_cancel))
            }
        } else {
            Button(onClick = onFindGlasses) { Text(stringResource(R.string.g2_find)) }
        }
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.review_back_to_setup))
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun KeyboardScreenPreview() {
    AnkiGlassesTheme {
        KeyboardScreen("A", null, G2Connection.State(), {}, {}, {}, {})
    }
}