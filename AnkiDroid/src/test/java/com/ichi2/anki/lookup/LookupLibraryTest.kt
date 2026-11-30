// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.lookup

import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.notetypes.StockNotetype.Kind.KIND_BASIC
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.addNotetypeLegacy
import kotlinx.coroutines.async
import net.ankiweb.rsdroid.Backend
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LookupLibraryTest : RobolectricTest() {
    @Test
    fun `saving a reviewed starter entry preserves its edited fields cards and review log`() =
        runTest {
            val (noteId, cardId) =
                withCol {
                    val sourceDeck = decks.id("上海初中英语词汇")
                    val note =
                        newNote(notetypes.current()).apply {
                            setItem("Front", "my edited spelling")
                            setItem("Back", "my edited meaning")
                            addTag("Unit::7")
                        }
                    addNote(note, sourceDeck)
                    val card = note.firstCard(this)
                    sched.answerCard(card, Rating.EASY)
                    note.id to card.id
                }
            val originalFields = withCol { getNote(noteId).fields.toList() }
            val cards = withCol { rows("SELECT * FROM cards ORDER BY id") }
            val reviews = withCol { rows("SELECT * FROM revlog ORDER BY id") }
            assertEquals(1, reviews.size)
            val guid = withCol { getNote(noteId).guId }
            val entry = LookupEntry("starter:$guid", "old spelling", "oʊld", "原来的释义", 7, "")

            assertTrue(LookupLibrary.saved(listOf(entry)).isEmpty())
            val result = LookupLibrary.save(entry)

            assertEquals(noteId, result.noteId)
            assertNull(result.studyDeckId)
            assertEquals(mapOf(entry.id to result), LookupLibrary.saved(listOf(entry)))
            withCol {
                assertEquals(listOf(cardId), findCards(LookupLibrary.SAVED_SEARCH))
                assertTrue(getNote(noteId).hasTag(this, "Unit::7"))
                assertEquals(originalFields, getNote(noteId).fields)
                assertEquals(cards, rows("SELECT * FROM cards ORDER BY id"))
                assertEquals(reviews, rows("SELECT * FROM revlog ORDER BY id"))
                undo()
                assertTrue(findCards(LookupLibrary.SAVED_SEARCH).isEmpty())
                assertEquals(cards, rows("SELECT * FROM cards ORDER BY id"))
                assertEquals(reviews, rows("SELECT * FROM revlog ORDER BY id"))
            }
            assertTrue(LookupLibrary.saved(listOf(entry)).isEmpty())
        }

    @Test
    fun `concurrent saves create one card and render separate abbreviated meanings safely`() =
        runTest {
            val entry = LookupEntry("lexicon:play", "play", "/pleɪ/", "n. 戏剧\nv. 表演 & <出演>", null, "")
            val first = async { LookupLibrary.save(entry) }
            val second = async { LookupLibrary.save(entry) }
            val result = first.await()
            assertEquals(result, second.await())
            val studyDeck = assertNotNull(result.studyDeckId)
            assertEquals(mapOf(entry.id to result), LookupLibrary.saved(listOf(entry)))
            withCol {
                assertEquals("查词词库", decks.name(studyDeck))
                val card = getNote(result.noteId).cards(this).single()
                assertEquals(studyDeck, card.did)
                assertEquals(listOf(card.id), findCards(LookupLibrary.SAVED_SEARCH))
                val answer = card.renderOutput(this).answerText
                assertTrue(answer.contains("n."))
                assertTrue(answer.contains("v."))
                assertTrue(answer.contains("表演 &amp; &lt;出演&gt;"))
                undo()
            }
            assertTrue(LookupLibrary.saved(listOf(entry)).isEmpty())
        }

    @Test
    fun `only a full equivalent meaning matches an existing basic card`() =
        runTest {
            val original =
                withCol {
                    val note =
                        newNote(notetypes.current()).apply {
                            setItem("Front", "<b>miss</b>")
                            setItem("Back", "v. 想念 &amp; 思念")
                        }
                    addNote(note, decks.selected())
                    note.id
                }
            val equivalent = LookupEntry("lexicon:miss-verb", "miss", "", "v. 想念 & 思念", null, "")
            val otherMeaning = LookupEntry("lexicon:miss-verb-other", "miss", "", "v. 想念", null, "")
            val title = LookupEntry("lexicon:miss-title", "Miss", "", "n. 小姐", null, "")

            val reused = LookupLibrary.save(equivalent)
            val other = LookupLibrary.save(otherMeaning)
            val savedTitle = LookupLibrary.save(title)

            assertEquals(original, reused.noteId)
            assertNull(reused.studyDeckId)
            assertNotEquals(original, other.noteId)
            assertNotEquals(original, savedTitle.noteId)
            assertNotEquals(other.noteId, savedTitle.noteId)
            assertEquals(
                mapOf(equivalent.id to reused, otherMeaning.id to other, title.id to savedTitle),
                LookupLibrary.saved(listOf(equivalent, otherMeaning, title)),
            )
            assertEquals(3, withCol { findCards(LookupLibrary.SAVED_SEARCH).size })
        }

    @Test
    fun `a basic card without a word class can match one annotated sense`() =
        runTest {
            val original =
                withCol {
                    val note =
                        newNote(notetypes.current()).apply {
                            setItem("Front", "Play")
                            setItem("Back", "戏剧；剧本")
                        }
                    addNote(note, decks.selected())
                    note.id
                }
            val noun = LookupEntry("lexicon:play-noun", "play", "", "n. 戏剧；剧本", null, "")
            val verb = LookupEntry("lexicon:play-verb", "play", "", "v. 戏剧；剧本", null, "")

            assertEquals(original, LookupLibrary.save(noun).noteId)
            assertNotEquals(original, LookupLibrary.save(verb).noteId)
            assertEquals(original, LookupLibrary.save(noun).noteId)
            assertEquals("戏剧；剧本", withCol { getNote(original).getItem("Back") })
        }

    @Test
    fun `saving an equivalent entry reuses a localized Chinese basic card`() =
        runTest {
            val localizedBasic =
                Backend(langs = listOf("zh-CN")).use { backend ->
                    backend.openCollection(":memory:")
                    backend.getStockNotetypeLegacy(KIND_BASIC)
                }
            val (noteId, cardId) =
                withCol {
                    val model = assertNotNull(notetypes.get(addNotetypeLegacy(localizedBasic).id))
                    val note =
                        newNote(model).apply {
                            setItem("正面", "remember")
                            setItem("背面", "记得")
                        }
                    addNote(note, decks.selected())
                    note.id to note.firstCard(this).id
                }
            val entry = LookupEntry("lexicon:remember", "remember", "", "v. 记得", null, "")

            val saved = LookupLibrary.save(entry)

            assertEquals(noteId, saved.noteId)
            assertNull(saved.studyDeckId)
            assertEquals(listOf(cardId), withCol { findCards(LookupLibrary.SAVED_SEARCH) })
        }

    private fun Collection.rows(sql: String): List<List<String?>> =
        db.query(sql).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add((0 until cursor.columnCount).map { cursor.getString(it) })
                }
            }
        }
}
