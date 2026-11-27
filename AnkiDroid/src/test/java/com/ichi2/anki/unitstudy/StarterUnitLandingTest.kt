// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.content.Intent
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.DeckPicker
import com.ichi2.anki.DefaultDeckInstaller
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.libanki.Consts.DEFAULT_DECK_ID
import com.ichi2.anki.setIntroductionSlidesShown
import com.ichi2.testutils.BackupManagerTestUtilities
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
class StarterUnitLandingTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Test
    fun `installed native package lands from empty default or renamed source while other decks stay put`() =
        runTest {
            getPreferences().edit(commit = true) {
                putString(CollectionHelper.PREF_COLLECTION_PATH, tempFolder.newFolder("collection").absolutePath)
                remove(DefaultDeckInstaller.PREF_DEFAULT_DECK_IMPORTED)
                remove(DefaultDeckInstaller.PREF_DEFAULT_DECK_IMPORT_STARTED)
            }
            assertNull(starterUnitLanding())
            val imported = DefaultDeckInstaller(targetContext).installIfEligible(true)
            assertEquals(DefaultDeckInstaller.InstallResult.Installed, imported)
            col.decks.select(DEFAULT_DECK_ID)
            val source = assertNotNull(starterUnitLanding()).source
            assertEquals(DEFAULT_DECK_ID, col.decks.selected())
            BackupManagerTestUtilities.setupSpaceForBackup(targetContext)
            setIntroductionSlidesShown(true)
            val controller =
                startActivityControllerNormallyOpenCollectionWithIntent(this@StarterUnitLandingTest, DeckPicker::class.java, Intent())
            advanceUntilIdle()
            advanceRobolectricLooper()
            val host = controller.get()
            val first = assertNotNull(shadowOf(host).nextStartedActivity)
            assertEquals(UnitStudyActivity::class.java.name, first.component?.className)
            controller
                .pause()
                .stop()
                .start()
                .resume()
            advanceUntilIdle()
            assertNull(shadowOf(host).nextStartedActivity)
            controller.recreate()
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertNull(shadowOf(controller.get()).nextStartedActivity)
            assertNull(UnitStudyService().load(source).activeSession)
            col.decks.rename(col.decks.getLegacy(source)!!, "My renamed vocabulary")
            col.decks.select(source)
            assertEquals(source, assertNotNull(starterUnitLanding()).source)
            val unrelated = addDeck("Another deck")
            col.decks.select(unrelated)
            assertNull(starterUnitLanding())
            col.decks.select(DEFAULT_DECK_ID)
            assertNull(starterUnitLanding())
            val session = UnitStudyService().start(source, 1)
            assertEquals(source, assertNotNull(starterUnitLanding()).source)
            assertEquals(session, col.decks.selected())
        }
}
