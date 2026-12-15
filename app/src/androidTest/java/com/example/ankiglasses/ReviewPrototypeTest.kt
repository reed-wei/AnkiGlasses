package com.example.ankiglasses

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewPrototypeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun sampleCardCanBeFlippedRatedAndRestored() {
        openSampleCard()
        compose.onNodeWithTag("reviewAnswer").assertDoesNotExist()
        compose.onNode(hasText("Good") and hasClickAction()).assertDoesNotExist()

        click("Flip card")
        compose.onNodeWithTag("reviewAnswer").assertExists()
        click("Good")
        compose.onNodeWithText("Card 2 of 3").assertExists()
        click("Undo")
        compose.onNodeWithText("Card 1 of 3").assertExists()
        compose.onNodeWithTag("reviewAnswer").assertExists()
    }

    @Test
    fun dimModeRequiresAFullSlideAndPreservesCurrentCard() {
        openSampleCard()
        click("Flip card")
        click("Dim mode")
        compose.onNode(hasText("Enter dim mode") and hasClickAction()).performClick()
        compose.onNodeWithTag("reviewAnswer").assertDoesNotExist()
        compose.onNodeWithTag("dimExitThumb").assertDoesNotExist()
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
        compose.onNodeWithTag("reviewAnswer").assertExists()
    }

    @Test
    fun hardwareTestRemainsAccessibleFromSetup() {
        click("Keyboard & G2 test")
        compose.onNodeWithText("Find Even G2").assertExists()
        click("Back to setup")
        compose.onNodeWithText("Continue to sample decks").assertExists()
    }

    private fun openSampleCard() {
        click("Continue to sample decks")
        click("Spanish Vocabulary")
    }

    private fun click(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
    }
}
