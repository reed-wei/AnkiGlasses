package com.example.ankiglasses

internal object LensTextLayout {
    private const val SPACE = 5
    // Measured G2 font advances for ASCII, in sixteenths of a pixel (Even Pretext).
    private val ascii = intArrayOf(
        80,64,96,240,208,224,256,64,112,112,128,160,80,160,80,128,192,128,192,192,208,192,192,208,
        192,192,64,80,160,160,160,192,272,224,192,192,192,176,176,192,192,96,144,192,160,256,192,
        192,192,192,192,192,192,192,224,256,224,224,208,112,128,112,160,144,0,192,176,176,176,176,
        160,176,176,64,112,160,64,256,176,176,176,176,128,176,128,192,192,256,192,192,160,144,64,144,256
    )

    fun width(text: String): Int = text.codePoints().map { ch ->
        when (ch) {
            in 32..126 -> ascii[ch - 32]
            0x2190 -> 272
            else -> if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) 0 else 320
        }
    }.sum() / 16

    fun center(text: String, containerWidth: Int, padding: Int = 3): String {
        val innerWidth = containerWidth - 2 * (padding + LensCell.BORDER_WIDTH)
        return if (text.isBlank()) " " else " ".repeat(((innerWidth - width(text)) / (2 * SPACE)).coerceAtLeast(0)) + text
    }

    fun lines(text: String): List<String> = text.lines().flatMap { paragraph ->
        buildList {
            var remaining = paragraph.trim()
            if (remaining.isEmpty()) add("")
            while (remaining.isNotEmpty()) {
                var end = 0
                var space = -1
                while (end < remaining.length) {
                    val next = end + Character.charCount(remaining.codePointAt(end))
                    if (width(remaining.substring(0, next)) > 450) break
                    if (remaining[end].isWhitespace()) space = end
                    end = next
                }
                if (end < remaining.length && space > 0) end = space
                add(remaining.substring(0, end).trimEnd())
                remaining = remaining.substring(end).trimStart()
            }
        }
    }

    const val VISIBLE_LINES = 7
}
