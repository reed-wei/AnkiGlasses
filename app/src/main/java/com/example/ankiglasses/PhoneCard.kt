package com.example.ankiglasses

import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.io.ByteArrayInputStream
import java.util.Locale

private const val CARD_ORIGIN = "https://card.ankiglasses.invalid"
private const val CARD_DOCUMENT = "$CARD_ORIGIN/media/"
private val soundTag = Regex("""\[sound:([^\]\r\n]+)]""", RegexOption.IGNORE_CASE)

internal data class PhoneCardDocument(val html: String, val audio: List<String>)

internal fun phoneCardDocument(
    markup: String, css: String, ordinal: Int, dark: Boolean, expanded: Boolean,
    playLabel: String, hideLabel: String
): PhoneCardDocument {
    val doc = Jsoup.parse(markup, "$CARD_ORIGIN/media/")
    val disclosure = CardFrontDisclosure.find(doc)
    doc.select("script, iframe, frame, object, embed, base, meta, link, form").remove()
    for (element in doc.allElements) {
        element.attributes().asList().filter { it.key.startsWith("on", ignoreCase = true) }
            .forEach { element.removeAttr(it.key) }
    }
    for (image in doc.select("img[src]")) {
        localCardImageName(image.attr("src"))?.let { image.attr("src", "$CARD_ORIGIN/media/${Uri.encode(it)}") }
    }
    disclosure?.let { (button, target) ->
        if (expanded) CardFrontDisclosure.reveal(target)
        val toggle = Element("a").attr("href", "$CARD_ORIGIN/action/disclosure")
            .attr("class", button.className()).addClass("ag-disclosure")
            .attr("aria-expanded", expanded.toString())
        for (attribute in listOf("id", "style", "title", "dir")) {
            if (button.hasAttr(attribute)) toggle.attr(attribute, button.attr(attribute))
        }
        if (expanded) toggle.text(hideLabel) else toggle.html(button.html())
        button.replaceWith(toggle)
    }
    val audio = mutableListOf<String>()
    for (node in doc.body().getAllElements().filterNot { it.normalName() in setOf("style", "textarea") }
        .flatMap { it.textNodes() }) {
        val text = node.wholeText
        var end = 0
        for (match in soundTag.findAll(text)) {
            val name = localCardImageName(match.groupValues[1]) ?: continue
            if (LensCardPreview.isVideoFile(name)) continue
            node.before(TextNode(text.substring(end, match.range.first)))
            node.before(Element("a").addClass("replay-button").addClass("soundLink").addClass("ag-replay")
                .attr("href", "$CARD_ORIGIN/action/play/${audio.size}")
                .attr("aria-label", playLabel).text("▶"))
            audio += name
            end = match.range.last + 1
        }
        if (end > 0) {
            node.before(TextNode(text.substring(end)))
            node.remove()
        }
    }
    doc.head().prependElement("meta").attr("name", "viewport").attr("content", "width=device-width, initial-scale=1")
    doc.head().prependElement("style").appendChild(DataNode("""
        .card { font: 20px Arial, sans-serif; text-align: center; color: black; background: white; }
        .card.nightMode { color: #eee; background: #202124; }
        img, video { max-width: 100%; object-fit: contain; }
        .ag-replay, .ag-disclosure { display: inline-block; color: inherit; border: 1px solid currentColor;
            border-radius: 6px; padding: .2em .45em; text-decoration: none; }
    """.trimIndent()))
    doc.head().prependElement("meta").attr("http-equiv", "Content-Security-Policy").attr("content",
        "default-src 'none'; img-src $CARD_ORIGIN data:; media-src $CARD_ORIGIN; font-src $CARD_ORIGIN; style-src 'unsafe-inline' $CARD_ORIGIN")
    // Keep stylesheet text within the style element even if the note type includes HTML delimiters.
    doc.head().appendElement("style").appendChild(DataNode(css.replace(Regex("</style", RegexOption.IGNORE_CASE), "<\\/style")))
    doc.body().addClass("card").addClass("card${ordinal + 1}")
    if (dark) doc.body().addClass("nightMode").addClass("night_mode")
    val body = doc.body()
    if (body.getElementById("qa") == null) {
        val wrapper = Element("div").attr("id", "qa")
        body.childNodes().toList().forEach { wrapper.appendChild(it) }
        body.appendChild(wrapper)
    }
    return PhoneCardDocument(doc.outerHtml(), audio)
}

@Composable
internal fun PhoneCard(
    document: PhoneCardDocument, media: CardMediaAccess?, modifier: Modifier,
    onPlay: (String) -> Unit, onDisclosure: () -> Unit
) {
    val play = rememberUpdatedState(onPlay)
    val disclosure = rememberUpdatedState(onDisclosure)
    val clips = rememberUpdatedState(document.audio)
    val scroll = remember { CardScroll() }
    val html = remember(media) { java.util.concurrent.atomic.AtomicReference<String>() }
    val client = remember(media, html) {
        object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                view.scrollTo(scroll.x, scroll.y)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame && request.hasGesture() && request.url.isCardOrigin()) {
                    val path = request.url.pathSegments
                    if (path == listOf("action", "disclosure")) disclosure.value()
                    if (path.size == 3 && path.take(2) == listOf("action", "play")) {
                        path.last().toIntOrNull()?.let(clips.value::getOrNull)?.let(play.value)
                    }
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                if (request.isForMainFrame && request.method == "GET" && url.toString() == CARD_DOCUMENT) {
                    html.get()?.let {
                        return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(it.encodeToByteArray()))
                    }
                }
                if (url.isCardOrigin() && request.method == "GET" && url.pathSegments.firstOrNull() == "media") {
                    val name = url.encodedPath?.substringAfter("/media/")?.let(::localCardImageName)
                    if (name != null) {
                        val mime = android.webkit.MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase(Locale.ROOT))
                        if (mime != null && (mime.startsWith("image/") || mime.startsWith("font/") ||
                                mime == "application/font-woff" || mime == "text/css")) {
                            val file = try {
                                media?.openMedia(name)
                            } catch (error: RuntimeException) {
                                android.util.Log.w("PhoneCard", "Could not load local card media", error)
                                null
                            }
                            file?.let {
                                return WebResourceResponse(mime, if (mime == "text/css") "UTF-8" else null,
                                    android.os.ParcelFileDescriptor.AutoCloseInputStream(it))
                            }
                        }
                    }
                }
                return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(),
                    ByteArrayInputStream(byteArrayOf()))
            }
        }
    }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = false
                // Chromium must dispatch HTTPS requests to the client, which serves or rejects all of them.
                settings.blockNetworkLoads = false
            }
        },
        modifier = modifier,
        onRelease = { it.destroy() },
        update = { view ->
            if (view.tag != document.html || view.webViewClient !== client) {
                scroll.x = view.scrollX
                scroll.y = view.scrollY
                view.webViewClient = client
                view.tag = document.html
                html.set(document.html)
                view.loadUrl(CARD_DOCUMENT)
            }
        }
    )
}

private class CardScroll(var x: Int = 0, var y: Int = 0)

private fun Uri.isCardOrigin() = scheme == "https" && host == "card.ankiglasses.invalid" &&
    port == -1 && userInfo == null
