// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.lookup

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.common.destinations.BrowserDestination
import com.ichi2.anki.common.destinations.ReviewDeckDestination
import com.ichi2.anki.common.destinations.StatisticsDestination
import com.ichi2.anki.common.destinations.navigate
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.ui.botanical.BotanicalColors
import com.ichi2.anki.ui.botanical.BotanicalInkDrawable
import com.ichi2.anki.ui.botanical.BotanicalTheme
import com.ichi2.anki.unitstudy.UnitStudyActivity
import com.ichi2.anki.unitstudy.px
import com.ichi2.anki.unitstudy.starterUnitSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

internal class LookupActivity : AnkiActivity() {
    private val model: LookupViewModel by viewModels()
    private lateinit var colors: BotanicalColors
    private lateinit var root: LinearLayout
    private lateinit var input: TextInputEditText
    private lateinit var scroll: NestedScrollView
    private lateinit var content: LinearLayout
    private var lastPosition: Pair<String, String?>? = null
    private var audioJob: Job? = null
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        colors = BotanicalTheme.colors(this)
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { colors.night }
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        root =
            column().apply {
                setBackgroundColor(colors.page)
                isFocusableInTouchMode = true
            }
        root.addView(
            MaterialToolbar(this).apply {
                setTitle(R.string.lookup_home)
                setTitleTextColor(colors.text)
                menu.add(R.string.lookup_decks).apply {
                    setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                    setOnMenuItemClickListener {
                        finish()
                        true
                    }
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        root.addView(
            searchField(),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = px(16)
                marginEnd = px(16)
            },
        )

        content = column().apply { setPadding(px(20), px(20), px(20), px(88)) }
        scroll =
            NestedScrollView(this).apply {
                isFillViewport = true
                addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        val units =
            ExtendedFloatingActionButton(this).apply {
                id = R.id.lookup_units
                setText(R.string.lookup_choose_unit)
                setIconResource(R.drawable.ic_unit_book)
                iconTint = ColorStateList.valueOf(colors.onAccent)
                backgroundTintList = ColorStateList.valueOf(colors.accent)
                setTextColor(colors.onAccent)
                setOnClickListener { openUnits() }
            }
        val body =
            FrameLayout(this).apply {
                background = BotanicalInkDrawable(colors.page, colors.ink)
                addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(
                    units,
                    FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                        marginEnd = px(16)
                        bottomMargin = px(16)
                    },
                )
            }
        val navigation = navigation()
        root.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(navigation, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, maxOf(safe.bottom, keyboard))
            units.isVisible = !typing
            navigation.isVisible = !typing
            content.setPadding(px(20), px(20), px(20), px(if (typing) 20 else 88))
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
        root.requestFocus()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { model.ui.collect(::render) }
        }
    }

    override fun onStart() {
        super.onStart()
        model.refreshSaved()
    }

    override fun onStop() {
        stopPronunciation()
        super.onStop()
    }

