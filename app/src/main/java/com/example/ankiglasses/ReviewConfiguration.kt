package com.example.ankiglasses

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class LensButtonSize(val font: Int, val panelWidth: Int, val border: Int) {
    SMALL(18, 160, 1),
    MEDIUM(22, 180, 2),
    LARGE(26, 200, 3)
}

internal class ReviewConfiguration(context: Context, preferenceName: String = "lens_configuration") {
    private val prefs = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
    private val legacyBindings = prefs.getStringSet("controller_bindings", null)?.let(ControllerBindings::decode)
        ?: ControllerBindings.defaults
    private var pageBindings by mutableStateOf(ControllerPage.entries.associateWith { page ->
        (prefs.getStringSet(bindingPreference(page), null)?.let(ControllerBindings::decode)
            ?: legacyBindings).filterValues(page::allows)
    })

    fun controllerBindings(page: ControllerPage): Map<ControllerSignal, ControllerAction> =
        pageBindings.getValue(page)

    fun bind(page: ControllerPage, signal: ControllerSignal, action: ControllerAction) {
        require(page.allows(action))
        saveBindings(page, controllerBindings(page) + (signal to action))
    }

    fun unbind(page: ControllerPage, signal: ControllerSignal) =
        saveBindings(page, controllerBindings(page) - signal)

    private fun bindingPreference(page: ControllerPage) = "controller_bindings_${page.name}"

    private fun saveBindings(page: ControllerPage, bindings: Map<ControllerSignal, ControllerAction>) {
        pageBindings = pageBindings + (page to bindings)
        prefs.edit().putStringSet(bindingPreference(page), ControllerBindings.encode(bindings)).apply()
    }
    var language by mutableStateOf(prefs.getString("language", "en") ?: "en")
        private set
    var size by mutableStateOf(LensButtonSize.entries.firstOrNull { it.name == prefs.getString("size", null) }
        ?: LensButtonSize.MEDIUM)
        private set
    var clockwise by mutableStateOf(prefs.getBoolean("clockwise", false))
        private set
    var rememberFocus by mutableStateOf(prefs.getBoolean("remember_focus", true))
        private set
    var brightness by mutableStateOf(prefs.getInt("brightness", 50))
        private set
    private var overrides by mutableStateOf(LensControls.entries.mapNotNull pageLayout@ { page ->
        val saved = prefs.getString("layout_${page.name}", null) ?: return@pageLayout null
        val groups = saved.split(';')
        if (groups.size != 2 && groups.size != 4) return@pageLayout null
        var migrated = groups.size == 4
        val decoded = groups.map { group ->
            group.split(',').filter(String::isNotEmpty).mapNotNull { name ->
                if (name == "BACKWARD" || name == "FORWARD") {
                    migrated = true
                    return@mapNotNull null
                }
                LensControl.entries.firstOrNull { it.name == name } ?: return@pageLayout null
            }
        }
        val columns = if (decoded.size == 4) listOf(decoded[3] + decoded[0], decoded[2] + decoded[1]) else decoded
        val layout = LensControlLayout(columns.map { buttons ->
            if (buttons.size > LensColumn.FIRST.limit) migrated = true
            buttons.take(LensColumn.FIRST.limit)
        })
        if (!layout.isValidFor(page)) return@pageLayout null
        if (migrated) {
            prefs.edit().putString("layout_${page.name}", encodeLayout(layout))
                .remove("slot_${page.name}").remove("focus_${page.name}").apply()
        }
        page to layout
    }.toMap())

    private fun encodeLayout(layout: LensControlLayout): String =
        layout.columns.joinToString(";") { column -> column.joinToString(",") { it.name } }

    fun brightness(value: Int) { brightness = value.coerceIn(1, 100); prefs.edit().putInt("brightness", brightness).apply() }
    fun layout(page: LensControls, default: LensControlLayout) = overrides[page] ?: default
    fun updateLayout(page: LensControls, layout: LensControlLayout) {
        require(layout.isValidFor(page))
        overrides = overrides + (page to layout)
        prefs.edit().putString("layout_${page.name}", encodeLayout(layout))
            .remove("slot_${page.name}").remove("focus_${page.name}").apply()
    }

    fun restoreLayouts() {
        overrides = emptyMap()
        val edit = prefs.edit()
        LensControls.entries.forEach { edit.remove("layout_${it.name}").remove("slot_${it.name}").remove("focus_${it.name}") }
        edit.apply()
    }

