package com.example.ankiglasses

internal enum class LensImageSlot(val id: Int, val suffix: String, val x: Int, val y: Int) {
    UNDO(10, "undo", 12, 187),
    CARD(9, "img", LensPage.IMAGE_X, LensPage.IMAGE_Y)
}

internal data class LensCell(
    val x: Int, val y: Int, val width: Int, val height: Int, val text: String,
    val padding: Int = 3,
    val borderWidth: Int = BORDER_WIDTH
) {
    companion object {
        const val BORDER_WIDTH = 1
    }
}

internal data class LensPage(
    val cells: List<LensCell>, val picture: LensImage?, val ratings: List<String>,
    val header: List<String>, val previewText: String, val undoIcon: LensImage? = null
) {
    val center get() = cells.last().text
    fun image(slot: LensImageSlot): LensImage? = when (slot) {
        LensImageSlot.UNDO -> undoIcon
        LensImageSlot.CARD -> picture
    }

    val previewCells: List<LensCell>
        get() = if (header.isEmpty()) cells else cells.take(4).zip(header) { cell, label -> cell.copy(text = label) } + listOf(
            LensCell(0, 34, 48, 110, PLAY),
            LensCell(0, 144, 48, 110, " "),
            LensCell(528, 34, 48, 110, UP),
            LensCell(528, 144, 48, 110, DOWN)
        ) + ratings.mapIndexed { i, label -> LensCell(i * 144, 254, 144, 34, label) } +
            cells.last().copy(text = previewText)

    companion object {
        const val WIDTH = 576
        const val HEIGHT = 288
        const val IMAGE_WIDTH = 288
        const val IMAGE_HEIGHT = 144
        const val IMAGE_X = (WIDTH - IMAGE_WIDTH) / 2
        const val IMAGE_Y = (HEIGHT - IMAGE_HEIGHT) / 2
        // A 34 px button needs room for a 27 px line after padding and borders.
        private const val BUTTON_PADDING = 1
        private const val PLAY = "▶"
        private const val UP = "▲"
        private const val DOWN = "▼"

        fun ready(text: String) = LensPage(
            cells = listOf(LensCell(0, (HEIGHT - 34) / 2, WIDTH, 34,
                LensTextLayout.center(text, WIDTH, padding = 0), padding = 0, borderWidth = 0)),
            picture = null,
            ratings = emptyList(),
            header = emptyList(),
            previewText = text
        )

        fun create(
            decks: String, sync: String, ratings: List<String>, text: String, picture: LensImage?,
            undoIcon: LensImage? = null
        ): LensPage {
            require(ratings.size == 4)
            val header = listOf(decks, "◀", "▶", sync)
            val content = if (picture != null) "" else text
            return LensPage(
                header.mapIndexed { i, label ->
                    LensCell(i * 144, 0, 144, 34,
                        LensTextLayout.center(label, 144, padding = BUTTON_PADDING), padding = BUTTON_PADDING)
                } + listOf(
                    LensCell(0, 34, 48, 220, rail(PLAY, "")),
                    LensCell(528, 34, 48, 220, rail(UP, DOWN)),
                    LensCell(0, 254, 576, 34, ratingRow(ratings), padding = BUTTON_PADDING),
                    LensCell(48, 34, 480, 220, fitText(content.lines().joinToString("\n") {
                        LensTextLayout.center(it, 480)
                    }))
                ), picture, ratings, header, content, undoIcon
            )
        }

        private fun rail(top: String, bottom: String) =
            "\n${LensTextLayout.center(top, 48)}\n\n──\n\n${LensTextLayout.center(bottom, 48)}"

        private fun ratingRow(labels: List<String>): String = buildString {
            // Eight native text containers per page; space the grouped row using the G2 font's 5 px space.
            val knownWidths = mapOf("Again" to 49, "Hard" to 39, "Good" to 43, "Easy" to 42)
            var x = LensCell.BORDER_WIDTH + BUTTON_PADDING
            fun padTo(target: Int) {
                val count = ((target - x + 2) / 5).coerceAtLeast(0)
                append(" ".repeat(count))
                x += count * 5
            }
            labels.forEachIndexed { index, label ->
                val width = knownWidths[label] ?: (label.length * 12)
                padTo(index * 144 + (144 - width) / 2)
                append(label)
                x += width
                if (index < labels.lastIndex) {
                    padTo((index + 1) * 144 - 6)
                    append("│")
                    x += 12
                }
            }
        }

        private fun fitText(text: String): String {
            if (text.isBlank()) return " "
            // Both initial page creation and in-place updates must accept the same text.
            if (text.encodeToByteArray().size <= 990) return text
            var end = 0
            var bytes = 0
            while (end < text.length) {
                val codePoint = text.codePointAt(end)
                val size = when {
                    codePoint < 0x80 -> 1
                    codePoint < 0x800 -> 2
                    codePoint < 0x10000 -> 3
                    else -> 4
                }
                if (bytes + size > 987) break
                bytes += size
                end += Character.charCount(codePoint)
            }
            return text.substring(0, end) + "..."
        }
    }
}