    private fun searchField(): TextInputLayout =
        TextInputLayout(this, null, com.google.android.material.R.attr.textInputOutlinedStyle).apply {
            hint = getString(R.string.lookup_hint)
            setBoxCornerRadii(px(20).toFloat(), px(20).toFloat(), px(20).toFloat(), px(20).toFloat())
            setBoxStrokeColorStateList(ColorStateList.valueOf(colors.outline))
            boxBackgroundColor = ColorUtils.blendARGB(colors.page, colors.secondary, 0.07f)
            setStartIconDrawable(R.drawable.ic_search_white)
            setStartIconTintList(ColorStateList.valueOf(colors.secondary))
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
            setEndIconTintList(ColorStateList.valueOf(colors.secondary))
            setEndIconContentDescription(R.string.lookup_clear)
            input =
                TextInputEditText(context).apply {
                    id = R.id.lookup_query
                    isSaveEnabled = false // The ViewModel's SavedStateHandle owns the query.
                    setSingleLine(true)
                    filters = arrayOf(InputFilter.LengthFilter(160))
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                    setTextColor(colors.text)
                    setText(model.ui.value.query)
                    doAfterTextChanged { model.changeQuery(it.toString()) }
                    setOnEditorActionListener { _, action, _ ->
                        if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
                        model.searchNow()
                        hideKeyboard()
                        true
                    }
                }
            addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    private fun navigation() =
        BottomNavigationView(this).apply {
            setBackgroundColor(colors.page)
            itemActiveIndicatorColor = ColorStateList.valueOf(colors.accent)
            itemTextColor = ColorStateList.valueOf(colors.text)
            itemIconTintList =
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(colors.onAccent, colors.secondary),
                )
            menu.add(0, R.id.lookup_search, 0, R.string.lookup_home).setIcon(R.drawable.ic_search_white)
            menu.add(0, R.id.lookup_library, 1, R.string.unit_path_library).setIcon(R.drawable.ic_unit_book)
            menu.add(0, R.id.lookup_statistics, 2, R.string.unit_path_stats).setIcon(R.drawable.ic_bar_chart_black)
            selectedItemId = R.id.lookup_search
            setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.lookup_library -> navigate(BrowserDestination.Search(LookupLibrary.SAVED_SEARCH, allDecks = true))
                    R.id.lookup_statistics -> navigate(StatisticsDestination)
                }
                item.itemId == R.id.lookup_search
            }
        }

    private fun render(ui: LookupUi) {
        if (input.text.toString() != ui.query) {
            input.setText(ui.query)
            input.setSelection(ui.query.length)
        }
        val entry = ui.entries.firstOrNull { it.id == ui.selectedId } ?: ui.entries.firstOrNull()
        val position = ui.query to entry?.id
        if (position != lastPosition) {
            scroll.scrollTo(0, 0)
            stopPronunciation()
            lastPosition = position
        }
        content.removeAllViews()
        when {
            ui.query.isBlank() -> {
                if (ui.recent.isEmpty()) {
                    content.addView(label(getString(R.string.lookup_empty), 16f, colors.secondary))
                } else {
                    content.addView(heading(R.string.lookup_recent))
                    for (word in ui.recent) {
                        content.addView(
                            rowButton(word) {
                                model.useRecent(word)
                                hideKeyboard()
                            },
                        )
                    }
                }
            }
            ui.searching -> content.addView(label(getString(R.string.lookup_searching), 16f, colors.secondary))
            ui.failedSearch -> content.addView(rowButton(getString(R.string.lookup_search_failed), model::searchNow))
            entry == null -> content.addView(label(getString(R.string.lookup_no_results), 16f, colors.secondary))
            else -> renderEntry(ui, entry)
        }
    }

    private fun renderEntry(
        ui: LookupUi,
        entry: LookupEntry,
    ) {
        content.addView(heading(R.string.lookup_results))
        content.addView(label(entry.word, 36f, colors.text, bold = true))
        if (entry.ipa.isNotBlank()) {
            val ipa = entry.ipa.trim().trim('/')
            content.addView(label("/$ipa/", 19f, colors.secondary))
        }
        if (entry.unit != null) content.addView(label("Unit ${entry.unit}", 14f, colors.secondary))
        if (entry.audio.isNotEmpty()) {
            content.addView(
                action(getString(R.string.lookup_audio), colors.utility, colors.onUtility) { pronounce(entry) }.apply {
                    setIconResource(R.drawable.ic_lookup_volume)
                    iconTint = ColorStateList.valueOf(colors.onUtility)
                },
                spaced(8),
            )
        }
        content.addView(
            View(this).apply { setBackgroundColor(ColorUtils.blendARGB(colors.page, colors.secondary, 0.28f)) },
            LinearLayout.LayoutParams(MATCH_PARENT, px(1)).apply {
                topMargin = px(12)
                bottomMargin = px(6)
            },
        )
        for (line in entry.meaning
            .lineSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)) {
            val pos = PART_OF_SPEECH.find(line)
            val text = if (pos == null) line else line.substring(pos.range.last + 1).trimStart()
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            if (pos != null) {
                val verb = pos.value.trim() == "v."
                val tint = if (verb) colors.utility else ColorUtils.blendARGB(colors.accent, colors.page, 0.45f)
                row.addView(
                    label(pos.value.trim(), 14f, if (verb) colors.onUtility else colors.onAccent, bold = true).apply {
                        background =
                            GradientDrawable().apply {
                                cornerRadius = px(6).toFloat()
                                setColor(tint)
                            }
                        setPadding(px(8), px(4), px(8), px(4))
                    },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(10) },
                )
            }
            row.addView(label(text, 20f, colors.text), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            content.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })
        }
        val saved = ui.saved[entry.id]
        val saving = entry.id in ui.saving
        val saveText =
            when {
                saved != null -> R.string.lookup_added
                saving -> R.string.lookup_adding
                else -> R.string.lookup_add
            }
        content.addView(
            action(getString(saveText), colors.page, colors.text) {
                hideKeyboard()
                model.save(entry)
            }.apply {
                id = R.id.lookup_save
                strokeWidth = px(1)
                strokeColor = ColorStateList.valueOf(colors.outline)
                isEnabled = saved == null && !saving
            },
            spaced(16),
        )
        saved?.studyDeckId?.let { deck ->
            content.addView(action(getString(R.string.lookup_study), colors.utility, colors.onUtility) { openReviewer(deck) }, spaced(4))
        }
        if (entry.id == ui.failedSave) content.addView(label(getString(R.string.lookup_add_failed), 16f, colors.secondary))
        val others = ui.entries.filterNot { it.id == entry.id }
        if (others.isNotEmpty()) {
            content.addView(heading(R.string.lookup_other_results), spaced(16, MATCH_PARENT))
            for (other in others) {
                val description =
                    listOfNotNull(
                        other.word,
                        other.unit?.let { "Unit $it" },
                        other.meaning.lineSequence().firstOrNull(),
                    ).joinToString(" · ")
                content.addView(
                    rowButton(description) {
                        hideKeyboard()
                        model.select(other)
                    },
                )
            }
        }
    }

    private fun openUnits() {
        hideKeyboard()
        launchNavigation {
            val source = starterUnitSource()
            if (source != null && source.isCurrent()) {
                startActivity(UnitStudyActivity.intent(this, source.source, fromLookup = true))
            } else {
                Snackbar.make(root, R.string.lookup_no_unit_deck, Snackbar.LENGTH_LONG).setAction(R.string.lookup_decks) { finish() }.show()
            }
        }
    }

    private fun openReviewer(deck: DeckId) {
        launchNavigation {
            val ready =
                withCol {
                    if (decks.getLegacy(deck) == null || decks.isFiltered(deck)) return@withCol false
                    decks.select(deck)
                    true
                }
            if (ready) navigate(ReviewDeckDestination.CurrentDeck)
        }
    }

    private fun launchNavigation(action: suspend () -> Unit) {
        if (navigationOpening) return
        navigationOpening = true
        lifecycleScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Could not open a lookup destination")
                Snackbar.make(root, R.string.lookup_open_failed, Snackbar.LENGTH_LONG).show()
            } finally {
                navigationOpening = false
            }
        }
    }

    private var navigationOpening = false

    private fun pronounce(entry: LookupEntry) {
        stopPronunciation()
        audioJob =
            lifecycleScope.launch {
                try {
                    require(entry.audio.isNotEmpty() && File(entry.audio).name == entry.audio)
                    val file =
                        withCol {
                            val directory = media.dir.canonicalFile
                            File(directory, entry.audio).canonicalFile.also { require(it.parentFile == directory && it.isFile) }
                        }
                    val playback = MediaPlayer()
                    player = playback
                    playback.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    playback.setDataSource(file.path)
                    playback.setOnPreparedListener { if (player === it) it.start() }
                    playback.setOnCompletionListener { if (player === it) stopPronunciation() }
                    playback.setOnErrorListener { failed, _, _ ->
                        if (player === failed) {
                            stopPronunciation()
                            Snackbar.make(root, R.string.lookup_audio_failed, Snackbar.LENGTH_SHORT).show()
                        }
                        true
                    }
                    playback.prepareAsync()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    stopPronunciation()
                    Timber.w(error, "Could not play lookup pronunciation")
                    Snackbar.make(root, R.string.lookup_audio_failed, Snackbar.LENGTH_SHORT).show()
                }
            }
    }

    private fun stopPronunciation() {
        audioJob?.cancel()
        audioJob = null
        player?.release()
        player = null
    }

    private fun hideKeyboard() {
        WindowInsetsControllerCompat(window, input).hide(WindowInsetsCompat.Type.ime())
        input.clearFocus()
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun heading(id: Int) =
        label(getString(id), 16f, colors.secondary, bold = true).apply {
            setPadding(0, 0, 0, px(8))
            ViewCompat.setAccessibilityHeading(this, true)
        }

    private fun label(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
    ) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun action(
        value: String,
        fill: Int,
        foreground: Int,
        click: () -> Unit,
    ) = MaterialButton(this).apply {
        text = value
        isAllCaps = false
        textSize = 15f
        minHeight = px(48)
        cornerRadius = px(14)
        setTextColor(foreground)
        backgroundTintList = ColorStateList.valueOf(fill)
        setOnClickListener { click() }
    }

    private fun rowButton(
        value: String,
        click: () -> Unit,
    ) = action(value, colors.page, colors.text, click).apply {
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    private fun spaced(
        top: Int,
        width: Int = WRAP_CONTENT,
    ) = LinearLayout.LayoutParams(width, WRAP_CONTENT).apply {
        topMargin = px(top)
    }

    companion object {
        private val PART_OF_SPEECH = Regex("^(?:n|v|adj|adv|prep|conj|pron|interj|num|art|det|aux|modal|abbr|pref|suff|phr)\\.\\s+")

        fun intent(context: Context) = Intent(context, LookupActivity::class.java)
    }
}