    fun initialSlot(page: LensControls, layout: LensControlLayout): Int? =
        if (!rememberFocus) null else prefs.getInt("slot_${page.name}", -1)
            .takeIf { it in layout.visual.indices } ?: prefs.getString("focus_${page.name}", null)?.let { saved ->
                layout.visual.indexOfFirst { it.name == saved }.takeIf { it >= 0 }
            }

    fun saveSlot(page: LensControls, slot: Int) {
        if (rememberFocus) prefs.edit().putInt("slot_${page.name}", slot).apply()
    }

    fun language(value: String) { language = value; prefs.edit().putString("language", value).apply() }
    fun size(value: LensButtonSize) { size = value; prefs.edit().putString("size", value.name).apply() }
    fun clockwise(value: Boolean) { clockwise = value; prefs.edit().putBoolean("clockwise", value).apply() }
    fun rememberFocus(value: Boolean) {
        rememberFocus = value
        val edit = prefs.edit().putBoolean("remember_focus", value)
        if (!value) LensControls.entries.forEach { edit.remove("focus_${it.name}").remove("slot_${it.name}") }
        edit.apply()
    }

    fun initialFocus(page: LensControls, layout: LensControlLayout): LensControl? {
        if (!rememberFocus) return null
        val saved = prefs.getString("focus_${page.name}", null)
        return layout.visual.firstOrNull { it.name == saved } ?: layout.visual.firstOrNull()
    }

    fun saveFocus(page: LensControls, focus: LensControl) {
        if (rememberFocus) prefs.edit().putString("focus_${page.name}", focus.name).apply()
    }
}

@Composable
internal fun ConfigurationDialog(config: ReviewConfiguration, defaults: Map<LensControls, LensControlLayout>,
                                 onBrightness: (Int, () -> Unit) -> Unit,
                                 setInputCapture: (((ControllerSignal) -> Unit)?) -> Unit = {},
                                 onClose: () -> Unit) {
    var editor by remember { mutableStateOf(false) }
    var controllerEditor by remember { mutableStateOf(false) }
    val settingsScroll = rememberScrollState()
    if (controllerEditor) {
        ControllerBindingDialog(config, setInputCapture) { controllerEditor = false }
        return
    }
    if (editor) {
        ButtonLayoutDialog(config, defaults) { editor = false }
        return
    }
    var brightness by remember(config.brightness) { mutableStateOf(config.brightness.toFloat()) }
    var brightnessPending by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.review_configuration)) },
        text = {
            Column(Modifier.verticalScroll(settingsScroll)) {
                Text(stringResource(R.string.config_brightness, brightness.toInt()))
                androidx.compose.material3.Slider(value = brightness, onValueChange = { brightness = it },
                    enabled = !brightnessPending, valueRange = 1f..100f, onValueChangeFinished = {
                        brightnessPending = true
                        onBrightness(brightness.toInt()) {
                            brightness = config.brightness.toFloat()
                            brightnessPending = false
                        }
                    })
                Options(R.string.config_language, config.language,
                    listOf("en" to R.string.config_english, "zh" to R.string.config_chinese, "ja" to R.string.config_japanese),
                    config::language)
                Options(R.string.config_size, config.size, LensButtonSize.entries.zip(
                    listOf(R.string.config_small, R.string.config_medium, R.string.config_large)), config::size)
                Text(stringResource(R.string.config_size_g2_hint),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                Options(R.string.config_direction, config.clockwise, listOf(
                    false to R.string.config_counterclockwise, true to R.string.config_clockwise), config::clockwise)
                Options(R.string.config_focus, config.rememberFocus, listOf(
                    true to R.string.config_remember, false to R.string.config_reset), config::rememberFocus)
                Button(onClick = { editor = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.config_buttons))
                }
                Button(onClick = { controllerEditor = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.controller_bindings))
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.review_done)) } }
    )
}

