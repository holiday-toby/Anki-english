// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.R
import com.ichi2.anki.ui.botanical.BotanicalColors
import com.ichi2.anki.ui.botanical.BotanicalInkDrawable
import kotlin.math.ceil

/** Both presentations use actual numeric Unit IDs and keep their adapter and scroll state on tap. */
internal class UnitStudyList(
    context: Context,
    private val palette: BotanicalColors,
    private val grid: Boolean,
    private val select: (Int) -> Unit,
) : RecyclerView(context) {
    private var units = emptyList<UnitStudyUnit>()
    private var selected: Int? = null
    private var ready = false
    private var positioned = false
    private val listAdapter = UnitAdapter()
    private val gridManager = if (grid) GridLayoutManager(context, 1) else null

    init {
        id = R.id.unit_path_list
        itemAnimator = null
        layoutManager = gridManager ?: LinearLayoutManager(context)
        gridManager?.spanSizeLookup =
            object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (position == 0) gridManager.spanCount else 1
            }
        adapter = listAdapter
        setPadding(context.px(if (grid) 12 else 6), context.px(4), context.px(if (grid) 12 else 6), context.px(4))
        if (!grid) {
            background = BotanicalInkDrawable(palette.page, palette.ink)
            addItemDecoration(PathConnector())
        }
    }

    override fun onMeasure(
        widthSpec: Int,
        heightSpec: Int,
    ) {
        gridManager?.let { manager ->
            val textPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize =
                        android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
                }
            val digits = units.maxOfOrNull { it.number.toString().length } ?: 2
            val minCell =
                maxOf(
                    context.px(56),
                    ceil(textPaint.measureText("8".repeat(digits))).toInt() + context.px(24),
                    (context.px(52) * resources.configuration.fontScale).toInt(),
                )
            val columns = ((MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight) / minCell).coerceIn(1, 5)
            if (columns != manager.spanCount) manager.spanCount = columns
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    fun render(ui: UnitStudyUi) {
        val old = selected
        val wasReady = ready
        selected = ui.selectedUnit
        ready = !ui.loading && !ui.busy && !ui.resultReady && !ui.awaitingReturn && ui.data != null
        val newUnits = ui.data?.units.orEmpty()
        if (units != newUnits || ready != wasReady) {
            units = newUnits
            listAdapter.notifyDataSetChanged()
        } else if (old != selected) {
            listOfNotNull(old, selected).forEach { number -> indexOf(number)?.let(listAdapter::notifyItemChanged) }
        }
        if (!positioned && units.isNotEmpty()) {
            positioned = true
            selected?.let(::indexOf)?.let { index ->
                if (!grid) {
                    (layoutManager as LinearLayoutManager).scrollToPositionWithOffset((index - 1).coerceAtLeast(0), context.px(12))
                } else if (index > 0) {
                    scrollToPosition(index)
                }
            }
        }
    }

    private fun indexOf(number: Int): Int? {
        if (grid && number == 0) return 0
        val position = units.indexOfFirst { it.number == number }
        return if (position < 0) null else position + if (grid) 1 else 0
    }

    private fun numberAt(position: Int) = if (grid && position == 0) 0 else units[position - if (grid) 1 else 0].number

    private inner class UnitAdapter : Adapter<ViewHolder>() {
        init {
            setHasStableIds(true)
            stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
        }

        override fun getItemCount() = units.size + if (grid) 1 else 0

        override fun getItemId(position: Int) = numberAt(position).toLong()

        override fun getItemViewType(position: Int) = if (grid && position == 0) 1 else 0

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ): ViewHolder {
            val view =
                when {
                    viewType == 1 -> AllUnitsRow()
                    grid -> Cell()
                    else -> Node()
                }
            return object : ViewHolder(view) {}
        }

        override fun onBindViewHolder(
            holder: ViewHolder,
            position: Int,
        ) {
            val number = numberAt(position)
            when (val row = holder.itemView) {
                is AllUnitsRow -> row.bind()
                is Cell -> row.bind(number, units[position - 1].dueCards)
                is Node -> row.bind(number, position)
            }
        }
    }

    private fun checkMark() =
        ImageView(context).apply {
            setImageResource(R.drawable.ic_check_circle_24)
            imageTintList = ColorStateList.valueOf(if (palette.eink) palette.text else palette.outline)
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(palette.page)
                }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private inner class AllUnitsRow : LinearLayout(context) {
        private val all = Cell()
        private val legend =
            context.unitText(14f, palette.secondary).apply {
                setText(R.string.unit_path_due_legend)
                setPadding(context.px(6), context.px(4), context.px(6), context.px(4))
            }

        init {
            orientation = VERTICAL
            addView(all, LayoutParams(-1, -2))
            addView(legend, LayoutParams(-1, -2))
        }

        fun bind() {
            all.bind(0, 0)
            legend.isVisible = units.any { it.dueCards > 0 }
        }
    }

    private inner class Cell : FrameLayout(context) {
        private val button = MaterialButton(context)
        private val mark = checkMark()

        private val dotShape = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        private val due =
            View(context).apply {
                id = R.id.unit_path_due_marker
                background = dotShape
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

        init {
            setPadding(context.px(3), context.px(3), context.px(3), context.px(3))
            addView(button, LayoutParams(-1, -2))
            addView(
                due,
                LayoutParams(context.px(9), context.px(9), Gravity.TOP or Gravity.START).apply {
                    topMargin = context.px(5)
                    marginStart = context.px(5)
                },
            )
            addView(
                mark,
                LayoutParams(context.px(13), context.px(13), Gravity.TOP or Gravity.END).apply {
                    topMargin = context.px(3)
                    marginEnd =
                        context.px(3)
                },
            )
        }

        fun bind(
            number: Int,
            dueCards: Int,
        ) {
            val checked = number == selected
            button.unitStyle(
                palette,
                if (checked) {
                    palette.accent
                } else if (number == 0) {
                    palette.utility
                } else {
                    palette.page
                },
                if (checked) palette.onAccent else palette.text,
                if (checked) palette.outline else palette.secondary,
                10,
            )
            button.setPadding(context.px(6), context.px(3), context.px(6), context.px(3))
            button.textSize = 16f
            button.text = if (number == 0) context.getString(R.string.unit_study_all) else number.toString()
            val label = if (number == 0) button.text else context.getString(R.string.unit_study_unit, number)
            button.contentDescription =
                if (dueCards > 0) {
                    context.getString(
                        R.string.unit_path_counts,
                        label,
                        resources.getQuantityString(R.plurals.unit_study_due, dueCards, dueCards),
                    )
                } else {
                    label
                }
            dotShape.setColor(if (checked) palette.onAccent else palette.outline)
            due.isVisible = dueCards > 0
            button.isEnabled = ready
            button.isSelected = checked
            button.setOnClickListener { select(number) }
            mark.isVisible = checked
        }
    }

    private inner class Node : LinearLayout(context) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

        val medallion = FrameLayout(context)
        private val icon = ImageView(context).apply { setImageResource(R.drawable.ic_unit_book) }
        private val mark = checkMark()
        private val label = context.unitText(20f, palette.text, true)
        private var alternate = false

        init {
            orientation = HORIZONTAL
            layoutParams = RecyclerView.LayoutParams(-1, -2)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = context.px(106)
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            val ripple = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            addView(medallion, LinearLayout.LayoutParams(context.px(72), context.px(72)))
            medallion.addView(icon, FrameLayout.LayoutParams(context.px(32), context.px(32), Gravity.CENTER))
            medallion.addView(mark, FrameLayout.LayoutParams(context.px(20), context.px(20), Gravity.BOTTOM or Gravity.END))
            addView(label, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.px(12) })
            children.forEach { it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val side = context.px(16)
            val labelSpace = minOf(label.paint.measureText(label.text.toString()).toInt(), width / 2)
            val maxIndent = (width - context.px(84) - side - labelSpace).coerceAtLeast(side)
            val curve = if (alternate) minOf(context.px(36), width / 10) else 0
            val indent = (width / 6 - context.px(4) + curve).coerceIn(side, maxIndent)
            setPaddingRelative(indent, context.px(10), side, context.px(10))
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        fun bind(
            number: Int,
            position: Int,
        ) {
            val checked = number == selected
            alternate = position % 2 == 1
            val fill =
                when {
                    checked -> palette.accent
                    position % 2 == 0 -> palette.utility
                    else -> ColorUtils.blendARGB(palette.page, palette.accent, if (palette.eink) 0f else .1f)
                }
            medallion.background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(fill)
                    setStroke(
                        context.px(if (checked) 2 else 1),
                        if (checked) palette.outline else ColorUtils.blendARGB(palette.page, palette.secondary, .45f),
                    )
                }
            icon.imageTintList = ColorStateList.valueOf(if (checked) palette.onAccent else palette.onUtility)
            mark.isVisible = checked
            label.text = context.getString(R.string.unit_study_unit, number)
            contentDescription = label.text
            isSelected = checked
            isEnabled = ready
            setOnClickListener { select(number) }
        }
    }

    private inner class PathConnector : ItemDecoration() {
        val pen =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.blendARGB(palette.page, palette.secondary, .42f)
                style = Paint.Style.STROKE
                strokeWidth = context.px(2).toFloat()
                strokeCap = Paint.Cap.ROUND
                pathEffect = DashPathEffect(floatArrayOf(context.px(2).toFloat(), context.px(5).toFloat()), 0f)
            }
        val path = Path()

        override fun onDraw(
            canvas: Canvas,
            parent: RecyclerView,
            state: State,
        ) {
            path.reset()
            var lastX = 0f
            var lastY = 0f
            parent.children.filterIsInstance<Node>().forEachIndexed { index, row ->
                val x = row.x + row.medallion.x + row.medallion.width / 2f
                val y = row.y + row.medallion.y + row.medallion.height / 2f
                if (index == 0) {
                    path.moveTo(x, y)
                } else {
                    val mid = (lastY + y) / 2
                    path.cubicTo(lastX, mid, x, mid, x, y)
                }
                lastX = x
                lastY = y
            }
            canvas.drawPath(path, pen)
        }
    }
}
