// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.lookup

import android.text.TextUtils
import androidx.core.text.HtmlCompat
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.libanki.Collection
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.libanki.NoteId
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.libanki.Utils
import com.ichi2.anki.libanki.addNotetypeLegacy
import com.ichi2.anki.libanki.backend.BackendUtils
import com.ichi2.anki.libanki.mediaFolder
import com.ichi2.anki.observability.ChangeManager
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

internal data class LookupSaveResult(
    val noteId: NoteId,
    val studyDeckId: DeckId?,
)

internal object LookupLibrary {
    private const val SAVED_TAG = "Lookup::Saved"
    private const val SOURCE_TAG_PREFIX = "Lookup::Source::"
    private const val DECK_NAME = "查词词库"
    private const val NOTE_TYPE_NAME = "查词词库（英→中）"
    private const val STARTER_PREFIX = "starter:"
    const val SAVED_SEARCH = "tag:$SAVED_TAG"

    private val fieldNames = listOf("English", "IPA", "Chinese", "Audio")
    private val whitespace = Regex("[\\s\\p{Z}]+")
    private val mediaFilename = Regex("[A-Za-z0-9._-]+")
    private val partOfSpeech = Regex("^(n|v|adj|adv|prep|conj|pron|interj|num|art|det|aux|modal|abbr|pref|suff|phr)\\.\\s*")

    suspend fun save(entry: LookupEntry): LookupSaveResult =
        withCol {
            val tag = sourceTag(entry.id)
            val lookupDeck = lookupDeckId()
            findNotes("$SAVED_SEARCH tag:$tag")
                .sorted()
                .firstNotNullOfOrNull { savedCard(it, lookupDeck) }
                ?.let { return@withCol it }

            val existing = starterNoteId(entry.id) ?: equivalentNoteId(entry)
            if (existing != null) {
                val result = checkNotNull(savedCard(existing, lookupDeck))
                // The backend adds both tags in one undoable step without rewriting fields or cards.
                ChangeManager.publish(tags.bulkAdd(listOf(existing), "$SAVED_TAG $tag"))
                return@withCol result
            }

            val deckId = lookupDeck ?: createLookupDeck()
            val note =
                newNote(lookupNotetype()).apply {
                    setItem("English", entry.word.asFieldHtml())
                    setItem("IPA", entry.ipa.asFieldHtml())
                    setItem("Chinese", formatMeaning(entry.meaning))
                    setItem("Audio", localAudio(entry.audio))
                    addTag(SAVED_TAG)
                    addTag(tag)
                }
            ChangeManager.publish(addNote(note, deckId))
            checkNotNull(savedCard(note.id, deckId))
        }

    suspend fun saved(entries: List<LookupEntry>): Map<String, LookupSaveResult> {
        if (entries.isEmpty()) return emptyMap()
        return withCol {
            val idsByTag = entries.associate { sourceTag(it.id).lowercase(Locale.ROOT) to it.id }
            val lookupDeck = lookupDeckId()
            buildMap {
                for (batch in idsByTag.keys.chunked(50)) {
                    val search = batch.joinToString(separator = " OR ", prefix = "(", postfix = ")") { "tag:$it" }
                    for (noteId in findNotes("$SAVED_SEARCH $search").sorted()) {
                        val result = savedCard(noteId, lookupDeck) ?: continue
                        for (tag in getNote(noteId).tags) {
                            val entryId = idsByTag[tag.lowercase(Locale.ROOT)] ?: continue
                            putIfAbsent(entryId, result)
                        }
                    }
                }
            }
        }
    }

    private fun sourceTag(id: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(id.encodeToByteArray()).toHexString()
        return "$SOURCE_TAG_PREFIX$hash"
    }

    private fun Collection.savedCard(
        noteId: NoteId,
        lookupDeck: DeckId?,
    ): LookupSaveResult? {
        val cardDecks = db.queryLongList("SELECT DISTINCT did FROM cards WHERE nid = ?", noteId)
        if (cardDecks.isEmpty()) return null
        return LookupSaveResult(noteId, lookupDeck?.takeIf { it in cardDecks })
    }

