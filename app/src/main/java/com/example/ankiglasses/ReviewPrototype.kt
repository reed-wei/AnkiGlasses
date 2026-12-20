package com.example.ankiglasses

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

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
    reviewMedia: CardMediaAccess? = null,
    ankiSettingsNeeded: Boolean = false,
    onAnkiAction: () -> Unit = {},
    ankiMediaGranted: Boolean = false,
    mediaSettingsNeeded: Boolean = false,
    onRequestAnkiMedia: (() -> Unit)? = null,
    glassesPanel: @Composable () -> Unit = {},
    onLensPage: (LensPage?) -> Unit = {}
) {
    var started by rememberSaveable { mutableStateOf(false) }
    var selectedDeckId by rememberSaveable { mutableLongStateOf(-1L) }
    var dim by rememberSaveable { mutableStateOf(DimScreen.OFF) }
    var showGlasses by remember { mutableStateOf(false) }
    val readyToReview = ankiDecks.status == AnkiDroidAccess.Status.READY && ankiMediaGranted
    val showingReview = started && readyToReview
    val deck = ankiDecks.decks.firstOrNull { showingReview && it.id == selectedDeckId }
    val session = remember(deck?.id, reviewSource) {
        if (deck != null && reviewSource != null) ReviewSession(reviewSource, deck.id) else null
    }
    val scope = rememberCoroutineScope()
    var audioError by remember(session) { mutableStateOf(false) }
    val cardSide = session?.side
    val disclosure = cardSide?.frontDisclosure
    var frontExpanded by remember(session?.card, session?.flipped) { mutableStateOf(false) }
    val frontLabel = disclosure?.let {
        if (frontExpanded) stringResource(R.string.review_hide_front) else it.label
    }
    val side = if (frontExpanded) disclosure?.expanded ?: cardSide else cardSide
    var mediaRevision by remember { mutableLongStateOf(0L) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, reviewMedia) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (reviewMedia != null && event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) mediaRevision++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (showingReview) {
        val view = LocalView.current
        DisposableEffect(view) {
            val previousKeepScreenOn = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previousKeepScreenOn }
        }
    }
    val cardPreview = remember(cardSide) { cardSide?.let(LensCardPreview::classify) }
    val imageNames = remember(side, cardPreview) {
        val phoneImages = side?.let { org.jsoup.Jsoup.parse(it.html).select("img[src]").mapNotNull { image ->
            localCardImageName(image.attr("src"))
        } }.orEmpty()
        (phoneImages + (cardPreview as? LensCardPreview.Rich)?.images.orEmpty()).distinct().take(6)
    }
    var cardImages by remember(side, mediaRevision, ankiMediaGranted) {
        mutableStateOf<Map<String, android.graphics.Bitmap>?>(if (imageNames.isEmpty()) emptyMap() else null)
    }
    LaunchedEffect(side, mediaRevision, reviewMedia, ankiMediaGranted) {
        if (imageNames.isEmpty() || reviewMedia == null) {
            cardImages = emptyMap()
        } else {
            cardImages = try {
                loadCardImages(imageNames, reviewMedia)
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                android.util.Log.w("LensCardPreview", "Could not read AnkiDroid card images", error)
                emptyMap()
            }
        }
    }
    var scrollOffset by remember(session?.card, cardSide, mediaRevision) { mutableIntStateOf(0) }
    val lensContent = when {
        cardPreview is LensCardPreview.Text -> cardPreview.text.ifBlank { stringResource(R.string.review_no_text_preview) }
        cardPreview == LensCardPreview.Video -> stringResource(R.string.review_lens_video)
        cardPreview == LensCardPreview.Unsupported -> stringResource(R.string.review_lens_unsupported)
        cardPreview is LensCardPreview.Rich -> cardPreview.text
        deck != null -> deck.name
        ankiDecks.decks.isEmpty() -> stringResource(R.string.review_no_decks)
        else -> ankiDecks.decks.take(4).joinToString("\n") { it.name }
    }
    val decksLabel = stringResource(R.string.review_decks)
    val syncLabel = stringResource(R.string.review_sync)
    val ratings = ratingLabels.map { stringResource(it) }
    val visibleLines = LensTextLayout.VISIBLE_LINES
    val bodyLines = remember(lensContent) { LensTextLayout.lines(lensContent) }
    val lastTextOffset = (bodyLines.size - visibleLines).coerceAtLeast(0)
    val pictures = remember(cardPreview, cardImages) {
        (cardPreview as? LensCardPreview.Rich)?.images.orEmpty().mapNotNull { cardImages?.get(it) }
    }
    val textPositions = if (lensContent.isBlank() && pictures.isNotEmpty()) 0 else lastTextOffset + 1
    val lastOffset = (textPositions + pictures.size - 1).coerceAtLeast(0)
    val position = scrollOffset.coerceAtMost(lastOffset)
    val selectedPicture = pictures.getOrNull(position - textPositions)
    var picture by remember(selectedPicture) { mutableStateOf<LensImage?>(null) }
    LaunchedEffect(selectedPicture) {
        if (selectedPicture != null) {
            picture = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                LensImage.cardPicture(selectedPicture)
            }
        }
    }
    val rendering = selectedPicture != null && picture == null
    val firstLine = position.coerceAtMost(lastTextOffset)
    val visibleText = bodyLines.drop(firstLine).take(visibleLines).joinToString("\n")
    val canScrollUp = position > 0
    val canScrollDown = position < lastOffset
    fun scrollCard(direction: Int) {
        scrollOffset = (position + direction).coerceIn(0, lastOffset)
    }
    val undoIcon = remember { LensImage.undoIcon() }
    val page = remember(decksLabel, syncLabel, ratings, visibleText, picture, undoIcon) {
        LensPage.create(decksLabel, syncLabel, ratings, visibleText, picture, undoIcon = undoIcon)
    }
    val readyLabel = stringResource(R.string.review_lens_ready)
    val setupPage = remember(readyLabel) { LensPage.ready(readyLabel) }
    LaunchedEffect(showingReview, setupPage, page, rendering) {
        if (!showingReview) onLensPage(setupPage) else if (!rendering) onLensPage(page)
    }
    DisposableEffect(Unit) { onDispose { onLensPage(null) } }
    LaunchedEffect(session) { session?.load() }
    val playingCard = session?.card
    val playingAnswer = session?.flipped == true
    val clips = if (playingAnswer) playingCard?.answerAudio.orEmpty() else playingCard?.questionAudio.orEmpty()
    val replayClips = if (playingAnswer && playingCard?.replayQuestion == true) playingCard.questionAudio + clips else clips
    fun replayAudio() {
        val media = reviewMedia ?: return
        audioError = false
        scope.launch { media.play(replayClips) { audioError = true } }
    }
    DisposableEffect(session, playingCard, playingAnswer, reviewMedia) {
        onDispose { reviewMedia?.stop() }
    }
    LaunchedEffect(session, playingCard, playingAnswer, reviewMedia) {
        audioError = false
        if (playingCard?.autoplay == true && clips.isNotEmpty()) reviewMedia?.play(clips) { audioError = true }
    }

    BackHandler(enabled = showingReview) {
        if (session?.busy == true) return@BackHandler
        when (dim) {
            DimScreen.CONFIRM -> dim = DimScreen.OFF
            DimScreen.DARK -> dim = DimScreen.EXIT
            DimScreen.EXIT -> dim = DimScreen.DARK
            DimScreen.OFF -> if (deck != null) selectedDeckId = -1L else started = false
        }
    }

    if (!showingReview) {
        SetupScreen(
            onContinue = { started = true },
            onHardwareTest = onHardwareTest,
            ankiStatus = ankiDecks.status,
            ankiSettingsNeeded = ankiSettingsNeeded,
            onAnkiAction = onAnkiAction,
            ankiMediaGranted = ankiMediaGranted,
            mediaSettingsNeeded = mediaSettingsNeeded,
            onRequestAnkiMedia = onRequestAnkiMedia,
            glassesPanel = glassesPanel,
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

    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                deck?.name ?: stringResource(R.string.app_name),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            TextButton(onClick = { showGlasses = true }) { Text(stringResource(R.string.review_glasses)) }
            OutlinedButton(onClick = { dim = DimScreen.CONFIRM }) {
                Text(stringResource(R.string.review_dim))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(0.42f, fill = false), contentAlignment = Alignment.Center) {
            LensPreview(page, if (picture != null) stringResource(R.string.review_lens_image) else visibleText,
                Modifier.widthIn(max = maxHeight * 2))
        }

        if (deck == null) {
            Text(stringResource(R.string.review_choose_deck), style = MaterialTheme.typography.headlineSmall)
            if (ankiDecks.decks.isEmpty()) Text(stringResource(R.string.review_no_decks))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth().weight(1f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                val cardScroll = androidx.compose.runtime.key(playingCard, playingAnswer) { rememberScrollState() }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(cardScroll).testTag("reviewCardBody").padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (session != null && side != null) {
                        Text(stringResource(if (session.flipped) R.string.review_answer_side else R.string.review_question_side),
                            style = MaterialTheme.typography.labelLarge)
                        CardMarkup(side, cardImages.orEmpty(), Modifier.fillMaxWidth())
                        if (imageNames.isNotEmpty() && cardImages != null && cardImages.orEmpty().size < imageNames.size) {
                            Text(stringResource(R.string.review_card_images_missing), style = MaterialTheme.typography.bodySmall)
                        }
                        if (frontLabel != null) {
                            OutlinedButton(onClick = { frontExpanded = !frontExpanded }, enabled = !session.busy) {
                                Text(frontLabel)
                            }
                        }
                        if (audioError) Text(stringResource(R.string.review_audio_failed), color = MaterialTheme.colorScheme.error)
                    } else if (session?.message == null) {
                        Text(stringResource(if (session?.busy == true) R.string.review_loading_cards else R.string.review_no_due_cards))
                    }
                    session?.message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
            }
            if (session != null) {
                if (session.needsReload || (session.card == null && session.message != null)) {
                    Button(onClick = { scope.launch { session.load() } }, enabled = !session.busy) {
                        Text(stringResource(R.string.review_retry_cards))
                    }
                } else if (side != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { scrollCard(-1) }, enabled = canScrollUp && !session.busy,
                            modifier = Modifier.weight(1f)) { Text(stringResource(R.string.review_scroll_up)) }
                        OutlinedButton(onClick = { scrollCard(1) }, enabled = canScrollDown && !session.busy,
                            modifier = Modifier.weight(1f)) { Text(stringResource(R.string.review_scroll_down)) }
                    }
                    if (!session.flipped) {
                        Button(onClick = session::flip, enabled = !session.busy, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.review_flip))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ReviewRating.entries.forEach { rating ->
                                Button(
                                    onClick = {
                                        reviewMedia?.stop()
                                        scope.launch { session.rate(rating) }
                                    },
                                    enabled = !session.busy,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text(stringResource(rating.label)) }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = ::replayAudio, modifier = Modifier.weight(1f),
                    enabled = reviewMedia != null && replayClips.isNotEmpty() && session?.busy != true) {
                    Text(stringResource(R.string.review_audio_replay))
                }
                OutlinedButton(onClick = { selectedDeckId = -1L }, enabled = session?.busy != true,
                    modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.review_decks))
                }
            }
        }
    }

    if (showGlasses) {
        AlertDialog(
            onDismissRequest = { showGlasses = false },
            title = { Text(stringResource(R.string.review_setup_glasses)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { glassesPanel() } },
            confirmButton = { TextButton(onClick = { showGlasses = false }) { Text(stringResource(R.string.review_done)) } }
        )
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
    ankiMediaGranted: Boolean,
    mediaSettingsNeeded: Boolean,
    onRequestAnkiMedia: (() -> Unit)?,
    glassesPanel: @Composable () -> Unit,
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
                SetupItem(R.string.review_setup_media,
                    if (ankiMediaGranted) R.string.review_anki_ready else R.string.review_anki_permission)
                if (!ankiMediaGranted) {
                    Text(stringResource(R.string.review_media_required_hint), style = MaterialTheme.typography.bodySmall)
                    if (onRequestAnkiMedia != null && ankiStatus == AnkiDroidAccess.Status.READY) {
                        AnkiMediaAccessButton(mediaSettingsNeeded, onRequestAnkiMedia)
                    }
                }
                HorizontalDivider()
                SetupItem(R.string.review_setup_controller, R.string.review_optional_status)
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
            Text(stringResource(R.string.review_only_notice), Modifier.fillMaxWidth().padding(16.dp))
        }
        Spacer(Modifier.weight(1f))
        glassesPanel()
        Button(onClick = onContinue, modifier = Modifier.fillMaxWidth(),
            enabled = ankiStatus == AnkiDroidAccess.Status.READY && ankiMediaGranted) {
            Text(stringResource(R.string.review_continue))
        }

        TextButton(onClick = onHardwareTest, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_hardware_test))
        }
    }
}

