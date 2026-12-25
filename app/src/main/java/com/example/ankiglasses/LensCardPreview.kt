package com.example.ankiglasses

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

internal sealed interface LensCardPreview {
    data class Text(val text: String) : LensCardPreview
    data class Rich(val text: String, val images: List<String>) : LensCardPreview
    data object Video : LensCardPreview
    data object Unsupported : LensCardPreview

    companion object {
        internal const val AUDIO_ICON = "\u266A"
        private val videoFile = Regex("""\.(mp4|webm|mov|m4v|ogv|avi|mkv)$""", RegexOption.IGNORE_CASE)
        fun isVideoFile(name: String): Boolean = videoFile.containsMatchIn(name)
        private val videoHost = Regex("""(?:^|\.)(youtube(?:-nocookie)?\.com|youtu\.be|vimeo\.com|bilibili\.com)$""", RegexOption.IGNORE_CASE)
        private val simple = setOf("b", "strong", "em", "i", "u", "s", "strike", "p", "div", "span", "br",
            "hr", "sub", "sup", "audio", "source")
        private val rich = simple + setOf("img", "table", "thead", "tbody", "tfoot", "tr", "th", "td",
            "ul", "ol", "li", "h1", "h2", "h3", "h4", "pre", "code", "blockquote", "a", "style", "ruby", "rt")
        private val cssMedia = Regex("""url\s*\(""", RegexOption.IGNORE_CASE)

        fun classify(side: ReviewSide): LensCardPreview {
            val doc = Jsoup.parse(side.html)
            if (doc.selectFirst("video") != null || side.audio.any(videoFile::containsMatchIn) ||
                doc.select("iframe[src]").any { frame ->
                    val host = runCatching { java.net.URI(frame.attr("src").trim()).host.orEmpty() }.getOrDefault("")
                    videoHost.containsMatchIn(host.lowercase(java.util.Locale.ROOT))
                }
            ) return Video
            fun previewText(): String {
                val text = readableText(doc)
                return if (side.audio.isNotEmpty() || side.hasAudioControl) {
                    if (text.isBlank()) AUDIO_ICON else "$text $AUDIO_ICON"
                } else text
            }
            fun textFallback(): LensCardPreview {
                val text = previewText()
                return if (text.isBlank()) Unsupported else Text(text)
            }
            if (side.containsScript || doc.selectFirst("script, iframe, object, embed, canvas, svg, math, input, form, link") != null ||
                doc.select("style").any { cssMedia.containsMatchIn(it.data()) } ||
                doc.select("[style]").any { cssMedia.containsMatchIn(it.attr("style")) }
            ) return textFallback()
            doc.select("audio, source").remove()
            doc.select("sharedtext, rootkey, item, associatedkey, associatedvalue").forEach { it.unwrap() }
            val tags = doc.body().select("*").drop(1)
            val unsupportedTags = tags.map { it.normalName() }.filterNot { it in rich }.distinct()
            if (unsupportedTags.isNotEmpty()) {
                android.util.Log.d("LensCardPreview", "Using text preview for unsupported tags: $unsupportedTags")
                return textFallback()
            }
            val images = doc.select("img")
            if (images.isEmpty() || images.size > 6) return textFallback()
            val names = images.map { image ->
                localCardImageName(image.attr("src")) ?: return textFallback()
            }
            return Rich(previewText(), names)
        }

        private fun readableText(doc: org.jsoup.nodes.Document): String {
            val clean = doc.clone()
            clean.select("script, style, iframe, object, embed, canvas, video, audio, source, img").remove()
            return androidx.core.text.HtmlCompat.fromHtml(clean.body().html(),
                androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
        }
    }
}

internal fun localCardImageName(src: String): String? =
    android.net.Uri.decode(src.trim()).takeIf {
        it.isNotEmpty() && it !in listOf(".", "..") && it.none { ch -> ch in "/\\:" || ch.isISOControl() }
    }

internal suspend fun loadCardImages(
    names: List<String>, media: CardMediaAccess
): Map<String, Bitmap> {
    return withContext(Dispatchers.IO) {
        buildMap {
            for (name in names.distinct()) {
                try {
                    media.openMedia(name)?.use { file ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, bounds)
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@use
                        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
                        while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > 576) {
                            options.inSampleSize *= 2
                        }
                        BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, options)?.let { put(name, it) }
                    }
                } catch (error: java.io.IOException) {
                    android.util.Log.w("LensCardPreview", "Unable to open a local card image", error)
                } catch (error: SecurityException) {
                    android.util.Log.w("LensCardPreview", "Unable to access a local card image", error)
                }
            }
        }
    }
}
