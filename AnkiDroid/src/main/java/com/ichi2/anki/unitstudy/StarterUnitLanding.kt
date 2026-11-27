// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DefaultDeckTemplateUpdater
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.Consts.DEFAULT_DECK_ID
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId

internal class StarterUnitLanding(
    val source: DeckId,
    private val collection: Collection,
    private val database: DB,
) {
    fun isCurrent() = collection.flowOfDatabase.value === database
}

internal suspend fun starterUnitLanding(): StarterUnitLanding? {
    val (selected, source, token) =
        withCol {
            if (notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID) == null) return@withCol null
            // APKG import can assign its own deck ID. Use the built-in model on actual notes and their home decks.
            // Borrowed cards still belong to their original source. Split or ambiguous sources stay in DeckPicker.
            val source =
                db
                    .queryLongList(
                        "select distinct case when c.odid=0 then c.did else c.odid end from cards c join notes n on n.id=c.nid where n.mid=? limit 2",
                        DefaultDeckTemplateUpdater.MODEL_ID,
                    ).singleOrNull() ?: return@withCol null
            val selected = decks.selected()
            if (selected != source && !decks.isFiltered(selected)) {
                if (selected != DEFAULT_DECK_ID || decks.allNamesAndIds().any { it.id != selected && it.id != source } ||
                    decks.cardCount(selected, includeSubdecks = true) != 0
                ) {
                    return@withCol null
                }
            }
            Triple(selected, source, UnitStudyCollectionIdentity.tokenFor(this))
        } ?: return null
    if (selected != DEFAULT_DECK_ID && selected != source) {
        val managed =
            try {
                UnitStudyService.forCurrentCollection().load(selected)
            } catch (_: UnitStudyException) {
                return null
            }
        if (managed.sourceDeckId != source) return null
    }
    return withCol {
        if (decks.selected() == selected &&
            UnitStudyCollectionIdentity.tokenFor(this) == token
        ) {
            StarterUnitLanding(source, this, db)
        } else {
            null
        }
    }
}
