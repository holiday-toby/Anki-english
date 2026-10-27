// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORTED
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORT_STARTED
import com.ichi2.anki.DefaultDeckInstaller.InstallResult
import com.ichi2.anki.common.preferences.SharedPreferencesTestHook
import com.ichi2.anki.common.storage.CollectionHelper
import net.ankiweb.rsdroid.BackendException
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class DefaultDeckInstallerTest : RobolectricTest() {
    private lateinit var installerContext: Context
    private lateinit var importCache: File

    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    @Before
    fun prepareInstaller() {
        importCache = tempFolder.newFolder("starter-deck-cache")
        installerContext =
            object : ContextWrapper(targetContext) {
                override fun getCacheDir(): File = importCache
            }
        getPreferences().edit(commit = true) {
            putString(CollectionHelper.PREF_COLLECTION_PATH, tempFolder.newFolder("collection").absolutePath)
            remove(PREF_DEFAULT_DECK_IMPORTED)
            remove(PREF_DEFAULT_DECK_IMPORT_STARTED)
        }
    }

    @Test
    fun `no local setup request leaves an empty collection untouched`() =
        runTest {
            // The three-result contract uses AlreadyInstalled for an unrequested no-op as well.
            assertEquals(InstallResult.AlreadyInstalled, DefaultDeckInstaller(installerContext, "missing.apkg").installIfEligible(false))

            assertCounts(0)
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
        }

    @Test
    fun `completion marker prevents another import`() =
        runTest {
            getPreferences().edit(commit = true) { putBoolean(PREF_DEFAULT_DECK_IMPORTED, true) }

            assertEquals(InstallResult.AlreadyInstalled, DefaultDeckInstaller(installerContext, "missing.apkg").installIfEligible(true))

            assertCounts(0)
            assertCacheEmpty()
        }

    @Test
    fun `fresh non-empty collection retains its existing notes`() =
        runTest {
            val original = addBasicNote("personal front", "personal back")

            assertEquals(InstallResult.SkippedNonEmptyCollection, DefaultDeckInstaller(installerContext).installIfEligible(true))

            assertCounts(1)
            withCol { assertEquals(listOf("personal front", "personal back"), getNote(original.id).fields.toList()) }
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
        }

    @Test
    fun `fresh empty local collection imports the bundled package`() =
        runTest {
            assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true))

            assertCounts(840)
            assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().contains(PREF_DEFAULT_DECK_IMPORT_STARTED))
            assertCacheEmpty()
            assertEquals(InstallResult.AlreadyInstalled, DefaultDeckInstaller(installerContext).installIfEligible(true))
            assertCounts(840)
        }

    @Test
    fun `missing asset propagates failure and permits a valid first attempt`() =
        runTest {
            assertFailsWith<FileNotFoundException> {
                DefaultDeckInstaller(installerContext, "missing.apkg").installIfEligible(true)
            }

            assertCounts(0)
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
            assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true))
            assertCounts(840)
        }

    @Test
    fun `invalid package propagates backend failure and retains the retry marker`() =
        runTest {
            assertFailsWith<BackendException> {
                DefaultDeckInstaller(installerContext, "flashcard.css").installIfEligible(true)
            }

            assertCounts(0)
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
        }

    @Test
    fun `in-progress marker does not permit import without an explicit request`() =
        runTest {
            addBasicNote()
            getPreferences().edit(commit = true) { putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true) }

            assertEquals(InstallResult.AlreadyInstalled, DefaultDeckInstaller(installerContext).installIfEligible(false))

            assertCounts(1)
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertTrue(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
        }

    @Test
    fun `retry after import but before completion marker does not duplicate notes or cards`() =
        runTest {
            val preferences = getPreferences()
            // Retain the real import and in-progress write, failing only the final success write.
            SharedPreferencesTestHook.override = { failCompletionWrite(preferences) }
            try {
                assertFailsWith<IOException> { DefaultDeckInstaller(installerContext).installIfEligible(true) }
            } finally {
                SharedPreferencesTestHook.override = null
            }

            assertCounts(840)
            assertFalse(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertTrue(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()

            assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true))

            assertCounts(840)
            assertTrue(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(preferences.contains(PREF_DEFAULT_DECK_IMPORT_STARTED))
            assertCacheEmpty()
        }

    private suspend fun assertCounts(expected: Int) {
        withCol {
            assertEquals(expected, noteCount())
            assertEquals(expected, cardCount())
        }
    }

    private fun assertCacheEmpty() {
        assertEquals(emptyList(), importCache.listFiles()!!.toList())
    }

    private fun failCompletionWrite(preferences: SharedPreferences): SharedPreferences =
        object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    private var completingImport = false

                    override fun putBoolean(
                        key: String,
                        value: Boolean,
                    ): SharedPreferences.Editor {
                        if (key == PREF_DEFAULT_DECK_IMPORTED && value) completingImport = true
                        editor.putBoolean(key, value)
                        return this
                    }

                    override fun commit(): Boolean {
                        if (completingImport) throw IOException("Interrupted before saving starter deck completion")
                        return editor.commit()
                    }
                }
            }
        }
}
