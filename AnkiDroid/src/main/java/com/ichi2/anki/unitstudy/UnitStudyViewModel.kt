// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/** Called only at an actual ordinary-study boundary, before the host reads readiness/queues. */
internal suspend fun prepareNormalUnitStudy(
    deckId: DeckId,
    expectedCollection: Collection? = null,
    expectedToken: String? = null,
    handler: Any? = null,
): UnitStudyResult {
    val service = UnitStudyService.forCurrentCollection()
    val token =
        withCol {
            if (expectedCollection != null && this !== expectedCollection) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
            val token = UnitStudyCollectionIdentity.tokenFor(this)
            if (expectedToken != null && token != expectedToken) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
            token
        }
    service.prepareNormalStudy(deckId, handler)
    return withCol {
        if (UnitStudyCollectionIdentity.tokenFor(this) != token ||
            !decks.have(deckId)
        ) {
            throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
        }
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
    val awaitingReturn: Boolean = false,
)

/** Owns only collection services and saved values; no Activity, Fragment or View references. */
internal class UnitStudyViewModel
    @JvmOverloads
    constructor(
        private val saved: SavedStateHandle,
        private val serviceFactory: suspend () -> UnitStudyService = { UnitStudyService.forCurrentCollection() },
    ) : ViewModel() {
        private val mutableUi =
            MutableStateFlow(
                UnitStudyUi(
                    selectedUnit = saved["selectedUnit"],
                    awaitingReturn =
                        saved.get<Bundle>("reviewing") != null,
                ),
            )
        val ui: StateFlow<UnitStudyUi> = mutableUi
        val selectedUnit: Int? get() = saved["selectedUnit"]
        val collectionToken: String? get() = saved["collectionToken"]
        private val serviceLock = Mutex()
        private val resultLock = Mutex()
        private var service: UnitStudyService? = null
        private var collection: WeakReference<Collection>? = null
        private var database: WeakReference<DB>? = null
        private var databaseObserver: Job? = null
        private var returnSettlement: Job? = null
        private var invalidated = false
        private var cancelled = false
        private var generation = 0

        private suspend fun service(): UnitStudyService =
            serviceLock.withLock {
                service ?: run {
                    val (current, currentDatabase) = withCol { this to db }
                    collection = WeakReference(current)
                    database = WeakReference(currentDatabase)
                    val databaseFlow = current.flowOfDatabase
                    databaseObserver =
                        viewModelScope.launch {
                            databaseFlow.collect { opened ->
                                if (opened == null || opened !== database?.get()) invalidate()
                            }
                        }
                    serviceFactory().also { service = it }
                }
            }

        suspend fun load(
            deckId: DeckId,
            initialUnit: Int? = null,
            expectedToken: String? = null,
            lastSelection: (DeckId) -> Int? = { null },
        ) {
            if (cancelled || invalidated || ui.value.busy) return
            if (saved.get<Bundle>("reviewing") != null) {
                if (saved.get<Boolean>("returnReceived") == true) settleReturnInScope(deckId)
                return
            }
            val request = ++generation
            mutableUi.value = ui.value.copy(loading = true, error = null, failed = false)
            try {
                val data = service().load(deckId)
                withCol {
                    val token = UnitStudyCollectionIdentity.tokenFor(this)
                    val previous = collectionToken ?: expectedToken
                    if ((previous != null && token != previous) || collection?.get() !== this ||
                        database?.get() !== dbInternal
                    ) {
                        throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
                    }
                    saved["collectionToken"] = token
                }
                if (cancelled || request != generation) return
                saved["source"] = data.sourceDeckId
                val active = data.activeSession?.takeIf { session -> data.units.any { it.number == session.unitNumber } }
                val candidate =
                    selectedUnit ?: initialUnit ?: active?.takeIf { it.remainingCards > 0 }?.unitNumber
                        ?: lastSelection(data.sourceDeckId) ?: active?.unitNumber
                saved["selectedUnit"] = candidate?.takeIf { number -> number == 0 || data.units.any { it.number == number } }
                    ?: active?.unitNumber ?: data.units.firstOrNull()?.number ?: 0
                mutableUi.value =
                    UnitStudyUi(
                        data = data,
                        loading = false,
                        selectedUnit = selectedUnit,
                        resultReady = saved.get<Bundle>("result") != null,
                    )
            } catch (error: UnitStudyException) {
                if (!cancelled && request == generation) {
                    if (error.reason ==
                        UnitStudyFailure.INVALID_SOURCE
                    ) {
                        invalidate()
                    } else {
                        mutableUi.value =
                            ui.value.copy(loading = false, error = error.reason)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!cancelled && request == generation) mutableUi.value = ui.value.copy(loading = false, failed = true)
            }
        }

        fun select(number: Int) {
            if (cancelled || invalidated || ui.value.loading || ui.value.busy || ui.value.awaitingReturn || ui.value.resultReady) return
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
            if (cancelled || invalidated || ui.value.loading || ui.value.busy || saved.get<Boolean>("consumed") == true ||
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
                            if (collection?.get() !== this || database?.get() !== dbInternal ||
                                !decks.have(deckId)
                            ) {
                                throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
                            }
                            if (!cancelled && !invalidated) decks.select(deckId)
                            UnitStudyResult(deckId, action, UnitStudyCollectionIdentity.tokenFor(this))
                        }
                    }
                if (!cancelled && !invalidated) {
                    saved["result"] = result.toBundle()
                    mutableUi.value = ui.value.copy(busy = false, resultReady = true)
                }
            } catch (error: UnitStudyException) {
                if (!cancelled && !invalidated) mutableUi.value = ui.value.copy(busy = false, error = error.reason)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (!cancelled && !invalidated) mutableUi.value = ui.value.copy(busy = false, failed = true)
            }
        }

        suspend fun takeResult(): UnitStudyResult? =
            resultLock.withLock {
                if (cancelled || invalidated || saved.get<Boolean>("consumed") == true) return@withLock null
                val bundle = saved.get<Bundle>("result") ?: return@withLock null
                val result = UnitStudyResult.fromBundle(bundle)
                try {
                    val validated =
                        withCol {
                            result.requireCollection(this)
                            this
                        }
                    result.requireDatabase(validated)
                } catch (_: UnitStudyException) {
                    invalidate()
                    return@withLock null
                }
                if (cancelled || invalidated) return@withLock null
                saved["consumed"] = true
                saved.remove<Bundle>("result")
                mutableUi.value = ui.value.copy(resultReady = false)
                result
            }

        /** The host calls this inside the validated result handler, immediately before launching Reviewer. */
        fun rememberReviewer(result: UnitStudyResult) {
            saved["reviewing"] = result.toBundle()
            saved["consumed"] = true
            mutableUi.value = ui.value.copy(awaitingReturn = true)
        }

        /** Only the registered Reviewer callback records this acknowledgement. Resume/retry may finish its work. */
        fun reviewerReturned(requestedDeck: DeckId) {
            if (saved.get<Bundle>("reviewing") == null || invalidated || cancelled) return
            saved["returnReceived"] = true
            settleReturnInScope(requestedDeck)
        }

        private fun settleReturnInScope(requestedDeck: DeckId) {
            if (returnSettlement?.isActive == true) return
            val bundle = saved.get<Bundle>("reviewing") ?: return
            returnSettlement =
                viewModelScope.launch {
                    try {
                        val result = UnitStudyResult.fromBundle(bundle)
                        val source = saved.get<DeckId>("source") ?: requestedDeck
                        withCol {
                            result.requireDatabase(this)
                            if (!decks.have(source)) throw UnitStudyException(UnitStudyFailure.INVALID_SOURCE)
                        }
                        if (invalidated || cancelled) return@launch
                        // Commit acknowledgement and re-arm together, after the suspendable identity check.
                        saved["selectedUnit"] = if (source == result.deckId) 0 else null
                        saved["consumed"] = false
                        saved.remove<Bundle>("reviewing")
                        saved.remove<Boolean>("returnReceived")
                        mutableUi.value = ui.value.copy(loading = true, awaitingReturn = false)
                        load(source)
                    } catch (_: UnitStudyException) {
                        invalidate()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        if (!invalidated &&
                            !cancelled
                        ) {
                            mutableUi.value = ui.value.copy(loading = false, failed = true, awaitingReturn = true)
                        }
                    }
                }
        }

        suspend fun sessionFinished(requestedDeck: DeckId) {
            saved["consumed"] = false
            load(saved.get<DeckId>("source") ?: requestedDeck)
        }

        private fun invalidate() {
            if (invalidated || cancelled) return
            invalidated = true
            saved.remove<Bundle>("reviewing")
            saved.remove<Boolean>("returnReceived")
            generation++
            saved.remove<Bundle>("result")
            mutableUi.value = UnitStudyUi(loading = false, error = UnitStudyFailure.INVALID_SOURCE, selectedUnit = selectedUnit)
        }

        fun cancel() {
            databaseObserver?.cancel()
            cancelled = true
            generation++
        }
    }
