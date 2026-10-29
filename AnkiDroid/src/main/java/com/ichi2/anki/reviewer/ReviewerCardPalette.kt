// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

data class ReviewerPaletteState(
    val cardId: Long? = null,
    val index: Int = -1,
)

/** Presentation order, independent of card IDs and scheduling. */
class ReviewerCardPalette(
    initial: ReviewerPaletteState = ReviewerPaletteState(),
) {
    var state =
        when {
            initial.cardId == null -> ReviewerPaletteState()
            initial.index in 0..5 -> initial
            else -> initial.copy(index = 0)
        }
        private set

    fun onCard(cardId: Long): Int {
        if (state.cardId != cardId) {
            state = ReviewerPaletteState(cardId, (state.index + 1) % 6)
        }
        return state.index
    }
}
