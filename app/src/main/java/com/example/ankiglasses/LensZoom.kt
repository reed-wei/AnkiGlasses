package com.example.ankiglasses

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

internal enum class ZoomAction(val label: Int) : ControllerAction {
    IN(R.string.zoom_in), OUT(R.string.zoom_out),
    UP(R.string.review_scroll_up), DOWN(R.string.review_scroll_down),
    LEFT(R.string.zoom_left), RIGHT(R.string.zoom_right), BACK(R.string.zoom_back);

    override val bindingId get() = "zoom:$name"
    override val bindingLabel get() = label
}

internal data class LensZoom(
    val width: Int, val lines: List<String>, val pictures: List<Bitmap>,
    val scale: Float = INITIAL_SCALE, val x: Float = 0f,
    val y: Float = LensPage.HEIGHT / (2 * INITIAL_SCALE)
) {
    val textHeight get() = if (lines.isEmpty()) 0 else lines.size * LINE_HEIGHT + 8
    private val height get() = textHeight + pictures.size * LensPage.HEIGHT

    fun apply(action: ZoomAction): LensZoom {
        val next = when (action) {
            ZoomAction.IN -> copy(scale = (scale * 1.25f).coerceAtMost(5f))
            ZoomAction.OUT -> copy(scale = (scale / 1.25f).coerceAtLeast(1f))
            ZoomAction.UP -> copy(y = y - 56f / scale)
            ZoomAction.DOWN -> copy(y = y + 56f / scale)
            ZoomAction.LEFT -> copy(x = x - 56f / scale)
            ZoomAction.RIGHT -> copy(x = x + 56f / scale)
            ZoomAction.BACK -> this
        }
        val maxX = ((width - VIEW_WIDTH / next.scale) / 2f).coerceAtLeast(0f)
        val halfHeight = LensPage.HEIGHT / (2 * next.scale)
        return next.copy(x = next.x.coerceIn(-maxX, maxX),
            y = next.y.coerceIn(halfHeight, (height - halfHeight).coerceAtLeast(halfHeight)))
    }

    fun tile(bounds: LensFocusBounds, labels: List<String>, focus: Int?): LensTile =
        LensImage.rasterTile(bounds) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val radius = LensPage.PANEL_RADIUS.toFloat()
            val frame = Path().apply {
                addRoundRect(1f, 1f, LensPage.WIDTH - 1f, LensPage.HEIGHT - 1f,
                    radius, radius, Path.Direction.CW)
            }
            val frameClip = save()
            clipPath(frame)
            save()
            clipRect(PANEL_WIDTH, 0, LensPage.WIDTH, LensPage.HEIGHT)
            translate(PANEL_WIDTH + VIEW_WIDTH / 2f, LensPage.HEIGHT / 2f)
            scale(scale, scale)
            translate(-width / 2f - x, -y)
            val halfHeight = LensPage.HEIGHT / (2 * scale)
            val visibleTop = y - halfHeight
            val visibleBottom = y + halfHeight
            paint.color = Color.WHITE
            paint.textSize = 22f
            paint.textAlign = Paint.Align.CENTER
            val firstLine = ((visibleTop - 8) / LINE_HEIGHT).toInt().coerceAtLeast(0)
            val lastLine = (visibleBottom / LINE_HEIGHT).toInt().coerceAtMost(lines.lastIndex)
            for (index in firstLine..lastLine) {
                val line = lines[index]
                val measured = paint.measureText(line)
                paint.textScaleX = if (measured > width - 10) (width - 10) / measured else 1f
                drawText(line, width / 2f, 4f - paint.ascent() + index * LINE_HEIGHT, paint)
                paint.textScaleX = 1f
            }
            pictures.forEachIndexed { index, picture ->
                val top = textHeight + index * LensPage.HEIGHT
                if (top < visibleBottom && top + LensPage.HEIGHT > visibleTop) {
                    val rect = LensImage.fitRect(picture, LensPage.IMAGE_WIDTH, LensPage.HEIGHT)
                    rect.offset((width - LensPage.IMAGE_WIDTH) / 2f, top.toFloat())
                    drawBitmap(picture, null, rect, paint)
                }
            }
            restore()
            if (bounds.x == 0) {
                paint.color = Color.GRAY
                drawRect(PANEL_WIDTH - 1f, 0f, PANEL_WIDTH.toFloat(), LensPage.HEIGHT.toFloat(), paint)
                labels.forEachIndexed { index, label ->
                    val top = index * LensPage.HEIGHT / labels.size
                    val bottom = (index + 1) * LensPage.HEIGHT / labels.size
                    if (focus == index) {
                        paint.color = Color.WHITE
                        drawRoundRect(4f, top + 4f, PANEL_WIDTH - 4f, bottom - 4f, 7f, 7f, paint)
                    }
                    paint.color = if (focus == index) Color.BLACK else Color.WHITE
                    paint.typeface = if (focus == index) android.graphics.Typeface.DEFAULT_BOLD else LensImage.controlLightTypeface
                    paint.textSize = 19f
                    paint.textAlign = Paint.Align.CENTER
                    val measured = paint.measureText(label)
                    paint.textScaleX = if (measured > PANEL_WIDTH - 14) (PANEL_WIDTH - 14) / measured else 1f
                    drawText(label, PANEL_WIDTH / 2f, (top + bottom - paint.ascent() - paint.descent()) / 2f, paint)
                    paint.textScaleX = 1f
                }
            }
            restoreToCount(frameClip)
            paint.color = Color.rgb(153, 153, 153)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            drawPath(frame, paint)
        }

    companion object {
        private const val INITIAL_SCALE = 1.5f
        private const val LINE_HEIGHT = 27
        fun open(width: Int, lines: List<String>, pictures: List<Bitmap>, firstLine: Int,
                 pictureIndex: Int?): LensZoom {
            val zoom = LensZoom(width, lines, pictures)
            val center = if (pictureIndex == null) firstLine * LINE_HEIGHT + zoom.y
                else zoom.textHeight + (pictureIndex + 0.5f) * LensPage.HEIGHT
            return zoom.copy(y = center).apply(ZoomAction.BACK)
        }

        const val PANEL_WIDTH = 128
        const val VIEW_WIDTH = LensPage.WIDTH - PANEL_WIDTH
        val bounds = mapOf(
            LensImageSlot.CONTROLS_TOP to LensFocusBounds(0, 0, 288, 144),
            LensImageSlot.CONTROLS_BOTTOM to LensFocusBounds(0, 144, 288, 144),
            LensImageSlot.CARD to LensFocusBounds(288, 0, 288, 144),
            LensImageSlot.CARD_BOTTOM to LensFocusBounds(288, 144, 288, 144)
        )
        // Keep an event-capture target behind the four visible bitmaps.
        val capture = LensCell(0, 0, LensPage.WIDTH, LensPage.HEIGHT, " ", padding = 0, borderWidth = 0)
    }
}
