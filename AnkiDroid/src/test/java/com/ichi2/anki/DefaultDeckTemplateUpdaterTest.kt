// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.NavigationDrawerActivity.Companion.EXTRA_STARTED_WITH_SHORTCUT
import com.ichi2.anki.libanki.NotetypeJson
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class DefaultDeckTemplateUpdaterTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.ON_DISK

    private val presentation: JSONObject
        get() =
            targetContext.assets
                .open(DefaultDeckTemplateUpdater.ASSET_NAME)
                .bufferedReader()
                .use { JSONObject(it.readText()) }

    private suspend fun importLegacy(): NotetypeJson {
        assertEquals(DefaultDeckInstaller.InstallResult.Installed, DefaultDeckInstaller(targetContext).installIfEligible(true))
        return withCol {
            val model = notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.deepClone()
            val legacy = presentation.getJSONObject("legacy")
            // Exact V1 literals are independently pinned: do not weaken the allowlist with the current package.
            assertEquals("{{English}}<br>{{IPA}}<br>{{Audio}}", legacy.getString("qfmt"))
            assertEquals("{{FrontSide}}<hr id=\"answer\">{{Chinese}}<br>{{Unit}}", legacy.getString("afmt"))
            assertEquals(".card { font-family: sans-serif; font-size: 24px; text-align: center; }", legacy.getString("css"))
            model.templates[0].qfmt = legacy.getString("qfmt")
            model.templates[0].afmt = legacy.getString("afmt")
            model.css = legacy.getString("css")
            model.templates[0].name = "My preserved template name"
            model.latexPre = "preserve unrelated model settings"
            notetypes.updateDict(model)
            val deckId = decks.id("上海初中英语词汇")
            // Exercise user-edited sparse notes as well as the complete bundled vocabulary.
            for ((index, field) in listOf("Unit", "IPA", "Audio").withIndex()) {
                val sparse = newNote(model)
                sparse.setItem(field, "sparse $index")
                sparse.setItem("Chinese", "user meaning $index")
                addNote(sparse, deckId)
            }
            decks.select(deckId)
            sched.answerCard(sched.card!!, Rating.EASY)
            notetypes.get(model.id)!!.deepClone()
        }
    }

    /** Full ordered database rows include IDs, fields, tags, scheduling and a real review event. */
    private suspend fun snapshotLearningData(): List<List<List<String?>>> =
        withCol {
            val tables = listOf("notes", "cards", "revlog")
            tables.map { table ->
                db.query("select * from $table order by id").use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            add((0 until cursor.columnCount).map { cursor.getString(it) })
                        }
                    }
                }
            } +
                listOf(
                    media.dir.listFiles()!!.filter { it.extension == "wav" }.sortedBy { it.name }.map {
                        listOf(
                            it.name,
                            MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) },
                        )
                    },
                )
        }

    @Test
    fun `known legacy presentation updates without changing learning data`() =
        runTest {
            val original = importLegacy()
            val before = snapshotLearningData()
            assertEquals(1, col.db.queryScalar("select count(*) from revlog"))
            assertTrue(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
            assertEquals(before, snapshotLearningData())
            withCol {
                val current = notetypes.get(original.id)!!
                assertEquals(presentation.getString("qfmt"), current.templates[0].qfmt)
                assertEquals(presentation.getString("afmt"), current.templates[0].afmt)
                assertEquals(presentation.getString("css"), current.css)
                assertEquals(original.templates[0].name, current.templates[0].name)
                assertEquals(original.templates[0].ord, current.templates[0].ord)
                assertEquals(original.latexPre, current.latexPre)
                assertEquals(original.jsonObject.getJSONArray("req").toString(), current.jsonObject.getJSONArray("req").toString())
                assertEquals(original.fields.jsonArray.toString(), current.fields.jsonArray.toString())
            }
            assertFalse(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
            assertEquals(before, snapshotLearningData())
            // The ordinary backend undo entry is retained; no clearUndo operation is used.
            withCol { undo() }
            assertTrue(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
        }

    @Test
    fun `direct reviewer shortcut refreshes presentation before displaying its first card`() =
        runTest {
            importLegacy()
            val before = snapshotLearningData()
            val reviewer =
                startActivityNormallyOpenCollectionWithIntent(
                    Reviewer::class.java,
                    Intent().putExtra(EXTRA_STARTED_WITH_SHORTCUT, true),
                )
            advanceRobolectricLooperUntil { reviewer.currentCardId != null }
            assertEquals(presentation.getString("qfmt"), withCol { notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.templates[0].qfmt })
            assertEquals(before, snapshotLearningData())
        }

    @Test
    fun `customized presentations are not overwritten`() =
        runTest {
            importLegacy()
            for (key in listOf("qfmt", "afmt", "css")) {
                withCol {
                    val model = notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.deepClone()
                    val legacy = presentation.getJSONObject("legacy")
                    model.templates[0].qfmt = legacy.getString("qfmt")
                    model.templates[0].afmt = legacy.getString("afmt")
                    model.css = legacy.getString("css")
                    if (key == "css") {
                        model.css += " /* customized */"
                    } else {
                        model.templates[0].jsonObject.put(
                            key,
                            model.templates[0].jsonObject.getString(key) + " custom",
                        )
                    }
                    notetypes.updateDict(model)
                }
                val before = withCol { notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID).toString() }
                assertFalse(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
                assertEquals(before, withCol { notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID).toString() })
            }
        }

    @Test
    fun `wrong identity fields type and template structure are ineligible`() =
        runTest {
            val original = importLegacy()
            val legacy = presentation.getJSONObject("legacy")
            val mutations: List<(NotetypeJson) -> Unit> =
                listOf(
                    { it.id = 123L },
                    { it.jsonObject.put("type", 1) },
                    { it.getField(0).name = "Customized English" },
                    { it.jsonObject.put("flds", org.json.JSONArray()) },
                    {
                        it.getField(0).name = "IPA"
                        it.getField(1).name = "English"
                    },
                    { it.templates[0].setOrd(1) },
                    { it.jsonObject.put("tmpls", org.json.JSONArray()) },
                    { it.jsonObject.getJSONArray("tmpls").put(it.templates[0].jsonObject) },
                )
            for (mutate in mutations) {
                val changed = original.deepClone()
                mutate(changed)
                assertFalse(DefaultDeckTemplateUpdater.isEligible(changed, legacy))
            }
        }

    @Test
    fun `absent model is a harmless no op`() = runTest { assertFalse(DefaultDeckTemplateUpdater(targetContext).updateIfEligible()) }

    @Test
    fun `malformed asset does not change existing data or block review`() =
        runTest {
            importLegacy()
            val before = snapshotLearningData()
            val assets = mock<AssetManager>()
            whenever(assets.open(DefaultDeckTemplateUpdater.ASSET_NAME)).thenReturn(ByteArrayInputStream("{broken".toByteArray()))
            val context =
                object : ContextWrapper(targetContext) {
                    override fun getAssets(): AssetManager = assets
                }
            assertFalse(DefaultDeckTemplateUpdater(context).updateIfEligible())
            assertEquals(before, snapshotLearningData())
            assertTrue(withCol { sched.card != null })
        }
}
