package com.example.ankiglasses

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    var clockwise by mutableStateOf(prefs.getBoolean("clockwise", false))
        private set
    var rememberFocus by mutableStateOf(prefs.getBoolean("remember_focus", true))
        private set
    var brightness by mutableStateOf(prefs.getInt("brightness", 50))
        private set
    var developerMode by mutableStateOf(prefs.getBoolean("developer_mode", false))
        private set
    var autoOpenDecks by mutableStateOf(prefs.getBoolean("auto_open_decks", false))
        private set

    fun autoOpenDecks(enabled: Boolean) {
        autoOpenDecks = enabled
        prefs.edit().putBoolean("auto_open_decks", enabled).apply()
    }
    fun developerMode(enabled: Boolean) {
        developerMode = enabled
        prefs.edit().putBoolean("developer_mode", enabled).apply()
    }

    private var overrides by mutableStateOf(LensControls.entries.mapNotNull pageLayout@ { page ->
        val saved = prefs.getString("layout_${page.name}", null) ?: return@pageLayout null
        val groups = saved.split(';')
        if (groups.size !in listOf(1, 2, 4)) return@pageLayout null
        var resetFocus = groups.size == 4
        val decoded = groups.map { group ->
            group.split(',').filter(String::isNotEmpty).mapNotNull { name ->
                if (name == "BACKWARD" || name == "FORWARD") {
                    resetFocus = true
                    return@mapNotNull null
                }
                LensControl.entries.firstOrNull { it.name == name } ?: return@pageLayout null
            }
        }
        val buttons = if (decoded.size == 4) decoded[3] + decoded[0] + decoded[2] + decoded[1] else decoded.flatten()
        val layout = LensControlLayout(listOf(buttons))
        if (!layout.isValidFor(page)) return@pageLayout null
        if (groups.size != 1 || resetFocus) {
            val edit = prefs.edit().putString("layout_${page.name}", encodeLayout(layout))
            if (resetFocus) edit.remove("slot_${page.name}").remove("focus_${page.name}")
            edit.apply()
        }
        page to layout
    }.toMap())

    private fun encodeLayout(layout: LensControlLayout): String =
        layout.visual.joinToString(",") { it.name }

    fun brightness(value: Int) { brightness = value.coerceIn(1, 100); prefs.edit().putInt("brightness", brightness).apply() }
    fun layout(page: LensControls, default: LensControlLayout) = overrides[page] ?: default
    fun updateLayout(page: LensControls, layout: LensControlLayout) {
        require(layout.isValidFor(page))
        overrides = overrides + (page to LensControlLayout(listOf(layout.visual)))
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
internal fun ConfigurationPage(config: ReviewConfiguration, defaults: Map<LensControls, LensControlLayout>,
                                 onBrightness: (Int, () -> Unit) -> Unit,
                                 modifier: Modifier = Modifier,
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
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.review_configuration), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onClose) { Text(stringResource(R.string.review_done)) }
        }
        Column(Modifier.weight(1f).verticalScroll(settingsScroll)) {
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
                SettingsToggle(R.string.config_auto_open_decks, config.autoOpenDecks, config::autoOpenDecks)
                SettingsToggle(R.string.config_developer_mode, config.developerMode, config::developerMode)
        }
    }
}

@Composable
private fun SettingsToggle(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    val title = stringResource(label)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, onChange, modifier = Modifier.testTag("setting_$label")
            .semantics { contentDescription = title })
    }
}

@Composable
private fun ButtonLayoutDialog(config: ReviewConfiguration, defaults: Map<LensControls, LensControlLayout>,
                               onClose: () -> Unit) {
    var page by remember { mutableStateOf<LensControls?>(null) }
    fun back() {
        if (page != null) page = null else onClose()
    }
    AlertDialog(
        onDismissRequest = ::back,
        title = { Text(stringResource(R.string.config_buttons)) },
        text = {
            val selectedPage = page
            androidx.compose.runtime.key(page) {
                if (selectedPage == null) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.config_choose_page))
                        LensControls.entries.forEach { value ->
                            LayoutChoice(value.title) { page = value }
                        }
                        LayoutChoice(R.string.config_restore, config::restoreLayouts)
                    }
                } else {
                    val layout = config.layout(selectedPage, defaults.getValue(selectedPage))
                    ButtonPicker(selectedPage, layout.visual) { items ->
                        config.updateLayout(selectedPage, LensControlLayout(listOf(items)))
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
private fun ButtonPicker(page: LensControls, buttons: List<LensControl>,
                         update: (List<LensControl>) -> Unit) {
    var reordering by remember { mutableStateOf(false) }
    var moveFrom by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.heightIn(max = 520.dp)) {
        OutlinedCard(Modifier.fillMaxWidth().weight(1f).testTag("selectedButtons")) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Text(stringResource(if (reordering) R.string.config_reorder_hint else R.string.config_selected_hint),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                TextButton(enabled = buttons.size > 1, onClick = {
                    reordering = !reordering
                    moveFrom = null
                }, modifier = Modifier.testTag("reorderButtons")) {
                    Text(stringResource(if (reordering) R.string.review_done else R.string.config_reorder))
                }
                buttons.forEachIndexed { index, control ->
                    InputChip(
                        selected = moveFrom == index,
                        modifier = Modifier.fillMaxWidth().testTag("selectedButton$index"),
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
                            overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }
        Column(Modifier.weight(1f, fill = false).testTag("availableButtons").verticalScroll(rememberScrollState())) {
            LensControl.entries.filter(page::allows).forEach { control ->
                OutlinedButton(modifier = Modifier.fillMaxWidth().testTag("addButton${control.name}"), onClick = {
                    reordering = false
                    moveFrom = null
                    update(buttons + control)
                }) {
                    Text(stringResource(control.title), textAlign = TextAlign.Center)
                }
            }
        }
    }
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
