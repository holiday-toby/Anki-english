// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.content.SharedPreferences
import anki.import_export.ImportAnkiPackageRequest
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.preferences.sharedPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException

/** Imports the bundled vocabulary only for an explicitly requested new local collection. */
internal class DefaultDeckInstaller(
    private val context: Context,
    private val packageAsset: String = ASSET_NAME,
) {
    enum class InstallResult {
        Installed,
        AlreadyInstalled,
        SkippedNonEmptyCollection,
        RetryRequired,
    }

    /** Only the user's Retry action may continue a previously started import. */
    suspend fun installIfEligible(
        requestedByLocalSetup: Boolean,
        explicitRetry: Boolean = false,
    ): InstallResult {
        // An unrequested setup is a no-op, including when an earlier attempt was interrupted.
        if (!requestedByLocalSetup) return InstallResult.AlreadyInstalled
        val preferences = context.sharedPrefs()
        if (preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false)) return InstallResult.AlreadyInstalled
        // A prior attempt may have imported notes before its completion marker was saved.
        val previouslyStarted = preferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false)
        // Restored setup intents must never authorize continuing an interrupted import.
        if (previouslyStarted && !explicitRetry) return InstallResult.RetryRequired
        if (!previouslyStarted && !withCol { isEmpty }) {
            return InstallResult.SkippedNonEmptyCollection
        }

        val temporaryPackage = File.createTempFile("starter-deck-", ".apkg", context.cacheDir)
        try {
            withContext(Dispatchers.IO) {
                context.assets.open(packageAsset).use { input ->
                    temporaryPackage.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val request =
                ImportAnkiPackageRequest
                    .newBuilder()
                    .setPackagePath(temporaryPackage.absolutePath)
                    .build()
            val imported =
                importAnkiPackageUndoable(request.toByteArray()) {
                    // Copying releases the collection queue, so check again atomically with import.
                    if (!previouslyStarted && !isEmpty) return@importAnkiPackageUndoable false
                    if (!preferences.edit().putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true).commit()) {
                        persistenceFailure(preferences, previouslyStarted, "Could not persist starter deck import start")
                    }
                    true
                }
            if (imported == null) return InstallResult.SkippedNonEmptyCollection
            withContext(Dispatchers.IO) {
                val saved =
                    preferences
                        .edit()
                        .putBoolean(PREF_DEFAULT_DECK_IMPORTED, true)
                        .remove(PREF_DEFAULT_DECK_IMPORT_STARTED)
                        .commit()
                if (!saved) {
                    persistenceFailure(preferences, true, "Could not persist starter deck import completion")
                }
            }
            return InstallResult.Installed
        } finally {
            if (!temporaryPackage.delete() && temporaryPackage.exists()) {
                Timber.w("Could not delete starter deck temporary package: %s", temporaryPackage.absolutePath)
            }
        }
    }

    private fun persistenceFailure(
        preferences: SharedPreferences,
        previouslyStarted: Boolean,
        message: String,
    ): Nothing {
        val failure = IOException(message)
        // commit() can update in-memory values before reporting a failed disk write.
        try {
            val restoration = preferences.edit().putBoolean(PREF_DEFAULT_DECK_IMPORTED, false)
            if (previouslyStarted) {
                restoration.putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true)
            } else {
                restoration.remove(PREF_DEFAULT_DECK_IMPORT_STARTED)
            }
            if (!restoration.commit()) {
                failure.addSuppressed(IOException("Could not persist starter deck retry state"))
            }
        } catch (restorationFailure: Exception) {
            failure.addSuppressed(restorationFailure)
        }
        throw failure
    }

    companion object {
        const val ASSET_NAME = "shanghai_junior_high_english.apkg"
        const val PREF_DEFAULT_DECK_IMPORTED = "default_deck_imported"
        const val PREF_DEFAULT_DECK_IMPORT_STARTED = "default_deck_import_started"
    }
}
