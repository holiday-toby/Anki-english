// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.ui.botanical

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import kotlin.math.min

/** Sparse native ink strokes in the bottom corners. Transparent ink omits the motif. */
internal class BotanicalInkDrawable(
    private val backgroundColor: Int,
    private val inkColor: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stems =
        Path().apply {
            moveTo(4f, 90f)
            cubicTo(15f, 64f, 21f, 43f, 23f, 25f)
            moveTo(4f, 90f)
            cubicTo(18f, 62f, 30f, 54f, 40f, 49f)
            moveTo(4f, 90f)
            cubicTo(1f, 76f, 1f, 65f, 0f, 60f)
        }
    private val leaves =
        Path().apply {
            moveTo(4f, 90f)
            quadTo(15f, 53f, 34f, 39f)
            quadTo(18f, 58f, 4f, 90f)
            moveTo(6f, 87f)
            quadTo(23f, 67f, 39f, 67f)
            quadTo(23f, 72f, 6f, 87f)
            moveTo(4f, 88f)
            quadTo(12f, 58f, 6f, 47f)
            quadTo(9f, 65f, 4f, 88f)
        }
    private var opacity = 255

    override fun draw(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = backgroundColor
        paint.alpha = Color.alpha(backgroundColor) * opacity / 255
        canvas.drawRect(bounds, paint)
        if (Color.alpha(inkColor) == 0) return
        // Bound the motif to ~15% of the shorter edge even on a landscape viewport.
        val scale = min(bounds.width(), bounds.height()) / 360f
        for (side in 0..1) {
            val right = side == 1
            canvas.save()
            canvas.translate(if (right) bounds.right - 8 * scale else bounds.left + 7 * scale, bounds.bottom - 4 * scale)
            val size = if (right) scale else scale * .66f
            canvas.scale(if (right) -size else size, size)
            canvas.translate(0f, -90f)
            paint.color = inkColor
            paint.alpha = Color.alpha(inkColor) * opacity / 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = .85f
            canvas.drawPath(stems, paint)
            paint.style = Paint.Style.FILL
            canvas.drawPath(leaves, paint)
            for (petal in 0 until 5) {
                canvas.save()
                canvas.rotate(72f * petal, 23f, 25f)
                canvas.drawOval(21.5f, 20f, 24.5f, 24f, paint)
                canvas.restore()
            }
            canvas.drawCircle(23f, 25f, 1.2f, paint)
            canvas.restore()
        }
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
