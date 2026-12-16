package com.example.ankiglasses

import android.database.MatrixCursor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ankiglasses.ui.theme.AnkiGlassesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewPrototypeTest {
    @get:Rule val compose = createComposeRule()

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
    fun skipAndUndoDoNotSubmitRatings() {
        val source = FakeReviewSource()
        openDeck(source)
        compose.onNodeWithText("First question").assertExists()
        click("Skip for this session")
        compose.onNodeWithText("Second question").assertExists()
        click("Undo skip")
        compose.onNodeWithText("First question").assertExists()
        compose.runOnIdle { assertTrue(source.ratings.isEmpty()) }
    }

    @Test
    fun audioTagsAreParsedInOrderAndRemovedFromVisibleMarkup() {
        val side = ReviewSide.fromAnki("<b>Hello</b>[sound:a #1.mp3][sound:b.ogg]")
        assertEquals("Hello", side.preview)
        assertEquals(listOf("a #1.mp3", "b.ogg"), side.audio)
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
    fun lensUsesNarrowVerticalLabelsOnBothSides() {
        openDeck()
        val grid = compose.onNodeWithTag("lensGrid").fetchSemanticsNode().boundsInRoot
        val audio = compose.onNodeWithText("Play audio").fetchSemanticsNode().boundsInRoot
        val undo = compose.onNodeWithText("Undo").fetchSemanticsNode().boundsInRoot
        val up = compose.onNodeWithText("Scroll up").fetchSemanticsNode().boundsInRoot
        val down = compose.onNodeWithText("Scroll down").fetchSemanticsNode().boundsInRoot
        assertTrue(audio.height > audio.width && undo.height > undo.width)
        assertTrue(up.height > up.width && down.height > down.width)
        assertTrue(audio.center.x < grid.center.x && up.center.x > grid.center.x)
        assertTrue(audio.center.y < undo.center.y && up.center.y < down.center.y)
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
                ReviewPrototype(onHardwareTest = onHardwareTest, ankiDecks = decks, reviewSource = source)
            }
        }
    }

    private class FakeReviewSource : ReviewSource {
        val ratings = mutableListOf<ReviewRating>()
        var ratingResult = RatingResult.SAVED
        private val answered = mutableSetOf<CardKey>()
        private val cards = listOf("First", "Second").mapIndexed { index, label ->
            ReviewCard(CardKey(index.toLong(), 0), 0,
                ReviewSide.fromAnki("$label question"), ReviewSide.fromAnki("$label answer"))
        }

        override suspend fun next(deckId: Long, skipped: Set<CardKey>) =
            cards.firstOrNull { it.key !in answered && it.key !in skipped }

        override suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult {
            ratings += rating
            if (ratingResult == RatingResult.SAVED) answered += card.key
            return ratingResult
        }
    }

    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    }
}
