package com.example.ankiglasses

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val LAST_KEY = "last_key"
private const val HARDWARE_TEST = "hardware_test"
private const val ANKI_SETTINGS_NEEDED = "anki_settings_needed"

class MainActivity : ComponentActivity() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastKey by mutableStateOf<String?>(null)
    private var speechStatus by mutableStateOf<Int?>(R.string.speech_starting)
    private lateinit var speech: TextToSpeech
    private var speechReady = false
    private var utteranceId = 0L
    private var glassesState by mutableStateOf(G2Connection.State())
    private lateinit var glasses: G2Connection
    private lateinit var reviewSource: AnkiReview
    private lateinit var reviewMedia: ReviewMedia
    private var hardwareTest by mutableStateOf(false)
    private var ankiDecks by mutableStateOf(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.CHECKING))
    private var ankiSettingsNeeded by mutableStateOf(false)
    private var ankiCheck: Job? = null
    private val requestAnkiAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        ankiSettingsNeeded = !granted && !shouldShowRequestPermissionRationale(AnkiDroidAccess.PERMISSION)
        refreshAnkiStatus()
    }
    private val requestBluetooth = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasBluetoothPermissions()) glasses.discover()
        else glassesState = G2Connection.State(R.string.g2_permission)
    }

    private fun bluetoothPermissions() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun hasBluetoothPermissions() =
        bluetoothPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun findGlasses() {
        if (hasBluetoothPermissions()) glasses.discover()
        else requestBluetooth.launch(bluetoothPermissions())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hardwareTest = savedInstanceState?.getBoolean(HARDWARE_TEST) ?: false
        ankiSettingsNeeded = savedInstanceState?.getBoolean(ANKI_SETTINGS_NEEDED) ?: false
        lastKey = savedInstanceState?.getString(LAST_KEY)
        glasses = G2Connection(this) { glassesState = it }
        reviewSource = AnkiReview(contentResolver)
        reviewMedia = ReviewMedia(applicationContext)
        lastKey?.let(glasses::showKey)
        enableEdgeToEdge()
        speech = TextToSpeech(this) { result ->
            // Post even on the main thread: initialization can fail inside the constructor.
            mainHandler.post {
                if (!isDestroyed) initializeSpeech(result)
            }
        }
        setContent {
            AnkiGlassesTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val contentModifier = Modifier.padding(innerPadding)
                    if (hardwareTest) {
                        BackHandler(onBack = ::leaveHardwareTest)
                        KeyboardScreen(
                            lastKey = lastKey,
                            speechStatus = speechStatus,
                            glassesState = glassesState,
                            onFindGlasses = ::findGlasses,
                            onSelectGlasses = glasses::connect,
                            onDisconnect = glasses::close,
                            onBack = ::leaveHardwareTest,
                            modifier = contentModifier
                        )
                    } else {
                        ReviewPrototype(
                            onHardwareTest = { hardwareTest = true },
                            ankiDecks = ankiDecks,
                            reviewSource = reviewSource,
                            reviewMedia = reviewMedia,
                            ankiSettingsNeeded = ankiSettingsNeeded,
                            onAnkiAction = ::handleAnkiAction,
                            modifier = contentModifier
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAnkiStatus()
    }

    private fun refreshAnkiStatus() {
        ankiCheck?.cancel()
        ankiCheck = lifecycleScope.launch {
            if (ankiDecks.status != AnkiDroidAccess.Status.READY) {
                ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.CHECKING)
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

    private fun openExternal(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.review_anki_cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("RestrictedApi") // Keep ComponentActivity's normal dispatch for unhandled keys.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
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
        outState.putBoolean(ANKI_SETTINGS_NEEDED, ankiSettingsNeeded)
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

    override fun onPause() {
        reviewMedia.stop()
        stopSpeech()
        super.onPause()
    }

    override fun onStop() {
        glasses.close()
        super.onStop()
    }

    override fun onDestroy() {
        speech.shutdown()
        super.onDestroy()
    }
}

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
        Text(text = stringResource(glassesState.status), textAlign = TextAlign.Center)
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