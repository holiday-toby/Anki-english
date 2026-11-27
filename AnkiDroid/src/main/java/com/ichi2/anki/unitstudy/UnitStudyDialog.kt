// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import anki.collection.OpChanges
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ichi2.anki.R
import com.ichi2.anki.analytics.AnalyticsDialogFragment
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.ChangeManager
import com.ichi2.anki.ui.botanical.BotanicalTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class UnitStudyDialog :
    AnalyticsDialogFragment(),
    ChangeManager.Subscriber {
    internal val viewModel: UnitStudyViewModel by viewModels()
    private val deck get() = requireArguments().getLong("deck")
    private var delivered = false
    private var observer: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChangeManager.subscribe(this)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = BottomSheetDialog(requireContext())
        val context = dialog.context
        val colors = BotanicalTheme.colors(context)
        val header =
            MaterialToolbar(context).apply {
                title = getString(R.string.unit_path_select)
                setTitleTextColor(colors.text)
                setSubtitleTextColor(colors.secondary)
                menu.add(R.string.unit_path_close).apply {
                    setIcon(R.drawable.close_icon)
                    icon?.mutate()?.setTint(colors.text)
                    setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
                    setOnMenuItemClickListener {
                        dialog.cancel()
                        true
                    }
                }
            }
        val grid = UnitStudyList(context, colors, grid = true, viewModel::select)
        val footer = UnitStudyFooter(context, colors, true, viewModel, ::load)
        val root =
            LinearLayout(context).apply {
                id = R.id.unit_path_sheet_body
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(colors.page)
                addView(header, LinearLayout.LayoutParams(-1, -2))
                addView(UnitStudyBody(context, grid, footer), LinearLayout.LayoutParams(-1, 0, 1f))
            }
        ViewCompat.setAccessibilityPaneTitle(root, getString(R.string.unit_path_select))
        dialog.setContentView(root)
        dialog.behavior.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<ViewGroup>(com.google.android.material.R.id.design_bottom_sheet) ?: return@setOnShowListener
            val parent = sheet.parent as ViewGroup

            fun resize() {
                val insets =
                    ViewCompat
                        .getRootWindowInsets(
                            parent,
                        )?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                val available = parent.height - (insets?.top ?: 0)
                if (available <= 0) return
                val height = available - minOf(context.px(48), available / 12)
                if (sheet.layoutParams.height != height) sheet.layoutParams = sheet.layoutParams.apply { this.height = height }
                root.setPadding(insets?.left ?: 0, 0, insets?.right ?: 0, insets?.bottom ?: 0)
            }
            parent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resize() }
            resize()
        }
        observer?.cancel()
        observer =
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    viewModel.ui.collect { ui ->
                        header.subtitle = ui.data?.let { getString(R.string.unit_path_units, it.sourceDeckName, it.units.size) }
                        grid.render(ui)
                        footer.render(ui)
                        if (ui.resultReady) {
                            viewModel.takeResult()?.let {
                                delivered = true
                                parentFragmentManager.setFragmentResult(REQUEST_KEY, it.toBundle())
                                dismiss()
                            }
                        }
                    }
                }
            }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    private fun load() {
        lifecycleScope.launch { viewModel.load(deck, arguments?.getInt("initial", -1)?.takeIf { it >= 0 }, arguments?.getString("token")) }
    }

    override fun onCancel(dialog: DialogInterface) {
        viewModel.cancel()
        super.onCancel(dialog)
    }

    override fun onDismiss(dialog: DialogInterface) {
        if (isAdded && activity?.isChangingConfigurations != true) {
            if (!delivered) viewModel.cancel()
            parentFragmentManager.setFragmentResult(CLOSED, Bundle.EMPTY)
        }
        super.onDismiss(dialog)
    }

    override fun onDestroy() {
        ChangeManager.unsubscribe(this)
        super.onDestroy()
    }

    override fun opExecuted(
        changes: OpChanges,
        handler: Any?,
    ) {
        if (isAdded && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) load()
    }

    companion object {
        const val REQUEST_KEY = "unitStudyResult"
        const val CLOSED = "unitStudySelectorClosed"

        @JvmOverloads
        fun newInstance(
            deckId: DeckId,
            selected: Int? = null,
            token: String? = null,
        ) = UnitStudyDialog().apply { arguments = bundleOf("deck" to deckId, "initial" to (selected ?: -1), "token" to token) }
    }
}
