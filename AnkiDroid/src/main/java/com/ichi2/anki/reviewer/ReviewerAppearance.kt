// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.annotation.ArrayRes
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.settings.enums.DayTheme
import com.ichi2.themes.Themes

/** Legacy-reviewer colors resolved from the app-selected theme, independently of system night mode. */
internal class ReviewerAppearance(
    private val context: Context,
) {
    private val eink = Themes.currentTheme == DayTheme.EINK
    private val night = Themes.isNightTheme

    private fun color(
        @ColorRes light: Int,
        @ColorRes dark: Int,
        monochrome: Int,
    ): Int = if (eink) monochrome else ContextCompat.getColor(context, if (night) dark else light)

    val page = color(R.color.reviewer_page_light, R.color.reviewer_page_dark, Color.WHITE)
    val text = color(R.color.reviewer_text_light, R.color.reviewer_text_dark, Color.BLACK)
    val secondary = color(R.color.reviewer_secondary_light, R.color.reviewer_secondary_dark, Color.BLACK)
    val boundary = color(R.color.reviewer_boundary_light, R.color.reviewer_boundary_dark, Color.BLACK)
    private val accent = color(R.color.reviewer_accent_light, R.color.reviewer_accent_dark, Color.BLACK)

    private fun colors(
        @ArrayRes light: Int,
        @ArrayRes dark: Int,
        monochrome: Int,
    ): IntArray {
        val values = context.resources.obtainTypedArray(if (night) dark else light)
        return try {
            IntArray(values.length()) { if (eink) monochrome else values.getColor(it, monochrome) }
        } finally {
            values.recycle()
        }
    }

    fun surface(index: Int): Int =
        colors(R.array.reviewer_surfaces_light, R.array.reviewer_surfaces_dark, Color.WHITE)[index.coerceIn(0, 5)]

    private val ratingSurfaces = colors(R.array.reviewer_ratings_light, R.array.reviewer_ratings_dark, Color.WHITE)
    private val ratingText = colors(R.array.reviewer_rating_text_light, R.array.reviewer_rating_text_dark, Color.BLACK)

    fun rounded(
        fill: Int,
        radius: Int = 14,
        stroke: Int = boundary,
        strokeWidth: Int = 1,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius.dp.toPx(context).toFloat()
            setColor(fill)
            setStroke(strokeWidth.dp.toPx(context), stroke)
        }

    private fun control(
        fill: Int,
        stroke: Int,
        foreground: Int,
        animated: Boolean,
    ): Drawable {
        val shape = rounded(fill, stroke = stroke)
        return if (animated && !eink) {
            RippleDrawable(ColorStateList.valueOf((text and 0x00FFFFFF) or 0x22000000), shape, rounded(Color.WHITE))
        } else {
            android.graphics.drawable.StateListDrawable().apply {
                // Keep the readable text/fill pair in every state. The thicker contrasting
                // outline supplies feedback without turning E-Ink text black-on-black.
                addState(intArrayOf(android.R.attr.state_pressed), rounded(fill, stroke = foreground, strokeWidth = 3))
                addState(intArrayOf(android.R.attr.state_focused), rounded(fill, stroke = foreground, strokeWidth = 3))
                addState(intArrayOf(), shape)
            }
        }
    }

    fun decorateRating(
        root: View,
        index: Int,
        animated: Boolean,
    ) {
        root.background = control(ratingSurfaces[index], boundary, ratingText[index], animated)
        setTextColor(root, ratingText[index])
    }

    fun decorateFlip(
        root: View,
        animated: Boolean,
    ) {
        val foreground = if (night && !eink) Color.BLACK else Color.WHITE
        root.background = control(accent, accent, foreground, animated)
        setTextColor(root, foreground)
    }

    fun decorateChip(
        root: View,
        index: Int,
    ) {
        root.background = rounded(ratingSurfaces[index], radius = 16, stroke = ratingSurfaces[index])
        setTextColor(root, ratingText[index])
    }

    private fun setTextColor(
        root: View,
        color: Int,
    ) {
        if (root is TextView) root.setTextColor(color)
        if (root is ViewGroup) for (i in 0 until root.childCount) setTextColor(root.getChildAt(i), color)
    }
}
