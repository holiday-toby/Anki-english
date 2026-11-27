// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.ui.botanical.BotanicalColors

internal fun Context.px(dp: Int) = dp.dp.toPx(this)

internal fun Context.unitText(
    size: Float,
    color: Int,
    bold: Boolean = false,
) = TextView(this).apply {
    textSize = size
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

internal fun MaterialButton.unitStyle(
    colors: BotanicalColors,
    fill: Int,
    foreground: Int,
    stroke: Int,
    radius: Int = 14,
) {
    val disabled = intArrayOf(-android.R.attr.state_enabled)
    val states = arrayOf(disabled, intArrayOf())
    backgroundTintList = ColorStateList(states, intArrayOf(ColorUtils.blendARGB(colors.page, colors.secondary, .18f), fill))
    setTextColor(ColorStateList(states, intArrayOf(colors.secondary, foreground)))
    iconTint = ColorStateList.valueOf(foreground)
    strokeColor = ColorStateList.valueOf(stroke)
    strokeWidth = context.px(1)
    cornerRadius = context.px(radius)
    insetTop = 0
    insetBottom = 0
    minWidth = 0
    minimumWidth = 0
    minHeight = context.px(48)
    isAllCaps = false
    isSingleLine = false
}

internal class UnitStudyFooter(
    context: Context,
    private val colors: BotanicalColors,
    showNotice: Boolean,
    private val model: UnitStudyViewModel,
    retryLoad: () -> Unit,
) : LinearLayout(context) {
    private val title = context.unitText(19f, colors.text, true)
    private val counts = context.unitText(14f, colors.secondary)
    private val status = context.unitText(14f, colors.secondary)
    private val secondary = LinearLayout(context).apply { orientation = VERTICAL }
    private val primary = MaterialButton(context)
    private val resume = button { model.resumeInScope() }
    private val finish = button { model.finishInScope() }
    private val retry = button(retryLoad)
    private var resumeSelected = false

    init {
        orientation = VERTICAL
        setPadding(context.px(16), context.px(8), context.px(16), context.px(6))
        setBackgroundColor(colors.page)
        val details =
            LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(counts)
                if (showNotice) {
                    addView(
                        context.unitText(14f, colors.secondary).apply {
                            setText(R.string.unit_study_quota_notice)
                            setPadding(0, context.px(4), 0, 0)
                        },
                    )
                }
                addView(status)
                addView(secondary)
            }
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(ScrollView(context).apply { addView(details) }, LayoutParams(-1, -2, 1f))
        primary.apply {
            id = R.id.unit_path_start
            unitStyle(colors, colors.accent, colors.onAccent, colors.outline)
            minHeight = context.px(56)
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { if (resumeSelected) model.resumeInScope() else model.startInScope() }
        }
        addView(primary, LayoutParams(-1, -2).apply { topMargin = context.px(6) })
        finish.setText(R.string.unit_study_finish)
        retry.setText(R.string.unit_study_retry)
    }

    private fun button(action: () -> Unit) =
        MaterialButton(context).apply {
            unitStyle(colors, colors.page, colors.text, colors.secondary)
            setOnClickListener { action() }
            secondary.addView(this, LayoutParams(-1, -2))
        }

    fun render(ui: UnitStudyUi) {
        val data = ui.data
        val unit = data?.units?.find { it.number == ui.selectedUnit }
        val active = data?.activeSession

        fun quantity(
            id: Int,
            n: Int,
        ) = resources.getQuantityString(id, n, n)
        title.text =
            when {
                unit != null ->
                    context.getString(
                        R.string.unit_path_current,
                        context.getString(R.string.unit_study_unit, unit.number),
                        quantity(R.plurals.unit_study_total, unit.totalCards),
                    )
                ui.selectedUnit == 0 -> context.getString(R.string.unit_study_all)
                else -> ""
            }
        counts.text =
            unit?.let {
                context.getString(
                    R.string.unit_path_counts,
                    quantity(R.plurals.unit_study_new, it.newCards),
                    quantity(R.plurals.unit_study_due, it.dueCards),
                )
            }
        title.isVisible = title.text.isNotEmpty()
        counts.isVisible = counts.text.isNotEmpty()
        val ready = data != null && !ui.loading && !ui.busy && !ui.resultReady && !ui.awaitingReturn
        resumeSelected = active != null && active.unitNumber == ui.selectedUnit && active.remainingCards > 0
        primary.setText(if (resumeSelected) R.string.unit_path_continue else R.string.unit_study_start)
        primary.isEnabled = ready && (resumeSelected || ui.selectedUnit == 0 || (unit != null && unit.newCards + unit.dueCards > 0))
        resume.isVisible = !resumeSelected && active != null && active.remainingCards > 0
        resume.text = context.getString(R.string.unit_study_resume, active?.unitNumber ?: 0)
        resume.isEnabled = ready
        finish.isVisible = active != null
        finish.isEnabled = ready
        retry.isVisible = (ui.failed || ui.error != null) && ui.error != UnitStudyFailure.INVALID_SOURCE
        retry.isEnabled = !ui.loading && !ui.busy
        val selectedIsEmpty = unit != null && unit.newCards + unit.dueCards == 0 && !resumeSelected
        val message =
            when {
                ui.loading || ui.busy -> R.string.unit_study_loading
                ui.failed -> R.string.unit_study_error
                ui.error == UnitStudyFailure.INVALID_SOURCE -> R.string.unit_study_invalid
                ui.error == UnitStudyFailure.EXTERNALLY_MODIFIED -> R.string.unit_study_modified
                ui.error == UnitStudyFailure.EMPTY ||
                    (data != null && (data.units.isEmpty() || selectedIsEmpty)) -> R.string.unit_study_empty
                else -> null
            }
        status.text = message?.let(context::getString)
        status.isVisible = message != null
    }
}

/** Keep the primary control pinned and give the grid/path and long footer copy their own scrolling areas. */
internal class UnitStudyBody(
    context: Context,
    private val picker: View,
    private val footer: View,
) : ViewGroup(context) {
    init {
        addView(picker)
        addView(footer)
    }

    private var split = false

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        split = w >= context.px(500) && w > h
        val footWidth = if (split) w / 2 else w
        footer.measure(
            MeasureSpec.makeMeasureSpec(footWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(
                if (split) {
                    h
                } else {
                    h * 55 /
                        100
                },
                MeasureSpec.AT_MOST,
            ),
        )
        picker.measure(
            MeasureSpec.makeMeasureSpec(if (split) w - footWidth else w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(
                if (split) {
                    h
                } else {
                    h -
                        footer.measuredHeight
                },
                MeasureSpec.EXACTLY,
            ),
        )
        setMeasuredDimension(w, h)
    }

    override fun onLayout(
        changed: Boolean,
        l: Int,
        t: Int,
        r: Int,
        b: Int,
    ) {
        picker.layout(0, 0, picker.measuredWidth, picker.measuredHeight)
        val left = if (split) picker.measuredWidth else 0
        footer.layout(left, height - footer.measuredHeight, left + footer.measuredWidth, height)
    }
}
