// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.collection.OpChanges
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DeckPicker.DeckSelectionType
import com.ichi2.anki.DefaultDeckTemplateUpdater
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.ReviewerTest
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.StudyOptionsFragment
import com.ichi2.anki.StudyOptionsFragment.Companion.registerStudyOptionsStudyHandler
import com.ichi2.anki.deckPicker
import com.ichi2.anki.ioDispatcher
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.observability.ChangeManager
import com.ichi2.testutils.launchFragmentInContainer
import com.ichi2.testutils.withFragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyHostTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `unit entry opens native path without changing the active session`() =
        runTest {
            val source = source()
            val service = UnitStudyService()
            service.start(source, 2)
            col.decks.select(source)
            val before = service.load(source)
            launchFragmentInContainer<StudyOptionsFragment>().use { scenario ->
                advanceUntilIdle()
                advanceRobolectricLooper()
                scenario.withFragment {
                    requireView().findViewById<View>(R.id.studyoptions_unit_study).performClick()
                    val launched =
                        org.robolectric.Shadows
                            .shadowOf(requireActivity())
                            .nextStartedActivity
                    assertEquals("com.ichi2.anki.unitstudy.UnitStudyActivity", launched?.component?.className)
                }
            }
            assertEquals(before.activeSession, service.load(source).activeSession)
        }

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
    fun `resumed reviewer shortcut initializes before its only first card render`() =
        runTest {
            val presentation =
                targetContext.assets
                    .open(DefaultDeckTemplateUpdater.ASSET_NAME)
                    .bufferedReader()
                    .use { JSONObject(it.readText()) }
            val source = addDeck("Vocabulary")
            withCol {
                val legacy = presentation.getJSONObject("previous")
                val model = notetypes.new("Legacy vocabulary")
                listOf("English", "IPA", "Chinese", "Unit", "Audio").forEach {
                    notetypes.addField(model, notetypes.newField(it))
                }
                val template = notetypes.newTemplate("Vocabulary")
                template.qfmt = legacy.getString("qfmt")
                template.afmt = legacy.getString("afmt")
                notetypes.addTemplate(model, template)
                model.css = legacy.getString("css")
                model.id = DefaultDeckTemplateUpdater.MODEL_ID
                notetypes.save(model)
                val note = newNote(model)
                note.setItem("English", "first question")
                note.setItem("Unit", "Unit 2")
                note.tags.add("Unit::2")
                addNote(note, source)
                config.set("timeLim", 600)
            }
            val filtered = UnitStudyService().start(source, 2)
            val observer =
                object : ChangeManager.Subscriber {
                    var queueChanges = 0

                    override fun opExecuted(
                        changes: OpChanges,
                        handler: Any?,
                    ) {
                        if (changes.studyQueues && changes.card) queueChanges++
                    }
                }
            ChangeManager.subscribe(observer)
            // Queue startup coroutines while the synchronous Activity lifecycle reaches RESUMED.
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val previousIoDispatcher = ioDispatcher
            ioDispatcher = StandardTestDispatcher(testScheduler)
            try {
                val reviewer =
                    startActivityNormallyOpenCollectionWithIntent(
                        StartupRecordingReviewer::class.java,
                        Intent(Intent.ACTION_VIEW).putExtra(Reviewer.EXTRA_DECK_ID, source),
                    )
                assertEquals(Lifecycle.State.RESUMED, reviewer.lifecycle.currentState)
                assertTrue(reviewer.initialLoads.isEmpty(), "collection work must remain held until RESUMED")
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    reviewer.questionCards.isNotEmpty()
                }
                withCol { Unit }
                advanceUntilIdle()
                advanceRobolectricLooper()
                assertEquals(
                    listOf(InitialLoad(presentation.getString("qfmt"), true, Lifecycle.State.RESUMED)),
                    reviewer.initialLoads,
                    "every first-card load must follow template and timebox initialization",
                )
                assertEquals(listOf(reviewer.currentCard!!.id), reviewer.questionCards, "startup must display the question once")
                assertTrue(observer.queueChanges > 0, "other subscribers must still receive real cleanup changes")
                assertTrue(col.findCards("did:$filtered").isEmpty())
                assertEquals(source, col.decks.selected())
                assertEquals(source, reviewer.currentCard!!.did)
                assertEquals("Unit 2", reviewer.supportActionBar?.title)
            } finally {
                ioDispatcher = previousIoDispatcher
                Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
                ChangeManager.unsubscribe(observer)
            }
        }

    @Test
    fun `reviewer direct managed session resumes without emptying`() =
        runTest {
            val source = source()
            val filtered = UnitStudyService().start(source, 2)
            val reviewer = ReviewerTest.startReviewer(this@UnitStudyHostTest)
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertTrue(col.findCards("did:$filtered").isNotEmpty())
            assertEquals(filtered, reviewer.currentCard!!.did)
            assertEquals(col.decks.name(source), reviewer.findViewById<android.widget.TextView>(R.id.reviewer_deck_name).text.toString())
        }

    @Test
    fun `pending result waits for resumed host when collection validation was queued`() =
        runTest {
            val target = source()
            val previousDeck = col.decks.selected()
            val result = UnitStudyResult(target, UnitStudyAction.STUDY, withCol { UnitStudyCollectionIdentity.tokenFor(this) })
            val controller = Robolectric.buildActivity(ResultHostActivity::class.java).setup()
            saveControllerForCleanup(controller)
            val host = controller.get()
            for (requestKey in listOf(UnitStudyDialog.REQUEST_KEY, "request_study_option_study")) {
                withCol { decks.select(previousDeck) }
                val deliveredBefore = host.deliveries
                withBlockedCollectionQueue { release ->
                    host.supportFragmentManager.setFragmentResult(requestKey, result.toBundle())
                    advanceUntilIdle()
                    controller.pause().stop()
                    release()
                    withCol { Unit }
                    advanceUntilIdle()
                    advanceRobolectricLooper()
                    assertEquals(deliveredBefore, host.deliveries, "a stopped host must retain the pending launch")
                    assertEquals(previousDeck, col.decks.selected(), "validation must not select on the stopped host")
                    controller.start().resume()
                    withCol { Unit }
                    advanceUntilIdle()
                    advanceRobolectricLooperUntil {
                        advanceUntilIdle()
                        host.deliveries == deliveredBefore + 1
                    }
                    assertEquals(target, col.decks.selected())
                    controller
                        .pause()
                        .stop()
                        .start()
                        .resume()
                    advanceUntilIdle()
                    assertEquals(deliveredBefore + 1, host.deliveries)
                }
            }
        }

    @Test
    fun `invalid pending result shows its error only after host resumes`() =
        runTest {
            val target = source()
            val result = UnitStudyResult(target, UnitStudyAction.STUDY, "obsolete collection")
            val controller = Robolectric.buildActivity(ResultHostActivity::class.java).setup()
            saveControllerForCleanup(controller)
            val host = controller.get()
            val before = ShadowDialog.getLatestDialog()
            withBlockedCollectionQueue { release ->
                host.supportFragmentManager.setFragmentResult(UnitStudyDialog.REQUEST_KEY, result.toBundle())
                advanceUntilIdle()
                controller.pause().stop()
                release()
                withCol { Unit }
                advanceUntilIdle()
                advanceRobolectricLooper()
                assertSame(before, ShadowDialog.getLatestDialog(), "a stopped host must not show an error")
                controller.start().resume()
                withCol { Unit }
                advanceUntilIdle()
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    ShadowDialog.getLatestDialog() !== before
                }
                val shown = ShadowDialog.getLatestDialog()
                assertNotSame(before, shown)
                assertEquals(0, host.deliveries)
                controller
                    .pause()
                    .stop()
                    .start()
                    .resume()
                advanceUntilIdle()
                assertSame(shown, ShadowDialog.getLatestDialog())
            }
        }

    @Test
    fun `queued result rejects replacement DB on the same collection`() =
        runTest {
            val target = source()
            val collection = col
            val oldDatabase = col.db
            val result = UnitStudyResult(target, UnitStudyAction.STUDY, withCol { UnitStudyCollectionIdentity.tokenFor(this) })
            val controller = Robolectric.buildActivity(ResultHostActivity::class.java).setup()
            saveControllerForCleanup(controller)
            controller.pause().stop()
            controller.get().supportFragmentManager.setFragmentResult(UnitStudyDialog.REQUEST_KEY, result.toBundle())
            withCol {
                closeForFullSync()
                dbInternal = DB(oldDatabase.database)
            }
            assertSame(collection, col)
            assertNotSame(oldDatabase, col.db)
            assertTrue(col.decks.have(target))
            assertTrue(col.db.queryScalar("select count(*) from cards where did=?", target) > 0)
            controller.start().resume()
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertEquals(0, controller.get().deliveries)
        }

    @Test
    fun `pending host delivery survives recreation and launches once`() =
        runTest {
            val target = source()
            val result = UnitStudyResult(target, UnitStudyAction.STUDY, withCol { UnitStudyCollectionIdentity.tokenFor(this) })
            val controller = Robolectric.buildActivity(ResultHostActivity::class.java).setup()
            saveControllerForCleanup(controller)
            val original = controller.get()
            withBlockedCollectionQueue { release ->
                original.supportFragmentManager.setFragmentResult(UnitStudyDialog.REQUEST_KEY, result.toBundle())
                advanceUntilIdle()
                controller.configurationChange(
                    Configuration(original.resources.configuration).apply {
                        orientation =
                            if (orientation ==
                                Configuration.ORIENTATION_PORTRAIT
                            ) {
                                Configuration.ORIENTATION_LANDSCAPE
                            } else {
                                Configuration.ORIENTATION_PORTRAIT
                            }
                    },
                )
                release()
                withCol { Unit }
                advanceUntilIdle()
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    controller.get().deliveries == 1
                }
                assertNotSame(original, controller.get())
                assertEquals(0, original.deliveries)
                controller
                    .pause()
                    .stop()
                    .start()
                    .resume()
                advanceUntilIdle()
                assertEquals(1, controller.get().deliveries)
            }
        }

    @Test
    fun `normal start rejects a rendered target from the previous DB session before cleanup`() =
        runTest {
            val target = source()
            val session = UnitStudyService().start(target, 2)
            val collection = col
            val oldDatabase = col.db
            val token = withCol { UnitStudyCollectionIdentity.tokenFor(this) }
            withCol {
                closeForFullSync()
                dbInternal = DB(oldDatabase.database)
            }
            assertSame(collection, col)
            assertNotSame(oldDatabase, col.db)
            assertEquals(
                UnitStudyFailure.INVALID_SOURCE,
                assertFailsWith<UnitStudyException> { prepareNormalUnitStudy(target, collection, token) }.reason,
            )
            assertTrue(col.findCards("did:$session").isNotEmpty())
        }

    data class InitialLoad(
        val questionTemplate: String,
        val timeboxInitialized: Boolean,
        val lifecycleState: Lifecycle.State,
    )

    class StartupRecordingReviewer : Reviewer() {
        val initialLoads = mutableListOf<InitialLoad>()
        val questionCards = mutableListOf<Long>()

        override suspend fun updateCurrentCard() {
            initialLoads +=
                withCol {
                    InitialLoad(
                        notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.templates[0].qfmt,
                        // With a positive limit, an unstarted timebox reports an immediate expiry.
                        timeboxReached() == null,
                        lifecycle.currentState,
                    )
                }
            super.updateCurrentCard()
        }

        override fun displayCardQuestion() {
            questionCards += currentCard!!.id
            super.displayCardQuestion()
        }
    }

    class ResultHostActivity : FragmentActivity() {
        var deliveries = 0

        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_Light)
            super.onCreate(savedInstanceState)
            registerUnitStudyResultHandler { deliveries++ }
            registerStudyOptionsStudyHandler { deliveries++ }
        }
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

internal suspend fun TestScope.withBlockedCollectionQueue(block: suspend CoroutineScope.(release: () -> Unit) -> Unit) {
    // Real IO resumes through a queued Main dispatcher so Android dialogs stay on the test's UI thread.
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    val previous = CollectionManager.setTestDispatcher(Dispatchers.IO.limitedParallelism(1), useReentrantLock = false)
    val held = CountDownLatch(1)
    val release = CountDownLatch(1)
    try {
        coroutineScope {
            launch(Dispatchers.IO) {
                withCol {
                    held.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
            }
            try {
                assertTrue(held.await(5, TimeUnit.SECONDS))
                block(release::countDown)
            } finally {
                release.countDown()
            }
        }
    } finally {
        CollectionManager.setTestDispatcher(previous)
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    }
}
