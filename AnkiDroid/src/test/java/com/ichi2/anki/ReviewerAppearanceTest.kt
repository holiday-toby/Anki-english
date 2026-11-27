// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.appcompat.widget.Toolbar
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.settings.PrefsRepository
import com.ichi2.anki.settings.enums.AppTheme
import com.ichi2.anki.settings.enums.DayTheme
import com.ichi2.anki.settings.enums.NightTheme
import com.ichi2.anki.unitstudy.UnitStudyService
import com.ichi2.testutils.dispatchInsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewerAppearanceTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `reviewer title uses the selected managed unit for a tagged ordinary note`() =
        runTest {
            val deck = addDeck("Tagged ordinary deck")
            val type = addStandardNoteType("Tagged ordinary note", arrayOf("Front", "Back"), "{{Front}}", "{{Back}}")
            val note = addNoteUsingNoteTypeName(type, "word", "meaning")
            note.tags.add("Unit::2")
            col.updateNote(note)
            col.setDeck(listOf(note.firstCard().id), deck)
            UnitStudyService().start(deck, 2)
            val reviewer = ReviewerTest.startReviewer(this@ReviewerAppearanceTest)
            assertEquals(reviewer.getString(R.string.unit_study_unit, 2), reviewer.supportActionBar?.title)
        }

    @Test
    fun `front back and rebuilt WebView keep the selected surface and inset listener`() {
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        reviewer.dispatchInsets(navBarRight = 48.dp, cutoutLeft = 32.dp)
        val originalRules =
            (
                reviewer
                    .findViewById<View>(
                        R.id.flashcard,
                    ).layoutParams as android.widget.RelativeLayout.LayoutParams
            ).rules.clone()
        val ordinary =
            org.robolectric.Shadows
                .shadowOf(reviewer.webView!!)
                .lastLoadDataWithBaseURL.data
        assertFalse(ordinary.contains("anki-review-viewport"))
        val color = reviewer.surfaceColor()
        assertEquals(Color.parseColor("#FFFCF5"), color)
        reviewer.displayCardAnswer()
        assertEquals(color, reviewer.surfaceColor())
        reviewer.fillFlashcard()
        assertEquals(color, reviewer.surfaceColor())
        reviewer.destroyWebViewFrame()
        reviewer.recreateWebViewFrame()
        reviewer.dispatchInsets(navBarRight = 48.dp, cutoutLeft = 32.dp)
        assertEquals(color, reviewer.surfaceColor())
        assertFalse(reviewer.findViewById<View>(R.id.flashcard).clipToOutline)
        assertEquals(32.dp.toPx(reviewer), reviewer.findViewById<View>(R.id.flashcard).paddingLeft)
        assertEquals(48.dp.toPx(reviewer), reviewer.findViewById<View>(R.id.flashcard).paddingRight)
        assertArrayEquals(
            originalRules,
            (reviewer.findViewById<View>(R.id.flashcard).layoutParams as android.widget.RelativeLayout.LayoutParams).rules,
        )
        assertEquals(0, reviewer.cardPalette.state.index)
    }

    @Test
    fun `activity saved state restores palette before its first card`() {
        val card = addBasicNote("Hello", "World").firstCard()
        val saved =
            Bundle().apply {
                putLong("reviewer_palette_card", card.id)
                putInt("reviewer_palette_index", 4)
            }
        val controller = Robolectric.buildActivity(Reviewer::class.java)
        saveControllerForCleanup(controller)
        val reviewer =
            controller
                .create(saved)
                .start()
                .resume()
                .visible()
                .get()
        advanceRobolectricLooper()
        assertEquals(4, reviewer.cardPalette.state.index)
        assertEquals(Color.parseColor("#FFF8F0"), reviewer.surfaceColor())
        val outState = Bundle()
        controller.saveInstanceState(outState)
        assertEquals(card.id, outState.getLong("reviewer_palette_card"))
        assertEquals(4, outState.getInt("reviewer_palette_index"))
    }

    @Test
    fun `app selected night theme paints native surfaces and system icons`() {
        PrefsRepository(targetContext).apply {
            appTheme = AppTheme.NIGHT
            nightTheme = NightTheme.DARK
        }
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        assertEquals(Color.parseColor("#191813"), reviewer.surfaceColor())
        assertEquals(
            Color.parseColor("#191813"),
            (reviewer.findViewById<View>(R.id.answer_options_layout).background as ColorDrawable).color,
        )
        val system = WindowInsetsControllerCompat(reviewer.window, reviewer.window.decorView)
        capture(reviewer.findViewById(R.id.root_layout), "reviewer-night-front")
        assertFalse(system.isAppearanceLightStatusBars)
        assertFalse(system.isAppearanceLightNavigationBars)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        capture(reviewer.findViewById(R.id.root_layout), "reviewer-night-back")
        assertEquals(Color.parseColor("#BFDEF4"), reviewer.findViewById<TextView>(R.id.ease4).currentTextColor)
    }

    @Test
    fun `eink is monochrome including the body class before display`() {
        PrefsRepository(targetContext).apply {
            appTheme = AppTheme.DAY
            dayTheme = DayTheme.EINK
        }
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        assertEquals(Color.WHITE, reviewer.surfaceColor())
        assertTrue(reviewer.cardContent!!.contains("reviewer-eink"))
        reviewer.displayCardAnswer()
        assertEquals(Color.BLACK, reviewer.findViewById<TextView>(R.id.ease1).currentTextColor)
        assertEquals(Color.BLACK, reviewer.findViewById<TextView>(R.id.ease4).currentTextColor)
        assertTrue(reviewer.cardContent!!.contains("reviewer-eink"))
    }

    @Test
    fun `hidden counts hide labels and the real deck title remains`() {
        col.config.set("dueCounts", false)
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        assertEquals(View.GONE, reviewer.findViewById<View>(R.id.reviewer_counts).visibility)
        assertEquals(col.decks.name(reviewer.currentCard!!.did), reviewer.findViewById<TextView>(R.id.reviewer_deck_name).text.toString())
    }

    @Test
    fun `small button preference still has accessible targets and labels precede intervals`() {
        targetContext.sharedPrefs().edit { putInt("answerButtonSize", 50) }
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        for ((button, label) in listOf(
            R.id.flashcard_layout_ease1 to R.id.ease1,
            R.id.flashcard_layout_ease2 to R.id.ease2,
            R.id.flashcard_layout_ease3 to R.id.ease3,
            R.id.flashcard_layout_ease4 to R.id.ease4,
        )) {
            val view = reviewer.findViewById<ViewGroup>(button)
            assertTrue(view.height >= 48.dp.toPx(reviewer))
            assertEquals(label, view.getChildAt(0).id)
        }
    }

    @Test
    fun `eink held and keyboard focused controls retain text contrast`() {
        PrefsRepository(targetContext).apply {
            appTheme = AppTheme.DAY
            dayTheme = DayTheme.EINK
        }
        checkControlStates()
    }

    @Test
    fun `light controls retain contrast when animations are disabled`() {
        PrefsRepository(targetContext).apply {
            appTheme = AppTheme.DAY
            dayTheme = DayTheme.LIGHT
        }
        Settings.Global.putFloat(targetContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        checkControlStates()
    }

    private fun checkControlStates() {
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)

        fun check(id: Int) {
            val control = reviewer.findViewById<ViewGroup>(id)
            assertTrue(control.background is StateListDrawable)
            val idle = control.background.current

            fun assertContrast() {
                val background = (control.background.current as GradientDrawable).color!!.defaultColor
                control.children.filterIsInstance<TextView>().forEach { label ->
                    assertTrue(
                        "${label.text}: foreground ${label.currentTextColor} on $background must remain readable",
                        ColorUtils.calculateContrast(label.currentTextColor, background) >= 4.5,
                    )
                }
                assertNotSame("state must have visible feedback", idle, control.background.current)
            }
            control.isPressed = true
            assertTrue(control.isPressed)
            assertContrast()
            control.isPressed = false
            control.isFocusableInTouchMode = true
            assertTrue("keyboard focus reaches the control", control.requestFocus())
            assertTrue(control.isFocused)
            assertContrast()
            control.clearFocus()
        }
        check(R.id.flashcard_layout_flip)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        for (id in listOf(
            R.id.flashcard_layout_ease1,
            R.id.flashcard_layout_ease2,
            R.id.flashcard_layout_ease3,
            R.id.flashcard_layout_ease4,
        )) {
            check(id)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `portrait phone defaults to two equal rows of 64dp controls`() {
        RuntimeEnvironment.setQualifiers("w400dp-h800dp-mdpi")
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        val first = reviewer.findViewById<ViewGroup>(R.id.flashcard_layout_ease1)
        val third = reviewer.findViewById<ViewGroup>(R.id.flashcard_layout_ease3)
        assertTrue(first.parent !== third.parent)
        capture(reviewer.findViewById(R.id.root_layout), "reviewer-day-back")
        assertEquals(64.dp.toPx(reviewer), first.height)
        assertEquals(first.height, third.height)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `narrow large text chips keep multi digit counts and hidden counts fully visible`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        assertEquals(2f, reviewer.resources.configuration.fontScale, 0.01f)
        val chips = listOf(R.id.reviewer_new_chip, R.id.reviewer_learn_chip, R.id.reviewer_review_chip)
        val countIds = listOf(R.id.new_number, R.id.learn_number, R.id.review_number)
        for ((id, count) in countIds.zip(listOf("123", "456", "???"))) reviewer.findViewById<TextView>(id).text = count
        val topBar = reviewer.findViewById<View>(R.id.top_bar)
        topBar.measure(
            View.MeasureSpec.makeMeasureSpec(320.dp.toPx(reviewer), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        topBar.layout(0, 0, topBar.measuredWidth, topBar.measuredHeight)
        for ((chipId, countId) in chips.zip(countIds)) {
            val chip = reviewer.findViewById<ViewGroup>(chipId)
            val count = reviewer.findViewById<TextView>(countId)
            assertTrue(
                "${count.text} has space for its complete number",
                count.width - count.compoundPaddingLeft - count.compoundPaddingRight >= count.paint.measureText(count.text.toString()),
            )
            for (text in chip.children.filterIsInstance<TextView>()) {
                assertTrue("${text.text} has a laid-out line", text.layout.lineCount > 0)
                assertEquals(text.text.length, text.layout.getLineEnd(text.layout.lineCount - 1))
                assertEquals(0, text.layout.getEllipsisCount(text.layout.lineCount - 1))
                for (line in 0 until text.layout.lineCount) {
                    assertTrue(
                        "${text.text} line $line fits its measured width",
                        text.layout.getLineWidth(line) <= text.width - text.compoundPaddingLeft - text.compoundPaddingRight,
                    )
                }
                assertTrue("${text.text} fits the chip height", text.bottom <= chip.height - chip.paddingBottom)
                assertTrue(text.left >= chip.paddingLeft)
                assertTrue(text.right <= chip.width - chip.paddingRight)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `actual answers fit narrow enlarged text and return to four columns when wide`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        val expectedIntervals = col.sched.describeNextStates(col.sched.currentQueueState()!!.states)
        val ids = listOf(R.id.flashcard_layout_ease1, R.id.flashcard_layout_ease2, R.id.flashcard_layout_ease3, R.id.flashcard_layout_ease4)
        val controls = ids.map { reviewer.findViewById<ViewGroup>(it) }
        val dock = reviewer.findViewById<ViewGroup>(R.id.answer_options_layout)

        fun layoutAt(width: Int) {
            dock.measure(
                View.MeasureSpec.makeMeasureSpec(width.dp.toPx(reviewer), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            dock.layout(0, 0, dock.measuredWidth, dock.measuredHeight)
        }
        layoutAt(320)
        controls.forEachIndexed { index, control ->
            val interval = control.getChildAt(1) as TextView
            assertEquals(expectedIntervals[index], interval.text.toString())
            assertTrue(interval.text.isNotEmpty())
            for (text in control.children.filterIsInstance<TextView>()) assertTextFitsControl(text, control)
        }

        fun bounds(control: View): android.graphics.Rect =
            android.graphics.Rect().also {
                control.getDrawingRect(it)
                dock.offsetDescendantRectToMyCoords(control, it)
            }
        assertTrue("Again and Hard stay in the first row", bounds(controls[0]).top == bounds(controls[1]).top)
        assertTrue(
            "Good and Easy follow them in reading order",
            bounds(controls[2]).top > bounds(controls[0]).top && bounds(controls[2]).top == bounds(controls[3]).top,
        )
        layoutAt(640)
        assertTrue("wide layout returns to the default four columns", controls.map { bounds(it).top }.distinct().size == 1)
        controls.forEach { control -> control.children.filterIsInstance<TextView>().forEach { assertTextFitsControl(it, control) } }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `explicit rows top position hidden intervals and scaling survive enlarged text`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        targetContext.sharedPrefs().edit {
            putBoolean("showLargeAnswerButtons", true)
            putInt("answerButtonSize", 50)
            putString("answerButtonPosition", "top")
        }
        col.config.set("estTimes", false)
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        reviewer.displayCardAnswer()
        advanceRobolectricLooper()
        val dock = reviewer.findViewById<ViewGroup>(R.id.answer_options_layout)

        fun bounds(id: Int): android.graphics.Rect =
            android.graphics.Rect().also {
                val view = reviewer.findViewById<View>(id)
                view.getDrawingRect(it)
                dock.offsetDescendantRectToMyCoords(view, it)
            }
        assertEquals(bounds(R.id.flashcard_layout_ease2).top, bounds(R.id.flashcard_layout_ease4).top)
        assertTrue(bounds(R.id.flashcard_layout_ease1).top > bounds(R.id.flashcard_layout_ease2).top)
        for (id in listOf(
            R.id.flashcard_layout_ease1,
            R.id.flashcard_layout_ease2,
            R.id.flashcard_layout_ease3,
            R.id.flashcard_layout_ease4,
        )) {
            val control = reviewer.findViewById<ViewGroup>(id)
            assertTrue(control.height >= 48.dp.toPx(reviewer))
            assertEquals(View.GONE, control.getChildAt(1).visibility)
            assertTextFitsControl(control.getChildAt(0) as TextView, control)
        }
        assertTrue(
            "top answer position stays above the card",
            dock.parent.let { it as View }.top < reviewer.findViewById<View>(R.id.flashcard).top,
        )
    }

    private class CountingHoldReviewer : Reviewer() {
        var flips = 0

        override fun displayCardAnswer() {
            flips++
            super.displayCardAnswer()
        }
    }

    @Test
    fun `physical hold consumes short taps and canceled presses and flips once at the threshold`() {
        targetContext.sharedPrefs().edit { putInt("showCardAnswerButtonTime", 300) }
        addBasicNote()
        val reviewer = ReviewerTest.startReviewer(this, CountingHoldReviewer::class.java)
        val flip = reviewer.findViewById<View>(R.id.flashcard_layout_flip)
        val main = shadowOf(Looper.getMainLooper())
        val events = Handler(Looper.getMainLooper())

        fun elapse(ms: Long) = main.idleFor(Duration.ofMillis(ms))
        var start = 0L

        fun touch(
            action: Int,
            x: Float = flip.width / 2f,
        ) {
            if (action == MotionEvent.ACTION_DOWN) start = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, flip.height / 2f, 0)
            try {
                flip.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        touch(MotionEvent.ACTION_DOWN)
        var releasedAfter = -1L
        // Queue input on the same clock as the hold timer. A native graphics frame
        // can advance Robolectric's clock beyond the duration passed to idleFor().
        events.postDelayed({
            releasedAfter = SystemClock.uptimeMillis() - start
            touch(MotionEvent.ACTION_UP)
        }, 50)
        elapse(400)
        assertTrue("finger released at $releasedAfter ms, before 300 ms", releasedAfter in 50L until 300L)
        assertEquals("a short physical tap must keep the question", 0, reviewer.flips)
        assertFalse(flip.isPressed)
        for (action in listOf(MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_MOVE)) {
            touch(MotionEvent.ACTION_DOWN)
            assertTrue("physical hold shows pressed state", flip.isPressed)
            events.postDelayed({ touch(action, flip.width + 10f) }, 50)
            elapse(400)
            assertEquals("canceling or moving outside cancels the delayed flip", 0, reviewer.flips)
            assertFalse(flip.isPressed)
            touch(MotionEvent.ACTION_UP)
        }
        touch(MotionEvent.ACTION_DOWN)
        flip.isEnabled = false
        elapse(400)
        assertEquals("a disabled pending hold must not flip", 0, reviewer.flips)
        flip.isEnabled = true
        touch(MotionEvent.ACTION_UP)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_MOVE, flip.width - 1f)
        var flipsBeforeThreshold = -1
        var flipsAtThreshold = -1
        events.postDelayed({ flipsBeforeThreshold = reviewer.flips }, 299)
        events.postDelayed({ flipsAtThreshold = reviewer.flips }, 300)
        elapse(400)
        assertEquals(0, flipsBeforeThreshold)
        assertEquals(1, flipsAtThreshold)
        assertEquals(1, reviewer.flips)
        assertTrue(reviewer.isDisplayingAnswer)
        touch(MotionEvent.ACTION_UP)
        elapse(400)
        assertEquals("release must not issue another click", 1, reviewer.flips)
    }

    @Test
    fun `keyboard activates focused Show Answer with the physical hold preference`() {
        targetContext.sharedPrefs().edit { putInt("showCardAnswerButtonTime", 300) }
        addBasicNote()
        val reviewer = ReviewerTest.startReviewer(this, CountingHoldReviewer::class.java)
        val flip = reviewer.findViewById<View>(R.id.flashcard_layout_flip)
        flip.isFocusableInTouchMode = true
        assertTrue(flip.requestFocus())
        flip.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        flip.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        advanceRobolectricLooper()
        assertEquals(1, reviewer.flips)
        assertTrue(reviewer.isDisplayingAnswer)
    }

    @Test
    fun `answer accessibility buttons expose the live label interval and action state`() = checkAccessibleAnswers(showIntervals = true)

    @Test
    fun `hidden intervals are omitted from the accessible rating button`() = checkAccessibleAnswers(showIntervals = false)

    private fun checkAccessibleAnswers(showIntervals: Boolean) {
        col.config.set("estTimes", showIntervals)
        if (!showIntervals) targetContext.sharedPrefs().edit { putInt("showCardAnswerButtonTime", 200) }
        addBasicNote()
        val reviewer = ReviewerTest.startReviewer(this)
        val flip = reviewer.findViewById<ViewGroup>(R.id.flashcard_layout_flip)

        fun assertButton(
            view: ViewGroup,
            expected: String,
            enabled: Boolean,
        ) {
            val node = view.createAccessibilityNodeInfo()
            assertEquals(Button::class.java.name, node.className)
            assertEquals(expected, node.text.toString())
            assertEquals(enabled, node.isEnabled)
            assertEquals(enabled, node.isClickable)
            assertEquals(enabled, AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK in node.actionList)
            if (!enabled) assertFalse(view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        }
        assertButton(flip, (flip.getChildAt(0) as TextView).text.toString(), true)
        assertTrue(flip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
        advanceRobolectricLooper()
        assertTrue(reviewer.isDisplayingAnswer)
        for (id in listOf(
            R.id.flashcard_layout_ease1,
            R.id.flashcard_layout_ease2,
            R.id.flashcard_layout_ease3,
            R.id.flashcard_layout_ease4,
        )) {
            val control = reviewer.findViewById<ViewGroup>(id)
            val label = (control.getChildAt(0) as TextView).text.toString()
            val interval = (control.getChildAt(1) as TextView).text.toString()
            val expected = if (showIntervals) "$label, $interval" else label
            if (showIntervals) assertTrue(interval.isNotBlank())
            assertButton(control, expected, true)
            control.isEnabled = false
            assertButton(control, expected, false)
            control.isEnabled = true
            control.isClickable = false
            assertButton(control, expected, false)
            control.isClickable = true
        }
    }

    @Test
    fun `back exits and the drawer stays accessible from the menu and card navigation`() {
        Settings.Global.putFloat(targetContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        addBasicNote()
        val reviewer = ReviewerTest.startReviewer(this)
        val menu = MenuBuilder(reviewer)
        reviewer.onCreateOptionsMenu(menu)
        for (id in listOf(R.id.action_undo, R.id.action_flag, R.id.action_card_info, R.id.action_toggle_mic_tool_bar)) {
            val item = menu.findItem(id) as MenuItemImpl
            assertTrue(item.isVisible)
            assertFalse(item.requiresActionButton())
        }
        reviewer.onOptionsItemSelected(menu.findItem(R.id.action_open_navigation_drawer))
        assertTrue(reviewer.isDrawerOpen)
        reviewer.toggleDrawer()
        reviewer.onNavigationPressed()
        assertTrue(reviewer.isDrawerOpen)
        reviewer.toggleDrawer()
        val toolbar = reviewer.findViewById<Toolbar>(R.id.toolbar)
        val back = toolbar.children.first { it.contentDescription == toolbar.navigationContentDescription }
        back.performClick()
        assertTrue(reviewer.isFinishing)
        assertEquals(
            android.app.Activity.RESULT_OK,
            org.robolectric.Shadows
                .shadowOf(reviewer)
                .resultCode,
        )
    }

    @Test
    fun `explicit toolbar placement and hidden card info override the compact defaults`() {
        targetContext.sharedPrefs().edit {
            putString("customButtonUndo", MenuItem.SHOW_AS_ACTION_ALWAYS.toString())
            putString("customButtonCardInfo", "3")
        }
        addBasicNote()
        val reviewer = ReviewerTest.startReviewer(this)
        val menu = MenuBuilder(reviewer)
        reviewer.onCreateOptionsMenu(menu)
        assertTrue((menu.findItem(R.id.action_undo) as MenuItemImpl).requiresActionButton())
        assertFalse(menu.findItem(R.id.action_card_info).isVisible)
    }

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h320dp-mdpi")
    fun `short English window keeps the reading area and long rating intervals reachable at double font`() =
        checkShortWindow("reviewer-short-en-200")

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h320dp-mdpi")
    fun `short Chinese window keeps the reading area and long rating intervals reachable at double font`() =
        checkShortWindow("reviewer-short-zh-200")

    private fun checkShortWindow(name: String) {
        RuntimeEnvironment.setFontScale(2f)
        try {
            val type = addStandardNoteType("Window fixture", arrayOf("Front", "Back"), "{{Front}}", "{{Back}}")
            addNoteUsingNoteTypeName(type, "Hello", "World")
            val reviewer = ReviewerTest.startReviewer(this)
            reviewer.dispatchInsets(navBarRight = 16.dp, cutoutLeft = 16.dp, cutoutTop = 16.dp, navBarBottom = 16.dp)
            val root = reviewer.findViewById<ViewGroup>(R.id.root_layout)

            fun layout() {
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(320.dp.toPx(reviewer), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(320.dp.toPx(reviewer), View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            }
            layout()
            val flip = reviewer.findViewById<ViewGroup>(R.id.flashcard_layout_flip)
            assertTextFitsControl(flip.getChildAt(0) as TextView, flip)
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            val ids =
                listOf(R.id.flashcard_layout_ease1, R.id.flashcard_layout_ease2, R.id.flashcard_layout_ease3, R.id.flashcard_layout_ease4)
            val controls = ids.map { reviewer.findViewById<ViewGroup>(it) }
            controls.forEach { (it.getChildAt(1) as TextView).text = "123 months" }
            layout()
            capture(root, name)
            val card = reviewer.findViewById<View>(R.id.flashcard)
            val bars = listOf(R.id.toolbar_container, R.id.top_bar, R.id.bottom_area_layout).map { reviewer.findViewById<View>(it).height }
            assertTrue("reading height ${card.height}, toolbar/counts/dock $bars in ${root.height}", card.height >= 48.dp.toPx(reviewer))
            for (control in controls) {
                control.requestRectangleOnScreen(android.graphics.Rect(0, 0, control.width, control.height), true)
                for (text in control.children.filterIsInstance<TextView>()) {
                    assertTextFitsControl(text, control)
                    val visible = android.graphics.Rect()
                    text.requestRectangleOnScreen(android.graphics.Rect(0, 0, text.width, text.height), true)
                    assertTrue(text.getLocalVisibleRect(visible))
                    assertEquals("whole label can scroll into view", text.height, visible.height())
                }
            }
            capture(root, name)
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    private fun capture(
        view: View,
        name: String,
    ) {
        val directory = System.getenv("BOTANICAL_PREVIEW_DIR")?.let(::File) ?: return
        directory.mkdirs()
        File(directory, "$name.png").outputStream().use { view.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertTextFitsControl(
        text: TextView,
        control: ViewGroup,
    ) {
        assertTrue("${text.text} has lines", text.layout.lineCount > 0)
        assertEquals(text.text.length, text.layout.getLineEnd(text.layout.lineCount - 1))
        for (line in 0 until text.layout.lineCount) {
            assertEquals(0, text.layout.getEllipsisCount(line))
            assertTrue(
                "${text.text} line $line glyphs fit width",
                text.layout.getLineWidth(line) <= text.width - text.compoundPaddingLeft - text.compoundPaddingRight,
            )
        }
        assertTrue(
            "${text.text} all lines fit the text view",
            text.layout.height <= text.height - text.compoundPaddingTop - text.compoundPaddingBottom,
        )
        assertTrue(text.left >= control.paddingLeft)
        assertTrue(text.right <= control.width - control.paddingRight)
        assertTrue(text.top >= control.paddingTop)
        assertTrue(text.bottom <= control.height - control.paddingBottom)
    }

    private fun Reviewer.surfaceColor() =
        (findViewById<View>(R.id.flashcard).background as InsetDrawable).drawable!!.toBitmap(40, 40).getPixel(20, 20)
}
