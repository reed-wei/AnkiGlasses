package com.example.ankiglasses

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class ReviewMedia(private val context: Context) {
    private val preferences = context.getSharedPreferences("review_media", Context.MODE_PRIVATE)
    private var player: MediaPlayer? = null
    private var generation = 0L

    fun rememberFolder(uri: Uri) {
        if (preferences.getString("folder", null) == uri.toString()) return
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val prior = preferences.getString("folder", null)
        preferences.edit().putString("folder", uri.toString()).apply()
        if (prior != null) {
            try {
                context.contentResolver.releasePersistableUriPermission(Uri.parse(prior), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (error: SecurityException) {
                Log.d("ReviewMedia", "Previous media permission was already removed", error)
            }
        }
    }

    fun hasFolder(): Boolean = preferences.contains("folder")

    private suspend fun audioUris(names: List<String>): List<Uri> = withContext(Dispatchers.IO) {
        val folder = Uri.parse(checkNotNull(preferences.getString("folder", null)))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val id = DocumentsContract.Document.COLUMN_DOCUMENT_ID
        val name = DocumentsContract.Document.COLUMN_DISPLAY_NAME
        val mime = DocumentsContract.Document.COLUMN_MIME_TYPE
        val wanted = names.toSet()
        val found = mutableMapOf<String, Uri>()
        checkNotNull(context.contentResolver.query(children, arrayOf(id, name, mime), null, null, null)).use { cursor ->
            while (found.size < wanted.size && cursor.moveToNext()) {
                val filename = cursor.getString(1)
                if (filename in wanted && cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) {
                    found[filename] = DocumentsContract.buildDocumentUriUsingTree(folder, cursor.getString(0))
                }
            }
        }
        names.map { checkNotNull(found[it]) { "An audio file was not found in the selected folder" } }
    }

    suspend fun play(names: List<String>, onError: () -> Unit) {
        stop()
        val request = generation
        val files = try {
            audioUris(names)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            Log.w("ReviewMedia", "Could not locate card audio", error)
            if (generation == request) onError()
            return
        }
        if (generation != request) return
        fun playAt(index: Int) {
            if (index >= files.size) return
            val current = MediaPlayer()
            player = current
            try {
                current.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                current.setDataSource(context, files[index])
                current.setOnPreparedListener { if (player === current) it.start() }
                current.setOnCompletionListener {
                    if (player === it) {
                        releasePlayer()
                        playAt(index + 1)
                    }
                }
                current.setOnErrorListener { failed, what, extra ->
                    if (player === failed) {
                        Log.w("ReviewMedia", "Audio player error ($what, $extra)")
                        stop()
                        onError()
                    }
                    true
                }
                current.prepareAsync()
            } catch (error: java.io.IOException) {
                Log.w("ReviewMedia", "Could not open card audio", error)
                stop()
                onError()
            } catch (error: RuntimeException) {
                Log.w("ReviewMedia", "Could not start card audio", error)
                stop()
                onError()
            }
        }
        playAt(0)
    }

    fun stop() {
        generation++
        releasePlayer()
    }

    private fun releasePlayer() {
        player?.release()
        player = null
    }
}
