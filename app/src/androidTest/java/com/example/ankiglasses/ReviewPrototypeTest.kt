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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso.pressBack
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewPrototypeTest {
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
        click("Continue to decks")
        compose.runOnIdle { assertTrue(hostView.keepScreenOn) }
        pressBack()
        compose.onNodeWithText("Continue to decks").assertExists()
        compose.runOnIdle { assertFalse(hostView.keepScreenOn) }
    }

    @Test
    fun showsProviderDecksAndOpensTheSelectedDeck() {
        val result = MatrixCursor(arrayOf("deck_name", "deck_id")).use { cursor ->
            cursor.addRow(arrayOf("Languages::Japanese", 4_000_000_001L))
            cursor.addRow(arrayOf("Physics", 4_000_000_002L))
            AnkiDroidAccess.readDecks(cursor)
        }
        assertEquals(4_000_000_001L, result.decks.first().id)
        show(result)
        click("Continue to decks")
        compose.onNode(hasText("Languages::Japanese") and hasClickAction()).assertExists()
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
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Visible answer"))
        compose.runOnIdle {
            assertFalse(pages.last().center.contains("Show Front Content"))
            assertTrue(pages.last().cells[4].text.contains("▶"))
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
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Visible answer"))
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
    fun lensPreviewKeepsNativeAspectRatio() {
        openDeck()
        val grid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        assertTrue(kotlin.math.abs(grid.width - 2 * grid.height) <= 1f)
        val ratings = (8..11).map { compose.onNodeWithTag("lensCell$it").fetchSemanticsNode().boundsInRoot }
        ratings.forEach { assertTrue(kotlin.math.abs(it.width - grid.width / 4) <= 1f) }
        ratings.zipWithNext().forEach { (left, right) ->
            assertTrue(kotlin.math.abs(left.right - right.left) <= 1f)
        }
        for ((upper, lower) in listOf(4 to 5, 6 to 7)) {
            val top = compose.onNodeWithTag("lensCell$upper").fetchSemanticsNode().boundsInRoot
            val bottom = compose.onNodeWithTag("lensCell$lower").fetchSemanticsNode().boundsInRoot
            assertTrue(kotlin.math.abs(top.height - bottom.height) <= 1f)
            assertTrue(kotlin.math.abs(top.bottom - bottom.top) <= 1f)
        }
    }

    @Test
    fun nativeControlsAndCompressedCentralImageUseTheSameGeometryAsThePreview() {
        val source = android.graphics.Bitmap.createBitmap(288, 144, android.graphics.Bitmap.Config.ARGB_8888)
        source.eraseColor(android.graphics.Color.BLACK)
        source.setPixel(0, 0, android.graphics.Color.WHITE)
        val image = LensImage.encode(source)
        try {
            val page = LensPage.create("Decks", "Sync", listOf("Again", "Hard", "Good", "Easy"), "Card", image)
            assertEquals(listOf("Decks", "◀", "▶", "Sync"), page.cells.take(4).map { it.text.trim() })
            assertTrue(page.cells.take(4).all { it.text.startsWith(" ") })
            assertEquals(8, page.cells.size)
            assertEquals(3, page.cells[6].text.count { it == '│' })
            assertTrue(page.cells[4].text.contains("──") && !page.cells[4].text.contains("←"))
            assertTrue(page.cells[5].text.contains("──"))
            assertEquals(" ", page.center)
            val compressed = image.compressed
            assertTrue(compressed.size < 4096)
            val bmp = net.jpountz.lz4.LZ4Factory.safeInstance().fastDecompressor().decompress(compressed, 20_854)
            assertEquals(0x42, bmp[0].toInt())
            assertEquals(0x4d, bmp[1].toInt())
            assertEquals(0xf0, bmp[118 + 143 * 144].toInt() and 255)
            assertEquals(255, android.graphics.Color.green(image.preview.getPixel(0, 0)))
            assertEquals(0, android.graphics.Color.green(image.preview.getPixel(1, 0)))
        } finally {
            source.recycle()
            image.preview.recycle()
        }
    }

    @Test
    fun curvedUndoIconIsAnIndependentImageWithAReturnStroke() {
        val icon = LensImage.undoIcon()
        try {
            val page = LensPage.create("Decks", "Sync", listOf("Again", "Hard", "Good", "Easy"),
                "Card", null, undoIcon = icon)
            assertEquals(icon, page.image(LensImageSlot.UNDO))
            assertEquals(null, page.image(LensImageSlot.CARD))
            assertEquals(24, icon.preview.width)
            assertEquals(24, icon.preview.height)
            fun lit(x: Int, y: Int) = android.graphics.Color.green(icon.preview.getPixel(x, y)) > 120
            assertTrue(lit(9, 4) && lit(13, 9) && lit(13, 20))
            assertTrue(!lit(13, 14))
            val bmp = net.jpountz.lz4.LZ4Factory.safeInstance().fastDecompressor().decompress(icon.compressed, 406)
            assertEquals(0x42, bmp[0].toInt())
            val payload = G2Protocol.reviewPage(101, "ak", page).payload
            assertTrue(payload.toString(Charsets.ISO_8859_1).contains("akundo"))
        } finally {
            icon.preview.recycle()
        }
    }

    @Test
    fun flippingToAnAnswerWithUnavailableMediaKeepsItsText() {
        openDeck(FakeReviewSource(answerHtml = """<hr id="answer"><p>Visible answer</p><img src="diagram.png">"""))
        click("Flip card")
        compose.onNodeWithTag("lensGrid").assert(hasContentDescription("Visible answer"))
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
        val answer = (1..9).joinToString("<br>") { "Answer line $it" }
        openDeck(FakeReviewSource(answerHtml = answer))
        click("Flip card")
        val up = compose.onNode(hasText("Scroll up") and hasClickAction())
        val down = compose.onNode(hasText("Scroll down") and hasClickAction())
        up.assertIsNotEnabled()
        val lens = compose.onNodeWithTag("lensGrid")
        lens.assert(hasContentDescription((1..7).joinToString("\n") { "Answer line $it" }))
        click("Scroll down")
        lens.assert(hasContentDescription((2..8).joinToString("\n") { "Answer line $it" }))
        click("Scroll down")
        lens.assert(hasContentDescription((3..9).joinToString("\n") { "Answer line $it" }))
        down.assertIsNotEnabled()
        click("Scroll up")
        lens.assert(hasContentDescription((2..8).joinToString("\n") { "Answer line $it" }))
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
            assertTrue(pages.last().center.contains("Physics"))
            assertEquals(8, pages.last().cells.size)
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
                assertEquals(0, android.graphics.Color.green(bitmap.getPixel(0, 72)))
                assertEquals(255, android.graphics.Color.green(bitmap.getPixel(144, 72)))
                assertFalse(pages.last().center.contains("First question"))
                assertEquals(1, media.opens)
            }
            click("Scroll up")
            compose.runOnIdle {
                assertEquals(question, pages.last().cells.last())
                assertEquals(null, pages.last().picture)
            }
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
        private val questionAudio: List<String> = emptyList()
    ) : ReviewSource {
        val ratings = mutableListOf<ReviewRating>()
        var ratingResult = RatingResult.SAVED
        private val answered = mutableSetOf<CardKey>()
        private val cards = listOf("First", "Second").mapIndexed { index, label ->
            ReviewCard(CardKey(index.toLong(), 0), 0,
                ReviewSide.fromAnki("$label question"), ReviewSide.fromAnki(answerHtml ?: "$label answer"),
                questionAudio = questionAudio)
        }

        override suspend fun next(deckId: Long) = cards.firstOrNull { it.key !in answered }

        override suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult {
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
