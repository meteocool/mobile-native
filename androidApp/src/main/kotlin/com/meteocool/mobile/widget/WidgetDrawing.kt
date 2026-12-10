package com.meteocool.mobile.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.meteocool.shared.widget.WidgetForecast

/**
 * The widgets' pictures, drawn into bitmaps: Glance has no canvas, and a chart of 24
 * bars or a dial of arcs would need far more views than a widget may hold.
 */
internal object WidgetDrawing {
    /** The forecast as bars, past steps fainter than forecast ones, dry steps as a thin track. */
    fun chart(steps: List<WidgetForecast.Step>, palette: String, track: Int, width: Int = 720, height: Int = 160): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (steps.isEmpty()) return bitmap
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val slot = width.toFloat() / steps.size
        val gap = minOf(4f, slot * 0.2f)
        steps.forEachIndexed { i, step ->
            val colour = step.colour(palette)
            val left = i * slot + gap / 2
            val right = (i + 1) * slot - gap / 2
            val fraction = ((step.dbz ?: 0.0) - WidgetForecast.DRY_DBZ).coerceAtLeast(0.0) / (MAX_DBZ - WidgetForecast.DRY_DBZ)
            val top = if (colour == null) height - TRACK_PX else height - (fraction.coerceAtMost(1.0) * (height - TRACK_PX)).toFloat() - TRACK_PX
            paint.color = colour ?: track
            paint.alpha = if (step.forecast || colour == null) 255 else 140
            canvas.drawRoundRect(RectF(left, top, right, height.toFloat()), 3f, 3f, paint)
        }
        return bitmap
    }

    /**
     * The rain clock: one arc per five minutes around the dial, starting at the clock
     * position of the newest observation. Steps at or above the widget's intensity are
     * thick, lighter rain thin, dry steps only the track.
     */
    fun dial(steps: List<WidgetForecast.Step>, startMinute: Int, palette: String, track: Int, size: Int = 400): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
        val inset = STRONG_PX / 2 + 2
        val oval = RectF(inset, inset, size - inset, size - inset)
        paint.color = track
        paint.strokeWidth = TRACK_PX
        canvas.drawOval(oval, paint)
        // Twelve steps make one turn of the dial; a second hour runs on an inner ring.
        steps.chunked(12).forEachIndexed { ring, hour ->
            val ringOval = RectF(oval).apply { inset(ring * (STRONG_PX + 6), ring * (STRONG_PX + 6)) }
            if (ring > 0) {
                paint.color = track
                paint.strokeWidth = TRACK_PX
                canvas.drawOval(ringOval, paint)
            }
            hour.forEachIndexed { i, step ->
                val colour = step.colour(palette) ?: return@forEachIndexed
                paint.color = colour
                paint.strokeWidth = if (step.strong) STRONG_PX else WEAK_PX
                val start = -90f + (startMinute + i * 5) * 6f
                canvas.drawArc(ringOval, start + 0.5f, 29f, false, paint)
            }
        }
        // The hand: where the newest observation sits on the clock.
        paint.color = track
        paint.strokeWidth = 4f
        val angle = Math.toRadians((-90.0 + startMinute * 6.0))
        val c = size / 2f
        val r = oval.width() / 2 - STRONG_PX
        canvas.drawLine(c, c, c + (r * Math.cos(angle)).toFloat(), c + (r * Math.sin(angle)).toFloat(), paint)
        return bitmap
    }

    /** A downloaded map, decoded no larger than [maxWidth] pixels across, or null when it isn't an image. */
    fun map(bytes: ByteArray, maxWidth: Int = 600): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private const val MAX_DBZ = 55.0
    private const val TRACK_PX = 6f
    private const val STRONG_PX = 36f
    private const val WEAK_PX = 16f
}
