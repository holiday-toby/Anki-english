// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Intent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.DeckPicker.DeckSelectionType
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.ReviewerTest
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.StudyOptionsFragment
import com.ichi2.anki.deckPicker
import com.ichi2.testutils.launchFragmentInContainer
import com.ichi2.testutils.withFragment
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyHostTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `normal start restores borrowed cards before due check`() {
        val source = source()
        deckPicker {
            val filtered = UnitStudyService().start(source, 2)
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
            assertEquals(0, col.db.queryScalar("select count(*) from cards where did=?", source))
            assertFalse(
                col.sched
                    .deckDueTree()
                    .find(source)
                    ?.hasCardsReadyToStudy() == true,
            )
            handleDeckSelection(source, DeckSelectionType.SKIP_STUDY_OPTIONS)
            assertTrue(col.findCards("did:$filtered").isEmpty())
            assertTrue(col.findCards("did:$source is:new").isNotEmpty())
        }
    }

    @Test
    fun `ancestor normal start restores descendant managed cards`() {
        val parent = addDeck("Parent")
        val child = source()
        col.decks.rename(col.decks.getLegacy(child)!!, "Parent::Vocabulary")
        deckPicker {
            val filtered = UnitStudyService().start(child, 2)
            assertFalse(
                col.sched
                    .deckDueTree()
                    .find(parent)
                    ?.hasCardsReadyToStudy() == true,
            )
            handleDeckSelection(parent, DeckSelectionType.SKIP_STUDY_OPTIONS)
            assertTrue(col.findCards("did:$filtered").isEmpty())
            assertEquals(parent, col.decks.selected())
        }
    }

    @Test
    fun `same managed session normal host start preserves borrowed cards`() {
        val source = source()
        deckPicker {
            val filtered = UnitStudyService().start(source, 2)
            handleDeckSelection(filtered, DeckSelectionType.SKIP_STUDY_OPTIONS)
            assertEquals(filtered, col.decks.selected())
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
        }
    }

    @Test
    @Config(qualifiers = "xlarge")
    fun `tablet details and phone count details leave borrowing intact`() {
        val source = source()
        deckPicker {
            val filtered = UnitStudyService().start(source, 2)
            handleDeckSelection(source, DeckSelectionType.DEFAULT)
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
            handleDeckSelection(source, DeckSelectionType.SHOW_STUDY_OPTIONS)
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
        }
    }

    @Test
    fun `borrowed empty source exposes ordinary start and returning cards precedes launch`() =
        runTest {
            val source = source()
            val filtered = UnitStudyService().start(source, 2)
            col.decks.select(source)
            launchFragmentInContainer<StudyOptionsFragment>().use { scenario ->
                advanceUntilIdle()
                advanceRobolectricLooper()
                scenario.withFragment {
                    val unit = requireView().findViewById<View>(R.id.studyoptions_unit_study)
                    assertEquals(View.VISIBLE, unit.visibility)
                    val menu =
                        androidx.appcompat.view.menu
                            .MenuBuilder(requireContext())
                    onCreateMenu(menu, requireActivity().menuInflater)
                    onPrepareMenu(menu)
                    assertEquals(View.VISIBLE, unit.visibility)
                    val start = requireView().findViewById<View>(R.id.studyoptions_start)
                    assertEquals(View.VISIBLE, start.visibility)
                    start.performClick()
                }
                advanceUntilIdle()
                advanceRobolectricLooper()
                assertTrue(col.findCards("did:$filtered").isEmpty())
                assertTrue(col.findCards("did:$source is:new").isNotEmpty())
            }
        }

    @Test
    fun `reviewer shortcut restores source before first queue load`() =
        runTest {
            val source = source()
            val filtered = UnitStudyService().start(source, 2)
            val reviewer =
                startActivityNormallyOpenCollectionWithIntent(
                    Reviewer::class.java,
                    Intent(Intent.ACTION_VIEW).putExtra(Reviewer.EXTRA_DECK_ID, source),
                )
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertTrue(col.findCards("did:$filtered").isEmpty())
            assertEquals(source, col.decks.selected())
            assertEquals(source, reviewer.currentCard!!.did)
        }

    @Test
    fun `reviewer direct managed session resumes without emptying`() =
        runTest {
            val filtered = UnitStudyService().start(source(), 2)
            val reviewer = ReviewerTest.startReviewer(this@UnitStudyHostTest)
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
            assertEquals(filtered, reviewer.currentCard!!.did)
        }

    private fun source(): Long {
        val deck = addDeck("Vocabulary")
        val note = addBasicNote()
        note.tags.add("Unit::2")
        col.updateNote(note)
        col.setDeck(listOf(note.firstCard().id), deck)
        return deck
    }
}
