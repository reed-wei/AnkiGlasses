package com.example.ankiglasses

import android.database.MatrixCursor
import android.view.View
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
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
import androidx.compose.ui.test.performClick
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
    fun keepsScreenOnInReviewButNotOnSetup() {
        lateinit var hostView: View
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY)
        compose.setContent {
            val view = LocalView.current
            SideEffect { hostView = view }
            AnkiGlassesTheme {
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, ankiMediaGranted = true)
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
            compose.onNodeWithText(label, useUnmergedTree = true).assertExists()
        }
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
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, reviewSource = source,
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
                pages.last().controlCells.take(4).map { it.text })
        }
        click("Good 10m")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Second question"))
        compose.waitUntil(4_000) {
            pages.last().cells.first().text.lines().getOrNull(1)?.trim() == "N:1 L:3 D:4"
        }
        repeat(3) { click("Slide forward") }
        compose.runOnIdle { assertEquals(LensControl.UNDO, pages.last().focusedControl) }
        click("Select")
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
            <p>Visible answer</p>[sound:hypertts-test.mp3]
            <button onclick="var x=document.getElementById('front');
            if(x.style.display==='none'){x.style.display='block';} else {x.style.display='none';}">
              Show Front Content
            </button>
            <div id="front" style="display:none;">Hidden question [sound:front.mp3]</div>
        """.trimIndent(), questionAudio = listOf("question.mp3"))
        val decks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics")))
        val pages = mutableListOf<LensPage>()
        val media = FakeCardMedia()
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, reviewSource = source, reviewMedia = media,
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
            assertEquals("Replay", pages.last().controlCells[4].text)
            assertFalse(pages.last().center.contains("Play audio"))
            assertEquals(listOf(listOf("question.mp3"), listOf("hypertts-test.mp3")), media.played)
            assertTrue(!pages.last().center.contains("Hidden question"))
        }
        click("Show Front Content")
        compose.runOnIdle {
            assertFalse(pages.last().center.contains("Hide Front Content"))
            assertFalse(pages.last().center.contains("Hidden question"))
            assertEquals(2, media.played.size)
        }
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(
            org.hamcrest.Matchers.containsString("Hidden question")
        )).check(androidx.test.espresso.assertion.ViewAssertions.matches(
            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()
        ))
        click("Hide Front Content")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription(answerPreview))
        click("Replay audio")
        compose.runOnIdle {
            assertEquals(listOf("question.mp3", "hypertts-test.mp3"), media.played.last())
        }
        val answer = kotlinx.coroutines.runBlocking { source.next(1) }!!.back
        assertEquals(listOf("hypertts-test.mp3"), answer.audio)
        assertEquals(listOf("hypertts-test.mp3", "front.mp3"), answer.frontDisclosure?.expanded?.audio)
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
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, ankiMediaGranted = true,
                    reviewSource = FakeReviewSource(), onLensPage = { it?.let(pages::add) },
                    configuration = configuration)
            }
        }
        click("Continue to decks")
        compose.runOnIdle {
            assertEquals(8, pages.last().controlCells.size)
            assertEquals(null, pages.last().focusedControl)
        }
        click("Slide forward")
        compose.runOnIdle { assertEquals(LensControl.SELECT, pages.last().focusedControl) }
        click("Slide forward")
        click("Select")
        compose.runOnIdle { assertTrue(pages.last().center.contains("▶ Second deck")) }
        click("Slide forward")
        click("Select")
        compose.runOnIdle { assertTrue(pages.last().center.contains("▶ First deck")) }
        click("Select")
        compose.runOnIdle { assertTrue(pages.last().center.contains("▶ Second deck")) }
        repeat(2) { click("Slide backward") }
        click("Select")
        compose.onNodeWithText("Question").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(8, pages.last().controlCells.size)
            assertEquals(null, pages.last().focusedControl)
            assertEquals("Flip", pages.last().controlCells.first().text)
        }
        click("Slide forward")
        compose.runOnIdle { assertEquals(LensControl.FLIP, pages.last().focusedControl) }
        click("Select")
        compose.onNodeWithText("Answer").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("Again", "Hard", "Good", "Easy"),
                pages.last().controlCells.take(4).map { it.text })
            assertEquals(null, pages.last().focusedControl)
        }
        click("Slide forward")
        compose.runOnIdle { assertEquals(LensControl.AGAIN, pages.last().focusedControl) }
        repeat(3) { click("Slide backward") }
        compose.runOnIdle { assertEquals(LensControl.DECKS, pages.last().focusedControl) }
        click("Select")
        compose.onNodeWithText("Choose a deck").assertIsDisplayed()
    }

    @Test
    fun syncReportsDispatchRatherThanCompletion() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val config = ReviewConfiguration(context, "sync_feedback_test").apply {
            restoreLayouts()
            updateLayout(LensControls.DECK, LensControlLayout(listOf(listOf(LensControl.SYNC), emptyList())))
        }
        val pages = mutableListOf<LensPage>()
        var requests = 0
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(onHardwareTest = {}, ankiMediaGranted = true, configuration = config,
                    ankiDecks = AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY),
                    onLensPage = { it?.let(pages::add) }, onSync = { ++requests == 1 })
            }
        }
        click("Continue to decks")
        click("Slide forward")
        click("Select")
        val requested = context.getString(R.string.review_sync_requested)
        val failed = context.getString(R.string.review_sync_request_failed)
        fun LensPage.status() = cells.first().text.trim()
        compose.waitUntil(4_000) { pages.any { it.status() == requested } }
        compose.waitUntil(4_000) { pages.last().status().contains("P:") }
        click("Select")
        compose.waitUntil(4_000) { pages.any { it.status() == failed } }
        compose.runOnIdle {
            assertTrue(pages.any {
                it.status() == context.getString(R.string.review_sync_requesting)
            })
            val active = pages.last { it.status() == requested }
            val restored = pages.drop(pages.indexOf(active) + 1).first { it.status().contains("P:") }
            assertTrue(active.hasSameLayoutAs(restored))
            for (slot in listOf(LensImageSlot.CONTROLS_TOP, LensImageSlot.CONTROLS_BOTTOM)) {
                assertTrue(checkNotNull(active.image(slot)).hasSamePixelsAs(restored.image(slot)))
            }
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
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, ankiMediaGranted = true,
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
            assertEquals(LensControl.ZOOM, front.move(LensControl.FLIP, -1))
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
        assertEquals(listOf(LensControl.SELECT, LensControl.VOLUME_UP, LensControl.VOLUME_DOWN),
            config.layout(LensControls.DECK, defaultDeck).columns[0])
        assertFalse(saved.contains("slot_DECK"))
        assertFalse(saved.getString("layout_DECK", "").orEmpty().contains("FORWARD"))
        config.restoreLayouts()
        compose.setContent {
            AnkiGlassesTheme {
                ConfigurationDialog(config, defaults, { _, finished -> finished() }) {}
            }
        }
        click("Customize buttons")
        fun choiceSize(text: String) = compose.onNode(hasText(text) and hasClickAction())
            .fetchSemanticsNode().boundsInRoot.size
        assertEquals(choiceSize("Decks"), choiceSize("Restore to default"))
        click("Decks")
        assertEquals(choiceSize("Column 1"), choiceSize("Column 2"))
        click("Column 2")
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
        compose.onNodeWithText("This column can hold at most 6 buttons.").assertIsDisplayed()
        compose.onNodeWithTag("dismissButtonLimit").performClick()
        compose.runOnIdle {
            assertEquals(defaultDeck.columns[1] + List(2) { LensControl.VOLUME_UP },
                ReviewConfiguration(context, name).layout(LensControls.DECK, defaultDeck).columns[1])
        }
        repeat(2) { compose.onNodeWithTag("selectedButton4").performClick() }
        click("Reorder")
        compose.onNodeWithTag("selectedButton1").performClick()
        compose.onNodeWithTag("selectedButton0").performClick()
        compose.runOnIdle {
            assertEquals(listOf(LensControl.VOLUME_DOWN, LensControl.VOLUME_UP,
                LensControl.BRIGHTNESS_UP, LensControl.BRIGHTNESS_UP),
                config.layout(LensControls.DECK, defaultDeck).columns[1])
        }
        compose.onNodeWithText("Tap a button, then tap where to move it.").assertIsDisplayed()
        compose.onNodeWithTag("selectedButton1").performClick()
        compose.onNodeWithTag("selectedButton0").performClick()
        compose.runOnIdle { assertEquals(defaultDeck, config.layout(LensControls.DECK, defaultDeck)) }
        click("Back")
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
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, reviewSource = source,
                    ankiMediaGranted = true, configuration = config)
            }
        }
        click("Continue to decks")
        click("Physics")
        val grid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(grid.width - 2 * grid.height) <= 1f)
        val flip = compose.onNodeWithTag("lensCell0").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(flip.width - 88f / 576 * grid.width) <= 1f)
        click("Flip card")
        val answerGrid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(answerGrid.width - 2 * answerGrid.height) <= 1f)
        val ratings = (0..3).map { compose.onNodeWithTag("lensCell$it").fetchSemanticsNode().boundsInRoot }
        ratings.forEach {
            assertTrue("Rating bounds $it, answer grid $answerGrid",
                kotlin.math.abs(it.width - flip.width) <= 1f)
        }
        ratings.zipWithNext().forEach { (left, right) ->
            assertTrue(kotlin.math.abs(left.bottom - right.top) <= 1f)
        }
        for ((upper, lower) in listOf(2 to 3, 6 to 7)) {
            val top = compose.onNodeWithTag("lensCell$upper").fetchSemanticsNode().boundsInRoot
            val bottom = compose.onNodeWithTag("lensCell$lower").fetchSemanticsNode().boundsInRoot
            assertTrue(kotlin.math.abs(top.height - bottom.height) <= 2f)
            assertTrue(kotlin.math.abs(top.bottom - bottom.top) <= 1f)
        }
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
                ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, ankiMediaGranted = granted.value,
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
            assertEquals(6, page.cells.size)
            val (status, frame) = page.cells
            assertEquals(status.width, frame.x)
            assertEquals(LensPage.WIDTH, frame.x + frame.width)
            assertTrue(frame.borderWidth > 0 && frame.borderRadius > 0)
            assertEquals(frame.width, page.cells.drop(2).sumOf { it.width })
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
                    ReviewPrototype(onHardwareTest = {}, ankiDecks = decks, reviewSource = source, reviewMedia = media,
                        ankiMediaGranted = true, onLensPage = { it?.let(pages::add) })
                }
            }
            click("Continue to decks")
            click("Physics")
            lateinit var question: LensCell
            compose.runOnIdle { question = pages.last().cells.last() }
            click("Flip card")
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Scroll down") and
                    isEnabled() and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle {
                assertEquals(question, pages.last().cells.last())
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
                assertEquals(1, media.opens)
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
                assertEquals(question, pages.last().cells.last())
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
            compose.runOnIdle { assertEquals(question, pages.last().cells.last()) }
        } finally {
            image.recycle()
            file.delete()
        }
    }

    @Test
    fun dimModeRequiresAFullSlideAndPreservesCurrentDeck() {
        openDeck()
        click("Dim mode")
        compose.onNode(hasText("Enter dim mode") and hasClickAction()).performClick()
        compose.onNodeWithTag("lensGrid").assertDoesNotExist()
        compose.onNodeWithTag("dimSurface").performTouchInput { doubleClick() }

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
    }

    @Test
    fun hardwareTestRemainsAccessibleFromSetup() {
        var launched = false
        show(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.NOT_INSTALLED)) { launched = true }
        click("Keyboard & G2 test")
        compose.runOnIdle { assertTrue(launched) }
    }

    private fun openDeck(source: FakeReviewSource = FakeReviewSource()) {
        show(AnkiDroidAccess.DeckList(AnkiDroidAccess.Status.READY, listOf(AnkiDroidAccess.Deck(1, "Physics"))), source)
        click("Continue to decks")
        click("Physics")
    }

    private fun show(
        decks: AnkiDroidAccess.DeckList,
        source: ReviewSource = FakeReviewSource(),
        onHardwareTest: () -> Unit = {}
    ) {
        compose.setContent {
            AnkiGlassesTheme {
                ReviewPrototype(onHardwareTest = onHardwareTest, ankiDecks = decks, reviewSource = source,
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
        private val questionHtml: String? = null
    ) : ReviewSource {
        val operations = mutableListOf<String>()
        val ratings = mutableListOf<ReviewRating>()
        var ratingResult = RatingResult.SAVED
        private val answered = mutableSetOf<CardKey>()
        private val cards = listOf("First", "Second").mapIndexed { index, label ->
            ReviewCard(CardKey(index.toLong(), 0), 0,
                ReviewSide.fromAnki(questionHtml ?: "$label question"), ReviewSide.fromAnki(answerHtml ?: "$label answer"),
                questionAudio = questionAudio, nextReviewTimes = nextReviewTimes)
        }

        override suspend fun selectDeck(deckId: Long) {
            operations += "select:$deckId"
        }

        override suspend fun next(deckId: Long): ReviewCard? {
            operations += "next:$deckId"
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

    private fun click(label: String) {
        val node = compose.onNode(hasText(label) and hasClickAction())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
}
