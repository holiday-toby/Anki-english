// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.DB
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyViewModelTest : RobolectricTest() {
    @Test
    fun `opening loads numeric rows without borrowing or selecting`() =
        runTest {
            val source = source()
            val selected = col.decks.selected()
            val model = UnitStudyViewModel(SavedStateHandle())
            assertTrue(model.ui.value.loading)
            model.load(source)
            assertEquals(
                listOf(2, 10),
                model.ui.value.data!!
                    .units
                    .map { it.number },
            )
            assertEquals(selected, col.decks.selected())
            assertTrue(col.findCards("did:$source").isNotEmpty())
            assertFalse(model.ui.value.loading)
        }

    @Test
    fun `selected unit survives recreation and action is consumed once`() =
        runTest {
            val source = source()
            val saved = SavedStateHandle()
            val first = UnitStudyViewModel(saved)
            first.load(source)
            first.select(10)
            val recreated = UnitStudyViewModel(saved)
            recreated.load(source)
            assertEquals(10, recreated.selectedUnit)
            recreated.start()
            val result = assertNotNull(recreated.takeResult())
            assertEquals(UnitStudyAction.STUDY, result.action)
            assertEquals(1, col.findCards("did:${result.deckId}").size)
            assertNull(recreated.takeResult())
            assertNull(UnitStudyViewModel(saved).takeResult())
        }

    @Test
    fun `cancel before load neither produces result nor selects deck`() =
        runTest {
            val source = source()
            val selected = col.decks.selected()
            val model = UnitStudyViewModel(SavedStateHandle())
            model.cancel()
            model.load(source)
            model.start()
            assertNull(model.takeResult())
            assertEquals(selected, col.decks.selected())
            assertEquals(2, col.findCards("did:$source").size)
        }

    @Test
    fun `all units returns borrowed cards and emits source`() =
        runTest {
            val source = source()
            val session = UnitStudyService().start(source, 2)
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(session)
            assertEquals(
                source,
                model.ui.value.data!!
                    .sourceDeckId,
            )
            model.select(0)
            model.start()
            assertEquals(source, assertNotNull(model.takeResult()).deckId)
            assertTrue(col.findCards("did:$session").isEmpty())
        }

    @Test
    fun `double start and concurrent delivery launch only once`() =
        runTest {
            val source = source()
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source)
            listOf(async { model.start() }, async { model.start() }).awaitAll()
            val results = listOf(async { model.takeResult() }, async { model.takeResult() }).awaitAll()
            assertEquals(1, results.count { it != null })
            assertEquals(1, col.decks.allNamesAndIds().count { col.decks.isFiltered(it.id) })
        }

    @Test
    fun `new requested source supersedes pending load`() =
        runTest {
            val source = source()
            val other = addDeck("Other")
            val gate = CompletableDeferred<Unit>()
            val model =
                UnitStudyViewModel(SavedStateHandle()) {
                    gate.await()
                    UnitStudyService.forCurrentCollection()
                }
            val first = launch { model.load(source) }
            runCurrent()
            val second = launch { model.load(other) }
            runCurrent()
            gate.complete(Unit)
            first.join()
            second.join()
            assertEquals(
                other,
                model.ui.value.data!!
                    .sourceDeckId,
            )
        }

    @Test
    fun `cancelling a pending load suppresses late result and selection`() =
        runTest {
            val source = source()
            val selected = col.decks.selected()
            val gate = CompletableDeferred<Unit>()
            val model =
                UnitStudyViewModel(SavedStateHandle()) {
                    gate.await()
                    UnitStudyService.forCurrentCollection()
                }
            val load = launch { model.load(source) }
            runCurrent()
            model.cancel()
            gate.complete(Unit)
            load.join()
            model.start()
            assertNull(model.ui.value.data)
            assertNull(model.takeResult())
            assertEquals(selected, col.decks.selected())
        }

    @Test
    fun `collection replacement rejects picker action without touching replacement`() =
        runTest {
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source())
            CollectionManager.closeCollectionBlocking()
            val replacement = withCol { decks.id("Replacement") }
            model.start()
            assertEquals(UnitStudyFailure.INVALID_SOURCE, model.ui.value.error)
            assertNull(model.takeResult())
            assertEquals("Replacement", withCol { decks.name(replacement) })
            assertEquals(0, withCol { decks.allNamesAndIds().count { decks.isFiltered(it.id) } })
        }

    @Test
    fun `completed action survives recreation before one shot consumption`() =
        runTest {
            val saved = SavedStateHandle()
            val first = UnitStudyViewModel(saved)
            first.load(source())
            first.start()
            val recreated = UnitStudyViewModel(saved)
            assertNotNull(recreated.takeResult())
            assertNull(first.takeResult())
            assertNull(recreated.takeResult())
        }

    @Test
    fun `empty revalidation preserves selected unit and can retry`() =
        runTest {
            val source = source()
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source)
            model.select(10)
            val cards = col.findCards("did:$source tag:Unit::10")
            col.sched.suspendCards(cards)
            model.start()
            assertEquals(UnitStudyFailure.EMPTY, model.ui.value.error)
            assertEquals(10, model.selectedUnit)
            assertNull(model.takeResult())
            col.sched.unsuspendCards(cards)
            model.load(source)
            model.start()
            assertNotNull(model.takeResult())
        }

    @Test
    fun `finish returns cards and requests source refresh`() =
        runTest {
            val source = source()
            val session = UnitStudyService().start(source, 2)
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(session)
            model.finish()
            val result = assertNotNull(model.takeResult())
            assertEquals(UnitStudyAction.REFRESH, result.action)
            assertEquals(source, result.deckId)
            assertTrue(col.findCards("did:$session").isEmpty())
        }

    @Test
    fun `review marker survives until collection validation completes`() =
        runTest {
            val source = source()
            val saved = SavedStateHandle()
            val model = UnitStudyViewModel(saved)
            model.load(source)
            model.start()
            model.rememberReviewer(assertNotNull(model.takeResult()))
            withBlockedCollectionQueue { release ->
                val callback = launch { model.reviewerReturned(source) }
                advanceUntilIdle()
                assertNotNull(saved.get<android.os.Bundle>("reviewing"), "Reviewer identity must remain available across cancellation")
                assertTrue(model.ui.value.awaitingReturn)
                release()
                callback.join()
                withCol { Unit }
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    !model.ui.value.loading && !model.ui.value.awaitingReturn
                }
            }
        }

    @Test
    fun `retry after a locked collection validates the acknowledged return before enabling study`() =
        runTest {
            val source = source()
            val saved = SavedStateHandle()
            val model = UnitStudyViewModel(saved)
            model.load(source)
            model.start()
            model.rememberReviewer(assertNotNull(model.takeResult()))
            val previous = CollectionManager.emulatedOpenFailure
            try {
                CollectionManager.emulatedOpenFailure = CollectionManager.CollectionOpenFailure.LOCKED
                model.reviewerReturned(source)
                advanceUntilIdle()
                assertTrue(model.ui.value.failed)
                assertTrue(model.ui.value.awaitingReturn)
                model.start()
                assertNull(model.takeResult())
            } finally {
                CollectionManager.emulatedOpenFailure = previous
            }
            model.load(source)
            advanceUntilIdle()
            assertFalse(model.ui.value.awaitingReturn)
            assertFalse(model.ui.value.failed)
            model.start()
            assertNotNull(model.takeResult())
        }

    @Test
    fun `a real return after the collection was replaced cannot rearm a study launch`() =
        runTest {
            val source = source()
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source)
            model.start()
            model.rememberReviewer(assertNotNull(model.takeResult()))
            val oldDatabase = col.db
            withCol {
                closeForFullSync()
                dbInternal = DB(oldDatabase.database)
            }
            model.reviewerReturned(source)
            assertEquals(UnitStudyFailure.INVALID_SOURCE, model.ui.value.error)
            model.start()
            assertNull(model.takeResult())
        }

    @Test
    fun `bound picker invalidates immediately when its DB session closes without a refresh`() =
        runTest {
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source())
            assertNotNull(model.ui.value.data)
            model.start()
            assertTrue(model.ui.value.resultReady)
            val oldDatabase = col.db
            withCol {
                closeForFullSync()
                dbInternal = DB(oldDatabase.database)
            }
            advanceUntilIdle()
            assertNull(model.ui.value.data)
            assertFalse(model.ui.value.resultReady)
            assertEquals(UnitStudyFailure.INVALID_SOURCE, model.ui.value.error)
            assertNull(model.takeResult())
        }

    @Test
    fun `bound picker observes manager close without reopening the collection`() =
        runTest {
            val model = UnitStudyViewModel(SavedStateHandle())
            model.load(source())
            val collection = col
            CollectionManager.closeCollectionBlocking()
            advanceUntilIdle()
            assertTrue(collection.dbClosed)
            assertNull(model.ui.value.data)
            assertEquals(UnitStudyFailure.INVALID_SOURCE, model.ui.value.error)
        }

    private fun source(): Long {
        val source = addDeck("Source")
        listOf(10, 2).forEach { number ->
            val note = addBasicNote()
            note.tags.add("Unit::$number")
            col.updateNote(note)
            col.setDeck(listOf(note.firstCard().id), source)
        }
        return source
    }
}
