package com.example.ankiglasses

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

internal class ReviewSession(private val source: ReviewSource, private var deckId: Long) {
    var card by mutableStateOf<ReviewCard?>(null)
        private set
    var flipped by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var countsRevision by mutableIntStateOf(0)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    var needsReload by mutableStateOf(false)
        private set
    var queueExhausted by mutableStateOf(false)
        private set
    val side get() = card?.let { if (flipped) it.back else it.front }
    private var lastRated: ReviewCard? = null
    private var deckSelected = false

    suspend fun readDeckCounts(): AnkiDroidAccess.DeckCounts? = try {
        source.deckCounts(deckId)
    } catch (error: CancellationException) {
        throw error
    } catch (error: RuntimeException) {
        Log.w("ReviewSession", "Unable to refresh deck counts", error)
        null
    }

    suspend fun load() = runOperation {
        if (!deckSelected) {
            source.selectDeck(deckId)
            deckSelected = true
        }

        loadNext()
    }

    suspend fun loadIfNeeded() {
        if (!deckSelected) load()
    }

    suspend fun refreshAfterSync(onDeckChanged: (AnkiDroidAccess.Deck) -> Unit) = runOperation {
        lastRated = null
        show(null)
        deckSelected = false
        val next = source.nextAfterSync(deckId)
        val nextDeckId = next?.deckId ?: deckId
        if (nextDeckId != deckId) {
            val nextDeck = checkNotNull(source.deckInfo(nextDeckId)) { "Scheduled deck was not found" }
            source.openDeckAfterSync(nextDeckId)
            deckId = nextDeckId
            onDeckChanged(nextDeck)
        } else {
            source.selectDeck(deckId)
        }
        deckSelected = true
        showScheduled(next ?: source.next(deckId))
    }

    fun flip() {
        if (!busy && !needsReload && card != null) flipped = true
    }

    suspend fun rate(rating: ReviewRating) = runOperation {
        val current = card ?: return@runOperation
        if (!flipped || needsReload) return@runOperation
        when (source.rate(current, rating)) {
            RatingResult.SAVED -> {
                lastRated = current
                // Clear the answered card before fetching; a fetch failure must not allow re-rating.
                show(null)
                loadNext()
            }
            RatingResult.REJECTED -> message = R.string.review_rating_rejected
            RatingResult.CHANGED, RatingResult.UNCONFIRMED -> {
                lastRated = null
                needsReload = true
                message = R.string.review_rating_unconfirmed
            }
        }
    }

    suspend fun undo() = runOperation {
        val previous = lastRated
        lastRated = null
        if (previous == null) {
            message = R.string.review_undo_unavailable
        } else if (source.undo(previous)) {
            show(previous.copy(shownAt = android.os.SystemClock.elapsedRealtime()))
        } else message = R.string.review_undo_failed
    }

    private suspend fun loadNext() {
        showScheduled(source.next(deckId))
    }

    private fun showScheduled(next: ReviewCard?) {
        show(next)
        queueExhausted = next == null
    }

    private fun show(next: ReviewCard?) {
        card = next
        flipped = false
        needsReload = false
        message = null
    }

    private suspend fun runOperation(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        queueExhausted = false
        message = null
        try {
            operation()
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            Log.w("ReviewSession", "AnkiDroid review operation failed", error)
            if (needsReload) message = R.string.review_rating_unconfirmed
            else message = R.string.review_load_failed
        } finally {
            countsRevision++
            busy = false
        }
    }
}
