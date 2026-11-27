// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.TextView
import androidx.annotation.ArrayRes
import androidx.core.view.children
import androidx.core.view.isVisible
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.ui.botanical.BotanicalInkDrawable
import com.ichi2.anki.ui.botanical.BotanicalTheme

/** Legacy-reviewer colors resolved from the app-selected theme, independently of system night mode. */
internal class ReviewerAppearance(
    private val context: Context,
) {
    private val palette = BotanicalTheme.colors(context)
    val page = palette.page
    val text = palette.text
    val secondary = palette.secondary

    private fun colors(
        @ArrayRes light: Int,
        @ArrayRes dark: Int,
        monochrome: Int,
    ): IntArray {
        val values = context.resources.obtainTypedArray(if (palette.night) dark else light)
        return try {
            IntArray(values.length()) { if (palette.eink) monochrome else values.getColor(it, monochrome) }
        } finally {
            values.recycle()
        }
    }

    private fun surface(index: Int): Int =
        colors(R.array.reviewer_surfaces_light, R.array.reviewer_surfaces_dark, Color.WHITE)[index.coerceIn(0, 5)]

    fun cardBackground(index: Int): Drawable = BotanicalInkDrawable(surface(index), palette.ink)

    private val ratingSurfaces = colors(R.array.reviewer_ratings_light, R.array.reviewer_ratings_dark, Color.WHITE)
    private val ratingText = colors(R.array.reviewer_rating_text_light, R.array.reviewer_rating_text_dark, Color.BLACK)

    private fun rounded(
        fill: Int,
        radius: Int = 14,
        stroke: Int = fill,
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
        return if (animated && !palette.eink) {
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

    /** One accessibility focus stop with the current visible label and scheduling interval. */
    fun describeAnswerControl(control: ViewGroup) {
        val labels = control.children.filterIsInstance<TextView>().toList()
        labels.forEach { it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        control.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        control.accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                    info.text = labels.filter { it.isVisible && it.text.isNotBlank() }.joinToString(", ") { it.text }
                    val actionable = host.isEnabled && host.isClickable
                    info.isEnabled = actionable
                    info.isClickable = actionable
                    if (!actionable) info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: Bundle?,
                ): Boolean {
                    if (action == AccessibilityNodeInfo.ACTION_CLICK && (!host.isEnabled || !host.isClickable)) return false
                    return super.performAccessibilityAction(host, action, args)
                }
            }
    }

    fun decorateRating(
        root: View,
        index: Int,
        animated: Boolean,
    ) {
        root.background = control(ratingSurfaces[index], if (palette.eink) text else ratingSurfaces[index], ratingText[index], animated)
        setTextColor(root, ratingText[index])
    }

    fun decorateFlip(
        root: View,
        animated: Boolean,
    ) {
        root.background = control(palette.accent, palette.outline, palette.onAccent, animated)
        setTextColor(root, palette.onAccent)
    }

    fun decorateCounts(root: View) = setTextColor(root, secondary)

    private fun setTextColor(
        root: View,
        color: Int,
    ) {
        if (root is TextView) root.setTextColor(color)
        if (root is ViewGroup) for (i in 0 until root.childCount) setTextColor(root.getChildAt(i), color)
    }
}
