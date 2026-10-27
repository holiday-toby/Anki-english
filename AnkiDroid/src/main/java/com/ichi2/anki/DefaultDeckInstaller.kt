// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import androidx.core.content.edit
import anki.import_export.ImportAnkiPackageRequest
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.preferences.sharedPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Imports the bundled vocabulary only for an explicitly requested new local collection. */
internal class DefaultDeckInstaller(
    private val context: Context,
    private val packageAsset: String = ASSET_NAME,
) {
    enum class InstallResult {
        Installed,
        AlreadyInstalled,
        SkippedNonEmptyCollection,
    }

    suspend fun installIfEligible(requestedByLocalSetup: Boolean): InstallResult {
        // An unrequested setup is a no-op, including when an earlier attempt was interrupted.
        if (!requestedByLocalSetup) return InstallResult.AlreadyInstalled
        val preferences = context.sharedPrefs()
        if (preferences.getBoolean(PREF_DEFAULT_DECK_IMPORTED, false)) return InstallResult.AlreadyInstalled
        // A prior attempt may have imported notes before its completion marker was saved.
        if (!preferences.getBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, false) && !withCol { isEmpty }) {
            return InstallResult.SkippedNonEmptyCollection
        }

        val temporaryPackage = File.createTempFile("starter-deck-", ".apkg", context.cacheDir)
        try {
            withContext(Dispatchers.IO) {
                context.assets.open(packageAsset).use { input ->
                    temporaryPackage.outputStream().use { output -> input.copyTo(output) }
                }
                preferences.edit(commit = true) { putBoolean(PREF_DEFAULT_DECK_IMPORT_STARTED, true) }
            }
            val request =
                ImportAnkiPackageRequest
                    .newBuilder()
                    .setPackagePath(temporaryPackage.absolutePath)
                    .build()
            importAnkiPackageUndoable(request.toByteArray())
            withContext(Dispatchers.IO) {
                preferences.edit(commit = true) {
                    putBoolean(PREF_DEFAULT_DECK_IMPORTED, true)
                    remove(PREF_DEFAULT_DECK_IMPORT_STARTED)
                }
            }
            return InstallResult.Installed
        } finally {
            temporaryPackage.delete()
        }
    }

    companion object {
        const val ASSET_NAME = "shanghai_junior_high_english.apkg"
        const val PREF_DEFAULT_DECK_IMPORTED = "default_deck_imported"
        const val PREF_DEFAULT_DECK_IMPORT_STARTED = "default_deck_import_started"
    }
}
