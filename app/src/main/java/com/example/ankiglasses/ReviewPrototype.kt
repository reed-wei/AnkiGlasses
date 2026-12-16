package com.example.ankiglasses

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import kotlinx.coroutines.launch

private enum class DimScreen { OFF, CONFIRM, DARK, EXIT }

private val ratingLabels = listOf(
    R.string.review_again, R.string.review_hard, R.string.review_good, R.string.review_easy
)

@Composable
internal fun ReviewPrototype(
    onHardwareTest: () -> Unit,
    modifier: Modifier = Modifier,
    ankiDecks: AnkiDroidAccess.DeckList = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.CHECKING),
    reviewSource: ReviewSource? = null,
    reviewMedia: ReviewMedia? = null,
    ankiSettingsNeeded: Boolean = false,
    onAnkiAction: () -> Unit = {}
) {
    var started by rememberSaveable { mutableStateOf(false) }
    var selectedDeckId by rememberSaveable { mutableLongStateOf(-1L) }
    var dim by rememberSaveable { mutableStateOf(DimScreen.OFF) }
    val deck = ankiDecks.decks.firstOrNull { it.id == selectedDeckId }
    val session = remember(deck?.id, reviewSource) {
        if (deck != null && reviewSource != null) ReviewSession(reviewSource, deck.id) else null
    }
    val scope = rememberCoroutineScope()
    var audioError by remember(session) { mutableStateOf(false) }
    val side = session?.side
    val clips = side?.audio.orEmpty()
    fun playAudio() {
        if (reviewMedia != null && clips.isNotEmpty()) {
            audioError = false
            scope.launch { reviewMedia.play(clips) { audioError = true } }
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && reviewMedia != null) {
            try {
                reviewMedia.rememberFolder(uri)
                playAudio()
            } catch (error: SecurityException) {
                android.util.Log.w("ReviewMedia", "Could not keep access to the selected folder", error)
                audioError = true
            }
        }
    }
    LaunchedEffect(session) { session?.load() }
    DisposableEffect(session, side, reviewMedia) {
        audioError = false
        onDispose { reviewMedia?.stop() }
    }

    BackHandler(enabled = started && ankiDecks.status == AnkiDroidAccess.Status.READY) {
        if (session?.busy == true) return@BackHandler
        when (dim) {
            DimScreen.CONFIRM -> dim = DimScreen.OFF
            DimScreen.DARK -> dim = DimScreen.EXIT
            DimScreen.EXIT -> dim = DimScreen.DARK
            DimScreen.OFF -> if (deck != null) selectedDeckId = -1L else started = false
        }
    }

    if (!started || ankiDecks.status != AnkiDroidAccess.Status.READY) {
        SetupScreen(
            onContinue = { started = true },
            onHardwareTest = onHardwareTest,
            ankiStatus = ankiDecks.status,
            ankiSettingsNeeded = ankiSettingsNeeded,
            onAnkiAction = onAnkiAction,
            modifier = modifier
        )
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
        val lensLines = when {
            side != null -> listOf(side.preview.ifBlank { stringResource(R.string.review_no_text_preview) })
            deck != null -> listOf(deck.name)
            ankiDecks.decks.isEmpty() -> listOf(stringResource(R.string.review_no_decks))
            else -> ankiDecks.decks.take(4).map { it.name }
        }
        LensPreview(lensLines, session?.flipped == true && !session.needsReload)

        if (deck == null) {
            Text(stringResource(R.string.review_choose_deck), style = MaterialTheme.typography.headlineSmall)
            if (ankiDecks.decks.isEmpty()) Text(stringResource(R.string.review_no_decks))
            ankiDecks.decks.forEach { item ->
                Surface(
                    onClick = { selectedDeckId = item.id },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(item.name, Modifier.padding(16.dp))
                }
            }
        } else {
            Text(deck.name, style = MaterialTheme.typography.titleMedium)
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
                    if (side != null) {
                        Text(stringResource(if (session.flipped) R.string.review_answer_side else R.string.review_question_side),
                            style = MaterialTheme.typography.labelLarge)
                        CardMarkup(side, Modifier.fillMaxWidth())
                    } else if (session?.message == null) {
                        Text(stringResource(if (session?.busy == true) R.string.review_loading_cards else R.string.review_no_due_cards))
                    }
                }
            }
            session?.message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            if (session != null) {
                if (session.needsReload || (session.card == null && session.message != null)) {
                    Button(onClick = { scope.launch { session.load() } }, enabled = !session.busy) {
                        Text(stringResource(R.string.review_retry_cards))
                    }
                } else if (side != null) {
                    if (!session.flipped) {
                        Button(onClick = session::flip, enabled = !session.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.review_flip))
                        }
                    } else {
                        ReviewRating.entries.chunked(2).forEach { ratings ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ratings.forEach { rating ->
                                    Button(
                                        onClick = {
                                            reviewMedia?.stop()
                                            scope.launch { session.rate(rating) }
                                        },
                                        enabled = !session.busy,
                                        modifier = Modifier.weight(1f)
                                    ) { Text(stringResource(rating.label)) }
                                }
                            }
                        }
                    }
                    if (clips.isNotEmpty() && reviewMedia != null) {
                        if (!reviewMedia.hasFolder()) {
                            Text(stringResource(R.string.review_audio_folder_hint), style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(
                            onClick = { if (reviewMedia.hasFolder()) playAudio() else pickFolder.launch(null) },
                            enabled = !session.busy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.review_audio)) }
                        if (reviewMedia.hasFolder()) {
                            TextButton(onClick = { pickFolder.launch(null) }, enabled = !session.busy) {
                                Text(stringResource(R.string.review_media_folder))
                            }
                        }
                        if (audioError) Text(stringResource(R.string.review_audio_failed), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(
                        onClick = {
                            reviewMedia?.stop()
                            scope.launch { session.skip() }
                        },
                        enabled = !session.busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.review_skip)) }
                }
                if (session.canUndo && !session.needsReload) {
                    TextButton(onClick = session::undoSkip, enabled = !session.busy) {
                        Text(stringResource(R.string.review_undo_skip))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            OutlinedButton(
                onClick = { selectedDeckId = -1L }, enabled = session?.busy != true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.review_decks))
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
private fun SetupScreen(
    onContinue: () -> Unit,
    onHardwareTest: () -> Unit,
    ankiStatus: AnkiDroidAccess.Status,
    ankiSettingsNeeded: Boolean,
    onAnkiAction: () -> Unit,
    modifier: Modifier
) {
    ReviewPage(modifier) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.review_setup_title), style = MaterialTheme.typography.headlineLarge)
        Text(
            stringResource(R.string.review_setup_notice),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val (status, action) = when (ankiStatus) {
                    AnkiDroidAccess.Status.CHECKING -> R.string.review_anki_checking to null
                    AnkiDroidAccess.Status.NOT_INSTALLED -> R.string.review_anki_missing to R.string.review_anki_install
                    AnkiDroidAccess.Status.NEEDS_PERMISSION -> R.string.review_anki_permission to
                        if (ankiSettingsNeeded) R.string.review_anki_settings else R.string.review_anki_grant
                    AnkiDroidAccess.Status.UNAVAILABLE -> R.string.review_anki_unavailable to R.string.review_anki_retry
                    AnkiDroidAccess.Status.READY -> R.string.review_anki_ready to null
                }
                SetupItem(R.string.review_setup_anki, status)
                if (action != null) {
                    if (ankiStatus == AnkiDroidAccess.Status.UNAVAILABLE) {
                        Text(stringResource(R.string.review_anki_retry_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = onAnkiAction) { Text(stringResource(action)) }
                }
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
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth(),
            enabled = ankiStatus == AnkiDroidAccess.Status.READY) {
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
private fun CardMarkup(side: ReviewSide, modifier: Modifier) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val markup = remember(side) { HtmlCompat.fromHtml(side.html, HtmlCompat.FROM_HTML_MODE_COMPACT).trim() }
    if (markup.isNotEmpty()) {
        AndroidView(
            factory = { android.widget.TextView(it).apply { textSize = 22f; gravity = android.view.Gravity.CENTER } },
            modifier = modifier,
            update = { it.text = markup; it.setTextColor(textColor) }
        )
    }
}

@Composable
private fun LensPreview(lines: List<String>, ratingsAvailable: Boolean) {
    val ink = Color(0xFF81F6A2)
    val outline = Color(0xFF2D7E49)
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp).aspectRatio(2f).testTag("lensGrid"),
        color = Color(0xFF061B10),
        contentColor = ink,
        border = BorderStroke(1.dp, outline)
    ) {
        Column(Modifier.fillMaxSize().padding(1.dp)) {
            Row(Modifier.fillMaxWidth().height(28.dp)) {
                LensCell(R.string.review_decks, Modifier.weight(1f).fillMaxHeight(), ink)
                VerticalDivider(color = outline)
                LensCell(R.string.review_sync, Modifier.weight(1f).fillMaxHeight(), ink.copy(alpha = 0.6f))
            }
            HorizontalDivider(color = outline)
            Row(Modifier.fillMaxWidth().weight(1f)) {
                LensRail(R.string.review_audio, R.string.review_undo, ink, outline, -90f)
                VerticalDivider(color = outline)
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    lines.forEach { LensText(it) }
                }
                VerticalDivider(color = outline)
                LensRail(R.string.review_scroll_up, R.string.review_scroll_down, ink, outline, -90f)
            }
            HorizontalDivider(color = outline)
            Row(Modifier.fillMaxWidth().height(28.dp)) {
                ratingLabels.forEachIndexed { index, label ->
                    if (index > 0) VerticalDivider(color = outline)
                    LensCell(label, Modifier.weight(1f).fillMaxHeight(), if (ratingsAvailable) ink else ink.copy(alpha = 0.6f))
                }
            }
        }
    }
}

@Composable
private fun LensText(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun LensRail(@StringRes first: Int, @StringRes second: Int, ink: Color, outline: Color, rotation: Float) {
    Column(Modifier.width(26.dp).fillMaxHeight()) {
        LensCell(first, Modifier.weight(1f).fillMaxWidth(), ink, rotation)
        HorizontalDivider(color = outline)
        LensCell(second, Modifier.weight(1f).fillMaxWidth(), ink, rotation)
    }
}

@Composable
private fun LensCell(@StringRes label: Int, modifier: Modifier, color: Color, rotation: Float = 0f) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val textModifier = if (rotation == 0f) Modifier else Modifier.layout { measurable, constraints ->
            // Measure against the rail's height before rotating into its narrow width.
            val text = measurable.measure(Constraints(maxWidth = constraints.maxHeight, maxHeight = constraints.maxWidth))
            layout(text.height, text.width) {
                text.placeWithLayer((text.height - text.width) / 2, (text.width - text.height) / 2) {
                    rotationZ = rotation
                }
            }
        }
        Text(stringResource(label), textModifier, color = color, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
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
