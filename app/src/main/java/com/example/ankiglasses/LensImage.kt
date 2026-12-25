package com.example.ankiglasses

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import net.jpountz.lz4.LZ4Factory
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class LensImage private constructor(val preview: Bitmap, val compressed: ByteArray) {
    fun hasSamePixelsAs(other: LensImage?): Boolean =
        this === other || (other != null && compressed.contentEquals(other.compressed))

    companion object {
        private val compressor by lazy { LZ4Factory.safeInstance().fastCompressor() }
        val controlLightTypeface: android.graphics.Typeface by lazy {
            android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
        }
        val blankCard: LensImage by lazy {
            val bitmap = Bitmap.createBitmap(LensPage.IMAGE_WIDTH, LensPage.IMAGE_HEIGHT, Bitmap.Config.ARGB_8888)
            try {
                encode(bitmap)
            } finally {
                bitmap.recycle()
            }
        }

        fun buttonTile(bounds: LensFocusBounds, buttons: List<LensCell>, selected: LensCell?,
                       size: LensButtonSize): LensTile {
            val bitmap = Bitmap.createBitmap(bounds.width, bounds.height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                canvas.translate(-bounds.x.toFloat(), -bounds.y.toFloat())
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = size.font.toFloat()
                }
                // Both tiles draw the same outer frame, clipped to their respective halves.
                paint.color = Color.rgb(153, 153, 153)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                val radius = LensPage.PANEL_RADIUS.toFloat()
                canvas.drawRoundRect(bounds.x + 1f, LensPage.STATUS_HEIGHT + 1f,
                    bounds.x + bounds.width - 1f, LensPage.HEIGHT - 1f, radius, radius, paint)
                paint.style = Paint.Style.FILL
                for (cell in buttons) {
                    val active = cell == selected
                    paint.typeface = if (active) android.graphics.Typeface.DEFAULT_BOLD else controlLightTypeface
                    val x = cell.x.toFloat()
                    val y = cell.y.toFloat()
                    val inset = size.border + 3f
                    if (active) {
                        paint.color = Color.WHITE
                        canvas.drawRoundRect(x + inset, y + inset, x + cell.width - inset,
                            y + cell.height - inset, radius, radius, paint)
                    }
                    paint.color = if (active) Color.BLACK else Color.WHITE
                    val label = cell.text
                    val available = cell.width - 2f * (inset + 2)
                    val textWidth = paint.measureText(label)
                    paint.textScaleX = if (textWidth > available) available / textWidth else 1f
                    canvas.drawText(label, x + cell.width / 2f,
                        y + (cell.height - paint.ascent() - paint.descent()) / 2f, paint)
                    paint.textScaleX = 1f
                }
                return LensTile(bounds, encode(bitmap))
            } finally {
                bitmap.recycle()
            }
        }

        fun focusedButton(cell: LensCell, undoIcon: LensImage?): List<LensImage> {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textAlign = Paint.Align.CENTER
                textSize = 22f
            }
            val undoMask = undoIcon?.preview ?: return focusTiles(cell) { canvas ->
                canvas.drawText(cell.text, cell.width / 2f,
                    (cell.height - paint.ascent() - paint.descent()) / 2f, paint)
            }
            val tint = Paint().apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(
                    0f, -1f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
            return focusTiles(cell) { canvas ->
                canvas.drawBitmap(undoMask, (cell.width - undoMask.width) / 2f,
                    (cell.height - undoMask.height) / 2f, tint)
            }
        }

        private fun focusTiles(cell: LensCell, drawContent: (Canvas) -> Unit): List<LensImage> =
            (0 until cell.width step LensPage.IMAGE_WIDTH).map { x ->
                val width = minOf(LensPage.IMAGE_WIDTH, cell.width - x)
                val bitmap = Bitmap.createBitmap(width, cell.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.rgb(153, 153, 153))
                    val canvas = Canvas(bitmap)
                    canvas.translate(-x.toFloat(), 0f)
                    canvas.drawRect(1f, 1f, cell.width - 1f, cell.height - 1f, Paint().apply { color = Color.WHITE })
                    drawContent(canvas)
                    encode(bitmap)
                } finally {
                    bitmap.recycle()
                }
            }

        fun cardPicture(source: Bitmap): LensImage {
            val bitmap = Bitmap.createBitmap(LensPage.IMAGE_WIDTH, LensPage.IMAGE_HEIGHT, Bitmap.Config.ARGB_8888)
            try {
                val scale = minOf(bitmap.width.toFloat() / source.width, bitmap.height.toFloat() / source.height)
                val left = (bitmap.width - source.width * scale) / 2
                val top = (bitmap.height - source.height * scale) / 2
                val bounds = android.graphics.RectF(left, top, bitmap.width - left, bitmap.height - top)
                Canvas(bitmap).drawBitmap(source, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
                return encode(bitmap)
            } finally {
                bitmap.recycle()
            }
        }

        fun cardPictureTiles(source: Bitmap): Pair<LensImage, LensImage> {
            val rect = fitRect(source, LensPage.IMAGE_WIDTH, LensPage.HEIGHT)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            fun half(y: Int) = rasterTile(LensFocusBounds(0, y, LensPage.IMAGE_WIDTH, LensPage.IMAGE_HEIGHT)) {
                drawBitmap(source, null, rect, paint)
            }.image
            return half(0) to half(LensPage.IMAGE_HEIGHT)
        }

        fun fitRect(source: Bitmap, width: Int, height: Int): android.graphics.RectF {
            val scale = minOf(width.toFloat() / source.width, height.toFloat() / source.height)
            val left = (width - source.width * scale) / 2
            val top = (height - source.height * scale) / 2
            return android.graphics.RectF(left, top, width - left, height - top)
        }

        fun rasterTile(bounds: LensFocusBounds, draw: Canvas.() -> Unit): LensTile {
            val bitmap = Bitmap.createBitmap(bounds.width, bounds.height, Bitmap.Config.ARGB_8888)
            return try {
                Canvas(bitmap).apply {
                    translate(-bounds.x.toFloat(), -bounds.y.toFloat())
                    draw()
                }
                LensTile(bounds, encode(bitmap))
            } finally {
                bitmap.recycle()
            }
        }

        fun undoIcon(): LensImage {
            val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path().apply {
                moveTo(5f, 9f)
                lineTo(14f, 9f)
                cubicTo(23f, 9f, 23f, 20f, 14f, 20f)
                lineTo(9f, 20f)
                moveTo(9f, 4f)
                lineTo(4f, 9f)
                lineTo(9f, 14f)
            }
            Canvas(bitmap).drawPath(path, paint)
            return try {
                encode(bitmap)
            } finally {
                bitmap.recycle()
            }
        }

        fun encode(bitmap: Bitmap, transparentPreview: Boolean = false): LensImage {
            val w = bitmap.width
            val h = bitmap.height
            require(w in 20..LensPage.IMAGE_WIDTH && h in 20..LensPage.IMAGE_HEIGHT && w % 8 == 0)
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = IntArray(pixels.size) { i ->
                val color = pixels[i]
                (299 * Color.red(color) + 587 * Color.green(color) + 114 * Color.blue(color)) / 17_000
            }
            val header = 118
            val pixelBytes = w * h / 2
            val bmp = ByteBuffer.allocate(header + pixelBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
                putShort(0x4d42); putInt(capacity()); putInt(0); putInt(header)
                putInt(40); putInt(w); putInt(h); putShort(1); putShort(4)
                putInt(0); putInt(pixelBytes); putInt(0); putInt(0); putInt(16); putInt(0)
                repeat(16) {
                    val v = (it * 17).toByte()
                    put(v); put(v); put(v); put(0)
                }
                for (y in h - 1 downTo 0) for (x in 0 until w step 2) {
                    val i = y * w + x
                    put(((gray[i] shl 4) or gray[i + 1]).toByte())
                }
            }.array()
            val preview = Bitmap.createBitmap(IntArray(gray.size) {
                val level = gray[it] * 17
                if (transparentPreview && Color.alpha(pixels[it]) == 0) Color.TRANSPARENT
                else Color.rgb(level / 3, level, level / 2)
            }, w, h, Bitmap.Config.ARGB_8888)
            return LensImage(preview, compressor.compress(bmp))
        }
    }
}
