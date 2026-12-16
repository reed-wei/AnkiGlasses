package com.example.ankiglasses

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class CardKey(val noteId: Long, val ordinal: Int)

internal data class ReviewSide(val html: String, val audio: List<String>) {
    val preview: String get() = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()

    companion object {
        private val sound = Regex("""\[sound:([^\]\r\n]+)]""", RegexOption.IGNORE_CASE)
        private val hidden = Regex("""<(style|script)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE)

        fun fromAnki(raw: String): ReviewSide {
            val markup = hidden.replace(raw, "")
            return ReviewSide(sound.replace(markup, ""), sound.findAll(markup).map { it.groupValues[1] }.toList())
        }
    }
}

internal data class ReviewCard(
    val key: CardKey,
    val reps: Int,
    val front: ReviewSide,
    val back: ReviewSide,
    val shownAt: Long = SystemClock.elapsedRealtime()
)

internal enum class ReviewRating(val ease: Int, val label: Int) {
    AGAIN(1, R.string.review_again), HARD(2, R.string.review_hard),
    GOOD(3, R.string.review_good), EASY(4, R.string.review_easy)
}

internal enum class RatingResult { SAVED, REJECTED, CHANGED, UNCONFIRMED }

internal interface ReviewSource {
    suspend fun next(deckId: Long, skipped: Set<CardKey>): ReviewCard?
    suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult
}

internal class AnkiReview(private val resolver: ContentResolver) : ReviewSource {
    private val root = Uri.parse("content://${AnkiDroidAccess.PACKAGE}.flashcards")
    private val schedule = root.buildUpon().appendPath("schedule").build()

    override suspend fun next(deckId: Long, skipped: Set<CardKey>): ReviewCard? = withContext(Dispatchers.IO) {
        val next = checkNotNull(resolver.query(
            schedule, arrayOf("note_id", "ord"), "limit=?, deckID=?",
            arrayOf((skipped.size + 1).toString(), deckId.toString()), null
        )) { "AnkiDroid returned no review cursor" }.use { cursor ->
            val note = cursor.getColumnIndexOrThrow("note_id")
            val ordinal = cursor.getColumnIndexOrThrow("ord")
            var candidate: CardKey? = null
            while (cursor.moveToNext()) {
                val key = CardKey(cursor.getLong(note), cursor.getInt(ordinal))
                if (key !in skipped) {
                    candidate = key
                    break
                }
            }
            candidate
        } ?: return@withContext null

        checkNotNull(resolver.query(cardUri(next), arrayOf("question", "answer", "reps"), null, null, null))
            .use { cursor ->
                check(cursor.moveToFirst()) { "Scheduled card was not found" }
                ReviewCard(
                    next,
                    cursor.getInt(cursor.getColumnIndexOrThrow("reps")),
                    ReviewSide.fromAnki(cursor.getString(cursor.getColumnIndexOrThrow("question"))),
                    ReviewSide.fromAnki(cursor.getString(cursor.getColumnIndexOrThrow("answer")))
                )
            }
    }

    override suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult = withContext(Dispatchers.IO) {
        if (reps(card.key) != card.reps) return@withContext RatingResult.CHANGED
        val update = ContentValues().apply {
            put("note_id", card.key.noteId)
            put("ord", card.key.ordinal)
            put("answer_ease", rating.ease)
            put("time_taken", (SystemClock.elapsedRealtime() - card.shownAt).coerceAtLeast(0))
        }
        try {
            val updated = resolver.update(schedule, update, null, null)
            if (updated == 0) return@withContext RatingResult.REJECTED
            // Some AnkiDroid versions report a row updated even if answering failed internally.
            if (updated == 1 && reps(card.key) == card.reps + 1) RatingResult.SAVED
            else RatingResult.UNCONFIRMED
        } catch (error: RuntimeException) {
            android.util.Log.w("AnkiReview", "Could not confirm the submitted rating", error)
            RatingResult.UNCONFIRMED
        }
    }

    private fun reps(key: CardKey): Int =
        checkNotNull(resolver.query(cardUri(key), arrayOf("reps"), null, null, null)).use {
            check(it.moveToFirst()) { "Card no longer exists" }
            it.getInt(it.getColumnIndexOrThrow("reps"))
        }

    private fun cardUri(key: CardKey): Uri = root.buildUpon().appendPath("notes")
        .appendPath(key.noteId.toString()).appendPath("cards").appendPath(key.ordinal.toString()).build()
}
