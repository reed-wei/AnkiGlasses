package com.example.ankiglasses

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class LegacyReviewApiTest {
    @Test
    fun switchesDeckBeforeRatingAndFetchesNextWithoutAddingAnUndoStep() = runBlocking {
        val provider = LegacyProvider()
        val source = AnkiReview(ContentResolver.wrap(provider), Uri.parse("content://legacy"))
        val session = ReviewSession(source, 2)

        session.load()
        assertEquals(CardKey(10, 0), session.card?.key)
        assertEquals(".card { color: red; }", session.card?.css)
        assertEquals(listOf("select", "fetch"), provider.operations)
        session.undo()
        assertEquals(listOf("select", "fetch"), provider.operations)

        session.flip()
        session.rate(ReviewRating.GOOD)
        assertEquals(CardKey(20, 0), session.card?.key)
        session.undo()
        assertEquals(CardKey(10, 0), session.card?.key)
        session.undo()
        assertEquals(listOf("select", "fetch", "rate", "fetch", "undo"), provider.operations)
        assertEquals(2L, provider.deck)
        assertEquals(0, provider.reps)
    }

    @Test
    fun postSyncRefreshOpensTheNextCardsDeckAndDiscardsOldUndo() = runBlocking {
        val provider = LegacyProvider()
        val session = ReviewSession(AnkiReview(ContentResolver.wrap(provider), Uri.parse("content://legacy")), 2)
        session.load()
        session.flip()
        session.rate(ReviewRating.GOOD)
        provider.queuedDeck = 3
        provider.operations.clear()
        var target: AnkiDroidAccess.Deck? = null
        session.refreshAfterSync { target = it }
        assertEquals(3L, target?.id)
        assertEquals(CardKey(30, 0), session.card?.key)
        assertEquals(false, session.flipped)
        assertEquals(listOf("fetch", "select"), provider.operations)
        assertEquals(3L, provider.deck)
        assertEquals(AnkiDroidAccess.DeckCounts(6, 4, 5), session.readDeckCounts())
        session.undo()
        assertEquals(listOf("fetch", "select"), provider.operations)
    }

    @Test
    fun roundTripsOneRatingInTestDeck() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveTestDeck") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val deck = AnkiDroidAccess.loadDecks(context).decks.single { it.name == "Test Deck" }
        val source = AnkiReview(context.contentResolver, AnkiDroidAccess.root)
        val session = ReviewSession(source, deck.id)
        session.load()
        val first = checkNotNull(session.card)
        val cardUri = AnkiDroidAccess.root.buildUpon().appendPath("notes")
            .appendPath(first.key.noteId.toString()).appendPath("cards")
            .appendPath(first.key.ordinal.toString()).build()
        checkNotNull(context.contentResolver.query(cardUri, arrayOf("deck_id"), null, null, null)).use {
            check(it.moveToFirst() && it.getLong(0) == deck.id) { "Refusing to rate outside Test Deck" }
        }
        session.flip()
        session.rate(ReviewRating.GOOD)
        val fetchError = session.message
        session.undo()
        assertEquals(first.key, session.card?.key)
        assertEquals(null, session.message)
        assertEquals(null, fetchError)
    }

    private class LegacyProvider : ContentProvider() {
        val operations = mutableListOf<String>()
        var deck = 1L
        var queuedDeck = 2L
        var reps = 0

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert: $uri")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) =
            error("Unexpected delete: $uri")

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?
        ): MatrixCursor = MatrixCursor(checkNotNull(projection).map { it }.toTypedArray()).apply {
            when (uri.pathSegments.first()) {
                "selected_deck" -> addRow(arrayOf(deck))
                "schedule" -> {
                    check(deck == 2L || deck == 3L)
                    check(selection == "limit=?" && selectionArgs?.toList() == listOf("1"))
                    operations += "fetch"
                    addRow(arrayOf(if (queuedDeck == 3L) 30L else if (reps == 0) 10L else 20L,
                        0, """["1m","6m","10m","4d"]"""))
                }
                "decks" -> {
                    check(uri.lastPathSegment == "3")
                    if (projection.toList() == listOf("deck_count")) addRow(arrayOf("[4,5,6]"))
                    else addRow(arrayOf(3L, "Updated deck", "[4,5,6]"))
                }
                "notes" -> {
                    val noteId = uri.pathSegments[1].toLong()
                    val cardReps = if (noteId == 10L) reps else 0
                    if (projection.toList() == listOf("mid")) addRow(arrayOf(42L))
                    else if (projection.toList() == listOf("reps")) addRow(arrayOf(cardReps))
                    else addRow(arrayOf("Question $noteId", "Answer $noteId", cardReps,
                        if (noteId == 30L) 3L else deck, 0L, "", ""))
                }
                "models" -> {
                    check(uri.lastPathSegment == "42" && projection.toList() == listOf("css"))
                    addRow(arrayOf(".card { color: red; }"))
                }
                else -> error("Unexpected query: $uri")
            }
        }

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
        ): Int {
            when (uri.lastPathSegment) {
                "selected_deck" -> {
                    deck = checkNotNull(values?.getAsLong("deck_id"))
                    operations += "select"
                }
                "schedule" -> {
                    check(deck == 2L)
                    check(values?.getAsLong("note_id") == 10L)
                    reps++
                    operations += "rate"
                }
                "undo" -> {
                    check(operations.last { it != "fetch" } == "rate")
                    reps--
                    operations += "undo"
                }
                else -> error("Unexpected update: $uri")
            }
            return 1
        }
    }
}
