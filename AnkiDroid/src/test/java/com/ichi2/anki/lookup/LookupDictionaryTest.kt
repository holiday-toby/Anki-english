// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.lookup

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LookupDictionaryTest : RobolectricTest() {
    @Test
    fun `packaged dictionary finds exact prefix and inflected queries without a network`() =
        runTest {
            val dictionary = LookupDictionary(targetContext)
            val programme = dictionary.search("  PROGRAMME  ").first()
            assertEquals("programme", programme.word)
            assertEquals("节目", programme.meaning)
            assertEquals(1, programme.unit)
            assertTrue(programme.audio.endsWith(".wav"))
            assertTrue(dictionary.search("progra").any { it.id == programme.id })
            assertEquals("go", dictionary.search("went").first().word)
            val play = dictionary.search("play").first()
            assertEquals("play", play.word)
            assertTrue(play.meaning.lineSequence().any { it.startsWith("n. ") })
            assertTrue(play.meaning.lineSequence().any { it.startsWith("v. ") })
            val textbookResults = dictionary.search("miss").filter { it.unit != null && lookupKey(it.word) == "miss" }
            assertEquals(setOf("miss", "Miss"), textbookResults.map { it.word }.toSet())
            assertEquals(setOf(21, 29), textbookResults.map { it.unit }.toSet())
            assertTrue(dictionary.search("%_").isEmpty())
        }
}
