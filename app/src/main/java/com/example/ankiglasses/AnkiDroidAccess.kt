package com.example.ankiglasses

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import org.json.JSONArray
import org.json.JSONException

internal object AnkiDroidAccess {
    const val PACKAGE = "com.ichi2.anki"
    const val PERMISSION = "$PACKAGE.permission.READ_WRITE_DATABASE"
    const val MEDIA_PERMISSION = "$PACKAGE.permission.READ_COLLECTION_MEDIA"
    private const val AUTHORITY = "$PACKAGE.flashcards"
    val root: Uri = Uri.parse("content://$AUTHORITY")
    fun mediaUri(filename: String): Uri =
        root.buildUpon().appendPath("media").appendPath("files").appendPath(filename).build()

    enum class Status { CHECKING, NOT_INSTALLED, NEEDS_PERMISSION, UNAVAILABLE, READY }

    data class DeckCounts(val new: Int, val learn: Int, val due: Int)
    data class Deck(val id: Long, val name: String, val counts: DeckCounts? = null)
    data class DeckList(val status: Status, val decks: List<Deck> = emptyList())

    @Suppress("DEPRECATION")
    fun loadDecks(context: Context): DeckList {
        val packages = context.packageManager
        try {
            packages.getApplicationInfo(PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return DeckList(Status.NOT_INSTALLED)
        }
        if (packages.resolveContentProvider(AUTHORITY, 0)?.packageName != PACKAGE) {
            return DeckList(Status.UNAVAILABLE)
        }
        if (context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            return DeckList(Status.NEEDS_PERMISSION)
        }
        return try {
            context.contentResolver.query(Uri.withAppendedPath(root, "decks"),
                arrayOf("deck_id", "deck_name", "deck_count"), null, null, null)
                ?.use(::readDecks) ?: DeckList(Status.UNAVAILABLE)
        } catch (error: SecurityException) {
            Log.w("AnkiDroidAccess", "AnkiDroid refused deck access", error)
            if (context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED) {
                DeckList(Status.UNAVAILABLE)
            } else {
                DeckList(Status.NEEDS_PERMISSION)
            }
        } catch (error: IllegalArgumentException) {
            Log.w("AnkiDroidAccess", "AnkiDroid deck endpoint unavailable", error)
            DeckList(Status.UNAVAILABLE)
        } catch (error: IllegalStateException) {
            Log.w("AnkiDroidAccess", "AnkiDroid collection not ready", error)
            DeckList(Status.UNAVAILABLE)
        } catch (error: SQLiteException) {
            Log.w("AnkiDroidAccess", "AnkiDroid could not read its collection", error)
            DeckList(Status.UNAVAILABLE)
        }
    }

    internal fun readDecks(cursor: Cursor): DeckList {
        val id = cursor.getColumnIndexOrThrow("deck_id")
        val name = cursor.getColumnIndexOrThrow("deck_name")
        val counts = cursor.getColumnIndex("deck_count")
        return DeckList(Status.READY, buildList {
            while (cursor.moveToNext()) {
                val title = requireNotNull(cursor.getString(name)) { "Missing deck name" }
                require(!cursor.isNull(id)) { "Missing deck ID" }
                val rawCounts = if (counts >= 0) cursor.getString(counts) else null
                add(Deck(cursor.getLong(id), title, rawCounts?.let(::parseDeckCounts)))
            }
        })
    }

    internal fun parseDeckCounts(raw: String): DeckCounts? {
        val values = try {
            JSONArray(raw)
        } catch (error: JSONException) {
            Log.w("AnkiDroidAccess", "Invalid deck counts returned by AnkiDroid", error)
            return null
        }
        // The provider returns learning, review, new; the UI shows new, learning, due.
        val learn = values.optInt(0, -1)
        val due = values.optInt(1, -1)
        val new = values.optInt(2, -1)
        if (minOf(new, learn, due) < 0) {
            Log.w("AnkiDroidAccess", "Incomplete deck counts returned by AnkiDroid")
            return null
        }
        return DeckCounts(new, learn, due)
    }
}
