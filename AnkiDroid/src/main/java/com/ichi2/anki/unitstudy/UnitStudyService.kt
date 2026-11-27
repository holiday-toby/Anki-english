// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.unitstudy

import anki.collection.OpChanges
import anki.decks.Deck
import anki.decks.Deck.Filtered.SearchTerm.Order
import anki.decks.DeckKt.FilteredKt.searchTerm
import anki.decks.DeckKt.filtered
import anki.decks.filteredDeckForUpdate
import com.google.protobuf.ByteString
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.observability.undoableOp
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID

/** Each action validates and mutates the current collection in one serialized collection block. */
internal class UnitStudyService private constructor(
    private val expectedCollection: WeakReference<Collection>?,
    private val expectedDatabase: WeakReference<DB>?,
) {
    constructor() : this(null, null)

    private fun Collection.checkCollection() {
        if (expectedCollection != null &&
            (expectedCollection.get() !== this || dbInternal == null || expectedDatabase?.get() !== dbInternal)
        ) {
            fail(UnitStudyFailure.INVALID_SOURCE)
        }
    }

    suspend fun load(deckId: DeckId): UnitStudyState =
        withCol {
            checkCollection()
            val source = resolveSource(deckId)
            val sessions = sessions(source.id)
            val ownedIds = sessions.map { it.filteredDeckId }
            val units = linkedMapOf<Int, MutableSet<Long>>()
            val scope = (listOf(source.id) + decks.children(source.id).map { it.second }).joinToString(",")
            db
                .query(
                    "select c.id, n.tags from cards c join notes n on n.id=c.nid where (case when c.odid=0 then c.did else c.odid end) in ($scope)",
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(1).split(' ').forEach { tag ->
                            unitTag.matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()?.let { number ->
                                units.getOrPut(number) { mutableSetOf() }.add(cursor.getLong(0))
                            }
                        }
                    }
                }
            UnitStudyState(
                source.id,
                source.name,
                units.toSortedMap().map { (number, ids) ->
                    val available = "-is:suspended -is:buried tag:re:^Unit::$number$"
                    val eligibleIds = ids.filter { id -> getCard(id).let { it.oDid == 0L || it.did in ownedIds } }.toSet()
                    UnitStudyUnit(
                        number,
                        ids.size,
                        findCards("$available is:new").count { it in eligibleIds },
                        findCards("$available is:due").count { it in eligibleIds },
                    )
                },
                preferred(sessions),
            )
        }

    suspend fun start(
        sourceDeckId: DeckId,
        unitNumber: Int,
    ): DeckId {
        var result = 0L
        undoableOp {
            checkCollection()
            val source = normalSource(sourceDeckId)
            val candidates = sessions(source.id)
            val matching = preferred(candidates.filter { it.unitNumber == unitNumber })
            val changes = OpChanges.newBuilder()
            if (matching != null && matching.remainingCards > 0) {
                result = matching.filteredDeckId
            } else {
                if (unitNumber <= 0) fail(UnitStudyFailure.EMPTY)
                // Check before persisting a new marker; existing-deck switching is backend atomic.
                val config = canonical(source.id, unitNumber)
                if (findCards("did:${source.id} tag:re:^Unit::$unitNumber$ -is:suspended -is:buried (is:new or is:due)").none { id ->
                        val card = getCard(id)
                        card.oDid == 0L || candidates.any { it.filteredDeckId == card.did }
                    }
                ) {
                    fail(UnitStudyFailure.EMPTY)
                }
                result = (matching ?: preferred(candidates))?.filteredDeckId ?: run {
                    val name = sessionName(source, unitNumber)
                    val deck =
                        decks
                            .newDeck()
                            .toBuilder()
                            .setName(name)
                            .setFiltered(config)
                    val other =
                        JSONObject(
                            deck.common.other
                                .toStringUtf8()
                                .ifEmpty { "{}" },
                        )
                    other.put(
                        MARKER,
                        JSONObject()
                            .put(
                                "schema",
                                1,
                            ).put("owner", OWNER)
                            .put("instance", UUID.randomUUID().toString())
                            .put("sourceDeckId", source.id),
                    )
                    deck.common =
                        deck.common
                            .toBuilder()
                            .setOther(ByteString.copyFromUtf8(other.toString()))
                            .build()
                    decks.addDeck(deck.build()).also { changes.mergeFrom(it.changes) }.id
                }
                val update =
                    filteredDeckForUpdate {
                        id = result
                        name = sessionName(source, unitNumber, result)
                        this.config = config
                        allowEmpty = false
                    }
                changes.mergeFrom(sched.addOrUpdateFilteredDeck(update).changes)
            }
            changes.mergeFrom(decks.setCurrent(result))
            changes.build()
        }
        return result
    }

    suspend fun resume(sourceDeckId: DeckId): DeckId {
        var result = 0L
        undoableOp {
            checkCollection()
            normalSource(sourceDeckId)
            val session = preferred(sessions(sourceDeckId)) ?: fail(UnitStudyFailure.EMPTY)
            if (session.remainingCards == 0) fail(UnitStudyFailure.EMPTY)
            result = session.filteredDeckId
            decks.setCurrent(result)
        }
        return result
    }

    suspend fun finish(sourceDeckId: DeckId) {
        undoableOp {
            checkCollection()
            normalSource(sourceDeckId)
            val candidates = sessions(sourceDeckId)
            val changes = OpChanges.newBuilder()
            candidates.forEach { changes.mergeFrom(sched.emptyFilteredDeck(it.filteredDeckId)) }
            changes.mergeFrom(decks.setCurrent(sourceDeckId))
            changes.build()
        }
    }

    suspend fun prepareNormalStudy(
        deckId: DeckId,
        handler: Any? = null,
    ) {
        undoableOp(handler) {
            checkCollection()
            val deck = existing(deckId)
            val changes = OpChanges.newBuilder()
            if (deck.hasFiltered()) {
                if (marker(deck) != null) resolveSource(deckId)
            } else {
                val sourceIds = listOf(deckId) + decks.children(deckId).map { it.second }
                // Validate the complete set before returning even one card.
                val candidates = sourceIds.flatMap { sessions(it) }
                candidates.forEach { changes.mergeFrom(sched.emptyFilteredDeck(it.filteredDeckId)) }
            }
            changes.build()
        }
    }

    private fun Collection.sessionName(
        source: Deck,
        unitNumber: Int,
        managedId: DeckId = 0,
    ): String {
        val base = "单元学习 · Unit $unitNumber · ${source.name.replace("::", " › ")}"
        var name = base
        while (decks.idForName(name)?.let { it != managedId } == true) {
            name = "$base · ${UUID.randomUUID().toString().take(8)}"
        }
        return name
    }

    private fun Collection.existing(id: DeckId): Deck {
        if (!decks.have(id)) fail(UnitStudyFailure.INVALID_SOURCE)
        return backend.getDeck(id)
    }

    private fun Collection.normalSource(id: DeckId): Deck = existing(id).also { if (!it.hasNormal()) fail(UnitStudyFailure.INVALID_SOURCE) }

    private fun Collection.resolveSource(id: DeckId): Deck {
        val deck = existing(id)
        if (deck.hasNormal()) return deck
        val source = marker(deck) ?: fail(UnitStudyFailure.INVALID_SOURCE)
        val normal = normalSource(source)
        if (sessions(source).none { it.filteredDeckId == id }) fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        return normal
    }

    private fun Collection.sessions(source: DeckId): List<UnitStudySession> =
        decks.allNamesAndIds().mapNotNull { entry ->
            val deck = backend.getDeck(entry.id)
            if (!isCandidate(deck, source)) return@mapNotNull null
            validatedSession(deck)?.takeIf { it.sourceDeckId == source }
        }

    /** Reads only this filtered deck, using the same ownership and canonical search checks as study. */
    fun reviewerUnit(
        col: Collection,
        filteredDeckId: DeckId,
    ): Int? =
        try {
            col.validatedSession(col.backend.getDeck(filteredDeckId))?.unitNumber
        } catch (_: UnitStudyException) {
            null
        }

    private fun Collection.validatedSession(deck: Deck): UnitStudySession? {
        val markedSource = marker(deck) ?: return null
        if (!deck.hasFiltered() || !decks.have(markedSource) ||
            !backend.getDeck(markedSource).hasNormal()
        ) {
            fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        }
        val number =
            unitSearch
                .find(
                    deck.filtered.searchTermsList
                        .firstOrNull()
                        ?.search
                        .orEmpty(),
                )?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?: fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        if (deck.filtered != canonical(markedSource, number)) fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        val homeScope = decks.deckAndChildIds(markedSource).joinToString(",")
        if (db.queryScalar("select count(*) from cards where did=? and (odid=0 or odid not in ($homeScope))", deck.id) != 0) {
            fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        }
        return UnitStudySession(markedSource, deck.id, number, db.queryScalar("select count(*) from cards where did=?", deck.id))
    }

    // A changed marker must not hide a session which still holds this source's cards.
    // Unrelated managed sessions are neither repaired nor rejected by this action.
    private fun Collection.isCandidate(
        deck: Deck,
        source: DeckId,
    ): Boolean {
        val other = deck.common.other.toStringUtf8()
        if (!other.contains(MARKER)) return false
        val declaredSource = runCatching { JSONObject(other).optJSONObject(MARKER)?.optLong("sourceDeckId") }.getOrNull()
        if (declaredSource == source) return true
        if (deck.filtered.searchTermsList.any { term ->
                deckSearch.findAll(term.search).any { it.groupValues[1].toLongOrNull() == source }
            }
        ) {
            return true
        }
        val scope = decks.deckAndChildIds(source).joinToString(",")
        return db.queryScalar("select count(*) from cards where did=? and odid in ($scope)", deck.id) != 0
    }

    private fun marker(deck: Deck): DeckId? {
        val other = deck.common.other.toStringUtf8()
        if (other.isEmpty()) return null
        val json =
            try {
                JSONObject(other)
            } catch (_: org.json.JSONException) {
                fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
            }
        if (!json.has(MARKER)) return null
        val value = json.optJSONObject(MARKER) ?: fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        if (value.optInt("schema") != 1 || value.optString("owner") != OWNER ||
            runCatching { UUID.fromString(value.getString("instance")) }.isFailure || value.optLong("sourceDeckId") <= 0
        ) {
            fail(UnitStudyFailure.EXTERNALLY_MODIFIED)
        }
        return value.getLong("sourceDeckId")
    }

    private fun Collection.canonical(
        source: DeckId,
        unit: Int,
    ): Deck.Filtered =
        filtered {
            reschedule = true
            listOf("is:due", "is:new").forEach { state ->
                searchTerms.add(
                    searchTerm {
                        search = buildSearchString(listOf("did:$source tag:re:^Unit::$unit$ $state -is:suspended -is:buried"))
                        limit = Int.MAX_VALUE
                        order = Order.DUE
                    },
                )
            }
        }

    private fun Collection.preferred(sessions: List<UnitStudySession>): UnitStudySession? =
        sessions
            .sortedWith(
                compareBy<UnitStudySession> {
                    it.remainingCards == 0
                }.thenBy { it.filteredDeckId != decks.selected() }.thenBy { it.filteredDeckId },
            ).firstOrNull()

    private fun fail(reason: UnitStudyFailure): Nothing = throw UnitStudyException(reason)

    companion object {
        suspend fun forCurrentCollection(): UnitStudyService = withCol { UnitStudyService(WeakReference(this), WeakReference(db)) }

        private const val MARKER = "ankidroidShanghaiUnitSession"
        private const val OWNER = "shanghai-unit-study"
        private val unitTag = Regex("^Unit::([1-9][0-9]*)$")
        private val deckSearch = Regex("(?:^|[ (])did:([0-9]+)")
        private val unitSearch = Regex("Unit::([1-9][0-9]*)")
    }
}
