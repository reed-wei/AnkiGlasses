package com.example.ankiglasses

import androidx.activity.compose.BackHandler
import androidx.lifecycle.repeatOnLifecycle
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.HtmlCompat
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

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
    onLensPage: (LensPage?) -> Unit = {},
    onDeckListShown: () -> Unit = {},
    onBrightness: (Int?, Int?, (Int?) -> Unit) -> Unit = { _, _, result -> result(null) },
    onSync: () -> Boolean = { false },
    configuration: ReviewConfiguration? = null,
    onConfigurationClosed: () -> Unit = {},
    glassesBattery: Int? = null,
    ringBattery: Int? = null,
    onRingTest: (() -> Unit)? = null,
    setControllerSignalHandler: (((ControllerSignal) -> Boolean)?) -> Unit = {},
    setInputCapture: (((ControllerSignal) -> Unit)?) -> Unit = {}
) {
    val context = LocalContext.current
    val config = configuration ?: remember(context) { ReviewConfiguration(context) }
    val layouts = remember(context) { LensControlLayout.load(context.resources) }
    var showConfiguration by remember { mutableStateOf(false) }
    var started by rememberSaveable { mutableStateOf(false) }
    var selectedDeckId by rememberSaveable { mutableLongStateOf(-1L) }
    var dim by rememberSaveable { mutableStateOf(DimScreen.OFF) }
    var showGlasses by remember { mutableStateOf(false) }
    var syncNotice by remember { mutableStateOf<Int?>(null) }
    val readyToReview = ankiDecks.status == AnkiDroidAccess.Status.READY && ankiMediaGranted
    val showingReview = started && readyToReview
    var syncDeck by remember { mutableStateOf<AnkiDroidAccess.Deck?>(null) }
    var syncSession by remember(reviewSource) { mutableStateOf<Pair<Long, ReviewSession>?>(null) }
    val deck = if (showingReview) {
        ankiDecks.decks.firstOrNull { it.id == selectedDeckId }
            ?: syncDeck?.takeIf { it.id == selectedDeckId }
    } else null
    val showingDeckList = showingReview && selectedDeckId == -1L
    LaunchedEffect(showingDeckList) { if (showingDeckList) onDeckListShown() }
    val initialSession = remember(deck?.id, reviewSource) {
        if (deck != null && reviewSource != null) ReviewSession(reviewSource, deck.id) else null
    }
    val session = syncSession?.takeIf { it.first == deck?.id }?.second ?: initialSession
    LaunchedEffect(selectedDeckId) {
        if (syncSession?.first != selectedDeckId) {
            syncSession = null
            syncDeck = null
        }
    }
    val playingAnswer = session?.flipped == true
    var zoom by remember(session, session?.card, playingAnswer) { mutableStateOf<LensZoom?>(null) }
    var zoomFocus by remember { mutableIntStateOf(0) }
    val controls = when {
        deck == null -> LensControls.DECK
        playingAnswer -> LensControls.REVIEW
        else -> LensControls.REVIEW_FRONT
    }
    val controlLayout = config.layout(controls, layouts.getValue(controls))
    var focusSlot by remember(controlLayout, controls, showingReview, config.rememberFocus) {
        mutableStateOf(config.initialSlot(controls, controlLayout))
    }
    fun selectSlot(slot: Int?) {
        focusSlot = slot
        if (slot != null) config.saveSlot(controls, slot)
    }
    fun slide(forward: Boolean) {
        val direction = if (forward != config.clockwise) 1 else -1
        if (zoom != null) {
            zoomFocus = Math.floorMod(zoomFocus + direction, ZoomAction.entries.size)
            return
        }
        selectSlot(controlLayout.moveSlot(focusSlot, direction))
    }
    fun changeBrightness(level: Int? = null, delta: Int? = null, onFinished: () -> Unit = {}) {
        onBrightness(level, delta) { confirmed ->
            if (confirmed != null) config.brightness(confirmed)
            else android.widget.Toast.makeText(context, R.string.config_brightness_failed,
                android.widget.Toast.LENGTH_SHORT).show()
            onFinished()
        }
    }
    var deckIndex by rememberSaveable { mutableIntStateOf(0) }
    val highlightedDeck = deckIndex.coerceAtMost(ankiDecks.decks.lastIndex.coerceAtLeast(0))
    val deckListScroll = rememberScrollState()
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
    var liveCounts by remember(session) { mutableStateOf(deck?.counts) }
    val reviewBusy = session?.busy == true
    LaunchedEffect(session, reviewBusy, session?.countsRevision, lifecycle) {
        if (session != null && !reviewBusy) {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                while (true) {
                    liveCounts = session.readDeckCounts()
                    kotlinx.coroutines.delay(15_000)
                }
            }
        }
    }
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
    val buttonSize = config.size
    val bodyWidth = LensPage.textWidth(buttonSize)
    val countLabels = listOf(stringResource(R.string.deck_count_new),
        stringResource(R.string.deck_count_learn), stringResource(R.string.deck_count_due))
    val deckHeaders = listOf(stringResource(R.string.deck_column_name)) + countLabels
    val deckRows = if (deck == null && ankiDecks.decks.isNotEmpty())
        ankiDecks.decks.lensDeckRows(highlightedDeck) else null
    val lensContent = when {
        cardPreview is LensCardPreview.Text -> cardPreview.text.ifBlank { stringResource(R.string.review_no_text_preview) }
        cardPreview == LensCardPreview.Video -> stringResource(R.string.review_lens_video)
        cardPreview == LensCardPreview.Unsupported -> stringResource(R.string.review_lens_unsupported)
        cardPreview is LensCardPreview.Rich -> cardPreview.text
        deck != null -> deck.name
        ankiDecks.decks.isEmpty() -> stringResource(R.string.review_no_decks)
        else -> ""
    }
    val ratings = ratingLabels.mapIndexed { index, label ->
        val name = stringResource(label)
        session?.card?.nextReviewTimes?.getOrNull(index)?.takeIf { playingAnswer && it.isNotBlank() }
            ?.let { "$name $it" } ?: name
    }
    val visibleLines = LensPage.CARD_LINES
    val bodyLines = remember(lensContent, bodyWidth) { LensTextLayout.lines(lensContent, bodyWidth) }
    val lastTextOffset = (bodyLines.size - visibleLines).coerceAtLeast(0)
    val pictures = remember(cardPreview, cardImages) {
        (cardPreview as? LensCardPreview.Rich)?.images.orEmpty().mapNotNull { cardImages?.get(it) }
    }
    LaunchedEffect(pictures) {
        zoom = zoom?.copy(pictures = pictures)?.apply(ZoomAction.BACK)
    }
    val textPositions = if (lensContent.isBlank() && pictures.isNotEmpty()) 0 else lastTextOffset + 1
    val lastOffset = (textPositions + pictures.size - 1).coerceAtLeast(0)
    val position = scrollOffset.coerceAtMost(lastOffset)
    val selectedPicture = pictures.getOrNull(position - textPositions)
    var cardTiles by remember(selectedPicture) { mutableStateOf<Pair<LensImage, LensImage>?>(null) }
    LaunchedEffect(selectedPicture) {
        if (selectedPicture != null) {
            cardTiles = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                LensImage.cardPictureTiles(selectedPicture)
            }
        }
    }
    val picture = cardTiles?.first
    val rendering = selectedPicture != null && cardTiles == null
    val firstLine = position.coerceAtMost(lastTextOffset)
    val visibleText = bodyLines.drop(firstLine).take(visibleLines).joinToString("\n")
    val canScrollUp = position > 0
    val canScrollDown = position < lastOffset
    fun scrollCard(direction: Int) {
        scrollOffset = (position + direction).coerceIn(0, lastOffset)
    }
    var statusSample by remember { mutableStateOf<Pair<Long, Int?>>(0L to null) }
    LaunchedEffect(showingReview) {
        while (showingReview) {
            val now = System.currentTimeMillis()
            val battery = context.getSystemService(android.os.BatteryManager::class.java)
                ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            statusSample = now to battery
            kotlinx.coroutines.delay(60_000L - now % 60_000L)
        }
    }
    val time = if (statusSample.first == 0L) "" else remember(statusSample.first, context) {
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(statusSample.first))
    }
    val syncText = syncNotice?.let { stringResource(it) }
    val phoneBattery = statusSample.second?.toString() ?: "--"
    val lensBattery = glassesBattery?.toString() ?: "--"
    val ringLevel = ringBattery?.toString() ?: "--"
    val batteryText = stringResource(R.string.lens_status_battery, phoneBattery, lensBattery, ringLevel)
    val compactBattery = "$phoneBattery/$lensBattery/$ringLevel"
    val statusText = syncText ?: if (deck == null) "$time\n$batteryText" else {
        val compactTime = remember(statusSample.first) {
            if (statusSample.first == 0L) "" else java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT)
                .format(java.util.Date(statusSample.first))
        }
        val counts = liveCounts?.let { listOf(it.new.toString(), it.learn.toString(), it.due.toString()) }
            ?: List(3) { "--" }
        val labeledCounts = stringResource(R.string.lens_review_counts, counts[0], counts[1], counts[2])
        val width = buttonSize.panelWidth - 8
        val firstRow = "$compactTime $batteryText".trim().takeIf { LensTextLayout.width(it) <= width }
            ?: "$compactTime $compactBattery".trim()
        val secondRow = labeledCounts.takeIf { LensTextLayout.width(it) <= width } ?: counts.joinToString("/")
        "$firstRow\n$secondRow"
    }
    val labels = LensControl.entries.associateWith {
        when {
            it in LensControl.AGAIN..LensControl.EASY -> ratings[it.ordinal - LensControl.AGAIN.ordinal]
            deck == null && it == LensControl.UP -> stringResource(R.string.deck_move_up)
            deck == null && it == LensControl.DOWN -> stringResource(R.string.deck_move_down)
            it == LensControl.UP || it == LensControl.DOWN -> stringResource(it.title)
            else -> stringResource(it.short)
        }
    }
    val layout = remember(visibleText, cardTiles, focusSlot, controlLayout, buttonSize, labels,
        deckHeaders, deckRows) {
        LensPage.create(controlLayout, buttonSize, visibleText, "", picture, focusSlot, labels,
            pictureBottom = cardTiles?.second).let { page ->
            if (deckRows == null) page else page.withDeckTable(deckHeaders, deckRows)
        }
    }
    val focusedCell = layout.previewCells.getOrNull(layout.focusedPreviewIndex)
    val tiles = layout.buttonTileBounds().mapValues { (slot, bounds) ->
        androidx.compose.runtime.key(slot) {
            val buttons = layout.buttonsIn(bounds)
            val active = focusedCell?.takeIf { it in buttons }
            remember(bounds, buttons, active, buttonSize) {
                LensImage.buttonTile(bounds, buttons, active, buttonSize)
            }
        }
    }
    val reviewPage = remember(layout, tiles, statusText) {
        layout.copy(buttonTiles = tiles).withStatus(statusText)
    }
    val zoomLabels = ZoomAction.entries.map { stringResource(it.label) }
    val zoomPage = zoom?.let { snapshot ->
        val zoomTiles = LensZoom.bounds.mapValues { (slot, bounds) ->
            androidx.compose.runtime.key(slot) {
                val focusIndex = zoomFocus.takeIf { bounds.x == 0 &&
                    it * LensPage.HEIGHT / ZoomAction.entries.size < bounds.y + bounds.height &&
                    (it + 1) * LensPage.HEIGHT / ZoomAction.entries.size > bounds.y }
                remember(snapshot, bounds, zoomLabels, focusIndex) {
                    snapshot.tile(bounds, zoomLabels, focusIndex)
                }
            }
        }
        remember(zoomTiles) { LensPage(listOf(LensZoom.capture), null, emptyList(), buttonTiles = zoomTiles) }
    }
    val page = zoomPage ?: reviewPage
    fun enterZoom() {
        if (session?.card == null || session.busy || rendering) return
        zoomFocus = 0
        zoom = LensZoom.open(LensPage.cardWidth(buttonSize), if (textPositions == 0) emptyList() else bodyLines,
            pictures, firstLine, (position - textPositions).takeIf { selectedPicture != null })
    }
    if (showConfiguration) {
        LaunchedEffect(Unit) { onBrightness(null, null) { it?.let(config::brightness) } }
        ConfigurationDialog(config, layouts, { level, finished -> changeBrightness(level = level, onFinished = finished) },
            setInputCapture = setInputCapture) {
            showConfiguration = false
            onConfigurationClosed()
        }
    }
    val readyLabel = stringResource(R.string.review_lens_ready)
    val setupPage = remember(readyLabel) { LensPage.ready(readyLabel) }
    LaunchedEffect(showingReview, setupPage, page, rendering) {
        if (!showingReview) onLensPage(setupPage) else if (!rendering || zoomPage != null) onLensPage(page)
    }
    DisposableEffect(Unit) { onDispose { onLensPage(null) } }
    LaunchedEffect(session) { session?.load() }
    val playingCard = session?.card
    val clips = if (playingAnswer) playingCard?.answerAudio.orEmpty() else playingCard?.questionAudio.orEmpty()
    val replayClips = if (playingAnswer && playingCard?.replayQuestion == true) playingCard.questionAudio + clips else clips
    fun replayAudio() {
        val media = reviewMedia ?: return
        if (replayClips.isEmpty()) return
        audioError = false
        scope.launch { media.play(replayClips) { audioError = true } }
    }
    fun rateCard(rating: ReviewRating) {
        if (syncNotice != null) return
        val current = session ?: return
        reviewMedia?.stop()
        scope.launch { current.rate(rating) }
    }
    fun activateZoom(action: ZoomAction) {
        val snapshot = zoom ?: return
        zoom = if (action == ZoomAction.BACK) null else snapshot.apply(action)
    }

    fun executeControl(focused: LensControl) {
        if (session?.busy == true || syncNotice != null) return
        if (!controls.allows(focused) || (deck != null && session == null)) return
        when (focused) {
            LensControl.BRIGHTNESS_UP -> changeBrightness(delta = 10)
            LensControl.BRIGHTNESS_DOWN -> changeBrightness(delta = -10)
            LensControl.VOLUME_UP, LensControl.VOLUME_DOWN -> {
                val audio = context.getSystemService(android.media.AudioManager::class.java)
                audio?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                    if (focused == LensControl.VOLUME_UP) android.media.AudioManager.ADJUST_RAISE
                    else android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            }
            LensControl.UP, LensControl.DOWN -> {
                val direction = if (focused == LensControl.UP) -1 else 1
                if (deck == null) {
                    if (ankiDecks.decks.isNotEmpty()) {
                        deckIndex = Math.floorMod(highlightedDeck + direction, ankiDecks.decks.size)
                    }
                } else scrollCard(direction)
            }
            LensControl.SELECT -> ankiDecks.decks.getOrNull(highlightedDeck)?.let { selectedDeckId = it.id }
            LensControl.DECKS -> selectedDeckId = -1L
            LensControl.REPLAY -> replayAudio()
            LensControl.FLIP -> session?.flip()
            LensControl.AGAIN, LensControl.HARD, LensControl.GOOD, LensControl.EASY -> {
                if (playingAnswer) rateCard(ReviewRating.entries[focused.ordinal - LensControl.AGAIN.ordinal])
            }
            LensControl.SYNC -> if (syncNotice == null) {
                val requestedDeck = selectedDeckId
                syncNotice = R.string.review_sync_requesting
                scope.launch {
                    try {
                        kotlinx.coroutines.delay(350)
                        val sent = onSync()
                        syncNotice = if (sent) R.string.review_sync_requested else R.string.review_sync_request_failed
                        kotlinx.coroutines.delay(1_000)
                        if (sent && selectedDeckId == requestedDeck && started) {
                            if (session == null) {
                                onDeckListShown()
                            } else {
                                reviewMedia?.stop()
                                session.refreshAfterSync { target ->
                                    syncDeck = target
                                    syncSession = target.id to session
                                    selectedDeckId = target.id
                                }
                                liveCounts = session.readDeckCounts()
                                scrollOffset = 0
                                if (session.message != null) {
                                    syncNotice = R.string.review_sync_refresh_failed
                                    kotlinx.coroutines.delay(1_000)
                                }
                            }
                        }
                    } finally {
                        syncNotice = null
                    }
                }
            }
            LensControl.ZOOM -> enterZoom()
            LensControl.UNDO -> session?.let { current ->
                reviewMedia?.stop()
                scope.launch { current.undo() }
            }
        }
    }
    fun activateFocused() {
        if (zoom != null) activateZoom(ZoomAction.entries[zoomFocus])
        else focusSlot?.let(controlLayout.visual::getOrNull)?.let(::executeControl)
    }
    val controllerHandler = androidx.compose.runtime.rememberUpdatedState<(ControllerSignal) -> Boolean> { signal ->
        val inputPage = when {
            zoom != null -> ControllerPage.ZOOM
            deck == null -> ControllerPage.DECKS
            session?.flipped == true -> ControllerPage.ANSWER
            else -> ControllerPage.QUESTION
        }
        val action = config.controllerBindings(inputPage)[signal]
        if (action == null || !showingReview || showConfiguration || showGlasses || dim != DimScreen.OFF) {
            false
        } else {
            if (session?.busy != true && syncNotice == null) {
                when (action) {
                    NavigationAction.BACKWARD -> slide(false)
                    NavigationAction.FORWARD -> slide(true)
                    NavigationAction.SELECT -> activateFocused()
                    is LensControl -> if (zoom == null) {
                        if (focusSlot?.let(controlLayout.visual::getOrNull) != action) {
                            controlLayout.visual.indexOf(action).takeIf { it >= 0 }?.let(::selectSlot)
                        }
                        executeControl(action)
                    }
                    is ZoomAction -> {
                        zoomFocus = action.ordinal
                        activateZoom(action)
                    }
                }
            }
            true
        }
    }
    DisposableEffect(Unit) {
        setControllerSignalHandler { controllerHandler.value(it) }
        onDispose { setControllerSignalHandler(null) }
    }
    DisposableEffect(session, playingCard, playingAnswer, reviewMedia) {
        onDispose { reviewMedia?.stop() }
    }
    LaunchedEffect(session, playingCard, playingAnswer, reviewMedia) {
        audioError = false
        if (playingCard?.autoplay == true && clips.isNotEmpty()) reviewMedia?.play(clips) { audioError = true }
    }

    BackHandler(enabled = showingReview) {
        if (session?.busy == true || (session != null && syncNotice != null)) return@BackHandler
        when (dim) {
            DimScreen.CONFIRM -> dim = DimScreen.OFF
            DimScreen.DARK -> dim = DimScreen.EXIT
            DimScreen.EXIT -> dim = DimScreen.DARK
            DimScreen.OFF -> when {
                zoom != null -> zoom = null
                deck != null -> selectedDeckId = -1L
                else -> started = false
            }
        }
    }

    if (!showingReview) {
        SetupScreen(
            onContinue = { started = true },
            onConfiguration = { showConfiguration = true },
            onHardwareTest = onHardwareTest,
            onRingTest = onRingTest,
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
            TextButton(onClick = { showConfiguration = true }) { Text(stringResource(R.string.review_configuration_short)) }
            OutlinedButton(onClick = { dim = DimScreen.CONFIRM }) {
                Text(stringResource(R.string.review_dim))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(0.42f, fill = false), contentAlignment = Alignment.Center) {
            LensPreview(page, if (deckRows != null) (listOf(deckHeaders) + deckRows)
                .joinToString("\n") { it.joinToString(" / ") }
                else if (zoomPage != null) stringResource(R.string.review_zoom)
                else if (picture != null) stringResource(R.string.review_lens_image) else visibleText,
                Modifier.widthIn(max = maxHeight * 2), buttonSize)
        }

        if (zoomPage != null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                ZoomAction.entries.forEachIndexed { index, action ->
                    OutlinedButton(onClick = {
                        zoomFocus = index
                        activateFocused()
                    }, modifier = Modifier.fillMaxWidth()) { Text(zoomLabels[index]) }
                }
            }
        } else if (deck == null) {
            Text(stringResource(R.string.review_choose_deck), style = MaterialTheme.typography.headlineSmall)
            if (ankiDecks.decks.isEmpty()) Text(stringResource(R.string.review_no_decks))
            else DeckCountsRow(countLabels, name = deckHeaders.first(), header = true)
            Column(Modifier.weight(1f).verticalScroll(deckListScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ankiDecks.decks.forEachIndexed { index, item ->
                    val requester = remember(item.id) { BringIntoViewRequester() }
                    LaunchedEffect(requester, index == highlightedDeck) {
                        if (index == highlightedDeck) requester.bringIntoView()
                    }
                    Surface(
                        onClick = { deckIndex = index; selectedDeckId = item.id },
                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(requester),
                        shape = RoundedCornerShape(16.dp),
                        color = if (highlightedDeck == index) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        DeckCountsRow(item.countValues(), name = item.name)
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
                    Button(onClick = { scope.launch { session.load() } }, enabled = !session.busy && syncNotice == null) {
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
                        Button(onClick = session::flip, enabled = !session.busy && syncNotice == null,
                            modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.review_flip))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            ReviewRating.entries.forEach { rating ->
                                Button(
                                    onClick = { rateCard(rating) },
                                    enabled = !session.busy && syncNotice == null,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text(ratings[rating.ordinal], textAlign = TextAlign.Center) }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = ::enterZoom, modifier = Modifier.weight(1f),
                    enabled = session?.card != null && session.busy == false && !rendering) {
                    Text(stringResource(R.string.review_zoom))
                }
                OutlinedButton(onClick = ::replayAudio, modifier = Modifier.weight(1f),
                    enabled = reviewMedia != null && replayClips.isNotEmpty() && session?.busy != true) {
                    Text(stringResource(R.string.review_audio_replay))
                }
                OutlinedButton(onClick = { selectedDeckId = -1L }, enabled = session?.busy != true && syncNotice == null,
                    modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.review_decks))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((label, action) in listOf(
                R.string.review_ring_slide_backward to { slide(false) },
                R.string.review_ring_select to { activateFocused() },
                R.string.review_ring_slide_forward to { slide(true) }
            )) {
                OutlinedButton(onClick = action, modifier = Modifier.weight(1f),
                    enabled = session?.busy != true, contentPadding = PaddingValues(horizontal = 2.dp)) {
                    Text(stringResource(label), fontSize = (buttonSize.font * 0.6f).sp, maxLines = 2,
                        textAlign = TextAlign.Center)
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
    onConfiguration: () -> Unit,
    onHardwareTest: () -> Unit,
    onRingTest: (() -> Unit)?,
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
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.review_only_notice))
                Text(stringResource(R.string.review_shared_undo_notice))
            }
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
        if (onRingTest != null) {
            TextButton(onClick = onRingTest, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ring_test))
            }
        }
        TextButton(onClick = onConfiguration, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.review_configuration))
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
private fun LensPreview(page: LensPage, label: String, modifier: Modifier = Modifier,
                        buttonSize: LensButtonSize = LensButtonSize.MEDIUM) {
    val ink = Color(0xFF81F6A2)
    val line = Color(0xFF2D7E49)
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(2f).testTag("lensGrid")
        .semantics { contentDescription = label }
        .background(Color.Black)) {
        val scale = maxWidth / LensPage.WIDTH
        val density = LocalDensity.current
        val pixelWidth = with(density) { maxWidth.roundToPx() }
        fun edge(position: Int) = (position.toDouble() * pixelWidth / LensPage.WIDTH).roundToInt()
        fun bounds(x: Int, y: Int, width: Int, height: Int): Modifier = with(density) {
            Modifier.offset { IntOffset(edge(x), edge(y)) }.size(
                (edge(x + width) - edge(x)).toDp(),
                (edge(y + height) - edge(y)).toDp()
            )
        }
        val cells = remember(page) { page.previewCells }
        cells.forEachIndexed { index, cell ->
            val isDeckColumn = page.hasDeckTable && index > page.controlCells.size
            val isCenter = !isDeckColumn && index == cells.lastIndex
            val isStatus = page.cells.size > 1 && index == page.controlCells.size
            Surface(
                modifier = bounds(cell.x, cell.y, cell.width, cell.height).testTag("lensCell$index"),
                color = if (isDeckColumn && index > page.controlCells.size + 1) Color.Transparent else Color.Black,
                shape = RoundedCornerShape(scale * cell.borderRadius),
                border = if (cell.borderWidth > 0) BorderStroke(scale * cell.borderWidth, line) else null
            ) {
                Box(Modifier.padding(2.dp), contentAlignment = when {
                    isDeckColumn -> Alignment.TopStart
                    isCenter || isStatus -> Alignment.TopCenter
                    else -> Alignment.Center
                }) {
                    Text(cell.text, color = ink, fontSize = with(LocalDensity.current) {
                        (scale * if (isCenter || isDeckColumn) 22 else buttonSize.font).toSp()
                    },
                        lineHeight = with(LocalDensity.current) { (scale * 27).toSp() },
                        textAlign = if (isDeckColumn) TextAlign.Start else TextAlign.Center,
                        maxLines = if (isCenter || isDeckColumn) LensPage.CARD_LINES else if (isStatus) 2 else 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }

            }
        }
        for (slot in LensImageSlot.entries) {
            val image = page.image(slot) ?: continue
            val x = page.imageX(slot)
            val y = page.imageY(slot)
            Image(image.preview.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = bounds(x, y, image.preview.width, image.preview.height)
                    .testTag("lensImage${slot.name}"))
        }
    }
}

private fun AnkiDroidAccess.Deck.countValues(): List<String> =
    counts?.let { listOf(it.new.toString(), it.learn.toString(), it.due.toString()) }
        ?: listOf("—", "—", "—")

@Composable
private fun DeckCountsRow(values: List<String>, name: String, header: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (header) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name.lines().joinToString(" "), Modifier.weight(1.6f), maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        values.forEach { value ->
            Text(value, Modifier.weight(1f), textAlign = TextAlign.End,
                style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun List<AnkiDroidAccess.Deck>.lensDeckRows(focus: Int): List<List<String>> {
    val visibleDecks = LensPage.CARD_LINES - 1
    val start = (focus - visibleDecks + 1).coerceAtLeast(0)
    return drop(start).take(visibleDecks).mapIndexed { index, deck ->
        val name = (if (start + index == focus) "▶ " else "") + deck.name.replace('\n', ' ').replace('\r', ' ')
        listOf(name) + deck.countValues()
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
