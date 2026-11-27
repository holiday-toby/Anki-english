// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

import android.content.Context
import android.text.Layout
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.isVisible
import com.ichi2.anki.common.utils.dp
import kotlin.math.ceil

/** Reflows the existing rating controls without changing their IDs, listeners or text size. */
class ReviewerAnswerLayout(
    context: Context,
    attrs: AttributeSet,
) : LinearLayout(context, attrs) {
    /** The explicit two-row preference is arranged by AbstractFlashcardViewer. */
    var preserveConfiguredRows = false
    private lateinit var buttons: List<ViewGroup>
    private var columns = 4

    override fun onFinishInflate() {
        super.onFinishInflate()
        buttons = children.map { it as ViewGroup }.toList()
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        if (!preserveConfiguredRows && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val widest =
                buttons.maxOf { button ->
                    val margins = button.layoutParams as MarginLayoutParams
                    val textWidth =
                        button.children.filterIsInstance<TextView>().filter { it.isVisible }.maxOfOrNull {
                            ceil(Layout.getDesiredWidth(it.text, it.paint)).toInt() + it.compoundPaddingLeft + it.compoundPaddingRight
                        } ?: 0
                    textWidth + button.paddingLeft + button.paddingRight + margins.leftMargin + margins.rightMargin
                }
            // Phones use the same reading order as the four scheduler ratings. A wider
            // landscape or tablet dock can use one row when all real intervals fit.
            val wideDock = 600.dp.toPx(context)
            val desiredColumns = if (available >= wideDock && widest * 4 <= available) 4 else 2
            if (columns != desiredColumns) {
                buttons.forEach { (it.parent as? ViewGroup)?.removeView(it) }
                removeAllViews()
                columns = desiredColumns
                orientation = if (columns == 4) HORIZONTAL else VERTICAL
                if (columns == 4) {
                    buttons.forEach(::addView)
                } else {
                    // Default order stays Again, Hard, Good, Easy in reading order.
                    buttons.chunked(2).forEach { pair ->
                        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
                        pair.forEach(row::addView)
                        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                    }
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Keeps part of the card available when enlarged ratings or translated intervals need several lines. */
class ReviewerRatingScrollView(
    context: Context,
    attrs: AttributeSet,
) : ScrollView(context, attrs) {
    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val windowHeight =
            resources.configuration.screenHeightDp.dp
                .toPx(context)
        val limit = (windowHeight * 0.30f).toInt()
        val maxHeight =
            if (MeasureSpec.getMode(heightMeasureSpec) ==
                MeasureSpec.UNSPECIFIED
            ) {
                limit
            } else {
                minOf(limit, MeasureSpec.getSize(heightMeasureSpec))
            }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }
}
