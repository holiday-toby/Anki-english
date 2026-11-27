// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.view.View
import android.widget.TextView
import androidx.fragment.app.testing.FragmentScenario
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.contextmenu.DeckPickerMenuContentProvider
import com.ichi2.anki.dialogs.DeckPickerContextMenu.DeckPickerContextMenuOption
import com.ichi2.anki.libanki.CardType
import com.ichi2.anki.libanki.QueueType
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
                                val dialog = fragment.requireDialog() as BottomSheetDialog
                                val root = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!
                                val density = fragment.resources.displayMetrics.density
                                root.measure(
                                    View.MeasureSpec.makeMeasureSpec((280 * density).toInt(), View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec((550 * density).toInt(), View.MeasureSpec.EXACTLY),
                                )
                                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                                val grid = descendants(root).filterIsInstance<RecyclerView>().single()
                                val buttons =
                                    descendants(
                                        grid,
                                    ).filterIsInstance<TextView>().filter { it.text.toString() in setOf("2", "10") }.toList()
                                assertEquals(2, buttons.size)
                                assertTrue(buttons.all { it.height >= (48 * density).toInt() && it.layout.getEllipsisCount(0) == 0 })
                                assertTrue(grid.height >= (48 * density).toInt())
                                val start =
                                    descendants(root).filterIsInstance<TextView>().single {
                                        it.text ==
                                            fragment.getString(R.string.unit_study_start)
                                    }
                                assertTrue(start.isShown && start.height >= (48 * density).toInt())
                            }
                        }
                }
            } finally {
                RuntimeEnvironment.setFontScale(1f)
            }
        }

    @Test
    fun `closing sheet after choosing another unit leaves the real session intact`() =
        runTest {
            val source = vocabulary()
            val service = UnitStudyService()
            service.start(source, 2)
            val before = service.load(source)
            val arguments = UnitStudyDialog.newInstance(source).arguments
            FragmentScenario.launch(UnitStudyDialog::class.java, arguments, R.style.Theme_Light).use { scenario ->
                advanceUntilIdle()
                advanceRobolectricLooper()
                scenario.onFragment {
                    val dialog = it.requireDialog() as BottomSheetDialog
                    it.viewModel.select(10)
                    assertEquals(10, it.viewModel.selectedUnit)
                    dialog.cancel()
                }
                advanceUntilIdle()
                advanceRobolectricLooper()
            }
            assertEquals(before.activeSession, service.load(source).activeSession)
        }

    @Test
    fun `only due units show the due marker and accessible count in the sheet`() =
        runTest {
            val source = vocabulary()
            val card = col.getCard(col.findCards("did:$source tag:Unit::10").single())
            card.type = CardType.Rev
            card.queue = QueueType.Rev
            card.due = col.sched.today
            card.ivl = 10
            col.updateCard(card)
            val args = UnitStudyDialog.newInstance(source).arguments
            FragmentScenario.launch(UnitStudyDialog::class.java, args, R.style.Theme_Light).use { scenario ->
                advanceUntilIdle()
                advanceRobolectricLooper()
                scenario.onFragment { sheet ->
                    val root = sheet.requireDialog().findViewById<View>(R.id.unit_path_sheet_body)!!
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(sheet.requireContext().px(360), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(sheet.requireContext().px(600), View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    val grid = root.findViewById<RecyclerView>(R.id.unit_path_list)
                    val due = requireNotNull(grid.findViewHolderForItemId(10)).itemView
                    val fresh = requireNotNull(grid.findViewHolderForItemId(2)).itemView
                    val dueCount = sheet.resources.getQuantityString(R.plurals.unit_study_due, 1, 1)
                    assertTrue(descendants(due).any { it.contentDescription?.contains(dueCount) == true })
                    assertFalse(descendants(fresh).any { it.contentDescription?.contains(dueCount) == true })
                    assertTrue(descendants(due).any { it.id == R.id.unit_path_due_marker && it.isShown })
                    assertFalse(descendants(fresh).any { it.id == R.id.unit_path_due_marker && it.isShown })
                    assertTrue(descendants(root).filterIsInstance<TextView>().any { it.text.contains("Has due cards") && it.isShown })
                }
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
