// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.utils.ext.setFragmentResultListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.UUID

internal enum class UnitStudyAction { STUDY, REFRESH }

/** A process-local collection token deliberately becomes invalid after closing/reopening a collection. */
internal object UnitStudyCollectionIdentity {
    private var collection = WeakReference<Collection>(null)
    private var token = ""

    @Synchronized
    fun tokenFor(current: Collection): String {
        if (collection.get() !== current) {
            collection = WeakReference(current)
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

    fun requireCollection(collection: Collection) {
        if (UnitStudyCollectionIdentity.tokenFor(collection) != collectionToken || !collection.decks.have(deckId)) {
            throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
        }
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

/** Both hosts validate identity and select the resolved target before their existing synchronous navigation. */
internal fun FragmentActivity.registerUnitStudyResultHandler(action: (UnitStudyResult) -> Unit) {
    setFragmentResultListener(UnitStudyDialog.REQUEST_KEY) { _, bundle ->
        val result = UnitStudyResult.fromBundle(bundle)
        lifecycleScope.launch {
            try {
                withCol {
                    result.requireCollection(this)
                    decks.select(result.deckId)
                }
                action(result)
            } catch (_: UnitStudyException) {
                androidx.appcompat.app.AlertDialog
                    .Builder(this@registerUnitStudyResultHandler)
                    .setMessage(com.ichi2.anki.R.string.unit_study_invalid)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }
}

/** Called only at an actual ordinary-study boundary, before the host reads readiness/queues. */
internal suspend fun prepareNormalUnitStudy(
    deckId: DeckId,
    expectedCollection: Collection? = null,
): UnitStudyResult {
    val service = UnitStudyService.forCurrentCollection()
    val collection =
        withCol {
            if (expectedCollection != null && this !== expectedCollection) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
            this
        }
    service.prepareNormalStudy(deckId)
    return withCol {
        if (this !== collection || !decks.have(deckId)) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
        decks.select(deckId)
        UnitStudyResult(deckId, UnitStudyAction.STUDY, UnitStudyCollectionIdentity.tokenFor(this))
    }
}

internal suspend fun supportsUnitStudy(deckId: DeckId): Boolean =
    try {
        val state = UnitStudyService.forCurrentCollection().load(deckId)
        state.units.isNotEmpty() || state.activeSession != null
    } catch (_: UnitStudyException) {
        false
    }

internal data class UnitStudyUi(
    val data: UnitStudyState? = null,
    val loading: Boolean = true,
    val busy: Boolean = false,
    val error: UnitStudyFailure? = null,
    val resultReady: Boolean = false,
    val selectedUnit: Int? = null,
    val failed: Boolean = false,
)

/** Owns only collection services and saved values; no Activity, Fragment or View references. */
internal class UnitStudyViewModel
    @JvmOverloads
    constructor(
        private val saved: SavedStateHandle,
        private val serviceFactory: suspend () -> UnitStudyService = { UnitStudyService.forCurrentCollection() },
    ) : ViewModel() {
        private val mutableUi = MutableStateFlow(UnitStudyUi(selectedUnit = saved["selectedUnit"]))
        val ui: StateFlow<UnitStudyUi> = mutableUi
        val selectedUnit: Int? get() = saved["selectedUnit"]
        private val serviceLock = Mutex()
        private val resultLock = Mutex()
        private var service: UnitStudyService? = null
        private var collection: WeakReference<Collection>? = null
        private var cancelled = false
        private var generation = 0

        private suspend fun service(): UnitStudyService =
            serviceLock.withLock {
                service ?: run {
                    val current = withCol { this }
                    serviceFactory().also {
                        collection = WeakReference(current)
                        service = it
                    }
                }
            }

        suspend fun load(deckId: DeckId) {
            if (cancelled || ui.value.busy) return
            val request = ++generation
            mutableUi.value = ui.value.copy(loading = true, error = null, failed = false)
            try {
                val data = service().load(deckId)
                withCol { if (collection?.get() !== this) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE) }
                if (cancelled || request != generation) return
                saved["source"] = data.sourceDeckId
                if (selectedUnit == null) saved["selectedUnit"] = data.activeSession?.unitNumber ?: data.units.firstOrNull()?.number ?: 0
                mutableUi.value =
                    UnitStudyUi(
                        data = data,
                        loading = false,
                        selectedUnit = selectedUnit,
                        resultReady = saved.get<Bundle>("result") != null,
                    )
            } catch (error: UnitStudyException) {
                if (!cancelled && request == generation) mutableUi.value = ui.value.copy(loading = false, error = error.reason)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!cancelled && request == generation) mutableUi.value = ui.value.copy(loading = false, failed = true)
            }
        }

        fun select(number: Int) {
            if (cancelled || ui.value.loading || ui.value.busy) return
            saved["selectedUnit"] = number
            mutableUi.value = ui.value.copy(selectedUnit = number, error = null)
        }

        fun startInScope() = viewModelScope.launch { start() }

        fun resumeInScope() = viewModelScope.launch { resume() }

        fun finishInScope() = viewModelScope.launch { finish() }

        suspend fun start() =
            mutate(UnitStudyAction.STUDY) { service, source ->
                val unit = selectedUnit ?: return@mutate source
                if (unit == 0) {
                    service.prepareNormalStudy(source)
                    source
                } else {
                    service.start(source, unit)
                }
            }

        suspend fun resume() = mutate(UnitStudyAction.STUDY) { service, source -> service.resume(source) }

        suspend fun finish() =
            mutate(UnitStudyAction.REFRESH) { service, source ->
                service.finish(source)
                source
            }

        private suspend fun mutate(
            action: UnitStudyAction,
            operation: suspend (UnitStudyService, DeckId) -> DeckId,
        ) {
            if (cancelled || ui.value.loading || ui.value.busy || saved.get<Boolean>("consumed") == true ||
                saved.get<Bundle>("result") != null
            ) {
                return
            }
            val data = ui.value.data ?: return
            mutableUi.value = ui.value.copy(busy = true, error = null, failed = false)
            try {
                // Once an atomic backend mutation starts, finish it even if the dialog is dismissed.
                val result =
                    withContext(NonCancellable) {
                        val deckId = operation(service(), data.sourceDeckId)
                        withCol {
                            if (collection?.get() !== this || !decks.have(deckId)) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
                            if (!cancelled) decks.select(deckId)
                            UnitStudyResult(deckId, action, UnitStudyCollectionIdentity.tokenFor(this))
                        }
                    }
                if (!cancelled) {
                    saved["result"] = result.toBundle()
                    mutableUi.value = ui.value.copy(busy = false, resultReady = true)
                }
            } catch (error: UnitStudyException) {
                if (!cancelled) mutableUi.value = ui.value.copy(busy = false, error = error.reason)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!cancelled) mutableUi.value = ui.value.copy(busy = false, failed = true)
            }
        }

        suspend fun takeResult(): UnitStudyResult? =
            resultLock.withLock {
                if (cancelled || saved.get<Boolean>("consumed") == true) return@withLock null
                val bundle = saved.get<Bundle>("result") ?: return@withLock null
                val result = UnitStudyResult.fromBundle(bundle)
                try {
                    withCol { result.requireCollection(this) }
                } catch (error: UnitStudyException) {
                    saved.remove<Bundle>("result")
                    mutableUi.value = ui.value.copy(resultReady = false, error = error.reason)
                    return@withLock null
                }
                if (cancelled) return@withLock null
                saved["consumed"] = true
                saved.remove<Bundle>("result")
                mutableUi.value = ui.value.copy(resultReady = false)
                result
            }

        fun cancel() {
            cancelled = true
            generation++
        }
    }
