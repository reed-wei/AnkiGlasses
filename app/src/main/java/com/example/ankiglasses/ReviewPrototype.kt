package com.example.ankiglasses

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme

private data class SampleCard(val front: String, val answer: String)
private data class SampleDeck(@param:StringRes val title: Int, val cards: List<SampleCard>)
private enum class DimScreen { OFF, CONFIRM, DARK, EXIT }

private val sampleDecks = listOf(
    SampleDeck(R.string.sample_spanish, listOf(
        SampleCard("la ventana", "the window"),
        SampleCard("el cuaderno", "the notebook"),
        SampleCard("la llave", "the key")
    )),
    SampleDeck(R.string.sample_geography, listOf(
        SampleCard("Capital of Japan?", "Tokyo"),
        SampleCard("Largest ocean?", "Pacific Ocean")
    )),
    SampleDeck(R.string.sample_medical, listOf(
        SampleCard("What does bradycardia mean?", "An unusually slow heart rate."),
        SampleCard("What does bilateral mean?", "Affecting both sides.")
    )),
    SampleDeck(R.string.sample_empty, emptyList())
)

private val ratingLabels = listOf(
    R.string.review_again, R.string.review_hard, R.string.review_good, R.string.review_easy
)

@Composable
internal fun ReviewPrototype(onHardwareTest: () -> Unit, modifier: Modifier = Modifier) {
    var started by rememberSaveable { mutableStateOf(false) }
    var selectedDeck by rememberSaveable { mutableIntStateOf(-1) }
    var cardIndex by rememberSaveable { mutableIntStateOf(0) }
    var flipped by rememberSaveable { mutableStateOf(false) }
    var previousIndex by rememberSaveable { mutableIntStateOf(-1) }
    var previousFlipped by rememberSaveable { mutableStateOf(false) }
    var dim by rememberSaveable { mutableStateOf(DimScreen.OFF) }
    var audioNotice by rememberSaveable { mutableStateOf(false) }
    val deck = sampleDecks.getOrNull(selectedDeck)
    val card = deck?.cards?.getOrNull(cardIndex)

    fun selectDeck(index: Int) {
        selectedDeck = index
        cardIndex = 0
        flipped = false
        previousIndex = -1
        audioNotice = false
    }

    fun advance() {
        previousIndex = cardIndex
        previousFlipped = flipped
        cardIndex++
        flipped = false
        audioNotice = false
    }

    BackHandler(enabled = started) {
        when (dim) {
            DimScreen.CONFIRM -> dim = DimScreen.OFF
            DimScreen.DARK -> dim = DimScreen.EXIT
            DimScreen.EXIT -> dim = DimScreen.DARK
            DimScreen.OFF -> if (deck != null) selectDeck(-1) else started = false
        }
    }

    if (!started) {
        SetupScreen(onContinue = { started = true }, onHardwareTest = onHardwareTest, modifier = modifier)
        return
    }

    if (dim == DimScreen.DARK || dim == DimScreen.EXIT) {
        DimModeScreen(
            showExit = dim == DimScreen.EXIT,
            onShowExit = { dim = DimScreen.EXIT },
            onExit = { dim = DimScreen.OFF },
            modifier = modifier
        )
        return
    }

    ReviewPage(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                stringResource(R.string.app_name),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge
            )
            OutlinedButton(onClick = { dim = DimScreen.CONFIRM }) {
                Text(stringResource(R.string.review_dim))
            }
        }
        Text(stringResource(R.string.review_lens_preview), style = MaterialTheme.typography.labelLarge)
        val noCards = when {
            deck == null -> null
            deck.cards.isEmpty() -> R.string.review_empty
            card == null -> R.string.review_complete
            else -> null
        }
        LensPreview(card, flipped, noCards)

        if (deck == null) {
            Text(stringResource(R.string.review_choose_deck), style = MaterialTheme.typography.headlineSmall)
            sampleDecks.forEachIndexed { index, sample ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { selectDeck(index) },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Row(
                        Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(sample.title), Modifier.weight(1f))
                        Text(
                            stringResource(R.string.review_card_count, sample.cards.size),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        } else {
            Text(stringResource(deck.title), style = MaterialTheme.typography.titleMedium)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (noCards != null) {
                        Text(stringResource(noCards), textAlign = TextAlign.Center)
                    } else if (card != null) {
                        Text(
                            stringResource(R.string.review_card_progress, cardIndex + 1, deck.cards.size),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(card.front, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                        if (flipped) {
                            HorizontalDivider()
                            Text(
                                card.answer,
                                modifier = Modifier.testTag("reviewAnswer"),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.review_touch_controls), style = MaterialTheme.typography.titleSmall)
                    if (card != null) {
                        if (flipped) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ratingLabels.forEach { label ->
                                    Button(
                                        onClick = ::advance,
                                        modifier = Modifier.weight(1f),
                                        contentPadding = ButtonDefaults.TextButtonContentPadding
                                    ) {
                                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        } else {
                            Button(onClick = { flipped = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.review_flip))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { audioNotice = true }, Modifier.weight(1f)) {
                                Text(stringResource(R.string.review_audio))
                            }
                            OutlinedButton(onClick = ::advance, Modifier.weight(1f)) {
                                Text(stringResource(R.string.review_next))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                cardIndex = previousIndex
                                flipped = previousFlipped
                                previousIndex = -1
                                audioNotice = false
                            },
                            modifier = Modifier.weight(1f),
                            enabled = previousIndex >= 0
                        ) {
                            Text(stringResource(R.string.review_undo))
                        }
                        OutlinedButton(onClick = { selectDeck(-1) }, Modifier.weight(1f)) {
                            Text(stringResource(R.string.review_decks))
                        }
                    }
                    if (audioNotice) {
                        Text(stringResource(R.string.review_audio_mock), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (dim == DimScreen.CONFIRM) {
        AlertDialog(
            onDismissRequest = { dim = DimScreen.OFF },
            title = { Text(stringResource(R.string.review_dim)) },
            text = { Text(stringResource(R.string.review_dim_explanation)) },
            confirmButton = {
                Button(onClick = { dim = DimScreen.DARK }) { Text(stringResource(R.string.review_dim_enter)) }
            },
            dismissButton = {
                TextButton(onClick = { dim = DimScreen.OFF }) { Text(stringResource(R.string.review_cancel)) }
            }
        )
    }
}

@Composable
private fun ReviewPage(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val pageHeight = maxHeight
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .heightIn(min = pageHeight).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun SetupScreen(onContinue: () -> Unit, onHardwareTest: () -> Unit, modifier: Modifier) {
    ReviewPage(modifier) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.review_setup_title), style = MaterialTheme.typography.headlineLarge)
        Text(
            stringResource(R.string.review_demo_notice),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SetupItem(R.string.review_setup_anki, R.string.review_demo_status)
                HorizontalDivider()
                SetupItem(R.string.review_setup_glasses, R.string.review_demo_status)
                HorizontalDivider()
                SetupItem(R.string.review_setup_controller, R.string.review_optional_status)
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Text(stringResource(R.string.review_only_notice), Modifier.fillMaxWidth().padding(16.dp))
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_continue))
        }
        TextButton(onClick = onHardwareTest, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_hardware_test))
        }
    }
}

@Composable
private fun SetupItem(@StringRes label: Int, @StringRes status: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(status),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun LensPreview(card: SampleCard?, flipped: Boolean, @StringRes message: Int?) {
    val ink = Color(0xFF81F6A2)
    val outline = Color(0xFF2D7E49)
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 152.dp).aspectRatio(2f),
        color = Color(0xFF061B10),
        contentColor = ink,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, outline)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.review_decks), style = MaterialTheme.typography.labelSmall)
                Text(stringResource(R.string.review_sync), color = ink.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
            }
            HorizontalDivider(color = outline)
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                LensHints(R.string.review_undo, R.string.review_audio, ink)
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    when {
                        card != null -> {
                            LensText(card.front)
                            if (flipped) LensText(card.answer)
                        }
                        message != null -> LensText(stringResource(message))
                        else -> sampleDecks.take(3).forEach { LensText(stringResource(it.title), maxLines = 1) }
                    }
                }
                LensHints(R.string.review_scroll_up, R.string.review_scroll_down, ink)
            }
            HorizontalDivider(color = outline)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ratingLabels.forEach { label ->
                    Text(
                        stringResource(label),
                        color = if (card != null && flipped) ink else ink.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun LensText(text: String, maxLines: Int = 2) {
    Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun LensHints(@StringRes first: Int, @StringRes second: Int, ink: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(first, second).forEach {
            Text(stringResource(it), color = ink.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DimModeScreen(showExit: Boolean, onShowExit: () -> Unit, onExit: () -> Unit, modifier: Modifier) {
    Box(Modifier.fillMaxSize().background(Color(0xFF070907))) {
        if (showExit) {
            Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                SlideToExit(onExit)
            }
        } else {
            val label = stringResource(R.string.review_show_dim_exit)
            Box(
                Modifier.fillMaxSize().testTag("dimSurface")
                    .pointerInput(onShowExit) { detectTapGestures(onDoubleTap = { onShowExit() }) }
                    .semantics { customActions = listOf(CustomAccessibilityAction(label) { onShowExit(); true }) }
            )
        }
    }
}

@Composable
private fun SlideToExit(onExit: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    val label = stringResource(R.string.review_slide_exit)
    val shape = RoundedCornerShape(50)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(64.dp).testTag("dimExitTrack")
            .background(Color(0xFF20352A), shape).border(1.dp, Color(0xFF466553), shape)
            .padding(8.dp)
    ) {
        val travel = (maxWidth - 48.dp).coerceAtLeast(1.dp)
        val travelPx = with(LocalDensity.current) { travel.toPx() }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        Text(label, Modifier.align(Alignment.Center), color = Color.White, textAlign = TextAlign.Center)
        Box(
            Modifier.align(Alignment.CenterStart).offset(x = travel * progress).size(48.dp)
                .background(Color(0xFFB4F1C6), CircleShape).testTag("dimExitThumb")
                .draggable(
                    state = rememberDraggableState { delta ->
                        progress = (progress + delta / travelPx).coerceIn(0f, 1f)
                    },
                    orientation = Orientation.Horizontal,
                    reverseDirection = rtl,
                    onDragStopped = { if (progress >= 0.95f) onExit() else progress = 0f }
                )
                .semantics { customActions = listOf(CustomAccessibilityAction(label) { onExit(); true }) }
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SetupPreview() {
    AnkiGlassesTheme { ReviewPrototype(onHardwareTest = {}) }
}
