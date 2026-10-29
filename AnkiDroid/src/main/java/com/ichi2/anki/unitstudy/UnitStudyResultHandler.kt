// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.utils.ext.setFragmentResultListener
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.UUID

internal enum class UnitStudyAction { STUDY, REFRESH }

/** A process-local collection token deliberately becomes invalid after closing/reopening a collection. */
internal object UnitStudyCollectionIdentity {
    private var collection = WeakReference<Collection>(null)
    private var database = WeakReference<DB>(null)
    private var token = ""

    @Synchronized
    fun tokenFor(current: Collection): String {
        val currentDatabase = current.flowOfDatabase.value ?: throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
        if (collection.get() !== current || database.get() !== currentDatabase) {
            collection = WeakReference(current)
            database = WeakReference(currentDatabase)
            token = UUID.randomUUID().toString()
        }
        return token
    }
}

internal data class UnitStudyResult(
    val deckId: DeckId,
    val action: UnitStudyAction,
    val collectionToken: String,
) {
    fun toBundle() =
        Bundle().apply {
            putLong("deck", deckId)
            putString("action", action.name)
            putString("collection", collectionToken)
        }

    /** Uses the observable DB-session snapshot only; safe to recheck synchronously before navigation. */
    fun requireDatabase(collection: Collection) {
        if (UnitStudyCollectionIdentity.tokenFor(collection) != collectionToken) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
    }

    fun requireCollection(collection: Collection) {
        requireDatabase(collection)
        if (!collection.decks.have(deckId)) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
    }

    companion object {
        fun fromBundle(bundle: Bundle) =
            UnitStudyResult(
                bundle.getLong("deck"),
                UnitStudyAction.valueOf(bundle.getString("action")!!),
                bundle.getString("collection")!!,
            )
    }
}

/** Pending delivery belongs to the host, so stopping/recreating it cannot lose a consumed dialog result. */
internal class UnitStudyHostResultViewModel(
    private val saved: SavedStateHandle,
) : ViewModel() {
    val pending = saved.getStateFlow<Bundle?>("pending", null)

    fun enqueue(bundle: Bundle) {
        saved["pending"] = bundle
    }

    fun acknowledge(bundle: Bundle) {
        if (pending.value === bundle) saved["pending"] = null
    }
}

/** Both request paths keep pending delivery until a resumed host validates and handles it once. */
internal fun FragmentActivity.registerUnitStudyResultHandler(
    requestKey: String = UnitStudyDialog.REQUEST_KEY,
    action: (UnitStudyResult) -> Unit,
) {
    val delivery = ViewModelProvider(this)["unitStudyHost:$requestKey", UnitStudyHostResultViewModel::class.java]
    setFragmentResultListener(requestKey) { _, bundle -> delivery.enqueue(bundle) }
    lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delivery.pending.collectLatest { bundle ->
                if (bundle == null) return@collectLatest
                val result = UnitStudyResult.fromBundle(bundle)
                val context = currentCoroutineContext()
                try {
                    val selectedCollection =
                        withCol {
                            context.ensureActive()
                            result.requireCollection(this)
                            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@withCol null
                            decks.select(result.deckId)
                            this
                        }
                    context.ensureActive()
                    if (selectedCollection == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@collectLatest
                    result.requireDatabase(selectedCollection)
                    action(result)
                    delivery.acknowledge(bundle)
                } catch (_: UnitStudyException) {
                    context.ensureActive()
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@collectLatest
                    AlertDialog
                        .Builder(this@registerUnitStudyResultHandler)
                        .setMessage(R.string.unit_study_invalid)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                    delivery.acknowledge(bundle)
                }
            }
        }
    }
}
