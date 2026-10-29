// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.unitstudy

import com.ichi2.anki.libanki.DeckId

internal data class UnitStudyUnit(
    val number: Int,
    val totalCards: Int,
    val newCards: Int,
    val dueCards: Int,
)

internal data class UnitStudySession(
    val sourceDeckId: DeckId,
    val filteredDeckId: DeckId,
    val unitNumber: Int,
    val remainingCards: Int,
)

internal data class UnitStudyState(
    val sourceDeckId: DeckId,
    val sourceDeckName: String,
    val units: List<UnitStudyUnit>,
    val activeSession: UnitStudySession?,
)

internal enum class UnitStudyFailure { INVALID_SOURCE, EMPTY, EXTERNALLY_MODIFIED }

internal class UnitStudyException(
    val reason: UnitStudyFailure,
) : Exception(reason.name)
