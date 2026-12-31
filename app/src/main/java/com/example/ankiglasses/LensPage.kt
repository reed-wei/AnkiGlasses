package com.example.ankiglasses

internal enum class LensImageSlot(val id: Int, val suffix: String) {
    CONTROLS_TOP(11, "ct"), CONTROLS_BOTTOM(12, "cb"), CARD(9, "img"), CARD_BOTTOM(10, "imb");

    val isCard get() = this == CARD || this == CARD_BOTTOM
}

internal data class LensFocusBounds(val x: Int, val y: Int, val width: Int, val height: Int)
internal data class LensTile(val bounds: LensFocusBounds, val image: LensImage)

internal data class LensCell(
    val x: Int, val y: Int, val width: Int, val height: Int, val text: String,
    val padding: Int = 3, val borderWidth: Int = BORDER_WIDTH, val borderRadius: Int = 0
) {
    companion object { const val BORDER_WIDTH = 1 }
}

internal data class LensPage(
    val cells: List<LensCell>,
    val picture: LensImage?,
    val previewCells: List<LensCell>,
    val focusedPreviewIndex: Int = -1,
    val focusedControl: LensControl? = null,
    val buttonTiles: Map<LensImageSlot, LensTile> = emptyMap(),
    val pictureBottom: LensImage? = null,
    val textControls: Boolean = false
) {
    private val baseCellCount get() = cells.size - if (textControls) 1 else 0
    val hasDeckTable get() = baseCellCount == 6
    fun isTextControl(index: Int) = textControls && index == cells.lastIndex
    val center get() = (cells.getOrNull(if (hasDeckTable) 2 else 1) ?: cells.first()).text
    val controlCells get() = previewCells.dropLast(if (previewCells.isEmpty()) 0 else cells.size)

    fun withTextControls(layout: LensControlLayout, labels: Map<LensControl, String>): LensPage {
        val panel = cells.first().width
        val firstVisible = (focusedPreviewIndex - TEXT_CONTROL_ROWS + 1).coerceAtLeast(0)
        val marker = "▶ "
        val indent = "      "
        val labelWidth = panel - 12 - maxOf(LensTextLayout.noWrapWidth(marker), LensTextLayout.noWrapWidth(indent))
        val text = layout.visual.drop(firstVisible).take(TEXT_CONTROL_ROWS).mapIndexed { index, control ->
            val label = (labels[control] ?: control.label).replace(bidiControls, "")
            val prefix = if (firstVisible + index == focusedPreviewIndex) marker else indent
            prefix + LensTextLayout.fitDeckName(label, labelWidth)
        }.joinToString("\n")
        val column = LensCell(0, STATUS_HEIGHT, panel, HEIGHT - STATUS_HEIGHT,
            text.ifEmpty { " " }, padding = 3, borderRadius = PANEL_RADIUS)
        return copy(cells = cells + column, previewCells = previewCells.drop(controlCells.size) + column,
            focusedPreviewIndex = -1, buttonTiles = emptyMap(), textControls = true)
    }

    fun withStatus(status: String): LensPage {
        val cell = cells.first()
        val text = status.lines().take(2).joinToString("\n") {
            LensTextLayout.center(LensTextLayout.fitLine(it, cell.width - 8), cell.width, padding = cell.padding)
        }
        return copy(cells = listOf(cell.copy(text = text)) + cells.drop(1),
            previewCells = previewCells.toMutableList().apply { set(controlCells.size, cell.copy(text = status)) })
    }

    fun withDeckTable(headers: List<String>, rows: List<List<String>>): LensPage {
        val status = cells.first()
        val body = cells[1]
        val countWidth = 76
        val nameWidth = body.width - 3 * countWidth
        val columns = headers.mapIndexed { index, header ->
            val width = if (index == 0) nameWidth else countWidth
            val x = if (index == 0) body.x else body.x + nameWidth + (index - 1) * countWidth
            val text = (listOf(header) + rows.map { it[index] }).joinToString("\n") {
                if (index == 0) LensTextLayout.fitDeckName(it, width - 12)
                else LensTextLayout.fitLine(it, width - 10)
            }
            LensCell(x, body.y, width, body.height, fitText(text), borderWidth = 0)
        }
        val frame = body.copy(text = " ")
        return copy(cells = listOf(status, frame) + columns,
            previewCells = controlCells + previewCells[controlCells.size] + frame + columns)
    }

    fun hasSameLayoutAs(other: LensPage): Boolean =
        textControls == other.textControls && cells.size == other.cells.size &&
            cells.zip(other.cells).all { (cell, next) -> cell.copy(text = next.text) == next } &&
            LensImageSlot.entries.all { imageGeometry(it) == other.imageGeometry(it) }

    fun image(slot: LensImageSlot): LensImage? = buttonTiles[slot]?.image ?: when (slot) {
        LensImageSlot.CARD -> picture
        LensImageSlot.CARD_BOTTOM -> pictureBottom
        else -> null
    }
    fun imageToSend(slot: LensImageSlot, lastSent: LensImage?): LensImage? =
        image(slot) ?: if (slot.isCard && baseCellCount == 2 &&
            lastSent != null && lastSent !== LensImage.blankCard) LensImage.blankCard else null

    fun imageGeometry(slot: LensImageSlot): LensFocusBounds? {
        buttonTiles[slot]?.let { return it.bounds }
        if (!slot.isCard || baseCellCount != 2) return null
        val card = cells[1]
        return LensFocusBounds(card.x + (card.width - IMAGE_WIDTH) / 2,
            if (slot == LensImageSlot.CARD) 0 else IMAGE_HEIGHT, IMAGE_WIDTH, IMAGE_HEIGHT)
    }
    fun imageX(slot: LensImageSlot) = checkNotNull(imageGeometry(slot)).x
    fun imageY(slot: LensImageSlot) = checkNotNull(imageGeometry(slot)).y

    fun buttonTileBounds(): Map<LensImageSlot, LensFocusBounds> {
        val status = cells.first()
        if (textControls || cells.size < 2) return emptyMap()
        val width = status.width / 8 * 8
        val x = (status.width - width) / 2
        return mapOf(
            LensImageSlot.CONTROLS_TOP to LensFocusBounds(x, STATUS_HEIGHT, width, TILE_HEIGHT),
            LensImageSlot.CONTROLS_BOTTOM to LensFocusBounds(x, STATUS_HEIGHT + TILE_HEIGHT, width, TILE_HEIGHT)
        )
    }

    fun buttonsIn(bounds: LensFocusBounds) = controlCells.filter {
        it.x < bounds.x + bounds.width && it.x + it.width > bounds.x &&
            it.y < bounds.y + bounds.height && it.y + it.height > bounds.y
    }

    companion object {
        const val WIDTH = 576
        const val HEIGHT = 288
        const val IMAGE_WIDTH = 288
        const val IMAGE_HEIGHT = 144
        const val STATUS_HEIGHT = 60
        const val TILE_HEIGHT = (HEIGHT - STATUS_HEIGHT) / 2
        const val PANEL_RADIUS = 7
        const val CARD_LINES = (HEIGHT - 8) / 27
        const val TEXT_CONTROL_ROW_HEIGHT = 27
        const val TEXT_CONTROL_ROWS = (HEIGHT - STATUS_HEIGHT - 8) / TEXT_CONTROL_ROW_HEIGHT
        private val bidiControls = Regex("[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]")

        fun ready(text: String): LensPage {
            val cell = LensCell(0, (HEIGHT - 34) / 2, WIDTH, 34,
                LensTextLayout.center(text, WIDTH, padding = 0), padding = 0, borderWidth = 0)
            return LensPage(listOf(cell), null, listOf(cell.copy(text = text)))
        }

        fun cardWidth(size: LensButtonSize) = WIDTH - size.panelWidth
        fun textWidth(size: LensButtonSize) = cardWidth(size) - 12

        fun create(layout: LensControlLayout, size: LensButtonSize, text: String, status: String,
                   picture: LensImage? = null, focusedIndex: Int? = null,
                   labels: Map<LensControl, String> = emptyMap(), pictureBottom: LensImage? = null,
                   includeControlPreview: Boolean = true): LensPage {
            val panel = size.panelWidth
            // BMP rows must be aligned to 8 px; center the raster within the 180 px panel.
            val rasterWidth = panel / 8 * 8
            val start = (panel - rasterWidth) / 2
            val columnWidth = rasterWidth / 2
            val controlCells = if (!includeControlPreview) emptyList() else layout.columns.flatMapIndexed { column, buttons ->
                buttons.mapIndexed { row, button ->
                    val top = STATUS_HEIGHT + row * (HEIGHT - STATUS_HEIGHT) / buttons.size
                    val bottom = STATUS_HEIGHT + (row + 1) * (HEIGHT - STATUS_HEIGHT) / buttons.size
                    LensCell(start + column * columnWidth, top, columnWidth, bottom - top,
                        (labels[button] ?: button.label).replace(bidiControls, ""), padding = 1, borderWidth = 0)
                }
            }
            val statusCell = LensCell(0, 0, panel, STATUS_HEIGHT, "", padding = 1, borderRadius = PANEL_RADIUS)
            val content = if (picture == null) text else ""
            val nativeText = content.lines().take(CARD_LINES).joinToString("\n") {
                LensTextLayout.center(LensTextLayout.fitLine(it, textWidth(size)), cardWidth(size))
            }
            val card = LensCell(panel, 0, cardWidth(size), HEIGHT,
                fitText(nativeText).ifBlank { " " }, borderRadius = PANEL_RADIUS)
            val selected = focusedIndex?.takeIf { it in layout.visual.indices } ?: -1
            return LensPage(listOf(statusCell, card), picture,
                controlCells + statusCell.copy(text = status) + card.copy(text = content),
                selected, layout.visual.getOrNull(selected), pictureBottom = pictureBottom).withStatus(status)
        }

        private fun fitText(text: String): String {
            if (text.encodeToByteArray().size <= 990) return text
            var end = 0
            var bytes = 0
            while (end < text.length) {
                val next = text.offsetByCodePoints(end, 1)
                val size = text.substring(end, next).encodeToByteArray().size
                if (bytes + size > 987) break
                bytes += size
                end = next
            }
            return text.substring(0, end) + "..."
        }
    }
}
