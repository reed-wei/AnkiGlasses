package com.example.ankiglasses

import android.database.MatrixCursor
import android.view.View
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.pressBack
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewPrototypeTest {
    @Test
    fun cardImageCanBeClearedOnceWithoutChangingThePageGeometry() {
        val source = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        val picture = try { LensImage.cardPicture(source) } finally { source.recycle() }
        try {
            val layout = LensControlLayout(LensControls.REVIEW.columns)
            val text = LensPage.create(layout, LensButtonSize.MEDIUM, "Card", "")
            val image = LensPage.create(layout, LensButtonSize.MEDIUM, "Card", "", picture)
            val slot = LensImageSlot.CARD
            assertEquals(text.imageGeometry(slot), image.imageGeometry(slot))
            assertNull(text.imageToSend(slot, null))
            assertSame(picture, image.imageToSend(slot, null))
            val clear = checkNotNull(text.imageToSend(slot, picture))
            assertSame(LensImage.blankCard, clear)
            assertEquals(288, clear.preview.width)
            assertEquals(144, clear.preview.height)
            assertEquals(android.graphics.Color.BLACK, clear.preview.getPixel(144, 72))
            assertNull(text.imageToSend(slot, clear))
        } finally {
            picture.preview.recycle()
        }
    }

    @get:Rule val compose = createComposeRule()

    @Test
    fun exitRunsOnEveryReviewPageEvenWhenHiddenFromTheDefaultAnswerLayout() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "exit_control_test").apply {
            restoreLayouts()
            rememberFocus(false)
        }
        val signal = ControllerSignal("r1:0")
        for (page in listOf(ControllerPage.DECKS, ControllerPage.QUESTION, ControllerPage.ANSWER)) {
            config.bind(page, signal, LensControl.EXIT)
        }
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        var exits = 0
        var handler: ((ControllerSignal) -> Boolean)? = null
        var lensPage: LensPage? = null
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(onExitApp = { exits++ }, ankiDecks = decks,
                    ankiMediaGranted = true, reviewSource = FakeReviewSource(), configuration = config,
                    onLensPage = { lensPage = it }, setControllerSignalHandler = { handler = it })
            }
        }
        fun assertExit(count: Int) = compose.runOnIdle {
            assertTrue(checkNotNull(lensPage).textControls)
            assertTrue(checkNotNull(handler)(signal))
            assertEquals(count, exits)
        }
        click("Continue to decks")
        assertExit(1)
        click("Physics")
        compose.onNodeWithText("Question").assertIsDisplayed()
        assertExit(2)
        click("Flip card")
        compose.onNodeWithText("Answer").assertIsDisplayed()
        assertExit(3)
    }

    @Test
    fun emptyDeckStaysInDeckListAndFinishingTheLastCardReturnsToIt() {
        val source = FakeReviewSource(cardCount = 1, emptyDeckId = 2)
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(
            AnkiDroidAccess.Deck(1, "Physics"), AnkiDroidAccess.Deck(2, "Empty")
        ))
        val pages = mutableListOf<LensPage>()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = true,
                    reviewSource = source, onLensPage = { it?.let(pages::add) })
            }
        }
        click("Continue to decks")
        click("Empty")
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val notice = context.getString(R.string.review_deck_empty)
        compose.waitUntil(4_000) { pages.lastOrNull()?.let { it.hasDeckTable && it.cells.first().text.trim() == notice } == true }
        compose.onNodeWithText("Choose a deck").assertIsDisplayed()
        click("Physics")
        click("Flip card")
        click("Good")
        compose.onNodeWithText("Choose a deck").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(pages.last().hasDeckTable)
            assertEquals(listOf("select:2", "next:2", "select:1", "next:1", "rate", "next:1"), source.operations)
        }
    }

    @Test
    fun reviewHeaderShowsGlassesStateAndOpensSettingsFromTheSidePanel() {
        val connected = androidx.compose.runtime.mutableStateOf(false)
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY)
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = "text_controls_settings_test"
        context.deleteSharedPreferences(preferences)
        val config = ReviewConfiguration(context, preferences)
        var handler: ((ControllerSignal) -> Boolean)? = null
        var page: LensPage? = null
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = true,
                    glassesConnected = connected.value, configuration = config, onLensPage = { page = it },
                    setControllerSignalHandler = { handler = it })
            }
        }
        click("Continue to decks")
        compose.onNodeWithText("Glasses Off").assertIsDisplayed()
        click("Glasses Off")
        compose.onNodeWithText("Even G2 connection").assertIsDisplayed()
        pressBack()
        compose.runOnIdle { connected.value = true }
        compose.onNodeWithText("Glasses On").assertIsDisplayed()
        compose.onNodeWithText("Settings").assertDoesNotExist()

        compose.onNode(hasText("AnkiGlasses") and hasClickAction()).performClick()
        compose.onNodeWithText("Settings").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("Settings").assertDoesNotExist()
        compose.onNode(hasText("AnkiGlasses") and hasClickAction()).performClick()
        click("Settings")
        compose.onNodeWithText("Configuration").assertIsDisplayed()
        compose.onNodeWithTag("lensGrid").assertDoesNotExist()
        compose.onNodeWithTag("setting_${R.string.config_auto_open_decks}").performScrollTo().assertIsDisplayed()
        val developer = compose.onNodeWithTag("setting_${R.string.config_developer_mode}")
        val textMode = compose.onNodeWithText("G2 text container mode")
        textMode.assertDoesNotExist()
        compose.onNodeWithText("Button size").assertDoesNotExist()
        developer.performScrollTo().performClick()
        textMode.assertDoesNotExist()
        click("Done")
        compose.onNodeWithTag("lensGrid").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(checkNotNull(page).textControls)
            assertEquals(160, checkNotNull(page).cells.last().width)
            assertTrue(ReviewConfiguration(context, preferences).developerMode)
        }
        ring(handler, 2)
        compose.runOnIdle { assertTrue(checkNotNull(page).cells.last().text.startsWith("▶ ")) }
        compose.onNodeWithText("▶ Select").assertIsDisplayed()
        val controlLayouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("▶ Select").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult
        ) { it(controlLayouts) }
        val controlLayout = controlLayouts.single()
        assertEquals(1, controlLayout.lineCount)
        assertFalse(controlLayout.isLineEllipsized(0))
        assertTrue(controlLayout.getLineBottom(0) <= controlLayout.size.height)
        assertTrue(controlLayout.getLineRight(0) <= controlLayout.size.width)
        repeat(8) { ring(handler, 2) }
        compose.runOnIdle { assertEquals("▶ Exit", checkNotNull(page).cells.last().text.lines().last()) }
        compose.onNodeWithText("▶ Exit").assertIsDisplayed()

        click("AnkiGlasses")
        click("Settings")
        developer.performScrollTo().performClick()
        textMode.assertDoesNotExist()
        pressBack()
        compose.onNodeWithTag("lensGrid").assertIsDisplayed()
        compose.runOnIdle { assertTrue(checkNotNull(page).textControls) }
    }

    @Test
    fun keepsScreenOnInReviewButNotOnSetup() {
        lateinit var hostView: View
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY)
        compose.setContent {
            val view = LocalView.current
            SideEffect { hostView = view }
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = true)
            }
        }
        compose.runOnIdle { assertFalse(hostView.keepScreenOn) }
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        compose.onNodeWithText(context.getString(R.string.review_shared_undo_notice)).assertExists()
        click("Continue to decks")
        compose.runOnIdle { assertTrue(hostView.keepScreenOn) }
        pressBack()
        compose.onNodeWithText("Continue to decks").assertExists()
        compose.runOnIdle { assertFalse(hostView.keepScreenOn) }
    }

    @Test
    fun showsProviderDecksAndOpensTheSelectedDeck() {
        val result = MatrixCursor(arrayOf("deck_name", "deck_id", "deck_count")).use { cursor ->
            cursor.addRow(arrayOf("Languages::Japanese", 4_000_000_001L, "[2,12,34]"))
            cursor.addRow(arrayOf("Physics", 4_000_000_002L, "[0,0,0]"))
            AnkiDroidAccess.readDecks(cursor)
        }
        assertEquals(4_000_000_001L, result.decks.first().id)
        assertEquals(AnkiDroidAccess.DeckCounts(34, 2, 12), result.decks.first().counts)
        assertEquals(AnkiDroidAccess.DeckCounts(0, 0, 0), result.decks.last().counts)
        show(result)
        click("Continue to decks")
        compose.onNode(hasText("Languages::Japanese") and hasClickAction()).assertExists()
        for (label in listOf("New", "Learn", "Due", "34", "2", "12")) {
            compose.onNode(hasText(label) and hasAnyAncestor(
                androidx.compose.ui.test.hasTestTag("lensGrid")
            ), useUnmergedTree = true).assertExists()
        }
        val deckName = compose.onNode(hasText("▶ Languages", substring = true) and
            hasAnyAncestor(androidx.compose.ui.test.hasTestTag("lensGrid")), useUnmergedTree = true)
        val deckLayouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        deckName.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
            it(deckLayouts)
        }
        assertEquals(1, deckLayouts.single().lineCount)
        val due = compose.onNode(hasText("12") and hasAnyAncestor(
            androidx.compose.ui.test.hasTestTag("lensGrid")
        ), useUnmergedTree = true)
        assertEquals(deckName.fetchSemanticsNode().boundsInRoot.center.y,
            due.fetchSemanticsNode().boundsInRoot.center.y, 1f)
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription(
            "Deck name / New / Learn / Due\n▶ Languages::Japanese / 34 / 2 / 12\nPhysics / 0 / 0 / 0"))
        compose.onNodeWithText("Spanish Vocabulary").assertDoesNotExist()
        click("Physics")
        compose.onNodeWithText("Question").assertExists()
        compose.onNode(hasText("Languages::Japanese") and hasClickAction()).assertDoesNotExist()
        click("Decks")
        compose.onNode(hasText("Languages::Japanese") and hasClickAction()).assertExists()
    }

    @Test
    fun flipsAndRatesWithoutAdvancingOnFailure() {
        val source = FakeReviewSource()
        openDeck(source)
        compose.onNode(hasText("Good") and hasClickAction()).assertDoesNotExist()
        click("Flip card")
        compose.onNodeWithText("Answer").assertExists()
        source.ratingResult = RatingResult.REJECTED
        click("Good")
        compose.onNodeWithText("AnkiDroid rejected the rating. The card was not advanced.").assertExists()
        compose.onNodeWithText("Answer").assertExists()
        source.ratingResult = RatingResult.SAVED
        click("Good")
        compose.onNodeWithText("Question").assertExists()
        compose.runOnIdle { assertEquals(listOf(ReviewRating.GOOD, ReviewRating.GOOD), source.ratings) }
    }

    @Test
    fun showsSchedulerTimesAndUndoesTheLastRatingUsingTheRing() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "undo_rating_test").apply { restoreLayouts() }
        val source = FakeReviewSource(nextReviewTimes = AnkiReview.parseNextReviewTimes(
            """["1m","6m","10m","4d"]"""
        ))
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val pages = mutableListOf<LensPage>()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, reviewSource = source,
                    ankiMediaGranted = true, configuration = config, onLensPage = { it?.let(pages::add) })
            }
        }
        click("Continue to decks")
        click("Physics")
        compose.waitUntil(4_000) {
            pages.last().cells.first().text.lines().getOrNull(1)?.trim() == "N:2 L:3 D:4"
        }
        compose.runOnIdle {
            assertTrue(pages.last().cells.first().text.lines().first().contains(Regex("""\d{2}:\d{2}""")))
        }
        click("Flip card")
        compose.runOnIdle {
            assertEquals(listOf("Again 1m", "Hard 6m", "Good 10m", "Easy 4d"),
                pages.last().cells.last().text.lines().take(4).map { it.trim() })
        }
        click("Good 10m")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Second question"))
        compose.waitUntil(4_000) {
            pages.last().cells.first().text.lines().getOrNull(1)?.trim() == "N:1 L:3 D:4"
        }
        click("Undo")
        compose.runOnIdle { assertEquals(LensControl.UNDO, pages.last().focusedControl) }
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("First question"))
        compose.waitUntil(4_000) {
            pages.last().cells.first().text.lines().getOrNull(1)?.trim() == "N:2 L:3 D:4"
        }
        compose.runOnIdle {
            assertEquals(listOf("select:1", "next:1", "rate", "next:1", "undo"), source.operations)
        }
    }

    @Test
    fun unconfirmedRatingRequiresReloadInsteadOfAllowingAnotherSubmission() {
        val source = FakeReviewSource().apply { ratingResult = RatingResult.UNCONFIRMED }
        openDeck(source)
        click("Flip card")
        click("Again")
        compose.onNodeWithText("Answer").assertExists()
        compose.onNode(hasText("Again") and hasClickAction()).assertDoesNotExist()
        click("Reload cards")
        compose.onNodeWithText("Question").assertExists()
        compose.runOnIdle { assertEquals(listOf(ReviewRating.AGAIN), source.ratings) }
    }

    @Test
    fun phoneButtonsFollowCustomizedGlassesOrderAndFitOnScreen() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "phone_control_order_test")
        val actions = listOf(LensControl.FLIP, LensControl.DOWN, LensControl.DECKS, LensControl.VOLUME_UP,
            LensControl.REPLAY, LensControl.EXIT, LensControl.SYNC, LensControl.ZOOM, LensControl.UNDO,
            LensControl.VOLUME_DOWN, LensControl.BRIGHTNESS_UP, LensControl.BRIGHTNESS_DOWN)
        config.updateLayout(LensControls.REVIEW_FRONT, LensControlLayout(listOf(actions)))
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(configuration = config, ankiMediaGranted = true,
                    reviewSource = FakeReviewSource(),
                    ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY,
                        listOf(AnkiDroidAccess.Deck(1, "Physics"))))
            }
        }
        click("Continue to decks")
        click("Physics")
        val labels = listOf("Flip card", "Scroll down", "Decks", "Vol +", "Replay audio", "Exit",
            "Sync", "Zoom", "Undo", "Vol -", "Light +", "Light -")
        compose.onNodeWithText("      Scroll down").assertIsDisplayed()
        val bounds = labels.mapIndexed { i, label ->
            compose.onNodeWithTag("phoneReviewControl$i").assert(hasText(label)).assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
        }
        assertTrue(bounds.zipWithNext().all { (a, b) -> b.top > a.top || (b.top == a.top && b.left > a.left) })
        assertTrue(bounds.last().bottom - bounds.first().top <
            compose.onRoot().fetchSemanticsNode().boundsInRoot.height / 3)
        compose.onNode(hasText("Scroll up") and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText("Slide forward") and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText("Slide backward") and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun onlyCardBodyScrollsAndReviewControlsStayInPlace() {
        val answer = (1..30).joinToString("<br>") { "Answer line $it" }
        openDeck(FakeReviewSource(answerHtml = answer))
        click("Flip card")
        val lens = compose.onNodeWithTag("lensGrid")
        val body = compose.onNodeWithTag("reviewCardBody")
        val replay = compose.onNodeWithText("Replay audio")
        val good = compose.onNode(hasText("Good") and hasClickAction())
        val lensBefore = lens.fetchSemanticsNode().boundsInRoot
        val bodyBefore = body.fetchSemanticsNode().boundsInRoot
        val replayBefore = replay.fetchSemanticsNode().boundsInRoot
        body.performTouchInput { swipe(center, Offset(center.x, 4f)) }
        assertEquals(lensBefore, lens.fetchSemanticsNode().boundsInRoot)
        assertEquals(bodyBefore, body.fetchSemanticsNode().boundsInRoot)
        assertEquals(replayBefore, replay.fetchSemanticsNode().boundsInRoot)
        replay.assertIsDisplayed()
        good.assertIsDisplayed()
        compose.onNodeWithText("Skip for this session").assertDoesNotExist()
    }

    @Test
    fun frontAndBackAutoplayWithoutReplayOrDisclosureAudio() {
        val source = FakeReviewSource(answerHtml = """
            <p id="visible-answer">Visible answer</p>[sound:hypertts-test.mp3]
            <button onclick="var x=document.getElementById('front');
            if(x.style.display==='none'){x.style.display='block';} else {x.style.display='none';}">
              Show Front Content
            </button>
            <div id="front" style="display:none;">Hidden question [sound:front.mp3]</div>
        """.trimIndent(), questionAudio = listOf("question.mp3"),
            css = ".card #visible-answer { color: rgb(1, 2, 3); }")
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val pages = mutableListOf<LensPage>()
        val media = FakeCardMedia()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, reviewSource = source, reviewMedia = media,
                    ankiMediaGranted = true, onLensPage = { it?.let(pages::add) })
            }
        }
        click("Continue to decks")
        click("Physics")
        compose.runOnIdle { assertEquals(listOf(listOf("question.mp3")), media.played) }
        click("Flip card")
        compose.onNode(hasText("Play audio") and hasClickAction()).assertDoesNotExist()
        val answerPreview = "Visible answer ${LensCardPreview.AUDIO_ICON}"
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription(answerPreview))
        compose.runOnIdle {
            assertFalse(pages.last().center.contains("Show Front Content"))
            assertEquals("Replay", pages.last().cells.last().text.lines()[4].trim())
            assertFalse(pages.last().center.contains("Play audio"))
            assertEquals(listOf(listOf("question.mp3"), listOf("hypertts-test.mp3")), media.played)
            assertTrue(!pages.last().center.contains("Hidden question"))
        }
        waitForCardRect("#visible-answer", color = "rgb(1, 2, 3)")
        val toggle = waitForCardRect(".ag-disclosure", "Show Front Content")
        val inlineAudio = waitForCardRect(".ag-replay")
        tapCardLink("Show Front Content")
        compose.runOnIdle {
            assertFalse(pages.last().center.contains("Hide Front Content"))
            assertFalse(pages.last().center.contains("Hidden question"))
            assertEquals(2, media.played.size)
        }
        val expandedFront = waitForCardRect("#front")
        assertTrue(expandedFront.y > toggle.y)
        tapCardLink("Hide Front Content")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription(answerPreview))
        waitForCardRect(".ag-disclosure", "Show Front Content")
        tapCardPoint(inlineAudio)
        compose.waitUntil(5_000) { media.played.size == 3 }
        compose.runOnIdle { assertEquals(listOf("hypertts-test.mp3"), media.played.last()) }
        click("Replay audio")
        compose.runOnIdle {
            assertEquals(listOf("question.mp3", "hypertts-test.mp3"), media.played.last())
        }
        val answer = kotlinx.coroutines.runBlocking { source.next(1) }!!.back
        assertEquals(listOf("hypertts-test.mp3"), answer.audio)
        assertEquals(listOf("hypertts-test.mp3", "front.mp3"), answer.frontDisclosure?.expanded?.audio)
    }

    private fun waitForCardRect(selector: String, text: String = "", color: String = ""): android.graphics.Point {
        var point: android.graphics.Point? = null
        val script = """(function() {
            const node = document.querySelector(${org.json.JSONObject.quote(selector)});
            if (!node || !node.getClientRects().length || !node.textContent.includes(${org.json.JSONObject.quote(text)})) return null;
            const color = ${org.json.JSONObject.quote(color)};
            if (color && getComputedStyle(node).color !== color) return null;
            const r = node.getBoundingClientRect();
            return [(r.left + r.width / 2) * devicePixelRatio, (r.top + r.height / 2) * devicePixelRatio];
        })()"""
        compose.waitUntil(8_000) {
            val result = java.util.concurrent.atomic.AtomicReference<android.graphics.Point?>()
            val finished = java.util.concurrent.CountDownLatch(1)
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(
                android.webkit.WebView::class.java
            )).check { view, error ->
                if (error != null) throw error
                val web = view as android.webkit.WebView
                val before = web.settings.javaScriptEnabled
                web.settings.javaScriptEnabled = true
                web.evaluateJavascript(script) { value ->
                    web.settings.javaScriptEnabled = before
                    if (value.startsWith("[")) {
                        val coords = org.json.JSONArray(value)
                        val offset = IntArray(2).also(web::getLocationOnScreen)
                        result.set(android.graphics.Point(offset[0] + coords.getDouble(0).toInt(),
                            offset[1] + coords.getDouble(1).toInt()))
                    }
                    finished.countDown()
                }
            }
            finished.await(1, java.util.concurrent.TimeUnit.SECONDS)
            point = result.get()
            point != null
        }
        return checkNotNull(point)
    }

    private fun tapCardLink(label: String) {
        tapCardPoint(waitForCardRect(".ag-disclosure", label))
    }

    private fun tapCardPoint(point: android.graphics.Point) {
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("input tap ${point.x} ${point.y}").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it.dup()).readBytes()
        }
    }

    @Test
    fun audioTagsAreParsedInOrderAndRemovedFromVisibleMarkup() {
        val side = ReviewSide.fromAnki("<b>Hello</b>[sound:a #1.mp3][sound:b.ogg]")
        assertEquals("Hello", side.preview)
        assertEquals(listOf("a #1.mp3", "b.ogg"), side.audio)
    }

    @Test
    fun autoplayExcludesCopiedQuestionAndInteractiveMedia() {
        val refs = """
            <div>[anki:play:q:0]</div><hr id="answer">
            <div>[anki:play:a:0][anki:play:a:1][anki:play:a:2]</div>
            <button onclick="play()">Manual [anki:play:a:3]</button>
            <audio controls src="manual.mp3"></audio>
            <details><summary>More</summary>[anki:play:a:4]</details>
            <div style="display:none">[anki:play:a:5]</div>
        """.trimIndent()
        val fixed = refs.replace("[anki:play:q:0]", "[sound:same.mp3]")
            .replace("[anki:play:a:0]", "[sound:same.mp3]")
            .replace("[anki:play:a:2]", "[sound:movie.mp4]")
            .replace("[anki:play:a:3]", "[sound:manual.mp3]")
            .replace("[anki:play:a:4]", "[sound:closed.mp3]")
            .replace("[anki:play:a:5]", "[sound:hidden.mp3]")
        assertEquals(listOf("same.mp3"), ReviewSide.audioForSide(fixed, refs, "a"))
        val side = ReviewSide.fromAnki(fixed)
        assertFalse(side.html.contains("[anki:play"))
        assertFalse(side.html.contains("Manual"))
        assertFalse(side.html.contains("<audio"))
    }

    @Test
    fun readyButEmptyCollectionHasAnEmptyState() {
        val result = MatrixCursor(arrayOf("deck_id", "deck_name")).use(AnkiDroidAccess::readDecks)
        show(result)
        click("Continue to decks")
        compose.onAllNodes(hasText("No decks found in AnkiDroid.")).fetchSemanticsNodes()
            .also { assertTrue(it.isNotEmpty()) }
    }

    @Test
    fun missingAnkiDroidOffersInstallAndBlocksDeckBrowsing() {
        show(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.NOT_INSTALLED))
        compose.onNode(hasText("Install AnkiDroid") and hasClickAction()).assertExists()
        compose.onNodeWithText("Continue to decks").assertIsNotEnabled()
    }

    @Test
    fun simulatedRingSelectsDeckAndReturnsUsingTheReviewControls() {
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY,
            listOf(AnkiDroidAccess.Deck(1, "First deck"), AnkiDroidAccess.Deck(2, "Second deck")))
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "ring_navigation_test"
        context.deleteSharedPreferences(preferenceName)
        val configuration = ReviewConfiguration(context, preferenceName)
        val pages = mutableListOf<LensPage>()
        var handler: ((ControllerSignal) -> Boolean)? = null
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = true,
                    reviewSource = FakeReviewSource(), onLensPage = { it?.let(pages::add) },
                    configuration = configuration, setControllerSignalHandler = { handler = it })
            }
        }
        click("Continue to decks")
        compose.runOnIdle {
            assertEquals(8, pages.last().cells.last().text.lines().size)
            assertEquals(null, pages.last().focusedControl)
        }
        ring(handler, 2)
        compose.runOnIdle { assertEquals(LensControl.SELECT, pages.last().focusedControl) }
        ring(handler, 2)
        ring(handler, 3)
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("▶ Second deck /", substring = true))
        ring(handler, 1)
        ring(handler, 3)
        compose.onNodeWithText("Question").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(8, pages.last().cells.last().text.lines().size)
            assertEquals(null, pages.last().focusedControl)
            assertEquals("Flip", pages.last().cells.last().text.lines().first().trim())
        }
        ring(handler, 2)
        compose.runOnIdle { assertEquals(LensControl.FLIP, pages.last().focusedControl) }
        ring(handler, 3)
        compose.onNodeWithText("Answer").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("Again", "Hard", "Good", "Easy"),
                pages.last().cells.last().text.lines().take(4).map { it.trim() })
            assertEquals(null, pages.last().focusedControl)
        }
        ring(handler, 2)
        compose.runOnIdle { assertEquals(LensControl.AGAIN, pages.last().focusedControl) }
        ring(handler, 1)
        compose.runOnIdle { assertEquals(LensControl.DECKS, pages.last().focusedControl) }
        ring(handler, 3)
        compose.onNodeWithText("Choose a deck").assertIsDisplayed()
    }

    @Test
    fun adjustmentsShowActualLevelsInRegionOneAndRestoreNormalStatus() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "adjustment_feedback_test")
        val brightness = ControllerSignal("r1:0")
        val volume = ControllerSignal("r1:9")
        config.bind(ControllerPage.DECKS, brightness, LensControl.BRIGHTNESS_UP)
        config.bind(ControllerPage.DECKS, volume, LensControl.VOLUME_DOWN)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val stream = android.media.AudioManager.STREAM_MUSIC
        val originalVolume = audio.getStreamVolume(stream)
        var handler: ((ControllerSignal) -> Boolean)? = null
        val pages = mutableListOf<LensPage>()
        var confirmedBrightness: Int? = 70
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(configuration = config, ankiMediaGranted = true,
                    ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY),
                    onLensPage = { it?.let(pages::add) }, setControllerSignalHandler = { handler = it },
                    onBrightness = { _, _, result -> result(confirmedBrightness) })
            }
        }
        fun LensPage.status() = cells.first().text.lines().joinToString("\n") { it.trim() }
        click("Continue to decks")
        val normal = compose.runOnIdle { pages.last() }
        try {
            compose.runOnIdle { assertTrue(checkNotNull(handler)(brightness)) }
            compose.waitUntil(4_000) { pages.last().status() == context.getString(R.string.lens_brightness_adjusted, 70) }
            compose.runOnIdle {
                assertTrue(normal.hasSameLayoutAs(pages.last()))
                confirmedBrightness = null
                assertTrue(checkNotNull(handler)(brightness))
            }
            compose.waitUntil(4_000) { pages.last().status() == context.getString(R.string.lens_brightness_unconfirmed) }
            val actualVolume = compose.runOnIdle {
                assertTrue(checkNotNull(handler)(volume))
                kotlin.math.round(100.0 * audio.getStreamVolume(stream) / audio.getStreamMaxVolume(stream)).toInt()
            }
            compose.waitUntil(4_000) { pages.last().status() == context.getString(R.string.lens_volume_adjusted, actualVolume) }
            compose.waitUntil(4_000) { pages.last().status().contains("P:") }
        } finally {
            audio.setStreamVolume(stream, originalVolume, 0)
        }
    }

    @Test
    fun syncReportsDispatchRatherThanCompletion() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "sync_feedback_test").apply {
            restoreLayouts()
            rememberFocus(false)
            updateLayout(LensControls.DECK, LensControlLayout(listOf(listOf(LensControl.SYNC), emptyList())))
        }
        val pages = mutableListOf<LensPage>()
        var requests = 0
        val unlocked = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiMediaGranted = true, configuration = config,
                    ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY),
                    canDispatchSync = unlocked.value,
                    onLensPage = { it?.let(pages::add) }, onSync = { ++requests == 1 })
            }
        }
        click("Continue to decks")
        click("Sync")
        val requested = context.getString(R.string.review_sync_requested)
        val failed = context.getString(R.string.review_sync_request_failed)
        val queued = context.getString(R.string.review_sync_queued)
        fun LensPage.status() = cells.first().text.lineSequence().joinToString("\n") { it.trim() }
        compose.waitUntil(4_000) { pages.any { it.status() == queued } }
        click("Sync")
        compose.runOnIdle {
            assertEquals(0, requests)
            unlocked.value = true
        }
        compose.waitUntil(4_000) { pages.any { it.status() == requested } }
        compose.waitUntil(4_000) { pages.last().status().contains("P:") }
        click("Sync")
        compose.waitUntil(4_000) { pages.any { it.status() == failed } }
        compose.runOnIdle {
            assertTrue(pages.any {
                it.previewCells.first().text == context.getString(R.string.review_sync_requesting)
            })
            val active = pages.last { it.status() == requested }
            val restored = pages.drop(pages.indexOf(active) + 1).first { it.status().contains("P:") }
            assertTrue(active.hasSameLayoutAs(restored))
            assertEquals(active.cells.last(), restored.cells.last())
            assertEquals(2, requests)
        }
    }

    @Test
    fun controllerUsesTheCurrentPageMappingAndPreservesRingNavigation() {
        val source = FakeReviewSource()
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY,
            listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "physical_ring_navigation_test").apply {
            restoreLayouts()
            clockwise(false)
        }
        val space = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_SPACE}:0")
        val down = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_2}:0")
        val hidden = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_4}:0")
        config.bind(ControllerPage.QUESTION, space, LensControl.FLIP)
        config.bind(ControllerPage.ANSWER, space, LensControl.GOOD)
        config.bind(ControllerPage.DECKS, down, LensControl.DOWN)
        config.bind(ControllerPage.DECKS, hidden, LensControl.BRIGHTNESS_DOWN)
        val pages = mutableListOf<LensPage>()
        var brightnessDelta: Int? = null
        var handler: ((ControllerSignal) -> Boolean)? = null
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = true,
                    reviewSource = source, configuration = config, onLensPage = { it?.let(pages::add) },
                    setControllerSignalHandler = { handler = it }, onBrightness = { _, delta, done ->
                        brightnessDelta = delta
                        done(50)
                    })
            }
        }
        fun emit(type: Int, channel: String = "system") = compose.runOnIdle {
            ControllerSignal.fromRing(G2Protocol.InputEvent(type, if (channel == "text") null else 2, channel))
                ?.let { checkNotNull(handler)(it) }
        }
        click("Continue to decks")
        emit(2, "text")
        compose.runOnIdle { assertEquals(LensControl.SELECT, pages.last().focusedControl) }
        compose.runOnIdle { assertTrue(checkNotNull(handler)(down)) }
        compose.runOnIdle { assertEquals(LensControl.DOWN, pages.last().focusedControl) }
        compose.runOnIdle { assertTrue(checkNotNull(handler)(hidden)) }
        compose.runOnIdle {
            assertEquals(-10, brightnessDelta)
            assertEquals(LensControl.DOWN, pages.last().focusedControl)
        }
        repeat(2) { emit(1, "text") }
        emit(3)
        compose.onNodeWithText("Question").assertIsDisplayed()
        emit(2, "text")
        emit(0)
        compose.onNodeWithText("Question").assertIsDisplayed()
        compose.runOnIdle { assertTrue(checkNotNull(handler)(space)) }
        compose.onNodeWithText("Answer").assertIsDisplayed()
        compose.runOnIdle { assertTrue(source.ratings.isEmpty()) }
        compose.runOnIdle { assertTrue(checkNotNull(handler)(space)) }
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Second question"))
        compose.runOnIdle { assertEquals(listOf(ReviewRating.GOOD), source.ratings) }
    }

    @Test
    fun controllerEditorCapturesPhysicalEventsAndPersistsTheConfirmedBinding() {
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val config = ReviewConfiguration(context, "controller_capture_test")
        val four = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_4}:0")
        val ctrlZ = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_Z}:${android.view.KeyEvent.META_CTRL_ON}")
        config.bind(ControllerPage.QUESTION, four, LensControl.FLIP)
        config.bind(ControllerPage.ANSWER, four, LensControl.GOOD)
        config.unbind(ControllerPage.ANSWER, ctrlZ)
        compose.setContent {
            AnkiGlassesTheme { ControllerBindingDialog(config, {}) {} }
        }
        fun openEasy() {
            compose.onNodeWithTag("controllerActions").performScrollToNode(hasText("Easy"))
            click("Easy")
        }
        fun sendKey(code: Int, modifiers: Int = 0) {
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
                val event = android.view.KeyEvent(now, now, action, code, 0, modifiers,
                    android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD)
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            }
        }
        click("Answer")
        openEasy()
        compose.onNodeWithText("Add").assertIsNotEnabled()
        sendKey(android.view.KeyEvent.KEYCODE_4)
        compose.onNodeWithText("Detected: 4").assertExists()
        compose.onNodeWithText("Adding this input will move it from Good.").assertExists()
        assertEquals(LensControl.GOOD, config.controllerBindings(ControllerPage.ANSWER)[four])
        click("Add")
        openEasy()
        compose.onNodeWithText("Add").assertIsNotEnabled()
        sendKey(android.view.KeyEvent.KEYCODE_Z,
            android.view.KeyEvent.META_CTRL_LEFT_ON or android.view.KeyEvent.META_CTRL_ON)
        compose.onNodeWithText("Detected: Ctrl+Z").assertExists()
        click("Add")
        val reloaded = ReviewConfiguration(context, "controller_capture_test")
        val saved = reloaded.controllerBindings(ControllerPage.ANSWER)
        assertEquals(LensControl.EASY, saved[four])
        assertEquals(LensControl.EASY, saved[ctrlZ])
        assertEquals(LensControl.FLIP, reloaded.controllerBindings(ControllerPage.QUESTION)[four])
    }

    @Test
    fun legacyControllerMappingsArePreservedOnApplicablePages() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val preferenceName = "legacy_controller_page_mapping_test"
        val signal = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_SPACE}:0")
        val prefs = context.getSharedPreferences(preferenceName, android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().putStringSet("controller_bindings",
            ControllerBindings.encode(ControllerBindings.defaults + (signal to LensControl.GOOD))).apply()
        val config = ReviewConfiguration(context, preferenceName)
        assertNull(config.controllerBindings(ControllerPage.QUESTION)[signal])
        assertEquals(LensControl.GOOD, config.controllerBindings(ControllerPage.ANSWER)[signal])
        for (page in ControllerPage.entries) {
            assertEquals(NavigationAction.SELECT, config.controllerBindings(page)[ControllerSignal("r1:3")])
        }
        config.bind(ControllerPage.QUESTION, signal, LensControl.FLIP)
        config.unbind(ControllerPage.ANSWER, signal)
        val reloaded = ReviewConfiguration(context, preferenceName)
        assertEquals(LensControl.FLIP, reloaded.controllerBindings(ControllerPage.QUESTION)[signal])
        assertNull(reloaded.controllerBindings(ControllerPage.ANSWER)[signal])
    }

    @Test
    fun configurationResetsOrRemembersFocusPerPageAndResizesPanel() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val isolated = context.createDeviceProtectedStorageContext()
        val preferences = isolated.getSharedPreferences("lens_configuration", android.content.Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val config = ReviewConfiguration(isolated)
        val layouts = LensControlLayout.load(context.resources)
        val front = layouts.getValue(LensControls.REVIEW_FRONT)
        val back = layouts.getValue(LensControls.REVIEW)
        try {
            assertEquals(LensControl.FLIP, config.initialFocus(LensControls.REVIEW_FRONT, front))
            assertEquals(LensControl.EXIT, front.move(LensControl.FLIP, -1))
            assertEquals(LensControl.REPLAY, front.move(LensControl.FLIP, 1))
            config.saveFocus(LensControls.REVIEW_FRONT, LensControl.REPLAY)
            assertEquals(LensControl.REPLAY, ReviewConfiguration(isolated).initialFocus(LensControls.REVIEW_FRONT, front))
            assertEquals(LensControl.AGAIN, config.initialFocus(LensControls.REVIEW, back))
            config.rememberFocus(false)
            assertEquals(null, config.initialFocus(LensControls.REVIEW_FRONT, front))
            assertEquals(LensControl.FLIP, front.move(null, -1))
            config.rememberFocus(true)
            assertEquals(LensControl.FLIP, config.initialFocus(LensControls.REVIEW_FRONT, front))

            for (size in LensButtonSize.entries) {
                val page = LensPage.create(front, size, "Card", "12:00")
                assertEquals(size.panelWidth, page.cells.first().width)
                assertEquals(size.panelWidth, page.cells.last().x)
                assertTrue(page.controlCells.all { it.borderWidth == 0 })
            }
        } finally {
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun customButtonEditorFiltersAddsDuplicatesAndRestoresDefaults() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val name = "custom_button_editor_test"
        context.deleteSharedPreferences(name)
        val saved = context.getSharedPreferences(name, android.content.Context.MODE_PRIVATE)
        saved.edit().putString("layout_DECK", "VOLUME_UP,FORWARD,VOLUME_DOWN;SYNC,BRIGHTNESS_UP,BRIGHTNESS_DOWN;UP,DOWN;BACKWARD,SELECT")
            .putInt("slot_DECK", 4).commit()
        val config = ReviewConfiguration(context, name)
        val defaults = LensControlLayout.load(context.resources)
        val defaultDeck = defaults.getValue(LensControls.DECK)
        assertEquals(listOf(LensControl.SELECT, LensControl.VOLUME_UP, LensControl.VOLUME_DOWN,
            LensControl.UP, LensControl.DOWN, LensControl.SYNC, LensControl.BRIGHTNESS_UP, LensControl.BRIGHTNESS_DOWN),
            config.layout(LensControls.DECK, defaultDeck).visual)
        assertFalse(saved.contains("slot_DECK"))
        assertFalse(saved.getString("layout_DECK", "").orEmpty().contains("FORWARD"))
        config.restoreLayouts()
        compose.setContent {
            AnkiGlassesTheme {
                ConfigurationPage(config, defaults, { _, finished -> finished() }) {}
            }
        }
        click("Customize buttons")
        fun choiceSize(text: String) = compose.onNode(hasText(text) and hasClickAction())
            .fetchSemanticsNode().boundsInRoot.size
        assertEquals(choiceSize("Decks"), choiceSize("Restore to default"))
        click("Decks")
        compose.onNodeWithText("Column 1").assertDoesNotExist()
        compose.onNodeWithText("Column 2").assertDoesNotExist()
        val selected = compose.onNodeWithTag("selectedButtons")
        val originalBounds = selected.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("addButtonDOWN").performScrollTo().assertIsDisplayed()
        assertEquals(originalBounds, selected.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("addButtonBACKWARD").assertDoesNotExist()
        compose.onNodeWithTag("addButtonFORWARD").assertDoesNotExist()
        compose.onNodeWithText("Easy").assertDoesNotExist()
        compose.onNodeWithText("Replay audio").assertDoesNotExist()
        val addVolumeUp = compose.onNodeWithTag("addButtonVOLUME_UP")
        repeat(3) { addVolumeUp.performScrollTo().performClick() }
        compose.runOnIdle {
            assertEquals(defaultDeck.visual + List(3) { LensControl.VOLUME_UP },
                ReviewConfiguration(context, name).layout(LensControls.DECK, defaultDeck).visual)
        }
        repeat(3) { compose.onNodeWithTag("selectedButton9").performScrollTo().performClick() }
        click("Reorder")
        compose.onNodeWithTag("selectedButton1").performClick()
        compose.onNodeWithTag("selectedButton0").performClick()
        compose.runOnIdle {
            assertEquals(listOf(LensControl.UP, LensControl.SELECT) + defaultDeck.visual.drop(2),
                config.layout(LensControls.DECK, defaultDeck).visual)
        }
        compose.onNodeWithText("Tap a button, then tap where to move it.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("selectedButton1").performClick()
        compose.onNodeWithTag("selectedButton0").performClick()
        compose.runOnIdle { assertEquals(defaultDeck, config.layout(LensControls.DECK, defaultDeck)) }
        click("Back")
        click("Restore to default")
        compose.runOnIdle {
            assertEquals(defaultDeck, ReviewConfiguration(context, name).layout(LensControls.DECK, defaultDeck))
        }
    }

    @Test
    fun lensPreviewKeepsNativeAspectRatio() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "lens_geometry_test").apply { restoreLayouts() }
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val source = FakeReviewSource()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, reviewSource = source,
                    ankiMediaGranted = true, configuration = config)
            }
        }
        click("Continue to decks")
        click("Physics")
        val grid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(grid.width - 2 * grid.height) <= 1f)
        val controls = compose.onNodeWithTag("lensCell2").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(controls.width - 160f / 576 * grid.width) <= 1f)
        click("Flip card")
        val answerGrid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(answerGrid.width - 2 * answerGrid.height) <= 1f)
        val answerControls = compose.onNodeWithTag("lensCell2").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(answerControls.width - 160f / 576 * answerGrid.width) <= 1f)
    }

    @Test
    fun sparseControlTilesKeepOneRoundedFrameAndNoButtonDividers() {
        val size = LensButtonSize.MEDIUM
        val columns = LensControlLayout(listOf(List(3) { LensControl.SYNC }, emptyList()))
        val page = LensPage.create(columns, size, "Card", "", focusedIndex = 0)
        val selected = page.controlCells.first()
        val tiles = page.buttonTileBounds().values.map {
            LensImage.buttonTile(it, page.buttonsIn(it), selected, size).image.preview
        }
        try {
            val (top, bottom) = tiles
            fun green(image: android.graphics.Bitmap, x: Int, y: Int) =
                android.graphics.Color.green(image.getPixel(x, y))
            assertEquals(0, green(bottom, 0, bottom.height - 1))
            assertTrue(green(bottom, 12, bottom.height - 1) > 0)
            assertTrue(green(top, 0, top.height - 1) > 0)
            assertTrue(green(bottom, 0, 0) > 0)
            assertEquals(0, green(top, 80, 76))
            assertEquals(0, green(top, 5, 5))
            assertEquals(255, green(top, 16, 8))
        } finally {
            tiles.forEach { it.recycle() }
        }
    }

    @Test
    fun reversedButtonsContainDarkInkOnABrightBackground() {
        val undo = LensImage.undoIcon()
        try {
            for (cell in listOf(LensCell(0, 144, 48, 110, ""), LensCell(0, 254, 576, 34, "Select"))) {
                val tiles = LensImage.focusedButton(cell, undo.takeIf { cell.text.isEmpty() })
                try {
                    assertEquals(cell.width, tiles.sumOf { it.preview.width })
                    assertTrue(tiles.all { it.preview.height == cell.height })
                    assertEquals(255, android.graphics.Color.green(tiles.first().preview.getPixel(2, 2)))
                    assertTrue(tiles.any { tile ->
                        val bitmap = tile.preview
                        val pixels = IntArray(bitmap.width * bitmap.height)
                        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                        pixels.any { android.graphics.Color.green(it) < 32 }
                    })
                } finally {
                    tiles.forEach { it.preview.recycle() }
                }
            }
        } finally {
            undo.preview.recycle()
        }
    }

    @Test
    fun flippingToAnAnswerWithUnavailableMediaKeepsItsText() {
        openDeck(FakeReviewSource(answerHtml = """<hr id="answer"><p>Visible answer</p><img src="diagram.png">"""))
        click("Flip card")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Visible answer"))
    }

    @Test
    fun audioOnlyFrontShowsTheSpeakerInTheLensPageInsteadOfUnavailable() {
        openDeck(FakeReviewSource(questionHtml = "[sound:question.mp3]"))
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription(LensCardPreview.AUDIO_ICON))
    }

    @Test
    fun visibleAudioControlsShowASpeakerWithoutChangingPlayback() {
        val speaker = LensCardPreview.AUDIO_ICON
        val side = ReviewSide.fromAnki("""
            <p>Listen</p><audio controls src="clip.mp3"></audio>
            <a class="replay-button" href="playsound:clip">Play</a><script>void 0</script>
        """.trimIndent())
        assertTrue(side.audio.isEmpty())
        assertEquals(LensCardPreview.Text("Listen $speaker"), LensCardPreview.classify(side))
        val reference = ReviewSide.fromAnki("[anki:play:q:0]")
        assertEquals(LensCardPreview.Text(speaker), LensCardPreview.classify(reference))
        val hidden = ReviewSide.fromAnki("""<p>Listen</p><div hidden><audio src="clip.mp3"></audio></div>""")
        assertEquals(LensCardPreview.Text("Listen"), LensCardPreview.classify(hidden))
    }

    @Test
    fun cardSideClassificationKeepsPlainTextNativeAndDoesNotRenderEmbeds() {
        fun classify(html: String) = LensCardPreview.classify(ReviewSide.fromAnki(html))
        assertEquals(LensCardPreview.Text("Capital?"), classify("<b>Capital?</b>"))
        assertEquals(LensCardPreview.Video, classify("<video src=\"clip.mp4\"></video>"))
        assertEquals(LensCardPreview.Video, classify("<iframe src=\"https://www.youtube.com/embed/example\"></iframe>"))
        assertEquals(LensCardPreview.Unsupported, classify("<iframe src=\"https://example.com/\"></iframe>"))
        assertEquals(LensCardPreview.Unsupported, classify("<script>void 0</script>"))
        assertEquals(LensCardPreview.Text("Capital?"), classify("<sharedtext>Capital?</sharedtext>"))
        assertEquals(LensCardPreview.Text("Capital?"),
            classify("<sharedtext>Capital?<script>void 0</script></sharedtext>"))
        val mixed = classify("<p>Map</p><img src=\"local%20map.png\">") as LensCardPreview.Rich
        assertEquals(listOf("local map.png"), mixed.images)
        assertEquals("Map", mixed.text)
    }

    @Test
    fun scrollButtonsMoveOnlyTheLensContentAndStopAtBothEnds() {
        val answer = (1..12).joinToString("<br>") { "Answer line $it" }
        openDeck(FakeReviewSource(answerHtml = answer))
        click("Flip card")
        val up = compose.onNode(hasText("Scroll up") and hasClickAction())
        val down = compose.onNode(hasText("Scroll down") and hasClickAction())
        up.assertIsNotEnabled()
        val lens = compose.onNodeWithTag("lensGrid")
        lens.assert(hasContentDescription((1..10).joinToString("\n") { "Answer line $it" }))
        click("Scroll down")
        lens.assert(hasContentDescription((2..11).joinToString("\n") { "Answer line $it" }))
        click("Scroll down")
        lens.assert(hasContentDescription((3..12).joinToString("\n") { "Answer line $it" }))
        down.assertIsNotEnabled()
        click("Scroll up")
        lens.assert(hasContentDescription((2..11).joinToString("\n") { "Answer line $it" }))
        compose.onNodeWithText("Answer").assertExists()
    }

    @Test
    fun setupRequiresMediaPermissionAndShowsOnlyReadyUntilContinuing() {
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val granted = androidx.compose.runtime.mutableStateOf(false)
        val pages = mutableListOf<LensPage>()
        var requestedMedia = false
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, ankiMediaGranted = granted.value,
                    onRequestAnkiMedia = { requestedMedia = true }, onLensPage = { it?.let(pages::add) })
            }
        }
        compose.onNodeWithText("Anki media access").assertExists()
        compose.onNodeWithText("Choose media folder").assertDoesNotExist()
        compose.onNodeWithText("Continue to decks").assertIsNotEnabled()
        click("Grant AnkiDroid media access")
        compose.onNodeWithText("Continue to decks").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(requestedMedia)
            assertEquals("Ready to use", pages.last().center.trim())
            assertEquals(0, pages.last().cells.single().borderWidth)
            granted.value = true
        }
        compose.runOnIdle { assertEquals("Ready to use", pages.last().center.trim()) }
        click("Continue to decks")
        compose.onNodeWithText("Choose a deck").assertExists()
        compose.runOnIdle {
            val page = pages.last()
            assertTrue(page.center.contains("Physics"))
            assertTrue(page.hasDeckTable)
            assertEquals(7, page.cells.size)
            val (status, frame) = page.cells
            assertEquals(status.width, frame.x)
            assertEquals(LensPage.WIDTH, frame.x + frame.width)
            assertTrue(frame.borderWidth > 0 && frame.borderRadius > 0)
            assertEquals(frame.width, page.cells.subList(2, 6).sumOf { it.width })
        }
        pressBack()
        compose.runOnIdle { assertEquals("Ready to use", pages.last().center.trim()) }
    }

    @Test
    fun mediaUriUsesTheOfficialAuthorityAndEncodesTheFilename() {
        val uri = AnkiDroidAccess.mediaUri("card #1.jpg")
        assertEquals("content://com.ichi2.anki.flashcards/media/files/card%20%231.jpg", uri.toString())
        assertEquals("card #1.jpg", uri.lastPathSegment)
    }

    @Test
    fun zoomFrameHasRoundedCornersAndContinuesAcrossAllTileSeams() {
        val zoom = LensZoom.open(396, emptyList(), emptyList(), 0, null)
        val tiles = LensZoom.bounds.values.associateWith { zoom.tile(it, emptyList(), null).image.preview }
        try {
            fun green(x: Int, y: Int): Int {
                val (bounds, bitmap) = tiles.entries.single { (bounds, _) ->
                    x in bounds.x until bounds.x + bounds.width && y in bounds.y until bounds.y + bounds.height
                }
                return android.graphics.Color.green(bitmap.getPixel(x - bounds.x, y - bounds.y))
            }
            for (x in listOf(0, 575)) for (y in listOf(0, 287)) assertEquals(0, green(x, y))
            for (x in listOf(287, 288)) for (y in listOf(0, 287)) assertEquals(153, green(x, y))
            for (x in listOf(0, 575)) for (y in listOf(143, 144)) assertEquals(153, green(x, y))
            assertEquals(0, green(288, 144))
        } finally {
            tiles.values.forEach { it.recycle() }
        }
    }

    @Test
    fun zoomScrollsPastTheInitialTextViewportToTheJpegAndReturnsToTheOriginalPosition() {
        val picture = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        picture.eraseColor(android.graphics.Color.WHITE)
        try {
            val lines = List(20) { "Line ${it + 1}" }
            val pictures = listOf(picture)
            val start = LensZoom.open(396, lines, pictures, 1, null)
            assertTrue(start.y < start.textHeight)
            val lower = (1..30).fold(start) { view, _ -> view.apply(ZoomAction.DOWN) }
            assertTrue(lower.y > lower.textHeight)
            val tile = lower.tile(LensZoom.bounds.getValue(LensImageSlot.CARD), emptyList(), null).image.preview
            try {
                assertEquals(255, android.graphics.Color.green(tile.getPixel(64, 100)))
            } finally {
                tile.recycle()
            }
            val imageEntry = LensZoom.open(396, lines, pictures, 0, 0)
            assertEquals(imageEntry.textHeight + 144f, imageEntry.y)
            val upper = (1..30).fold(imageEntry) { view, _ -> view.apply(ZoomAction.UP) }
            assertEquals(96f, upper.y)
        } finally {
            picture.recycle()
        }
    }

    @Test
    fun flippingKeepsNativeTextAndScrollingShowsOnlyTheJpeg() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val name = "paste-test.jpg"
        val file = java.io.File.createTempFile("lens-media", ".jpg", context.cacheDir)
        val image = android.graphics.Bitmap.createBitmap(150, 100, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(android.graphics.Color.WHITE)
            file.outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it)) }
            val source = FakeReviewSource(answerHtml = """
                <sharedtext><rootkey><item><associatedkey><div style="font-size:80px">First question</div></associatedkey>
                <associatedvalue><img src="$name"></associatedvalue></item></rootkey></sharedtext>
            """.trimIndent())
            val media = FakeCardMedia(files = mapOf(name to android.net.Uri.fromFile(file)))
            val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
            val pages = mutableListOf<LensPage>()
            compose.setContent {
                AnkiGlassesTheme {
                    ReviewPrototype(ankiDecks = decks, reviewSource = source, reviewMedia = media,
                        ankiMediaGranted = true, onLensPage = { it?.let(pages::add) })
                }
            }
            click("Continue to decks")
            click("Physics")
            lateinit var question: LensCell
            compose.runOnIdle { question = pages.last().cells[1] }
            click("Flip card")
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Scroll down") and
                    isEnabled() and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle {
                assertEquals(question, pages.last().cells[1])
                assertEquals(null, pages.last().picture)
            }
            click("Scroll down")
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasContentDescription("Card image preview")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle {
                val bitmap = checkNotNull(pages.last().picture).preview
                assertEquals(144, pages.last().imageGeometry(LensImageSlot.CARD_BOTTOM)?.y)
                assertTrue(pages.last().pictureBottom != null)
                assertEquals(0, android.graphics.Color.green(bitmap.getPixel(0, 24)))
                assertEquals(255, android.graphics.Color.green(bitmap.getPixel(0, 72)))
                assertEquals(255, android.graphics.Color.green(bitmap.getPixel(144, 72)))
                assertFalse(pages.last().center.contains("First question"))
                assertTrue(media.opens >= 1)
            }
            click("Zoom")
            compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Zoom"))
            compose.runOnIdle {
                assertEquals(4, pages.last().buttonTiles.size)
                val topRight = pages.last().image(LensImageSlot.CARD)!!.preview
                assertEquals(255, android.graphics.Color.green(topRight.getPixel(64, 100)))
            }
            click("Zoom in")
            click("Back")
            compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Card image preview"))
            click("Scroll up")
            compose.runOnIdle {
                assertEquals(question, pages.last().cells[1])
                assertEquals(null, pages.last().picture)
            }
            click("Zoom")
            compose.runOnIdle {
                val tiles = pages.last().buttonTiles
                assertEquals(4, tiles.size)
                val upperLeft = tiles.getValue(LensImageSlot.CONTROLS_TOP).image.preview
                assertTrue((0 until upperLeft.height).any { y ->
                    (LensZoom.PANEL_WIDTH + 1 until upperLeft.width).any { x ->
                        android.graphics.Color.green(upperLeft.getPixel(x, y)) > 128
                    }
                })
            }
            click("Back")
            compose.runOnIdle { assertEquals(question, pages.last().cells[1]) }
        } finally {
            image.recycle()
            file.delete()
        }
    }

    @Test
    fun dimModeRequiresAFullSlideAndPreservesCurrentDeck() {
        val source = FakeReviewSource()
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "dim_controller_test").apply { rememberFocus(false) }
        val space = ControllerSignal("key:${android.view.KeyEvent.KEYCODE_SPACE}:0")
        config.bind(ControllerPage.ANSWER, space, LensControl.GOOD)
        var handler: ((ControllerSignal) -> Boolean)? = null
        val pocketStates = mutableListOf<Boolean>()
        val pages = mutableListOf<LensPage>()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiMediaGranted = true, configuration = config,
                    ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY,
                        listOf(AnkiDroidAccess.Deck(1, "Physics"))),
                    reviewSource = source, setControllerSignalHandler = { handler = it },
                    onPocketModeChanged = { pocketStates.add(it) }, onLensPage = { it?.let(pages::add) })
            }
        }
        click("Continue to decks")
        click("Physics")
        click("Dim mode")
        compose.runOnIdle { assertFalse(checkNotNull(handler)(ControllerSignal("r1:2"))) }
        compose.onNode(hasText("Enter dim mode") and hasClickAction()).performClick()
        compose.onNodeWithTag("lensGrid").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(true), pocketStates)
            assertTrue(checkNotNull(handler)(ControllerSignal("r1:2")))
        }
        compose.runOnIdle {
            assertEquals(LensControl.FLIP, pages.last().focusedControl)
            assertTrue(checkNotNull(handler)(ControllerSignal("r1:3")))
        }
        compose.onNodeWithTag("dimSurface").performTouchInput { doubleClick() }
        compose.runOnIdle {
            assertTrue(checkNotNull(handler)(space))
        }
        compose.runOnIdle {
            assertEquals(listOf(ReviewRating.GOOD), source.ratings)
            assertEquals(listOf(true), pocketStates)
        }
        val updatedCounts = context.getString(R.string.lens_review_counts, "1", "3", "4")
        compose.waitUntil(4_000) { pages.last().cells.first().text.lines().last().trim() == updatedCounts }

        val track = compose.onNodeWithTag("dimExitTrack")
        track.performTouchInput {
            swipe(Offset(height / 2f, center.y), Offset(width * 0.5f, center.y))
        }
        compose.onNodeWithTag("dimExitThumb").assertExists()
        track.performTouchInput {
            swipe(Offset(height / 2f, center.y), Offset(width - 1f, center.y))
        }
        compose.onNodeWithTag("dimExitThumb").assertDoesNotExist()
        compose.onNodeWithText("Question").assertExists()
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Second question"))
        compose.runOnIdle { assertEquals(listOf(true, false), pocketStates) }
    }

    @Test
    fun setupAutoOpensDecksOnlyWhenEnabledAndReady() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val name = "auto_open_decks_test"
        context.deleteSharedPreferences(name)
        val config = ReviewConfiguration(context, name)
        val status = androidx.compose.runtime.mutableStateOf(AnkiDroidAccess.Status.NEEDS_PERMISSION)
        val media = androidx.compose.runtime.mutableStateOf(false)
        val bluetooth = androidx.compose.runtime.mutableStateOf(false)
        val connected = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(configuration = config, ankiDecks = AnkiDroidAccess.DeckList(status.value),
                    ankiMediaGranted = media.value, bluetoothGranted = bluetooth.value,
                    glassesConnected = connected.value)
            }
        }
        fun assertSetup() {
            compose.onNodeWithText("Continue to decks").assertExists()
            compose.onNodeWithText("Choose a deck").assertDoesNotExist()
        }
        assertSetup()
        compose.onNodeWithText("Keyboard & G2 test").assertDoesNotExist()
        compose.onNodeWithText("R1 input test").assertDoesNotExist()
        compose.onNodeWithText("Configuration").assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(config.autoOpenDecks)
            config.autoOpenDecks(true)
            assertTrue(ReviewConfiguration(context, name).autoOpenDecks)
            connected.value = true
        }
        assertSetup()
        compose.runOnIdle { status.value = AnkiDroidAccess.Status.READY }
        assertSetup()
        compose.runOnIdle { media.value = true }
        assertSetup()
        compose.runOnIdle {
            bluetooth.value = true
            connected.value = false
        }
        assertSetup()
        compose.runOnIdle { connected.value = true }
        compose.onNodeWithText("Choose a deck").assertIsDisplayed()
        pressBack()
        assertSetup()
    }

    private fun openDeck(source: FakeReviewSource = FakeReviewSource()) {
        show(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics"))), source)
        click("Continue to decks")
        click("Physics")
    }

    private fun show(
        decks: AnkiDroidAccess.DeckList,
        source: ReviewSource = FakeReviewSource()
    ) {
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(ankiDecks = decks, reviewSource = source,
                    ankiMediaGranted = true)
            }
        }
    }

    private class FakeCardMedia(
        private val files: Map<String, android.net.Uri> = emptyMap()
    ) : CardMediaAccess {
        var opens = 0
        override fun openMedia(name: String): android.os.ParcelFileDescriptor? {
            opens++
            return files[name]?.path?.let {
                android.os.ParcelFileDescriptor.open(java.io.File(it), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }
        val played = mutableListOf<List<String>>()
        override suspend fun play(names: List<String>, onError: () -> Unit) { played.add(names) }
        override fun stop() = Unit
    }

    private class FakeReviewSource(
        private val answerHtml: String? = null,
        private val questionAudio: List<String> = emptyList(),
        private val nextReviewTimes: List<String> = emptyList(),
        private val questionHtml: String? = null,
        cardCount: Int = 2,
        private val emptyDeckId: Long? = null,
        private val css: String = ""
    ) : ReviewSource {
        val operations = mutableListOf<String>()
        val ratings = mutableListOf<ReviewRating>()
        var ratingResult = RatingResult.SAVED
        private val answered = mutableSetOf<CardKey>()
        private val cards = listOf("First", "Second").take(cardCount).mapIndexed { index, label ->
            ReviewCard(CardKey(index.toLong(), 0), 0,
                ReviewSide.fromAnki(questionHtml ?: "$label question"), ReviewSide.fromAnki(answerHtml ?: "$label answer"),
                questionAudio = questionAudio, nextReviewTimes = nextReviewTimes, css = css)
        }

        override suspend fun selectDeck(deckId: Long) {
            operations += "select:$deckId"
        }

        override suspend fun next(deckId: Long): ReviewCard? {
            operations += "next:$deckId"
            if (deckId == emptyDeckId) return null
            return cards.firstOrNull { it.key !in answered }
        }

        override suspend fun deckCounts(deckId: Long) = AnkiDroidAccess.DeckCounts(cards.size - answered.size, 3, 4)

        override suspend fun undo(card: ReviewCard): Boolean {
            operations += "undo"
            return answered.remove(card.key)
        }

        override suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult {
            operations += "rate"
            ratings += rating
            if (ratingResult == RatingResult.SAVED) answered += card.key
            return ratingResult
        }
    }

    private fun ring(handler: ((ControllerSignal) -> Boolean)?, type: Int) {
        compose.runOnIdle { assertTrue(checkNotNull(handler)(ControllerSignal("r1:$type"))) }
    }

    private fun click(label: String) {
        val node = compose.onNode(hasText(label) and hasClickAction())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
}