@Composable
private fun ButtonLayoutDialog(config: ReviewConfiguration, defaults: Map<LensControls, LensControlLayout>,
                               onClose: () -> Unit) {
    var page by remember { mutableStateOf<LensControls?>(null) }
    var side by remember { mutableStateOf<LensColumn?>(null) }
    fun back() {
        when {
            side != null -> side = null
            page != null -> page = null
            else -> onClose()
        }
    }
    AlertDialog(
        onDismissRequest = ::back,
        title = { Text(stringResource(R.string.config_buttons)) },
        text = {
            val selectedPage = page
            val selectedSide = side
            androidx.compose.runtime.key(page, side) {
                if (selectedPage == null || selectedSide == null) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selectedPage == null) {
                            Text(stringResource(R.string.config_choose_page))
                            LensControls.entries.forEach { value ->
                                LayoutChoice(value.title) { page = value }
                            }
                            LayoutChoice(R.string.config_restore, config::restoreLayouts)
                        } else {
                            Text(stringResource(R.string.config_choose_side))
                            LensColumn.entries.forEach { value ->
                                LayoutChoice(value.title) { side = value }
                            }
                        }
                    }
                } else {
                    val layout = config.layout(selectedPage, defaults.getValue(selectedPage))
                    ButtonPicker(selectedPage, selectedSide, layout.columns[selectedSide.ordinal]) { items ->
                        config.updateLayout(selectedPage, LensControlLayout(layout.columns.mapIndexed { i, existing ->
                            if (i == selectedSide.ordinal) items else existing
                        }))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.review_done)) } },
        dismissButton = { TextButton(onClick = ::back) { Text(stringResource(R.string.config_back)) } }
    )
}

@Composable
private fun LayoutChoice(title: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text(stringResource(title), textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ButtonPicker(page: LensControls, side: LensColumn, buttons: List<LensControl>,
                         update: (List<LensControl>) -> Unit) {
    var limitReached by remember { mutableStateOf(false) }
    var reordering by remember { mutableStateOf(false) }
    var moveFrom by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.heightIn(max = 520.dp)) {
        OutlinedCard(Modifier.fillMaxWidth().testTag("selectedButtons")) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(stringResource(side.title) + " ${buttons.size}/${side.limit}")
                Text(stringResource(if (reordering) R.string.config_reorder_hint else R.string.config_selected_hint),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                buttons.withIndex().chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        pair.forEach { (index, control) ->
                            InputChip(
                                selected = moveFrom == index,
                                modifier = Modifier.weight(1f).testTag("selectedButton$index"),
                                onClick = {
                                    if (!reordering) update(buttons.filterIndexed { i, _ -> i != index })
                                    else {
                                        val from = moveFrom
                                        if (from == null) moveFrom = index
                                        else {
                                            if (from != index) update(buttons.toMutableList().apply {
                                                add(index, removeAt(from))
                                            })
                                            moveFrom = null
                                        }
                                    }
                                },
                                label = { Text(stringResource(control.title), maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                            )
                        }
                        if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    }
                }
                TextButton(enabled = buttons.size > 1, onClick = {
                    reordering = !reordering
                    moveFrom = null
                }, modifier = Modifier.testTag("reorderButtons")) {
                    Text(stringResource(if (reordering) R.string.review_done else R.string.config_reorder))
                }
            }
        }
        Column(Modifier.weight(1f, fill = false).testTag("availableButtons").verticalScroll(rememberScrollState())) {
            LensControl.entries.filter(page::allows).chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    pair.forEach { control ->
                        OutlinedButton(modifier = Modifier.weight(1f).testTag("addButton${control.name}"), onClick = {
                            if (buttons.size == side.limit) limitReached = true
                            else {
                                reordering = false
                                moveFrom = null
                                update(buttons + control)
                            }
                        }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                            Text(stringResource(control.title), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    if (pair.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (limitReached) AlertDialog(
        onDismissRequest = { limitReached = false },
        text = { Text(stringResource(R.string.config_button_limit, side.limit)) },
        confirmButton = {
            TextButton(onClick = { limitReached = false }, modifier = Modifier.testTag("dismissButtonLimit")) {
                Text(stringResource(R.string.review_done))
            }
        }
    )
}

@Composable
private fun <T> Options(title: Int, current: T, options: List<Pair<T, Int>>, onSelect: (T) -> Unit) {
    Text(stringResource(title))
    Column(Modifier.selectableGroup()) {
        options.forEach { (value, label) ->
            Row(Modifier.fillMaxWidth().selectable(value == current, role = Role.RadioButton,
                onClick = { onSelect(value) }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = value == current, onClick = null,
                    modifier = Modifier.padding(12.dp))
                Text(stringResource(label))
            }
        }
    }
}
