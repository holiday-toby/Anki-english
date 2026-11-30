// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DefaultDeckTemplateUpdater
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId

internal class StarterUnitSource(
    val source: DeckId,
    private val collection: Collection,
    private val database: DB,
) {
    fun isCurrent() = collection.flowOfDatabase.value === database
}

internal suspend fun starterUnitSource(): StarterUnitSource? =
    withCol {
        // The APKG importer can assign a different deck ID. Borrowed cards retain their home deck.
        val source =
            db
                .queryLongList(
                    "SELECT DISTINCT CASE WHEN c.odid = 0 THEN c.did ELSE c.odid END " +
                        "FROM cards c JOIN notes n ON n.id = c.nid WHERE n.mid = ? LIMIT 2",
                    DefaultDeckTemplateUpdater.MODEL_ID,
                ).singleOrNull() ?: return@withCol null
        StarterUnitSource(source, this, db)
    }
