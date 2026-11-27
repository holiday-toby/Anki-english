// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import anki.collection.OpChanges
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.observability.undoableOp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber

/** Replaces only the exact, unmodified built-in V1 or V2 presentation in the current collection. */
internal class DefaultDeckTemplateUpdater(
    private val context: Context,
) {
    private var currentSnapshot: JSONObject? = null

    fun matchesCurrent(model: NotetypeJson): Boolean = currentSnapshot?.let { isEligible(model, it) } == true

    suspend fun updateIfEligible(): Boolean =
        try {
            val presentation =
                withContext(ioDispatcher) {
                    context.assets
                        .open(ASSET_NAME)
                        .bufferedReader()
                        .use { JSONObject(it.readText()) }
                }
            require(presentation.getInt("version") == 3 && presentation.getLong("modelId") == MODEL_ID)
            val snapshots = listOf(presentation.getJSONObject("legacy"), presentation.getJSONObject("previous"))
            // Validate all strings before entering the collection operation.
            for (key in listOf("qfmt", "afmt", "css")) {
                require(presentation.getString(key).isNotBlank() && snapshots.all { it.getString(key).isNotBlank() })
            }
            currentSnapshot = presentation
            var updated = false
            // The initiating viewer already performs its first render after this operation.
            undoableOp(context) {
                val existing = notetypes.get(MODEL_ID)
                if (existing == null || snapshots.none { isEligible(existing, it) }) {
                    Timber.d("Built-in vocabulary presentation is absent, current, or customized; skipping update")
                    // undoableOp always requires OpChanges, including its no-op branch.
                    OpChanges.getDefaultInstance()
                } else {
                    val replacement = existing.deepClone()
                    replacement.templates[0].qfmt = presentation.getString("qfmt")
                    replacement.templates[0].afmt = presentation.getString("afmt")
                    replacement.css = presentation.getString("css")
                    notetypes.updateDict(replacement).also { updated = true }
                }
            }
            updated
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Could not update the built-in vocabulary presentation")
            false
        }

    companion object {
        const val MODEL_ID = 1761494401L
        const val ASSET_NAME = "starter-deck/shanghai-template.json"
        private val FIELD_NAMES = listOf("English", "IPA", "Chinese", "Unit", "Audio")

        // The caller checks this fingerprint and writes on the same serialized collection queue.
        internal fun isEligible(
            model: NotetypeJson,
            snapshot: JSONObject,
        ): Boolean =
            model.id == MODEL_ID && model.isStd && model.fieldsNames == FIELD_NAMES &&
                model.templates.size == 1 && model.templates[0].ord == 0 &&
                model.templates[0].qfmt == snapshot.getString("qfmt") &&
                model.templates[0].afmt == snapshot.getString("afmt") &&
                model.css == snapshot.getString("css")
    }
}
