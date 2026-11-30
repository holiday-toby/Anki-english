// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.lookup

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.ichi2.anki.ioDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import java.util.Locale

internal data class LookupEntry(
    val id: String,
    val word: String,
    val ipa: String,
    val meaning: String,
    val unit: Int?,
    val audio: String,
)

private val queryWhitespace = Regex("[\\s\\p{Z}]+")

internal fun lookupKey(text: String): String =
    Normalizer
        .normalize(text, Normalizer.Form.NFKC)
        .replace('\u2018', '\'')
        .replace('\u2019', '\'')
        .replace('\u02bc', '\'')
        .replace(queryWhitespace, " ")
        .trim()
        .lowercase(Locale.ROOT)
        .replace("ß", "ss")
        .replace('ς', 'σ')

internal class LookupDictionary(
    private val context: Context,
) {
    suspend fun search(query: String): List<LookupEntry> =
        withContext(ioDispatcher) {
            val key = lookupKey(query)
            if (key.isEmpty()) return@withContext emptyList()
            val database = installAsset()
            SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val entries = linkedMapOf<String, LookupEntry>()

                fun collect(
                    sql: String,
                    vararg args: String,
                ) {
                    db.rawQuery(sql, arrayOf(*args)).use { cursor ->
                        while (entries.size < MAX_RESULTS && cursor.moveToNext()) {
                            val entry = cursor.toLookupEntry()
                            entries.putIfAbsent(entry.id, entry)
                        }
                    }
                }

                collect(
                    "SELECT $COLUMNS FROM entries e WHERE e.search_key = ? ORDER BY e.rank, e.id LIMIT $MAX_RESULTS",
                    key,
                )
                if (entries.size < MAX_RESULTS) {
                    collect(
                        "SELECT $COLUMNS FROM aliases a JOIN entries e ON e.id = a.entry_id " +
                            "WHERE a.search_key = ? ORDER BY e.rank, e.id LIMIT $MAX_RESULTS",
                        key,
                    )
                }
                if (entries.size < MAX_RESULTS) {
                    key.prefixEnd()?.let { end ->
                        collect(
                            "SELECT $COLUMNS FROM entries e WHERE e.search_key > ? AND e.search_key < ? " +
                                "ORDER BY e.search_key, e.rank, e.id LIMIT $MAX_RESULTS",
                            key,
                            end,
                        )
                    }
                }
                entries.values.toList()
            }
        }

    private fun installAsset(): File =
        synchronized(installLock) {
            val file = File(context.cacheDir, DB_FILE)
            if (!file.isFile) {
                val temporary = File.createTempFile("lookup-", ".sqlite", context.cacheDir)
                try {
                    // Android's asset merge expands the source .gz and strips the suffix.
                    context.assets.open("lookup/$DB_FILE").use { asset ->
                        temporary.outputStream().use { asset.copyTo(it) }
                    }
                    check(temporary.renameTo(file)) { "Could not prepare the bundled dictionary" }
                } finally {
                    temporary.delete()
                }
            }
            file
        }

    private fun String.prefixEnd(): String? {
        var end = length
        while (end > 0) {
            val tail = codePointBefore(end)
            end -= Character.charCount(tail)
            if (tail < Character.MAX_CODE_POINT) {
                val next = if (tail == Character.MIN_SURROGATE.code - 1) Character.MAX_SURROGATE.code + 1 else tail + 1
                return substring(0, end) + String(Character.toChars(next))
            }
        }
        return null
    }

    private fun Cursor.toLookupEntry(): LookupEntry =
        LookupEntry(getString(0), getString(1), getString(2), getString(3), if (isNull(4)) null else getInt(4), getString(5))

    private companion object {
        const val DB_FILE = "dictionary-v1.sqlite"
        const val COLUMNS = "e.id, e.word, e.ipa, e.meaning, e.unit, e.audio"
        const val MAX_RESULTS = 20
        val installLock = Any()
    }
}
