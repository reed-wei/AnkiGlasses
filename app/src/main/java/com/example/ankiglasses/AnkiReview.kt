package com.example.ankiglasses

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor

internal data class CardKey(val noteId: Long, val ordinal: Int)

internal data class ReviewSide(
    val html: String,
    val audio: List<String>,
    val containsScript: Boolean = false,
    val frontDisclosure: CardFrontDisclosure? = null
) {
    val preview: String get() = HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()

    companion object {
        private val sound = Regex("""\[sound:([^\]\r\n]+)]""", RegexOption.IGNORE_CASE)
        private val hidden = Regex("""<(style|script)\b[^>]*>[\s\S]*?</\1\s*>""", RegexOption.IGNORE_CASE)
        private val script = Regex("""<script\b""", RegexOption.IGNORE_CASE)
        private val avReference = Regex("""\[anki:play:([qa]):\d+]""")
        private val hiddenStyle = Regex("""(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\s*(?:!important\s*)?(?=;|$)""",
            RegexOption.IGNORE_CASE)

        fun fromAnki(raw: String): ReviewSide {
            if (raw.contains("<button", ignoreCase = true)) {
                CardFrontDisclosure.extract(raw)?.let { return it.collapsed.copy(frontDisclosure = it) }
            }
            return parseMarkup(raw)
        }

        internal fun parseMarkup(raw: String): ReviewSide {
            val markup = hidden.replace(raw) { if (it.groupValues[1].equals("style", true)) it.value else "" }
            val doc = Jsoup.parse(markup)
            doc.select("audio, button, a.replay-button, a.soundLink, a[href^=playsound:]").remove()
            val clips = mutableListOf<String>()
            NodeTraversor.traverse({ node, _ ->
                if (node is TextNode && node.parent() is org.jsoup.nodes.Element) {
                    val parent = node.parent() as org.jsoup.nodes.Element
                    val excluded = (sequenceOf(parent) + parent.parents().asSequence()).any {
                        it.normalName() in setOf("style", "video", "iframe", "object", "template") ||
                            it.hasAttr("hidden") || hiddenStyle.containsMatchIn(it.attr("style")) ||
                            (it.normalName() == "details" && !it.hasAttr("open"))
                    }
                    if (!excluded) sound.findAll(node.wholeText).forEach {
                        localCardImageName(it.groupValues[1])?.let(clips::add)
                    }
                }
            }, doc.body())
            return ReviewSide(avReference.replace(sound.replace(doc.html(), ""), ""), clips,
                containsScript = script.containsMatchIn(raw))
        }

        // The provider substitutes both sides' AV references with [sound:…], including {{FrontSide}}.
        internal fun audioForSide(markup: String, references: String, side: String): List<String> {
            var sourceOffset = 0
            var markupOffset = 0
            val filtered = StringBuilder()
            for (ref in avReference.findAll(references)) {
                val prefix = references.substring(sourceOffset, ref.range.first)
                if (!markup.startsWith(prefix, markupOffset)) return audioMismatch()
                filtered.append(prefix)
                markupOffset += prefix.length
                val replacement = if (markup.startsWith(ref.value, markupOffset)) ref.value else {
                    sound.matchAt(markup, markupOffset)?.value ?: return audioMismatch()
                }
                if (ref.groupValues[1] == side) filtered.append(replacement)
                markupOffset += replacement.length
                sourceOffset = ref.range.last + 1
            }
            val tail = references.substring(sourceOffset)
            if (markup.substring(markupOffset) != tail) return audioMismatch()
            return fromAnki(filtered.append(tail).toString()).audio.filterNot(LensCardPreview::isVideoFile)
        }

        private fun audioMismatch(): List<String> {
            android.util.Log.w("AnkiReview", "Rendered card media references did not match; skipping autoplay")
            return emptyList()
        }
    }
}

internal data class ReviewCard(
    val key: CardKey,
    val reps: Int,
    val front: ReviewSide,
    val back: ReviewSide,
    val shownAt: Long = SystemClock.elapsedRealtime(),
    val questionAudio: List<String> = front.audio,
    val answerAudio: List<String> = back.audio,
    val autoplay: Boolean = true,
    val replayQuestion: Boolean = true
)

internal enum class ReviewRating(val ease: Int, val label: Int) {
    AGAIN(1, R.string.review_again), HARD(2, R.string.review_hard),
    GOOD(3, R.string.review_good), EASY(4, R.string.review_easy)
}

internal enum class RatingResult { SAVED, REJECTED, CHANGED, UNCONFIRMED }

internal interface ReviewSource {
    suspend fun next(deckId: Long): ReviewCard?
    suspend fun rate(card: ReviewCard, rating: ReviewRating): RatingResult
}

internal class AnkiReview(private val resolver: ContentResolver, private val root: Uri) : ReviewSource {
    private val schedule = root.buildUpon().appendPath("schedule").build()

    override suspend fun next(deckId: Long): ReviewCard? = withContext(Dispatchers.IO) {
        val next = checkNotNull(resolver.query(
            schedule, arrayOf("note_id", "ord"), "limit=?, deckID=?",
            arrayOf("1", deckId.toString()), null
        )) { "AnkiDroid returned no review cursor" }.use { cursor ->
            if (cursor.moveToFirst()) CardKey(
                cursor.getLong(cursor.getColumnIndexOrThrow("note_id")),
                cursor.getInt(cursor.getColumnIndexOrThrow("ord"))
            ) else null
        } ?: return@withContext null

        val columns = arrayOf("question", "answer", "reps", "deck_id", "original_deck_id", "question_simple", "answer_simple")
        checkNotNull(resolver.query(cardUri(next), columns, null, null, null))
            .use { cursor ->
                check(cursor.moveToFirst()) { "Scheduled card was not found" }
                val question = cursor.getString(0)
                val answer = cursor.getString(1)
                val front = ReviewSide.fromAnki(question)
                val back = ReviewSide.fromAnki(answer)
                val questionAudio = if (front.audio.isEmpty()) emptyList()
                    else ReviewSide.audioForSide(question, cursor.getString(5), "q")
                val answerAudio = if (back.audio.isEmpty()) emptyList()
                    else ReviewSide.audioForSide(answer, cursor.getString(6), "a")
                val options = if (questionAudio.isNotEmpty() || answerAudio.isNotEmpty()) {
                    deckAudioOptions(cursor.getLong(4).takeUnless { it == 0L } ?: cursor.getLong(3))
                } else null
                ReviewCard(
                    next, cursor.getInt(2), front, back,
                    questionAudio = questionAudio,
                    answerAudio = answerAudio,
                    autoplay = options?.optBoolean("autoplay", true) == true,
                    replayQuestion = options?.optBoolean("replayq", true) == true
                )
            }
    }

    private fun deckAudioOptions(deckId: Long): JSONObject? {
        val uri = root.buildUpon().appendPath("decks").appendPath(deckId.toString()).build()
        return try {
            val options = resolver.query(uri, arrayOf("options"), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            if (options == null) {
                android.util.Log.w("AnkiReview", "No deck audio options returned; skipping autoplay")
                null
            } else JSONObject(options)
        } catch (error: org.json.JSONException) {
            android.util.Log.w("AnkiReview", "Invalid deck audio options; skipping autoplay", error)
            null
        } catch (error: IllegalArgumentException) {
            android.util.Log.w("AnkiReview", "Could not query deck audio options", error)
            null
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