@Composable
private fun AnkiMediaAccessButton(settingsNeeded: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) {
        Text(stringResource(if (settingsNeeded) R.string.review_anki_settings else R.string.review_grant_anki_media))
    }
}

@Composable
private fun LensPreview(page: LensPage, label: String, modifier: Modifier = Modifier) {
    val ink = Color(0xFF81F6A2)
    val line = Color(0xFF2D7E49)
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(2f).testTag("lensGrid")
        .semantics { contentDescription = label }
        .background(Color.Black)) {
        val scale = maxWidth / LensPage.WIDTH
        val cells = remember(page) { page.previewCells }
        cells.forEachIndexed { index, cell ->
            val isCenter = index == cells.lastIndex
            Surface(
                modifier = Modifier.offset(x = scale * cell.x, y = scale * cell.y)
                    .size(scale * cell.width, scale * cell.height).testTag("lensCell$index"),
                color = Color.Black,
                border = BorderStroke(1.dp, line)
            ) {
                Box(Modifier.padding(2.dp), contentAlignment = if (isCenter) Alignment.TopCenter else Alignment.Center) {
                    Text(cell.text, color = ink, fontSize = with(LocalDensity.current) { (scale * 22).toSp() },
                        lineHeight = with(LocalDensity.current) { (scale * 27).toSp() },
                        textAlign = TextAlign.Center,
                        maxLines = if (isCenter) 7 else 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }
        for (slot in LensImageSlot.entries) {
            val image = page.image(slot) ?: continue
            Image(image.preview.asImageBitmap(),
                contentDescription = if (slot == LensImageSlot.UNDO) stringResource(R.string.review_undo) else null,
                modifier = Modifier.offset(x = scale * slot.x, y = scale * slot.y)
                    .size(scale * image.preview.width, scale * image.preview.height))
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
private fun CardMarkup(side: ReviewSide, images: Map<String, android.graphics.Bitmap>, modifier: Modifier) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val context = LocalContext.current
    val maxWidth = with(LocalDensity.current) { 210.dp.roundToPx() }
    val markup = remember(side, images, maxWidth) {
        HtmlCompat.fromHtml(side.html, HtmlCompat.FROM_HTML_MODE_COMPACT, { src ->
            images[localCardImageName(src.orEmpty())]?.let { bitmap ->
                android.graphics.drawable.BitmapDrawable(context.resources, bitmap).apply {
                    val width = minOf(bitmap.width, maxWidth)
                    setBounds(0, 0, width, (bitmap.height * width / bitmap.width).coerceAtLeast(1))
                }
            }
        }, null).trim()
    }
    if (markup.isNotEmpty()) {
        AndroidView(
            factory = { android.widget.TextView(it).apply { textSize = 22f; gravity = android.view.Gravity.CENTER } },
            modifier = modifier,
            update = { it.text = markup; it.setTextColor(textColor) }
        )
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
