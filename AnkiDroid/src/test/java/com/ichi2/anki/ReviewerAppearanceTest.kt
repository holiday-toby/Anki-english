// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.settings.PrefsRepository
import com.ichi2.anki.settings.enums.AppTheme
import com.ichi2.anki.settings.enums.DayTheme
import com.ichi2.anki.settings.enums.NightTheme
import com.ichi2.testutils.dispatchInsets
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric

@RunWith(AndroidJUnit4::class)
class ReviewerAppearanceTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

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
        val color = reviewer.surfaceColor()
        assertEquals(Color.parseColor("#F0F5FF"), color)
        reviewer.displayCardAnswer()
        assertEquals(color, reviewer.surfaceColor())
        reviewer.fillFlashcard()
        assertEquals(color, reviewer.surfaceColor())
        reviewer.destroyWebViewFrame()
        reviewer.recreateWebViewFrame()
        reviewer.dispatchInsets(navBarRight = 48.dp, cutoutLeft = 32.dp)
        assertEquals(color, reviewer.surfaceColor())
        assertTrue(reviewer.findViewById<View>(R.id.flashcard).clipToOutline)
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
        assertEquals(Color.parseColor("#FFF3EE"), reviewer.surfaceColor())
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
        assertEquals(Color.parseColor("#1B273A"), reviewer.surfaceColor())
        assertEquals(
            Color.parseColor("#111827"),
            (reviewer.findViewById<View>(R.id.answer_options_layout).background as ColorDrawable).color,
        )
        val system = WindowInsetsControllerCompat(reviewer.window, reviewer.window.decorView)
        assertFalse(system.isAppearanceLightStatusBars)
        assertFalse(system.isAppearanceLightNavigationBars)
        reviewer.displayCardAnswer()
        assertEquals(Color.parseColor("#A7C5FF"), reviewer.findViewById<TextView>(R.id.ease4).currentTextColor)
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
        for ((button, label) in listOf(
            R.id.flashcard_layout_ease1 to R.id.ease1,
            R.id.flashcard_layout_ease2 to R.id.ease2,
            R.id.flashcard_layout_ease3 to R.id.ease3,
            R.id.flashcard_layout_ease4 to R.id.ease4,
        )) {
            val view = reviewer.findViewById<ViewGroup>(button)
            assertTrue(view.layoutParams.height >= 48.dp.toPx(reviewer))
            assertEquals(label, view.getChildAt(0).id)
        }
    }

    private fun Reviewer.surfaceColor() =
        ((findViewById<View>(R.id.flashcard).background as InsetDrawable).drawable as GradientDrawable).color!!.defaultColor
}
