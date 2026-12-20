package com.example.ankiglasses

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log

internal interface CardMediaAccess {
    fun openMedia(name: String): ParcelFileDescriptor?
    suspend fun play(names: List<String>, onError: () -> Unit)
    fun stop()
}

internal class ReviewMedia(private val context: Context) : CardMediaAccess {
    private var player: MediaPlayer? = null

    override fun openMedia(name: String): ParcelFileDescriptor? {
        require(localCardImageName(Uri.encode(name)) == name) { "Invalid media filename" }
        return try {
            context.contentResolver.openFileDescriptor(AnkiDroidAccess.mediaUri(name), "r")
        } catch (_: java.io.FileNotFoundException) {
            Log.d("ReviewMedia", "Requested media is not available in AnkiDroid")
            null
        } catch (error: SecurityException) {
            Log.w("ReviewMedia", "AnkiDroid denied media access", error)
            null
        }
    }

    override suspend fun play(names: List<String>, onError: () -> Unit) {
        stop()
        fun playAt(index: Int) {
            if (index >= names.size) return
            val current = MediaPlayer()
            player = current
            try {
                current.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                val file = openMedia(names[index]) ?: throw java.io.FileNotFoundException("Card audio is unavailable")
                file.use { current.setDataSource(it.fileDescriptor) }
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

    override fun stop() {
        releasePlayer()
    }

    private fun releasePlayer() {
        player?.release()
        player = null
    }
}
