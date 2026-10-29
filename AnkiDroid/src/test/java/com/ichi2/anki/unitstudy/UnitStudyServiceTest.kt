// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.unitstudy

import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.decks.Deck
import anki.scheduler.CardAnswer.Rating
import com.google.protobuf.ByteString
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.CardType
import com.ichi2.anki.libanki.DB
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.QueueType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyServiceTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    fun `units are exact numerically ordered and scoped`() =
        runTest {
            val source = addDeck("Source")
            val child = addDeck("Source::Child")
            tagged(source, "Unit::10")
            tagged(source, "Unit::1")
            tagged(child, "Unit::2")
            listOf("Unit::01", "Unit::0", "Unit::-1", "Unit::2147483648", "Unit::1::Child").forEach { tagged(source, it) }
            tagged(addDeck("Foreign"), "Unit::3")
            val before = snapshot()
            val state = UnitStudyService().load(source)
            assertEquals(listOf(1, 2, 10), state.units.map { it.number })
            assertEquals(listOf(1, 1, 1), state.units.map { it.totalCards })
            assertEquals(before, snapshot())
        }

    @Test
    fun `eligible counts exclude future buried suspended and foreign borrowed cards`() =
        runTest {
            preventDayRolloverAlarmFromUnburyingCards()
            val source = addDeck("Source")
            val fresh = tagged(source, "Unit::1")
            val due = review(tagged(source, "Unit::1"), 0)
            review(tagged(source, "Unit::1"), 10)
            val suspended = tagged(source, "Unit::1")
            col.sched.suspendCards(listOf(suspended))
            val buried = tagged(source, "Unit::1")
            col.sched.buryCards(listOf(buried), false)
            val foreign = tagged(source, "Unit::1")
            val foreignDeck = addDynamicDeck("User session", "cid:$foreign")
            val before = snapshot()
            val state = UnitStudyService().load(source)
            assertEquals(UnitStudyUnit(1, 6, 1, 1), state.units.single())
            assertEquals(before, snapshot())
            val session = UnitStudyService().start(source, 1)
            assertEquals(setOf(fresh, due), col.findCards("did:$session").toSet())
            assertEquals(foreignDeck, col.getCard(foreign).did)
            assertEquals(UnitStudyUnit(1, 6, 1, 1), UnitStudyService().load(source).units.single())
        }

    @Test
    fun `start borrows due first then original new order and marker survives switching`() =
        runTest {
            val source = addDeck("Source")
            val new1 = tagged(source, "Unit::1")
            val new2 = tagged(source, "Unit::1")
            val due = review(tagged(source, "Unit::1"), 0)
            val other = tagged(source, "Unit::2")
            val service = UnitStudyService()
            val session = service.start(source, 1)
            assertEquals("单元学习 · Unit 1 · Source", col.decks.name(session))
            val marker =
                col.backend
                    .getDeck(session)
                    .common.other
            assertEquals(listOf(due, new1, new2), col.db.queryLongList("select id from cards where did=? order by due", session))
            assertEquals(source, col.getCard(new1).oDid)
            assertEquals(session, service.start(source, 2))
            assertEquals("单元学习 · Unit 2 · Source", col.decks.name(session))
            assertEquals(
                marker,
                col.backend
                    .getDeck(session)
                    .common.other,
            )
            assertEquals(listOf(other), col.findCards("did:$session"))
            assertEquals(source, col.getCard(new1).did)
            assertEquals(session, col.decks.selected())
            assertEquals(2, service.load(session).activeSession!!.unitNumber)
        }

    @Test
    fun `empty switch leaves cards config and selected deck intact`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val session = service.start(source, 1)
            val before = snapshot()
            val deck = col.backend.getDeck(session)
            assertEquals("单元学习 · Unit 1 · Source", deck.name)
            failure(UnitStudyFailure.EMPTY) { service.start(source, 2) }
            assertEquals(before, snapshot())
            assertEquals(deck, col.backend.getDeck(session))
            assertEquals("单元学习 · Unit 1 · Source", col.decks.name(session))
            assertEquals(session, col.decks.selected())
        }

    @Test
    fun `resume and repeated start preserve learning queue steps and history`() =
        runTest {
            val source = addDeck("Source")
            val id = tagged(source, "Unit::1")
            tagged(source, "Unit::2")
            val service = UnitStudyService()
            val session = service.start(source, 1)
            val card = assertNotNull(col.sched.card)
            assertEquals(id, card.id)
            col.sched.answerCard(card, Rating.GOOD)
            col.decks.rename(session, "My resumed session")
            val afterAnswer = snapshot()
            assertEquals(1, col.db.queryScalar("select count(*) from revlog where cid=?", id))
            assertEquals(session, service.resume(source))
            assertEquals(session, service.start(source, 1))
            assertEquals(afterAnswer, snapshot())
            assertEquals("My resumed session", col.decks.name(session))
            service.finish(source)
            assertEquals(source, col.getCard(id).did)
            assertEquals(0, col.getCard(id).oDid)
            assertEquals(1, col.db.queryScalar("select count(*) from revlog"))
        }

    @Test
    fun `finish ungraded session preserves note scheduling and history identities`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            review(tagged(source, "Unit::1"), 0)
            review(tagged(source, "Unit::1"), 20)
            tagged(source, "Unit::2")
            val media = File(col.media.dir, "unit-study-fixture.mp3").apply { writeBytes(byteArrayOf(1, 3, 5, 7)) }
            val mediaBefore = media.readBytes()
            val mediaNames =
                col.media.dir
                    .list()!!
                    .toList()
                    .sorted()
            val before = stableSnapshot()
            val service = UnitStudyService()
            service.start(source, 1)
            service.finish(source)
            assertEquals(before, stableSnapshot())
            assertContentEquals(mediaBefore, media.readBytes())
            assertEquals(
                mediaNames,
                col.media.dir
                    .list()!!
                    .toList()
                    .sorted(),
            )
            assertEquals(source, col.decks.selected())
        }

    @Test
    fun `normal ancestor cleans all owned descendants while owned and foreign study are no ops`() =
        runTest {
            val parent = addDeck("Parent")
            val child = addDeck("Parent::Child")
            val otherSource = addDeck("Other")
            val card = tagged(child, "Unit::1")
            val other = tagged(otherSource, "Unit::1")
            val service = UnitStudyService()
            val session = service.start(child, 1)
            val otherSession = service.start(otherSource, 1)
            val unrelated = col.backend.getDeck(otherSession)
            col.backend.updateDeck(unrelated.toBuilder().setFiltered(unrelated.filtered.toBuilder().setReschedule(false)).build())
            service.prepareNormalStudy(session)
            assertEquals(session, col.getCard(card).did)
            val foreign = addDynamicDeck("Foreign")
            service.prepareNormalStudy(foreign)
            service.prepareNormalStudy(parent)
            assertEquals(child, col.getCard(card).did)
            assertEquals(otherSession, col.getCard(other).did)
        }

    @Test
    fun `altered config rejects all management before returning any cards`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val session = service.start(source, 1)
            val deck = col.backend.getDeck(session)
            col.backend.updateDeck(deck.toBuilder().setFiltered(deck.filtered.toBuilder().setReschedule(false)).build())
            val before = snapshot()
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.finish(source) }
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.start(source, 1) }
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.resume(source) }
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.prepareNormalStudy(source) }
            assertEquals(before, snapshot())
        }

    @Test
    fun `recover empty marked creation and never claim colliding foreign name`() =
        runTest {
            val source = addDeck("Source::Child")
            val id = tagged(source, "Unit::1")
            tagged(source, "Unit::2")
            val firstName = "单元学习 · Unit 1 · Source › Child"
            val secondName = "单元学习 · Unit 2 · Source › Child"
            val collision = addDynamicDeck(firstName)
            val secondCollision = addDynamicDeck(secondName)
            val foreignBefore = listOf(collision, secondCollision).map { col.backend.getDeck(it) }
            val service = UnitStudyService()
            val session = service.start(source, 1)
            assertTrue(collision != session)
            assertTrue(col.decks.name(session).startsWith("$firstName · "))
            assertTrue("::" !in col.decks.name(session))
            col.sched.emptyFilteredDeck(session)
            assertEquals(session, UnitStudyService().start(source, 1))
            assertEquals(session, col.getCard(id).did)
            assertEquals(session, service.start(source, 2))
            assertTrue(col.decks.name(session).startsWith("$secondName · "))
            assertTrue("::" !in col.decks.name(session))
            assertEquals(foreignBefore, listOf(collision, secondCollision).map { col.backend.getDeck(it) })
            assertEquals(0, col.findCards("did:$collision").size)
            assertEquals(0, col.findCards("did:$secondCollision").size)
        }

    @Test
    fun `duplicate marked sessions are validated before cleanup and all returned`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            tagged(source, "Unit::2")
            val service = UnitStudyService()
            val first = service.start(source, 1)
            val deck = col.backend.getDeck(first)
            val copy =
                deck
                    .toBuilder()
                    .setId(0)
                    .setName("Recovered duplicate")
                    .build()
            val second = col.decks.addDeck(copy).id
            col.sched.emptyFilteredDeck(first)
            col.sched.rebuildFilteredDeck(second)
            assertEquals(second, service.start(source, 1))
            service.finish(source)
            assertEquals(0, col.db.queryScalar("select count(*) from cards where odid != 0"))
        }

    @Test
    fun `unsupported or stale source fails and no Unit source is empty`() =
        runTest {
            val source = addDeck("Source")
            assertTrue(UnitStudyService().load(source).units.isEmpty())
            assertNull(UnitStudyService().load(source).activeSession)
            failure(UnitStudyFailure.INVALID_SOURCE) { UnitStudyService().load(Long.MAX_VALUE) }
            val foreign = addDynamicDeck("Foreign")
            failure(UnitStudyFailure.INVALID_SOURCE) { UnitStudyService().load(foreign) }
            failure(UnitStudyFailure.INVALID_SOURCE) { UnitStudyService().start(foreign, 1) }
        }

    @Test
    fun `bound service rejects a replacement collection while fresh service uses it`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService.forCurrentCollection()
            service.load(source)
            CollectionManager.closeCollectionBlocking()
            val replacement = withCol { decks.id("Replacement") }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.load(replacement) }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.start(replacement, 1) }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.prepareNormalStudy(replacement) }
            assertEquals("Replacement", UnitStudyService().load(replacement).sourceDeckName)
        }

    @Test
    fun `bound service rejects a new DB session on the same collection`() =
        runTest {
            val source = addDeck("Source")
            val card = tagged(source, "Unit::1")
            val collection = col
            val oldDatabase = col.db
            val service = UnitStudyService.forCurrentCollection()
            withCol {
                closeForFullSync()
                dbInternal = DB(oldDatabase.database)
            }
            assertSame(collection, withCol { this })
            assertNotSame(oldDatabase, col.db)
            assertTrue(col.decks.have(source))
            assertEquals(source, col.getCard(card).did)
            failure(UnitStudyFailure.INVALID_SOURCE) { service.load(source) }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.start(source, 1) }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.prepareNormalStudy(source) }
            assertEquals(
                1,
                UnitStudyService()
                    .load(source)
                    .units
                    .single()
                    .totalCards,
            )
        }

    @Test
    fun `database lifecycle flow exposes close and replacement without collection operations`() =
        runTest {
            val oldDatabase = col.db
            assertSame(oldDatabase, col.flowOfDatabase.value)
            withCol {
                closeForFullSync()
                assertNull(flowOfDatabase.value)
                dbInternal = DB(oldDatabase.database)
                assertNotSame(oldDatabase, flowOfDatabase.value)
                assertSame(dbInternal, flowOfDatabase.value)
            }
        }

    @Test
    fun `session bypasses exhausted ordinary quotas without changing settings`() =
        runTest {
            val source = addDeck("Source", true)
            val new = tagged(source, "Unit::1")
            val due = review(tagged(source, "Unit::1"), 0)
            val config = col.decks.allConfig().first()
            config.new.perDay = 0
            config.rev.perDay = 0
            col.decks.save(config)
            assertNull(col.sched.card)
            val configBefore = col.decks.allConfig().map { it.toString() }
            val session = UnitStudyService().start(source, 1)
            assertEquals(setOf(new, due), col.findCards("did:$session").toSet())
            assertNotNull(col.sched.card)
            assertEquals(configBefore, col.decks.allConfig().map { it.toString() })
        }

    @Test
    fun `answer changes selected Unit history but leaves future and unselected complete rows unchanged`() =
        runTest {
            val source = addDeck("Source")
            val chosen = tagged(source, "Unit::1")
            val future = review(tagged(source, "Unit::1"), 100)
            val other = tagged(source, "Unit::2")
            val untouched = cardRows(listOf(future, other))
            val notes = noteRows()
            val service = UnitStudyService()
            service.start(source, 1)
            col.sched.answerCard(assertNotNull(col.sched.card), Rating.EASY)
            service.finish(source)
            assertEquals(1, col.db.queryScalar("select count(*) from revlog where cid=?", chosen))
            assertEquals(1, col.db.queryScalar("select count(*) from revlog"))
            assertEquals(untouched, cardRows(listOf(future, other)))
            assertEquals(notes, noteRows())
        }

    @Test
    fun `exact Unit one session never borrows Unit ten or invalid descendant tag`() =
        runTest {
            val source = addDeck("Source")
            val one = tagged(source, "Unit::1")
            val ten = tagged(source, "Unit::10")
            val descendant = tagged(source, "Unit::1::Part")
            val session = UnitStudyService().start(source, 1)
            assertEquals(listOf(one), col.findCards("did:$session"))
            assertEquals(source, col.getCard(ten).did)
            assertEquals(source, col.getCard(descendant).did)
        }

    @Test
    fun `unrelated marker JSON survives update and new service recovers ownership`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            tagged(source, "Unit::2")
            val session = UnitStudyService().start(source, 1)
            val deck = col.backend.getDeck(session)
            val json = JSONObject(deck.common.other.toStringUtf8()).put("unrelated", "keep me")
            col.backend.updateDeck(
                deck.toBuilder().setCommon(deck.common.toBuilder().setOther(ByteString.copyFromUtf8(json.toString()))).build(),
            )
            assertEquals(session, UnitStudyService().start(source, 2))
            assertEquals(
                "keep me",
                JSONObject(
                    col.backend
                        .getDeck(session)
                        .common.other
                        .toStringUtf8(),
                ).getString("unrelated"),
            )
        }

    @Test
    fun `one invalid duplicate prevents returning cards from the valid session`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val first = service.start(source, 1)
            val deck = col.backend.getDeck(first)
            col.decks.addDeck(
                deck
                    .toBuilder()
                    .setId(0)
                    .setName("Altered duplicate")
                    .setFiltered(deck.filtered.toBuilder().setReschedule(false))
                    .build(),
            )
            val before = snapshot()
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.finish(source) }
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.prepareNormalStudy(source) }
            assertEquals(before, snapshot())
        }

    @Test
    fun `changed canonical search order or limit rejects ownership`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val id = service.start(source, 1)
            val original = col.backend.getDeck(id)
            listOf(
                original.filtered
                    .toBuilder()
                    .setSearchTerms(
                        0,
                        original.filtered
                            .getSearchTerms(0)
                            .toBuilder()
                            .setLimit(1),
                    ).build(),
                original.filtered
                    .toBuilder()
                    .setSearchTerms(
                        1,
                        original.filtered
                            .getSearchTerms(1)
                            .toBuilder()
                            .setOrder(Deck.Filtered.SearchTerm.Order.RANDOM),
                    ).build(),
                original.filtered
                    .toBuilder()
                    .setSearchTerms(
                        0,
                        original.filtered
                            .getSearchTerms(0)
                            .toBuilder()
                            .setSearch("tag:Unit::10"),
                    ).build(),
            ).forEach { config ->
                col.backend.updateDeck(original.toBuilder().setFiltered(config).build())
                val before = snapshot()
                failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.finish(source) }
                assertEquals(before, snapshot())
            }
        }

    @Test
    fun `invalid ownership marker is rejected before session mutation`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val id = service.start(source, 1)
            val deck = col.backend.getDeck(id)
            val json = JSONObject(deck.common.other.toStringUtf8())
            json.getJSONObject("ankidroidShanghaiUnitSession").put("owner", "someone else")
            col.backend.updateDeck(
                deck.toBuilder().setCommon(deck.common.toBuilder().setOther(ByteString.copyFromUtf8(json.toString()))).build(),
            )
            val before = snapshot()
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.finish(source) }
            assertEquals(before, snapshot())
        }

    @Test
    fun `cancellation remains cancellation and never begins a session`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val before = snapshot()
            val job =
                launch {
                    cancel()
                    assertFailsWith<CancellationException> { UnitStudyService().start(source, 1) }
                }
            job.join()
            assertEquals(before, snapshot())
            assertEquals(0, col.db.queryScalar("select count(*) from cards where odid != 0"))
        }

    @Test
    fun `deleted session source is rejected without changing remaining data`() =
        runTest {
            val source = addDeck("Source")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val session = service.start(source, 1)
            col.decks.remove(listOf(source))
            val before = snapshot()
            failure(UnitStudyFailure.INVALID_SOURCE) { service.load(session) }
            failure(UnitStudyFailure.INVALID_SOURCE) { service.finish(source) }
            assertEquals(before, snapshot())
        }

    @Test
    fun `changed marker source cannot silently strand borrowed cards during normal study`() =
        runTest {
            val source = addDeck("Source")
            val other = addDeck("Other")
            tagged(source, "Unit::1")
            val service = UnitStudyService()
            val id = service.start(source, 1)
            val deck = col.backend.getDeck(id)
            val json = JSONObject(deck.common.other.toStringUtf8())
            json.getJSONObject("ankidroidShanghaiUnitSession").put("sourceDeckId", other)
            col.backend.updateDeck(
                deck.toBuilder().setCommon(deck.common.toBuilder().setOther(ByteString.copyFromUtf8(json.toString()))).build(),
            )
            val before = snapshot()
            failure(UnitStudyFailure.EXTERNALLY_MODIFIED) { service.prepareNormalStudy(source) }
            assertEquals(before, snapshot())
        }

    private fun cardRows(ids: List<Long>): List<List<String?>> =
        queryRows("select * from cards where id in (${ids.joinToString(",")}) order by id")

    private fun noteRows(): List<List<String?>> = queryRows("select * from notes order by id")

    private fun queryRows(sql: String): List<List<String?>> =
        col.db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) })
            }
        }

    private suspend fun failure(
        reason: UnitStudyFailure,
        action: suspend () -> Unit,
    ) {
        assertEquals(reason, assertFailsWith<UnitStudyException> { action() }.reason)
    }

    private fun review(
        id: Long,
        offset: Int,
    ): Long {
        val card = col.getCard(id)
        card.type = CardType.Rev
        card.queue = QueueType.Rev
        card.due = col.sched.today + offset
        card.ivl = 10
        col.updateCard(card)
        return id
    }

    private fun stableSnapshot(): List<List<List<String?>>> =
        listOf(
            "select id,guid,mid,tags,flds,sfld,csum,flags,data from notes order by id",
            "select id,nid,did,ord,type,queue,due,ivl,factor,reps,lapses,left,odue,odid,flags,data from cards order by id",
            "select * from revlog order by id",
        ).map { sql ->
            col.db.query(sql).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) })
                }
            }
        }

    private fun tagged(
        deck: DeckId,
        tag: String,
    ): Long {
        val note = addBasicNote()
        note.tags.add(tag)
        col.updateNote(note)
        val card = note.firstCard()
        card.did = deck
        col.updateCard(card)
        return card.id
    }

    private fun snapshot(): List<List<List<String?>>> =
        listOf("notes", "cards", "revlog").map { table ->
            col.db.query("select * from $table order by id").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) })
                }
            }
        }
}