    private fun Collection.starterNoteId(entryId: String): NoteId? {
        if (!entryId.startsWith(STARTER_PREFIX)) return null
        return db
            .queryLongScalar(
                "SELECT id FROM notes WHERE guid = ? AND EXISTS (SELECT 1 FROM cards WHERE nid = notes.id) ORDER BY id LIMIT 1",
                entryId.removePrefix(STARTER_PREFIX),
            ).takeIf { it != 0L }
    }

    private fun Collection.equivalentNoteId(entry: LookupEntry): NoteId? {
        val word = entry.word.normalized()
        val meaning = entry.meaning.asDefinition()
        if (word.isEmpty() || meaning.text.isEmpty()) return null

        val fieldsByType =
            notetypes
                .all()
                .mapNotNull { notetype -> notetype.lookupFields()?.let { notetype.id to it } }
                .toMap()
        if (fieldsByType.isEmpty()) return null

        // Prefer the original capitalization when several cards have the same definition.
        var caseInsensitiveMatch: NoteId? = null
        val types = fieldsByType.keys.joinToString(",")
        db
            .query(
                "SELECT id, mid, flds, tags FROM notes WHERE mid IN ($types) " +
                    "AND EXISTS (SELECT 1 FROM cards WHERE nid = notes.id) ORDER BY id",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val (wordIndex, meaningIndex) = fieldsByType.getValue(cursor.getLong(1))
                    val fields = Utils.splitFields(cursor.getString(2))
                    val candidateWord = fields.getOrNull(wordIndex)?.plainFieldText()?.normalized() ?: continue
                    if (!candidateWord.equals(word, ignoreCase = true)) continue
                    val candidateMeaning = fields.getOrNull(meaningIndex)?.plainFieldText()?.asDefinition() ?: continue
                    // A previously linked, unlabeled card can already represent a different word class.
                    val alreadyLinked = tags.split(cursor.getString(3)).any { it.startsWith(SOURCE_TAG_PREFIX, ignoreCase = true) }
                    if (!meaning.matches(candidateMeaning, alreadyLinked)) continue
                    val id = cursor.getLong(0)
                    if (candidateWord == word) return id
                    if (caseInsensitiveMatch == null) caseInsensitiveMatch = id
                }
            }
        return caseInsensitiveMatch
    }

    private fun NotetypeJson.lookupFields(): Pair<Int, Int>? {
        if (!isStd) return null
        val names = fieldsNames.map { it.lowercase(Locale.ROOT) }
        val english = names.indexOf("english")
        val chinese = names.indexOf("chinese")
        if (english >= 0 && chinese >= 0) return english to chinese
        if (names.size != 2) return null
        val (frontName, backName) = if ("front" in names) "front" to "back" else "正面" to "背面"
        val front = names.indexOf(frontName)
        val back = names.indexOf(backName)
        return if (front >= 0 && back >= 0) front to back else null
    }

    private fun String.plainFieldText(): String =
        if ('<' in this || '&' in this) HtmlCompat.fromHtml(this, HtmlCompat.FROM_HTML_MODE_LEGACY).toString() else this

    private data class Definition(
        val text: String,
        val withoutClasses: String,
    ) {
        private val hasClasses get() = text != withoutClasses

        fun matches(
            other: Definition,
            otherAlreadyLinked: Boolean,
        ): Boolean =
            text == other.text ||
                (
                    !(hasClasses && other.hasClasses) &&
                        (!otherAlreadyLinked || other.hasClasses) &&
                        withoutClasses == other.withoutClasses
                )
    }

    private fun String.asDefinition(): Definition {
        val withoutClasses =
            lineSequence().joinToString(" ") { line ->
                line.normalized().replaceFirst(partOfSpeech, "")
            }
        return Definition(normalized(), withoutClasses.normalized())
    }

    private fun String.normalized(): String =
        Normalizer
            .normalize(this, Normalizer.Form.NFKC)
            .replace('‘', '\'')
            .replace('’', '\'')
            .replace('ʼ', '\'')
            .replace(whitespace, " ")
            .trim()

    private fun Collection.lookupDeckId(): DeckId? = decks.byName(DECK_NAME)?.takeIf { it.isNormal }?.id

    private fun Collection.createLookupDeck(): DeckId {
        check(decks.idForName(DECK_NAME) == null) { "The lookup deck name is in use by a filtered deck" }
        val added = decks.addNormalDeckWithName(DECK_NAME)
        ChangeManager.publish(added)
        return added.id
    }

    private fun Collection.lookupNotetype(): NotetypeJson {
        notetypes.byName(NOTE_TYPE_NAME)?.let {
            check(it.isStd && it.templatesNames.size == 1 && it.fieldsNames.containsAll(fieldNames)) {
                "The lookup note type has incompatible fields or card templates"
            }
            return it
        }
        val model = notetypes.new(NOTE_TYPE_NAME)
        for (field in fieldNames) {
            notetypes.addField(model, notetypes.newField(field))
        }
        val template =
            notetypes.newTemplate("English to Chinese").apply {
                qfmt = questionTemplate
                afmt = answerTemplate
            }
        notetypes.add_template(model, template)
        model.css = cardCss
        val added = addNotetypeLegacy(BackendUtils.toJsonBytes(model))
        ChangeManager.publish(added)
        return checkNotNull(notetypes.get(added.id))
    }

    private fun Collection.localAudio(filename: String): String {
        if (!mediaFilename.matches(filename)) return ""
        val directory = mediaFolder ?: return ""
        return if (File(directory, filename).isFile) "[sound:$filename]" else ""
    }

    private fun String.asFieldHtml(): String =
        TextUtils
            .htmlEncode(this)
            .replace("[", "&#91;")
            .replace("]", "&#93;")

    private fun formatMeaning(meaning: String): String =
        meaning.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") { line ->
            val pos = partOfSpeech.find(line)
            val sense =
                if (pos == null) {
                    line.asFieldHtml()
                } else {
                    "<span class=\"lookup-pos\">${pos.groupValues[1]}.</span> " + line.substring(pos.range.last + 1).asFieldHtml()
                }
            "<div class=\"lookup-sense\">$sense</div>"
        }

    private val questionTemplate =
        """
        <main class="lookup-word" lang="en">{{English}}</main>
        {{#IPA}}<div class="lookup-ipa" lang="en">{{IPA}}</div>{{/IPA}}
        {{#Audio}}<div class="lookup-audio">{{Audio}}</div>{{/Audio}}
        """.trimIndent()

    private val answerTemplate =
        """
        {{FrontSide}}
        <hr id="answer">
        <section class="lookup-meanings" lang="zh-CN">{{Chinese}}</section>
        """.trimIndent()

    private val cardCss =
        """
        html, body.card { background: transparent; }
        .card {
          --ink: #29261b;
          --secondary: #675e4a;
          --panel: #f5ead0;
          --line: #ded3b9;
          --pos: #475c38;
          color: var(--ink);
          font: 22px/1.45 sans-serif;
          text-align: center;
          margin: 0;
          padding: 16px;
          overflow-wrap: anywhere;
        }
        .lookup-word { margin: 12px auto 5px; font: 700 2em/1.15 Georgia, serif; }
        .lookup-ipa { color: var(--secondary); font-size: .72em; }
        .lookup-audio { margin: 12px 0; }
        #answer { border: 0; border-top: 1px solid var(--line); max-width: 30rem; margin: 20px auto 12px; }
        .lookup-meanings {
          box-sizing: border-box;
          margin: 0 auto;
          max-width: 30rem;
          padding: 12px 16px;
          border-radius: 12px;
          background: var(--panel);
          text-align: start;
        }
        .lookup-sense + .lookup-sense { margin-top: 8px; }
        .lookup-pos { color: var(--pos); font-size: .82em; font-weight: 700; }
        .nightMode, .night_mode {
          --ink: #f3ead7;
          --secondary: #cec2a9;
          --panel: #383124;
          --line: #514a3b;
          --pos: #c6d6aa;
        }
        body.reviewer-eink { --ink: black; --secondary: black; --panel: white; --line: black; --pos: black; }
        """.trimIndent()
}
