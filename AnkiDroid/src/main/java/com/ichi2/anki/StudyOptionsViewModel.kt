// SPDX-FileCopyrightText: 2026 Ashish Yadav <mailtoashish693@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import anki.collection.OpChanges
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.CollectionManager.withOpenColOrNull
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.undoableOp
import com.ichi2.anki.study.DeckKind
import com.ichi2.anki.study.StudyAvailability
import com.ichi2.anki.study.currentDeckStudyState
import com.ichi2.anki.unitstudy.UnitStudyCollectionIdentity
import com.ichi2.anki.unitstudy.UnitStudyException
import com.ichi2.anki.unitstudy.UnitStudyService
import com.ichi2.anki.unitstudy.UnitStudyState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.lang.ref.WeakReference

class StudyOptionsViewModel : ViewModel() {
    val flowOfState: StateFlow<StudyOptionsState>
        field = MutableStateFlow<StudyOptionsState>(StudyOptionsState.Loading)
    val state: StudyOptionsState get() = flowOfState.value
    private var displayedCollection = WeakReference<Collection>(null)
    internal val expectedCollection: Collection? get() = displayedCollection.get()
    internal var expectedCollectionToken: String? = null
        private set

    val flowOfIsFilteredDeck: StateFlow<Boolean>
        field = MutableStateFlow(false)
    val isFilteredDeck: Boolean get() = flowOfIsFilteredDeck.value

    val flowOfHaveBuried: StateFlow<Boolean>
        field = MutableStateFlow(false)
    val haveBuried: Boolean get() = flowOfHaveBuried.value

    val flowOfSelectedDeckId: StateFlow<DeckId>
        field = MutableStateFlow(0L)
    val selectedDeckId: DeckId get() = flowOfSelectedDeckId.value

    /** The collection's media directory, used to resolve images in deck descriptions. */
    val flowOfMediaDir: StateFlow<File?>
        field = MutableStateFlow<File?>(null)
    val mediaDir: File? get() = flowOfMediaDir.value

    /**
     * Refreshes the deck statistics, deck name, description, and menu-state flags from
     * the collection.
     */
    internal val flowOfUnitStudyInfo: StateFlow<UnitStudyInfo?>
        field = MutableStateFlow<UnitStudyInfo?>(null)

    suspend fun refreshData() {
        flowOfUnitStudyInfo.value = null
        val current =
            withOpenColOrNull {
                updateStateFromCollection()
                Triple(this, decks.selected(), expectedCollectionToken)
            } ?: return
        val (collection, deckId, token) = current
        val service = UnitStudyService.forCurrentCollection()
        val info =
            try {
                val state = service.load(deckId)
                val borrowedHomes =
                    withCol {
                        if (this !== collection || decks.selected() != deckId) return@withCol emptyList<Long>()
                        val scope = decks.deckAndChildIds(deckId).joinToString(",")
                        db.queryLongList("select distinct odid from cards where odid in ($scope)")
                    }
                UnitStudyInfo(
                    state,
                    borrowedHomes.any {
                        service
                            .load(it)
                            .activeSession
                            ?.remainingCards
                            ?.let { count -> count > 0 } == true
                    },
                )
            } catch (_: UnitStudyException) {
                null
            }
        withOpenColOrNull {
            if (this === collection && UnitStudyCollectionIdentity.tokenFor(this) == token && decks.selected() == deckId &&
                selectedDeckId == deckId
            ) {
                flowOfUnitStudyInfo.value = info
            }
        }
    }

    suspend fun rebuildCram() {
        Timber.d("doInBackground - RebuildCram")
        undoableOp { sched.rebuildFilteredDeck(decks.selected()) }
        withCol { updateStateFromCollection() }
    }

    suspend fun emptyCram() {
        Timber.d("doInBackgroundEmptyCram")
        undoableOp { sched.emptyFilteredDeck(decks.selected()) }
        withCol { updateStateFromCollection() }
    }

    fun unbury(): Job =
        viewModelScope.launch {
            undoableOp<OpChanges> { sched.unburyDeck(decks.getCurrentId()) }
        }

