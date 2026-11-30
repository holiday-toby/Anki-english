// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.MenuItem
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import anki.collection.OpChanges
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import com.ichi2.anki.common.destinations.BrowserDestination
import com.ichi2.anki.common.destinations.PreferencesDestination
import com.ichi2.anki.common.destinations.ReviewDeckDestination
import com.ichi2.anki.common.destinations.StatisticsDestination
import com.ichi2.anki.common.destinations.navigate
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.ChangeManager
import com.ichi2.anki.ui.botanical.BotanicalTheme
import kotlinx.coroutines.launch

internal class UnitStudyActivity :
    AnkiActivity(),
    ChangeManager.Subscriber {
    internal val model: UnitStudyViewModel by viewModels()
    private val requestedDeck get() = intent.getLongExtra(EXTRA_DECK, 0)
    private val reviewer =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            model.reviewerReturned(requestedDeck)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChangeManager.subscribe(this)
        val colors = BotanicalTheme.colors(this)
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { colors.night }
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val bar =
            MaterialToolbar(this).apply {
                title = getString(R.string.unit_path_home)
                setTitleTextColor(colors.text)
                setSubtitleTextColor(colors.secondary)
                setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
                setNavigationIconTint(colors.text)
                setNavigationContentDescription(R.string.unit_path_decks)
                setNavigationOnClickListener { finish() }
                menu.add(R.string.unit_path_settings).apply {
                    setIcon(R.drawable.ic_settings_black)
                    icon?.mutate()?.setTint(colors.text)
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                    setOnMenuItemClickListener {
                        navigate(PreferencesDestination.Root)
                        true
                    }
                }
            }
        val choose =
            MaterialButton(this).apply {
                id = R.id.unit_path_choose
                unitStyle(colors, colors.page, colors.text, colors.secondary)
                setIconResource(R.drawable.ic_list_black)
                iconSize = px(24)
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                textSize = 16f
                minHeight = px(52)
                setOnClickListener {
                    if (!supportFragmentManager.isStateSaved && supportFragmentManager.findFragmentByTag(SHEET) == null) {
                        val data = model.ui.value.data ?: return@setOnClickListener
                        UnitStudyDialog
                            .newInstance(
                                data.sourceDeckId,
                                model.selectedUnit,
                                model.collectionToken,
                            ).showNow(supportFragmentManager, SHEET)
                    }
                }
            }
        val list =
            UnitStudyList(this, colors, grid = false) { number ->
                model.select(number)
                rememberSelection()
            }
        val footer = UnitStudyFooter(this, colors, false, model) { reload() }
        val navigation =
            BottomNavigationView(this).apply {
                isVisible = !intent.getBooleanExtra(EXTRA_FROM_LOOKUP, false)
                setBackgroundColor(colors.page)
                itemActiveIndicatorColor = ColorStateList.valueOf(colors.accent)
                val tint =
                    ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(colors.onAccent, colors.secondary),
                    )
                itemIconTintList = tint
                itemTextColor = ColorStateList.valueOf(colors.text)
                menu.add(0, R.id.unit_nav_study, 0, R.string.unit_path_study).setIcon(R.drawable.ic_unit_book)
                menu.add(0, R.id.unit_nav_library, 1, R.string.unit_path_library).setIcon(R.drawable.ic_list_black)
                menu.add(0, R.id.unit_nav_stats, 2, R.string.unit_path_stats).setIcon(R.drawable.ic_bar_chart_black)
                selectedItemId = R.id.unit_nav_study
                setOnItemSelectedListener { item ->
                    when (item.itemId) {
                        R.id.unit_nav_library ->
                            model.ui.value.data
                                ?.let { navigate(BrowserDestination.ToDeck(it.sourceDeckId)) }
                        R.id.unit_nav_stats -> navigate(StatisticsDestination)
                    }
                    item.itemId == R.id.unit_nav_study
                }
            }
        val root =
            UnitPathLayout(
                this,
                bar,
                choose,
                UnitStudyBody(this, list, footer),
                navigation,
            ).apply { setBackgroundColor(colors.page) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        supportFragmentManager.setFragmentResultListener(UnitStudyDialog.CLOSED, this) { _, _ ->
            choose.post {
                choose.requestFocus()
                val accessibility = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
                if (accessibility.isTouchExplorationEnabled) {
                    choose.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                }
            }
        }
        registerUnitStudyResultHandler { result ->
            when (result.action) {
                UnitStudyAction.STUDY -> {
                    model.rememberReviewer(result)
                    reviewer.navigate(ReviewDeckDestination.CurrentDeck)
                }
                UnitStudyAction.REFRESH -> lifecycleScope.launch { model.sessionFinished(requestedDeck) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.ui.collect { ui ->
                    if (bar.subtitle != ui.data?.sourceDeckName) {
                        bar.subtitle = ui.data?.sourceDeckName
                        bar.children.filterIsInstance<TextView>().firstOrNull { it.text == bar.subtitle }?.apply {
                            isSingleLine = false
                            ellipsize = null
                        }
                    }
                    root.setSelectedLabel(ui.selectedUnit)
                    choose.isEnabled = ui.data != null && !ui.loading && !ui.busy && !ui.awaitingReturn && !ui.resultReady
                    list.render(ui)
                    footer.render(ui)
                    if (ui.data != null && !ui.loading && !ui.awaitingReturn && !ui.failed && ui.error == null) rememberSelection()
                    if (ui.resultReady) {
                        model.takeResult()?.let {
                            supportFragmentManager.setFragmentResult(
                                UnitStudyDialog.REQUEST_KEY,
                                it.toBundle(),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun opExecuted(
        changes: OpChanges,
        handler: Any?,
    ) {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            (changes.deck || changes.card || changes.note || changes.studyQueues || changes.config)
        ) {
            reload()
        }
    }

    override fun onStart() {
        super.onStart()
        reload()
    }

    private fun lastUnitKey(source: DeckId) =
        "unitPath.lastUnit.${CollectionHelper.getCurrentAnkiDroidDirectory(this).absolutePath}.$source"

    private fun rememberSelection() {
        val source =
            model.ui.value.data
                ?.sourceDeckId ?: return
        val number = model.selectedUnit ?: return
        val key = lastUnitKey(source)
        val prefs = sharedPrefs()
        if (prefs.getInt(key, -1) != number) prefs.edit { putInt(key, number) }
    }

    private fun reload() {
        lifecycleScope.launch {
            model.load(
                model.ui.value.data
                    ?.sourceDeckId ?: requestedDeck,
                lastSelection = { source -> sharedPrefs().getInt(lastUnitKey(source), -1).takeIf { it >= 0 } },
            )
        }
    }

    companion object {
        private const val EXTRA_DECK = "unitPathDeck"
        private const val EXTRA_FROM_LOOKUP = "unitPathFromLookup"
        private const val SHEET = "unitQuickSelector"

        fun intent(
            context: Context,
            deckId: DeckId,
            fromLookup: Boolean = false,
        ) = Intent(context, UnitStudyActivity::class.java)
            .putExtra(EXTRA_DECK, deckId)
            .putExtra(EXTRA_FROM_LOOKUP, fromLookup)
    }
}
