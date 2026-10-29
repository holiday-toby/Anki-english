// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.view.View
import android.widget.RadioButton
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.testing.FragmentScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.contextmenu.DeckPickerMenuContentProvider
import com.ichi2.anki.dialogs.DeckPickerContextMenu.DeckPickerContextMenuOption
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyDialogTest : RobolectricTest() {
    @Test
    fun `entry supports vocabulary and its owned session only`() =
        runTest {
            val source = addDeck("Vocabulary")
            val note = addBasicNote()
            note.tags.add("Unit::2")
            col.updateNote(note)
            col.setDeck(listOf(note.firstCard().id), source)
            assertTrue(supportsUnitStudy(source))
            assertFalse(supportsUnitStudy(addDeck("Math")))
            val foreign = col.decks.newFiltered("Foreign")
            assertFalse(supportsUnitStudy(foreign))
            val owned = UnitStudyService().start(source, 2)
            assertTrue(supportsUnitStudy(owned))
        }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `picker shows exact Chinese copy and retains selection after recreation`() =
        runTest {
            val source = vocabulary()
            FragmentScenario
                .launch(
                    UnitStudyDialog::class.java,
                    UnitStudyDialog.newInstance(source).arguments,
                    R.style.Theme_Light,
                ).use { scenario ->
                    advanceUntilIdle()
                    advanceRobolectricLooper()
                    scenario.onFragment { fragment ->
                        assertEquals("按单元学习", fragment.getString(R.string.unit_study_title))
                        assertEquals("单元学习独立于每日数量额度，评分计入复习计划", fragment.getString(R.string.unit_study_quota_notice))
                        assertEquals("全部单元（按原计划）", fragment.getString(R.string.unit_study_all))
                        fragment.viewModel.select(10)
                    }
                    scenario.recreate()
                    advanceUntilIdle()
                    advanceRobolectricLooper()
                    scenario.onFragment { assertEquals(10, it.viewModel.selectedUnit) }
                    assertEquals(2, col.findCards("did:$source").size)
                }
        }

    @Test
    fun `narrow picker at double font wraps rows with accessible targets and scrolls in both themes`() =
        runTest {
            val source = vocabulary()
            RuntimeEnvironment.setFontScale(2f)
            try {
                for (theme in listOf(R.style.Theme_Light, R.style.Theme_Dark)) {
                    FragmentScenario
                        .launch(
                            UnitStudyDialog::class.java,
                            UnitStudyDialog.newInstance(source).arguments,
                            theme,
                        ).use { scenario ->
                            advanceUntilIdle()
                            advanceRobolectricLooper()
                            scenario.onFragment { fragment ->
                                val dialog = fragment.requireDialog() as AlertDialog
                                val scroll = descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().first()
                                val density = fragment.resources.displayMetrics.density
                                val width = (240 * density).toInt()
                                scroll.measure(
                                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec((220 * density).toInt(), View.MeasureSpec.EXACTLY),
                                )
                                scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
                                val rows = descendants(scroll).filterIsInstance<RadioButton>().toList()
                                assertEquals(3, rows.size)
                                assertTrue(rows.all { it.measuredHeight >= (48 * density).toInt() })
                                assertTrue(rows.drop(1).all { it.layout.lineCount > 1 })
                                assertTrue(scroll.getChildAt(0).measuredHeight > scroll.measuredHeight)
                                scroll.fullScroll(View.FOCUS_DOWN)
                                assertTrue(scroll.scrollY > 0)
                            }
                        }
                }
            } finally {
                RuntimeEnvironment.setFontScale(1f)
            }
        }

    private fun vocabulary(): Long {
        val source = addDeck("Vocabulary")
        val type = addStandardNoteType("Unit fixture", arrayOf("Front", "Back"), "{{Front}}", "{{Back}}")
        listOf(10, 2).forEach { number ->
            val note = addNoteUsingNoteTypeName(type, "front", "back")
            note.tags.add("Unit::$number")
            col.updateNote(note)
            col.setDeck(listOf(note.firstCard().id), source)
        }
        return source
    }

    private fun descendants(view: View): Sequence<View> =
        sequence {
            yield(view)
            if (view is android.view.ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
        }

    @Test
    fun `mouse and long press option builder gates unit entry`() {
        assertTrue(DeckPickerContextMenuOption.UNIT_STUDY in DeckPickerMenuContentProvider.createOptionsList(false, false, true))
        assertFalse(DeckPickerContextMenuOption.UNIT_STUDY in DeckPickerMenuContentProvider.createOptionsList(false, false, false))
        assertFalse(DeckPickerContextMenuOption.UNIT_STUDY in DeckPickerMenuContentProvider.createOptionsList(true, false, false))
    }
}
