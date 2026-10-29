// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

import org.junit.Assert.assertEquals
import org.junit.Test

class ReviewerCardPaletteTest {
    @Test
    fun `same card retains its surface and next cards cycle`() {
        val palette = ReviewerCardPalette()
        assertEquals(0, palette.onCard(10))
        repeat(3) { assertEquals(0, palette.onCard(10)) }
        assertEquals(listOf(1, 2, 3, 4, 5, 0), (11L..16L).map(palette::onCard))
        assertEquals(1, palette.onCard(10)) // Undo to a different card is a new presentation.
    }

    @Test
    fun `recreation retains the current color and advances on the next card`() {
        val palette = ReviewerCardPalette()
        palette.onCard(100)
        palette.onCard(900)
        val restored = ReviewerCardPalette(palette.state)
        assertEquals(1, restored.onCard(900))
        assertEquals(2, restored.onCard(101))
    }

    @Test
    fun `invalid saved state is normalized`() {
        for (index in listOf(-1, 6, Int.MAX_VALUE)) {
            val restored = ReviewerCardPalette(ReviewerPaletteState(42, index))
            assertEquals(0, restored.onCard(42))
            assertEquals(1, restored.onCard(43))
        }
        val unstarted = ReviewerCardPalette(ReviewerPaletteState(null, 4))
        assertEquals(ReviewerPaletteState(), unstarted.state)
        assertEquals(0, unstarted.onCard(42))
    }
}
