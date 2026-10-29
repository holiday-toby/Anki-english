// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import anki.collection.OpChanges
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.R
import com.ichi2.anki.analytics.AnalyticsDialogFragment
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.ChangeManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class UnitStudyDialog :
    AnalyticsDialogFragment(),
    ChangeManager.Subscriber {
    internal val viewModel: UnitStudyViewModel by viewModels()
    private lateinit var content: LinearLayout
    private lateinit var source: TextView
    private lateinit var status: TextView
    private lateinit var rows: RadioGroup
    private lateinit var start: MaterialButton
    private lateinit var resume: MaterialButton
    private lateinit var finish: MaterialButton
    private lateinit var retry: MaterialButton
    private var delivered = false
    private var observer: Job? = null
    private val requestedDeck get() = requireArguments().getLong("deck")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChangeManager.subscribe(this)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val padding = (24 * resources.displayMetrics.density).toInt()
        content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padding, padding / 2, padding, padding / 2)
            }

        fun text() = TextView(context).also { content.addView(it) }
        source = text()
        rows = RadioGroup(context).also { content.addView(it) }
        text().setText(R.string.unit_study_quota_notice)
        status = text().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

        fun button(
            label: Int,
            action: suspend () -> Unit,
        ) = MaterialButton(context).apply {
            setText(label)
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            isSingleLine = false
            content.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener { lifecycleScope.launch { action() } }
        }
        start = button(R.string.unit_study_start) { viewModel.startInScope() }
        resume = button(R.string.unit_study_start) { viewModel.resumeInScope() }
        finish = button(R.string.unit_study_finish) { viewModel.finishInScope() }
        retry = button(R.string.unit_study_retry) { viewModel.load(requestedDeck) }
        return AlertDialog
            .Builder(context)
            .setTitle(R.string.unit_study_title)
            .setView(ScrollView(context).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { viewModel.load(requestedDeck) }
        observer?.cancel()
        observer =
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    viewModel.ui.collect { state ->
                        render(state)
                        if (state.resultReady) {
                            viewModel.takeResult()?.let { result ->
                                delivered = true
                                parentFragmentManager.setFragmentResult(REQUEST_KEY, result.toBundle())
                                dismiss()
                            }
                        }
                    }
                }
            }
    }

    private fun render(state: UnitStudyUi) {
        val data = state.data
        source.text = data?.sourceDeckName.orEmpty()
        rows.removeAllViews()

        fun row(
            number: Int,
            label: String,
            enabled: Boolean = true,
        ) {
            rows.addView(
                RadioButton(requireContext()).apply {
                    id = View.generateViewId()
                    text = label
                    minimumHeight = (48 * resources.displayMetrics.density).toInt()
                    isSingleLine = false
                    isChecked = state.selectedUnit == number
                    isEnabled = enabled && !state.loading && !state.busy
                    setOnClickListener { viewModel.select(number) }
                },
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        row(0, getString(R.string.unit_study_all))
        data?.units?.forEach { unit ->
            row(
                unit.number,
                getString(R.string.unit_study_unit, unit.number) + "\n" +
                    resources.getQuantityString(R.plurals.unit_study_total, unit.totalCards, unit.totalCards) + " · " +
                    resources.getQuantityString(R.plurals.unit_study_new, unit.newCards, unit.newCards) + " · " +
                    resources.getQuantityString(R.plurals.unit_study_due, unit.dueCards, unit.dueCards),
                unit.newCards + unit.dueCards > 0 || data.activeSession?.unitNumber == unit.number,
            )
        }
        status.text =
            when {
                state.loading || state.busy -> getString(R.string.unit_study_loading)
                state.failed -> getString(R.string.unit_study_error)
                state.error == UnitStudyFailure.INVALID_SOURCE -> getString(R.string.unit_study_invalid)
                state.error == UnitStudyFailure.EXTERNALLY_MODIFIED -> getString(R.string.unit_study_modified)
                state.error == UnitStudyFailure.EMPTY || data?.units.isNullOrEmpty() -> getString(R.string.unit_study_empty)
                data.units.none { it.newCards + it.dueCards > 0 } -> getString(R.string.unit_study_empty)
                else -> ""
            }
        val ready = data != null && !state.loading && !state.busy
        start.isEnabled = ready && (
            state.selectedUnit == 0 ||
                data.units.any {
                    it.number == state.selectedUnit && (it.newCards + it.dueCards > 0 || data.activeSession?.unitNumber == it.number)
                }
        )
        resume.isVisible = data?.activeSession?.remainingCards?.let { it > 0 } == true
        resume.isEnabled = ready
        resume.text = getString(R.string.unit_study_resume, data?.activeSession?.unitNumber ?: 0)
        finish.isVisible = data?.activeSession != null
        finish.isEnabled = ready
        retry.isVisible = state.error != null || state.failed
        retry.isEnabled = !state.loading && !state.busy
    }

    override fun onCancel(dialog: DialogInterface) {
        viewModel.cancel()
        super.onCancel(dialog)
    }

    override fun onDismiss(dialog: DialogInterface) {
        if (!delivered && activity?.isChangingConfigurations != true) viewModel.cancel()
        super.onDismiss(dialog)
    }

    override fun opExecuted(
        changes: OpChanges,
        handler: Any?,
    ) {
        if (isAdded && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) lifecycleScope.launch { viewModel.load(requestedDeck) }
    }

    companion object {
        const val REQUEST_KEY = "unitStudyResult"

        fun newInstance(deckId: DeckId) = UnitStudyDialog().apply { arguments = Bundle().apply { putLong("deck", deckId) } }
    }
}
