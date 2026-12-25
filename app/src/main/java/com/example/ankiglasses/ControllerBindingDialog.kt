package com.example.ankiglasses

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

@Composable
internal fun ControllerBindingDialog(
    config: ReviewConfiguration,
    setInputCapture: (((ControllerSignal) -> Unit)?) -> Unit,
    onClose: () -> Unit
) {
    var page by remember { mutableStateOf<ControllerPage?>(null) }
    val currentPage = page
    if (currentPage == null) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.config_choose_page)) },
            text = {
                Column {
                    ControllerPage.entries.forEach { item ->
                        OutlinedButton(onClick = { page = item }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(item.title))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.review_done)) } }
        )
        return
    }

    var selected by remember { mutableStateOf<ControllerAction?>(null) }
    val action = selected
    val bindings = config.controllerBindings(currentPage)
    if (action == null) {
        AlertDialog(
            onDismissRequest = { page = null },
            title = { Text(stringResource(currentPage.title)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp).testTag("controllerActions")) {
                    items(currentPage.actions, key = { it.bindingId }) { item ->
                        val signals = bindings.filterValues { it == item }.keys
                        OutlinedButton(onClick = { selected = item }, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                Text(actionName(item))
                                if (signals.isNotEmpty()) Text(signals.joinToString(", ") { it.label() })
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.review_done)) } },
            dismissButton = { TextButton(onClick = { page = null }) { Text(stringResource(R.string.config_back)) } }
        )
        return
    }

    var detected by remember(action) { mutableStateOf<ControllerSignal?>(null) }
    val owner = detected?.let { bindings[it] }
    AlertDialog(
        onDismissRequest = { selected = null },
        title = { Text(actionName(action)) },
        text = {
            CaptureControllerInput(setInputCapture) { detected = it }
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                item {
                    Text(detected?.let { stringResource(R.string.controller_detected, it.label()) }
                        ?: stringResource(R.string.controller_press))
                    if (owner != null && owner != action) {
                        Text(stringResource(R.string.controller_replace, actionName(owner)))
                    }
                }
                items(bindings.filterValues { it == action }.keys.toList(), key = { it.id }) { signal ->
                    TextButton(onClick = { config.unbind(currentPage, signal) }) {
                        Text(stringResource(R.string.controller_remove, signal.label()))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = detected != null, onClick = {
                detected?.let { config.bind(currentPage, it, action) }
                selected = null
            }) { Text(stringResource(R.string.controller_add)) }
        },
        dismissButton = {
            TextButton(onClick = { selected = null }) { Text(stringResource(R.string.review_cancel)) }
        }
    )
}

@Composable
private fun actionName(action: ControllerAction): String {
    val label = stringResource(action.bindingLabel)
    return if (action is ZoomAction) "${stringResource(R.string.review_zoom)} · $label" else label
}

@Composable
private fun CaptureControllerInput(
    setInputCapture: (((ControllerSignal) -> Unit)?) -> Unit,
    onSignal: (ControllerSignal) -> Unit
) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val latest = androidx.compose.runtime.rememberUpdatedState(onSignal)
    DisposableEffect(window) {
        setInputCapture { latest.value(it) }
        val original = window?.callback
        val capture = if (original != null) object : Window.Callback by original {
            private val axes = ControllerAxes()

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val signal = ControllerSignal.fromKey(event) ?: return original.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) latest.value(signal)
                return true
            }

            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                val signals = axes.signals(event)
                signals.firstOrNull()?.let { latest.value(it) }
                return signals.isNotEmpty() || original.dispatchGenericMotionEvent(event)
            }
        } else null
        if (capture != null) window?.callback = capture
        onDispose {
            if (capture != null && window?.callback === capture) window.callback = original
            setInputCapture(null)
        }
    }
}