    /**
     * See https://github.com/ankitects/anki/blob/b05c9d15986ab4e33daa2a47a947efb066bb69b6/qt/aqt/overview.py#L226-L272
     */
    private fun Collection.updateStateFromCollection() {
        displayedCollection = WeakReference(this)
        expectedCollectionToken = UnitStudyCollectionIdentity.tokenFor(this)
        val deck = decks.current()
        val study = currentDeckStudyState()
        val deckId = study.deckId
        var buriedNew = 0
        var buriedLearning = 0
        var buriedReview = 0
        val tree = sched.deckDueTree(deckId)
        if (tree != null) {
            buriedNew = tree.newCount - study.newCardsAvailable
            buriedLearning = tree.learnCount - study.learningCardsAvailable
            buriedReview = tree.reviewCount - study.reviewCardsAvailable
        }
        val isDynamic = study.kind == DeckKind.Filtered
        val description =
            if (isDynamic) {
                null
            } else {
                if (deck.descriptionAsMarkdown) {
                    @Suppress("DEPRECATION")
                    renderMarkdown(deck.description, sanitize = true)
                } else {
                    deck.description
                }
            }
        val data =
            DeckStudyData(
                newCardsToday = study.newCardsAvailable,
                lrnCardsToday = study.learningCardsAvailable,
                revCardsToday = study.reviewCardsAvailable,
                buriedNew = buriedNew,
                buriedLearning = buriedLearning,
                buriedReview = buriedReview,
                totalNewCards = sched.totalNewForCurrentDeck(),
                numberOfCardsInDeck = study.cardCount,
            )

        flowOfIsFilteredDeck.value = isDynamic
        flowOfHaveBuried.value = sched.haveBuried()
        flowOfSelectedDeckId.value = study.deckId
        // Only resolve the media directory when a description will render it: an in-memory
        // collection has no media folder and `media.dir` would throw.
        flowOfMediaDir.value = if (!description.isNullOrEmpty()) media.dir else null

        flowOfState.value =
            when {
                study.isEmptyRegularDeck ->
                    StudyOptionsState.Empty(
                        deckName = deck.name,
                        data = data,
                    )
                study.availability == StudyAvailability.NoCardsAvailable ->
                    StudyOptionsState.Congrats(
                        deckName = deck.name,
                        isDynamic = isDynamic,
                        data = data,
                    )
                else ->
                    StudyOptionsState.StudyOptions(
                        deckName = deck.name,
                        deckDescription = description,
                        isDynamic = isDynamic,
                        data = data,
                    )
            }
    }
}

class DeckStudyData(
    val newCardsToday: Int,
    val lrnCardsToday: Int,
    val revCardsToday: Int,
    val buriedNew: Int,
    val buriedLearning: Int,
    val buriedReview: Int,
    val totalNewCards: Int,
    val numberOfCardsInDeck: Int,
) {
    /** True if any cards (new, learning, or review) are buried. */
    val hasBuriedCards: Boolean get() = buriedNew > 0 || buriedLearning > 0 || buriedReview > 0
}

sealed interface StudyOptionsState {
    data object Loading : StudyOptionsState

    data class StudyOptions(
        val deckName: String,
        val deckDescription: String?,
        val isDynamic: Boolean,
        val data: DeckStudyData,
    ) : StudyOptionsState

    data class Congrats(
        val deckName: String,
        val isDynamic: Boolean,
        val data: DeckStudyData,
    ) : StudyOptionsState

    data class Empty(
        val deckName: String,
        val data: DeckStudyData,
    ) : StudyOptionsState
}

/** The [DeckStudyData] for any non-[StudyOptionsState.Loading] state, or `null` while loading. */
fun StudyOptionsState.dataOrNull(): DeckStudyData? =
    when (this) {
        is StudyOptionsState.StudyOptions -> data
        is StudyOptionsState.Congrats -> data
        is StudyOptionsState.Empty -> data
        is StudyOptionsState.Loading -> null
    }

/** The deck name for any non-[StudyOptionsState.Loading] state, or `null` while loading. */
fun StudyOptionsState.deckNameOrNull(): String? =
    when (this) {
        is StudyOptionsState.StudyOptions -> deckName
        is StudyOptionsState.Congrats -> deckName
        is StudyOptionsState.Empty -> deckName
        is StudyOptionsState.Loading -> null
    }

internal data class UnitStudyInfo(
    val state: UnitStudyState,
    val hasBorrowedCards: Boolean,
)
