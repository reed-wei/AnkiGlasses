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
    companion object {
        private val compressor by lazy { LZ4Factory.safeInstance().fastCompressor() }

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

        fun encode(bitmap: Bitmap): LensImage {
            val w = bitmap.width
            val h = bitmap.height
            require(w in 20..288 && h in 20..144 && w % 8 == 0)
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
                Color.rgb(level / 3, level, level / 2)
            }, w, h, Bitmap.Config.ARGB_8888)
            return LensImage(preview, compressor.compress(bmp))
        }
    }
}
