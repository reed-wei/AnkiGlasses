package com.example.ankiglasses

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

internal class ReviewSession(private val source: ReviewSource, private val deckId: Long) {
    var card by mutableStateOf<ReviewCard?>(null)
        private set
    var flipped by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<Int?>(null)
        private set
    var needsReload by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set

    private val skipped = linkedMapOf<CardKey, ReviewCard>()
    val side get() = card?.let { if (flipped) it.back else it.front }

    suspend fun load() = runOperation { loadNext() }

    fun flip() {
        if (!busy && !needsReload && card != null) flipped = true
    }

    suspend fun skip() = runOperation {
        val current = card ?: return@runOperation
        if (needsReload) return@runOperation
        skipped[current.key] = current
        try {
            loadNext()
        } catch (error: Exception) {
            skipped.remove(current.key)
            throw error
        }
        canUndo = true
    }

    fun undoSkip() {
        if (busy || needsReload) return
        val last = skipped.entries.lastOrNull() ?: return
        val restored = last.value
        skipped.remove(last.key)
        canUndo = skipped.isNotEmpty()
        show(restored)
    }

    suspend fun rate(rating: ReviewRating) = runOperation {
        val current = card ?: return@runOperation
        if (!flipped || needsReload) return@runOperation
        when (source.rate(current, rating)) {
            RatingResult.SAVED -> {
                // Clear the answered card before fetching; a fetch failure must not allow re-rating.
                show(null)
                loadNext()
            }
            RatingResult.REJECTED -> message = R.string.review_rating_rejected
            RatingResult.CHANGED, RatingResult.UNCONFIRMED -> {
                needsReload = true
                message = R.string.review_rating_unconfirmed
            }
        }
    }

    private suspend fun loadNext() {
        show(source.next(deckId, skipped.keys.toSet()))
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
            busy = false
        }
    }
}
