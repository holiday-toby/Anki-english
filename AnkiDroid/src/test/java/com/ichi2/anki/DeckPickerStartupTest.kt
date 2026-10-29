// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.os.Bundle
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORTED
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORT_STARTED
import com.ichi2.anki.deckpicker.DeckPickerViewModel
import com.ichi2.anki.deckpicker.DeckPickerViewModel.AnkiDroidEnvironment
import com.ichi2.anki.dialogs.DeckPickerBackupNoSpaceLeftDialog
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.testutils.SingleViewModelFactory
import com.ichi2.testutils.BackupManagerTestUtilities
import com.ichi2.testutils.ext.snackbarAction
import com.ichi2.testutils.ext.snackbarText
import com.ichi2.utils.NetworkUtils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Job
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doCallRealMethod
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "normal")
class DeckPickerStartupTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Test
    fun `startup finishing before the first resume loads the deck list once`() {
        setIntroductionSlidesShown(true)
        InitialActivity.setUpgradedToLatestVersion(getPreferences())
        getPreferences().edit { putBoolean("backupPromptDisabled", true) }
        BackupManagerTestUtilities.setupSpaceForBackup(targetContext)
        addBasicNote("startup", "ordering")

        val viewModel = spy(DeckPickerViewModel())
        var resumeRefresh: Job? = null
        doAnswer { invocation ->
            (invocation.callRealMethod() as Job).also { resumeRefresh = it }
        }.whenever(viewModel).updateDeckList()

        val controller = Robolectric.buildActivity(DeckPicker::class.java)
        saveControllerForCleanup(controller)
        ViewModelProvider(controller.get(), SingleViewModelFactory.create(viewModel))[DeckPickerViewModel::class.java]
        try {
            // Let startup finish while STARTED, before the first onResume requests a refresh.
            controller.create().start()
            advanceRobolectricLooperUntil {
                viewModel.startupJob?.isCompleted == true && viewModel.loadDeckCounts?.isCompleted == true
            }
            verify(viewModel, times(1)).reloadDeckCounts()

            controller.resume().visible()
            advanceRobolectricLooperUntil { resumeRefresh?.isCompleted == true }
            verify(viewModel, times(1)).reloadDeckCounts()
        } finally {
            BackupManagerTestUtilities.reset()
        }
    }

    @Test
    fun `decks load when startup opens the collection after the initial refresh`() =
        runTest {
            setIntroductionSlidesShown(true)
            InitialActivity.setUpgradedToLatestVersion(getPreferences())
            getPreferences().edit { putBoolean("backupPromptDisabled", true) }
            BackupManagerTestUtilities.setupSpaceForBackup(targetContext)
            addBasicNote("cold start", "should appear")
            CollectionManager.closeCollectionBlocking()

            val releaseStartup = CountDownLatch(1)
            val viewModel = spy(DeckPickerViewModel())
            // Hold the real startup check before it opens the collection, without occupying
            // the collection queue: onResume must be able to observe the closed collection.
            doAnswer { invocation ->
                val environment = invocation.getArgument<AnkiDroidEnvironment>(0)
                doCallRealMethod().whenever(viewModel).handleStartup(any())
                viewModel.handleStartup(
                    object : AnkiDroidEnvironment by environment {
                        override val preferences: SharedPreferences
                            get() {
                                check(releaseStartup.await(10.seconds.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
                                    "The background startup check was not released"
                                }
                                return environment.preferences
                            }
                    },
                )
            }.whenever(viewModel).handleStartup(any())

            val controller = Robolectric.buildActivity(DeckPicker::class.java)
            saveControllerForCleanup(controller)
            val activity = controller.get()
            ViewModelProvider(activity, SingleViewModelFactory.create(viewModel))[DeckPickerViewModel::class.java]
            try {
                controller
                    .create()
                    .start()
                    .resume()
                    .visible()
                // Complete a refresh with the collection still closed, as can happen onResume.
                viewModel.updateDeckList().join()
                assertFalse(CollectionManager.isOpenUnsafe(), "Startup must not have opened the collection yet")

                releaseStartup.countDown()
                viewModel.startupJob!!.join()
                advanceRobolectricLooperUntil {
                    viewModel.flowOfStartupResponse.value == null
                }
                assertTrue(CollectionManager.isOpenUnsafe(), "Startup should have opened the collection")

                advanceRobolectricLooperUntil(
                    timeout = 5.seconds,
                    lazyMessage = {
                        "Successful startup must display the decks even if the initial refresh ran before the collection opened"
                    },
                ) {
                    activity.hasAtLeastOneDeckBeingDisplayed()
                }
            } finally {
                releaseStartup.countDown()
                viewModel.startupJob?.join()
                BackupManagerTestUtilities.reset()
            }
        }

    @Test
    fun `explicit local startup imports 840 cards and refreshes the displayed deck`() {
        withStarterDeckStartup {
            awaitStarterDeckDisplayed(this)

            assertEquals(840, col.noteCount())
            assertEquals(840, col.cardCount())
            assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertNull(snackbarAction)
        }
    }

    @Test
    fun `ordinary startup updates an imported legacy template before automatic sync`() {
        runTest {
            DefaultDeckInstaller(targetContext).installIfEligible(true)
            val presentation =
                targetContext.assets.open(DefaultDeckTemplateUpdater.ASSET_NAME).bufferedReader().use {
                    org.json.JSONObject(it.readText())
                }
            CollectionManager.withCol {
                val model = notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.deepClone()
                val legacy = presentation.getJSONObject("legacy")
                model.templates[0].qfmt = legacy.getString("qfmt")
                model.templates[0].afmt = legacy.getString("afmt")
                model.css = legacy.getString("css")
                notetypes.updateDict(model)
            }
        }
        var templateAtSync: String? = null
        mockkObject(NetworkUtils)
        try {
            every { NetworkUtils.isOnline } answers {
                templateAtSync = col.notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.css
                false
            }
            withStarterDeckStartup(requested = false, autoSync = true) {
                advanceRobolectricLooperUntil { templateAtSync != null }
                assertTrue(templateAtSync!!.contains("/* shanghai-vocabulary-template:v2 */"))
                assertEquals(840, col.noteCount())
                assertEquals(840, col.cardCount())
            }
        } finally {
            unmockkObject(NetworkUtils)
        }
    }

    @Test
    fun `startup without the local setup extra leaves an empty collection untouched`() {
        // Even an interrupted earlier import must not opt a normal launch into retrying.
        getPreferences().edit { putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true) }
        withAutomaticSyncCheck { countsAtSyncCheck ->
            withStarterDeckStartup(requested = false, autoSync = true) {
                advanceRobolectricLooperUntil { countsAtSyncCheck.isNotEmpty() }
                assertEquals(listOf(0), countsAtSyncCheck)
                assertEquals(0, col.noteCount())
                assertEquals(0, col.cardCount())
                assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertNull(snackbarAction)
            }
        }
    }

    @Test
    fun `explicit local startup preserves a non-empty collection`() {
        val original = addBasicNote("personal front", "personal back")
        withStarterDeckStartup {
            assertEquals(1, col.noteCount())
            assertEquals(1, col.cardCount())
            assertEquals(listOf("personal front", "personal back"), col.getNote(original.id).fields.toList())
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertNull(snackbarAction)
        }
    }

    @Test
    fun `failed package import keeps startup usable and retry imports the same local deck`() {
        val invalidAssets = mock<AssetManager>()
        whenever(invalidAssets.open(DefaultDeckInstaller.ASSET_NAME)).thenAnswer {
            ByteArrayInputStream("This is not an Anki package".toByteArray())
        }
        withAutomaticSyncCheck { countsAtSyncCheck ->
            withStarterDeckStartup(assets = invalidAssets, autoSync = true) {
                advanceRobolectricLooperUntil { snackbarAction != null }

                advanceRobolectricLooperUntil { countsAtSyncCheck.isNotEmpty() }
                assertEquals(listOf(0), countsAtSyncCheck, "Import failure must still finish normal startup")
                assertTrue(CollectionManager.isOpenUnsafe())
                assertFalse(isFinishing)
                assertFalse(isDestroyed)
                assertEquals(0, col.cardCount())
                assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertEquals(getString(com.ichi2.anki.api.R.string.starter_deck_install_failed), snackbarText)
                val retry = assertNotNull(snackbarAction)
                assertEquals(getString(CommonString.retry), retry.text.toString())

                packageAssets = null
                retry.performClick()
                awaitStarterDeckDisplayed(this)
                assertEquals(840, col.noteCount())
                assertEquals(840, col.cardCount())
                assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            }
        }
    }

    @Test
    fun `recreation after failed import requires the retry action to continue`() {
        assertRecreationRequiresRetry(failBeforeImport = false)
    }

    @Test
    fun `saved state consumes setup request even when copying failed before import started`() {
        assertRecreationRequiresRetry(failBeforeImport = true)
    }

    private fun assertRecreationRequiresRetry(failBeforeImport: Boolean) {
        val invalidAssets = mock<AssetManager>()
        whenever(invalidAssets.open(DefaultDeckInstaller.ASSET_NAME)).thenAnswer {
            if (failBeforeImport) throw FileNotFoundException("Simulated asset read failure")
            ByteArrayInputStream("This is not an Anki package".toByteArray())
        }
        lateinit var controller: ActivityController<StarterDeckPicker>
        lateinit var originalIntent: Intent
        withStarterDeckStartup(assets = invalidAssets, onController = {
            controller = it
            originalIntent = Intent(it.get().intent)
        }) {
            advanceRobolectricLooperUntil { snackbarAction != null }
            assertEquals(!failBeforeImport, getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            // Model notes retained by a failed backend import. Early asset failures leave no notes.
            if (!failBeforeImport) addBasicNote("partial import", "retained")
            val restored =
                if (failBeforeImport) {
                    val savedState = Bundle()
                    controller
                        .pause()
                        .saveInstanceState(savedState)
                        .stop()
                        .destroy()
                    // A new activity/ViewModel with the original launch intent models process restoration.
                    Robolectric
                        .buildActivity(StarterDeckPicker::class.java, originalIntent)
                        .also {
                            saveControllerForCleanup(it)
                            it.setup(savedState)
                        }.get()
                } else {
                    controller.recreate().get()
                }
            advanceRobolectricLooperUntil {
                restored.snackbarAction != null || getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false)
            }
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false), "Recreation must not import automatically")
            assertEquals(if (failBeforeImport) 0 else 1, col.cardCount())
            assertEquals(restored.getString(com.ichi2.anki.api.R.string.starter_deck_install_failed), restored.snackbarText)
            assertNotNull(restored.snackbarAction).performClick()
            awaitStarterDeckDisplayed(restored)
            assertEquals(if (failBeforeImport) 840 else 841, col.cardCount())
            assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
        }
    }

    @Test
    fun `local import completes before startup checks automatic sync`() {
        withAutomaticSyncCheck { countsAtSyncCheck ->
            withStarterDeckStartup(autoSync = true) {
                advanceRobolectricLooperUntil { countsAtSyncCheck.isNotEmpty() }
                assertEquals(listOf(840), countsAtSyncCheck)
                awaitStarterDeckDisplayed(this)
            }
        }
    }

    @Test
    fun `startup dialogs wait for restart when import finishes after state is saved`() {
        assertStartupWaitsWhileStopped(failImport = false)
    }

    @Test
    fun `failed import feedback waits for restart after state is saved`() {
        assertStartupWaitsWhileStopped(failImport = true)
    }

    private fun assertStartupWaitsWhileStopped(failImport: Boolean) {
        val copyStarted = CountDownLatch(1)
        val releaseCopy = CountDownLatch(1)
        val assets = mock<AssetManager>()
        whenever(assets.open(DefaultDeckInstaller.ASSET_NAME)).thenAnswer {
            copyStarted.countDown()
            check(releaseCopy.await(10, TimeUnit.SECONDS)) { "Package copying was not released" }
            if (failImport) {
                ByteArrayInputStream("This is not an Anki package".toByteArray())
            } else {
                targetContext.assets.open(DefaultDeckInstaller.ASSET_NAME)
            }
        }
        lateinit var controller: ActivityController<StarterDeckPicker>
        try {
            withStarterDeckStartup(assets = assets, onController = { controller = it }) {
                advanceRobolectricLooperUntil { copyStarted.count == 0L }
                controller.pause().saveInstanceState(Bundle()).stop()
                assertTrue(supportFragmentManager.isStateSaved)
                // Force a startup screen which commits a DialogFragment transaction.
                getPreferences().edit { putBoolean("noSpaceLeft", true) }
                releaseCopy.countDown()
                advanceRobolectricLooperUntil {
                    val copiedPackageWasRemoved = cacheDir.listFiles()!!.none { it.name.startsWith("starter-deck-") }
                    copiedPackageWasRemoved &&
                        getPreferences().getBoolean(
                            if (failImport) PREF_DEFAULT_DECK_IMPORT_STARTED else PREF_DEFAULT_DECK_IMPORTED,
                            false,
                        ) && (failImport || viewModel.loadDeckCounts?.isCompleted == true)
                }

                assertTrue(getPreferences().getBoolean("noSpaceLeft", false), "Startup UI must wait until the activity restarts")
                assertFalse(supportFragmentManager.fragments.any { it is DeckPickerBackupNoSpaceLeftDialog })
                assertNull(snackbarAction, "Import failure feedback must wait until the activity restarts")

                controller.start().resume().visible()
                advanceRobolectricLooperUntil {
                    supportFragmentManager.fragments.any { it is DeckPickerBackupNoSpaceLeftDialog }
                }
                assertFalse(getPreferences().getBoolean("noSpaceLeft", false))
                if (failImport) {
                    advanceRobolectricLooperUntil { snackbarAction != null }
                    assertEquals(getString(com.ichi2.anki.api.R.string.starter_deck_install_failed), snackbarText)
                    assertEquals(getString(CommonString.retry), snackbarAction?.text.toString())
                    assertEquals(0, col.cardCount())
                } else {
                    awaitStarterDeckDisplayed(this)
                    assertEquals(840, col.cardCount())
                }
            }
        } finally {
            releaseCopy.countDown()
        }
    }

    private fun withAutomaticSyncCheck(block: (List<Int>) -> Unit) {
        val countsAtSyncCheck = mutableListOf<Int>()
        mockkObject(NetworkUtils)
        try {
            every { NetworkUtils.isOnline } answers {
                countsAtSyncCheck.add(col.cardCount())
                false // Exercise startup's auto-sync gate without contacting a server.
            }
            block(countsAtSyncCheck)
        } finally {
            unmockkObject(NetworkUtils)
        }
    }

    private fun withStarterDeckStartup(
        requested: Boolean = true,
        assets: AssetManager? = null,
        autoSync: Boolean = false,
        onController: (ActivityController<StarterDeckPicker>) -> Unit = {},
        block: StarterDeckPicker.() -> Unit,
    ) {
        setIntroductionSlidesShown(true)
        InitialActivity.setUpgradedToLatestVersion(getPreferences())
        getPreferences().edit {
            putBoolean("backupPromptDisabled", true)
            putBoolean(getResourceString(R.string.automatic_sync_choice_key), autoSync)
        }
        Prefs.allowSyncOnMeteredConnections = true
        Prefs.lastSyncTime = 0
        BackupManagerTestUtilities.setupSpaceForBackup(targetContext)
        val intent =
            DeckPicker
                .getIntent(
                    targetContext,
                    installStarterDeck = requested,
                ).setClass(targetContext, StarterDeckPicker::class.java)
        val controller = Robolectric.buildActivity(StarterDeckPicker::class.java, intent)
        saveControllerForCleanup(controller)
        controller.get().packageAssets = assets
        onController(controller)
        try {
            controller
                .create()
                .start()
                .resume()
                .visible()
            val activity = controller.get()
            advanceRobolectricLooperUntil {
                activity.viewModel.startupJob?.isCompleted == true && activity.viewModel.flowOfStartupResponse.value == null
            }
            activity.block()
        } finally {
            BackupManagerTestUtilities.reset()
        }
    }

    private fun awaitStarterDeckDisplayed(activity: DeckPicker) {
        advanceRobolectricLooperUntil {
            activity.viewModel.flowOfDeckList.value.data
                .any { it.fullDeckName == "上海初中英语词汇" }
        }
    }

    class StarterDeckPicker : DeckPicker() {
        var packageAssets: AssetManager? = null

        override fun getAssets(): AssetManager = packageAssets ?: super.getAssets()
    }
}
