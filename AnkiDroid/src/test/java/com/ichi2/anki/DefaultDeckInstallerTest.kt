// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.util.Log
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORTED
import com.ichi2.anki.DefaultDeckInstaller.Companion.PREF_DEFAULT_DECK_IMPORT_STARTED
import com.ichi2.anki.DefaultDeckInstaller.InstallResult
import com.ichi2.anki.common.preferences.SharedPreferencesTestHook
import com.ichi2.anki.common.storage.CollectionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import net.ankiweb.rsdroid.BackendException
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
            // AlreadyInstalled also represents an unrequested no-op.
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
            withCol {
                val noteIds = findNotes("")
                assertEquals(840, noteIds.size)
                val soundReference = Regex("""^\[sound:([^\]]+)\]$""")
                for (noteId in noteIds) {
                    val audio = getNote(noteId).getItem("Audio")
                    val filename =
                        assertNotNull(
                            soundReference.matchEntire(audio),
                            "Invalid Audio field for note $noteId: $audio",
                        ).groupValues[1]
                    assertTrue(media.have(filename), "Missing imported audio for note $noteId: $filename")
                    val audioFile = File(media.dir, filename)
                    assertTrue(audioFile.isFile && audioFile.length() > 0, "Empty imported audio for note $noteId: $filename")
                }
            }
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
    fun `initial setup request cannot continue an in-progress import`() =
        runTest {
            addBasicNote("partially imported", "retained")
            getPreferences().edit(commit = true) { putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true) }

            assertEquals(InstallResult.RetryRequired, DefaultDeckInstaller(installerContext).installIfEligible(true))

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

            assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true, explicitRetry = true))

            assertCounts(840)
            assertTrue(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(preferences.contains(PREF_DEFAULT_DECK_IMPORT_STARTED))
            assertCacheEmpty()
        }

    @Test
    fun `failed started marker commit aborts before importing the package`() =
        runTest {
            val persistedPreferences = getPreferences()
            val preferences = failOneCommit(persistedPreferences, PREF_DEFAULT_DECK_IMPORT_STARTED)
            SharedPreferencesTestHook.override = { preferences }
            try {
                assertFailsWith<IOException> { DefaultDeckInstaller(installerContext).installIfEligible(true) }

                assertCounts(0)
                assertFalse(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertFalse(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertFalse(persistedPreferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertFalse(persistedPreferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertCacheEmpty()

                assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true))
                assertCounts(840)
            } finally {
                SharedPreferencesTestHook.override = null
            }
        }

    @Test
    fun `failed completion commit restores retry markers and reimport remains duplicate safe`() =
        runTest {
            val persistedPreferences = getPreferences()
            val preferences = failOneCommit(persistedPreferences, PREF_DEFAULT_DECK_IMPORTED)
            SharedPreferencesTestHook.override = { preferences }
            try {
                assertFailsWith<IOException> { DefaultDeckInstaller(installerContext).installIfEligible(true) }

                assertCounts(840)
                assertTrue(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertFalse(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertTrue(persistedPreferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
                assertFalse(persistedPreferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertCacheEmpty()

                assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true, explicitRetry = true))

                assertCounts(840)
                assertFalse(preferences.contains(PREF_DEFAULT_DECK_IMPORT_STARTED))
                assertTrue(preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertFalse(persistedPreferences.contains(PREF_DEFAULT_DECK_IMPORT_STARTED))
                assertTrue(persistedPreferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
                assertCacheEmpty()
            } finally {
                SharedPreferencesTestHook.override = null
            }
        }

    @Test
    fun `a personal note added during package copying prevents a first import`() =
        runTest {
            assertNoteAddedWhileCopying(previouslyStarted = false, expected = InstallResult.SkippedNonEmptyCollection, expectedCount = 1)
        }

    @Test
    fun `an explicitly requested interrupted import still retries after a note is added during copying`() =
        runTest {
            assertNoteAddedWhileCopying(previouslyStarted = true, expected = InstallResult.Installed, expectedCount = 841)
        }

    @Test
    fun `failed cleanup logs a warning without masking successful import`() =
        runTest { assertFailedCleanupPreservesOutcome(failImport = false) }

    @Test
    fun `failed cleanup logs a warning without masking the original import failure`() =
        runTest { assertFailedCleanupPreservesOutcome(failImport = true) }

    private suspend fun assertFailedCleanupPreservesOutcome(failImport: Boolean) {
        val warnings = mutableListOf<String>()
        val tree =
            object : Timber.Tree() {
                override fun log(
                    priority: Int,
                    tag: String?,
                    message: String,
                    t: Throwable?,
                ) {
                    if (priority == Log.WARN) warnings.add(message)
                }
            }
        val preferences = getPreferences()
        var undeletablePackage: File? = null
        SharedPreferencesTestHook.override = {
            object : SharedPreferences by preferences {
                override fun edit(): SharedPreferences.Editor {
                    val editor = preferences.edit()
                    var replacePackage = false
                    return object : SharedPreferences.Editor by editor {
                        override fun putBoolean(
                            key: String,
                            value: Boolean,
                        ): SharedPreferences.Editor {
                            val replacementKey = if (failImport) PREF_DEFAULT_DECK_IMPORT_STARTED else PREF_DEFAULT_DECK_IMPORTED
                            if (key == replacementKey && value) replacePackage = true
                            editor.putBoolean(key, value)
                            return this
                        }

                        override fun remove(key: String): SharedPreferences.Editor {
                            editor.remove(key)
                            return this
                        }

                        override fun commit(): Boolean {
                            if (replacePackage) {
                                // A nonempty directory makes File.delete() fail deterministically.
                                val packageFile = importCache.listFiles()!!.single()
                                check(packageFile.delete())
                                check(packageFile.mkdir())
                                File(packageFile, "prevent-deletion").writeText("fixture")
                                undeletablePackage = packageFile
                            }
                            return editor.commit()
                        }
                    }
                }
            }
        }
        Timber.plant(tree)
        try {
            if (failImport) {
                assertFailsWith<BackendException> { DefaultDeckInstaller(installerContext).installIfEligible(true) }
                assertCounts(0)
            } else {
                assertEquals(InstallResult.Installed, DefaultDeckInstaller(installerContext).installIfEligible(true))
                assertCounts(840)
            }
            val packageFile = assertNotNull(undeletablePackage)
            assertTrue(packageFile.exists())
            assertTrue(warnings.any { it.contains(packageFile.absolutePath) }, "Failed cleanup must identify the retained package")
            assertEquals(!failImport, preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
        } finally {
            Timber.uproot(tree)
            SharedPreferencesTestHook.override = null
            undeletablePackage?.deleteRecursively()
        }
    }

    private suspend fun CoroutineScope.assertNoteAddedWhileCopying(
        previouslyStarted: Boolean,
        expected: InstallResult,
        expectedCount: Int,
    ) {
        getPreferences().edit(commit = true) { putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, previouslyStarted) }
        val copyStarted = CountDownLatch(1)
        val releaseCopy = CountDownLatch(1)
        val assets = mock<AssetManager>()
        whenever(assets.open(DefaultDeckInstaller.ASSET_NAME)).thenAnswer {
            copyStarted.countDown()
            check(releaseCopy.await(10, TimeUnit.SECONDS)) { "Package copying was not released" }
            targetContext.assets.open(DefaultDeckInstaller.ASSET_NAME)
        }
        val context =
            object : ContextWrapper(installerContext) {
                override fun getAssets(): AssetManager = assets
            }
        val attempt = async(Dispatchers.IO) { DefaultDeckInstaller(context).installIfEligible(true, explicitRetry = previouslyStarted) }
        try {
            assertTrue(copyStarted.await(10, TimeUnit.SECONDS), "The installer must reach package copying")
            val personalNote = withCol { addBasicNote("added during copy", "keep this note") }
            releaseCopy.countDown()

            assertEquals(expected, attempt.await())
            assertCounts(expectedCount)
            withCol { assertEquals(listOf("added during copy", "keep this note"), getNote(personalNote.id).fields.toList()) }
            assertEquals(expected == InstallResult.Installed, getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORTED, false))
            assertFalse(getPreferences().getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false))
            assertCacheEmpty()
        } finally {
            releaseCopy.countDown()
            attempt.cancel()
        }
    }

    /** A failed Android commit updates memory even when the previous disk values are retained. */
    private fun failOneCommit(
        persistedPreferences: SharedPreferences,
        failureKey: String,
    ): SharedPreferences =
        object : SharedPreferences by persistedPreferences {
            private val memoryValues = mutableMapOf<String, Boolean?>()
            private var failed = false

            override fun getBoolean(
                key: String,
                defValue: Boolean,
            ): Boolean =
                if (memoryValues.containsKey(key)) memoryValues[key] ?: defValue else persistedPreferences.getBoolean(key, defValue)

            override fun contains(key: String): Boolean =
                if (memoryValues.containsKey(key)) memoryValues[key] != null else persistedPreferences.contains(key)

            override fun edit(): SharedPreferences.Editor {
                val editor = persistedPreferences.edit()
                val changes = mutableMapOf<String, Boolean?>()
                return object : SharedPreferences.Editor by editor {
                    override fun putBoolean(
                        key: String,
                        value: Boolean,
                    ): SharedPreferences.Editor {
                        changes[key] = value
                        editor.putBoolean(key, value)
                        return this
                    }

                    override fun remove(key: String): SharedPreferences.Editor {
                        changes[key] = null
                        editor.remove(key)
                        return this
                    }

                    override fun commit(): Boolean {
                        memoryValues.putAll(changes)
                        if (!failed && changes[failureKey] == true) {
                            failed = true
                            return false
                        }
                        return editor.commit()
                    }
                }
            }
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

                    override fun remove(key: String): SharedPreferences.Editor {
                        editor.remove(key)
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
