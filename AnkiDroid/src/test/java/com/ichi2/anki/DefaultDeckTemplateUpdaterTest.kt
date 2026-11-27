// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.view.View
import android.webkit.WebView
import androidx.core.view.drawToBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.NavigationDrawerActivity.Companion.EXTRA_STARTED_WITH_SHORTCUT
import com.ichi2.anki.cardviewer.CardMediaPlayer
import com.ichi2.anki.cardviewer.SoundPlaybackState
import com.ichi2.anki.libanki.NotetypeJson
import com.ichi2.anki.unitstudy.UnitStudyService
import com.ichi2.anki.utils.CollectionPreferences
import io.mockk.coVerify
import io.mockk.mockk
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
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
    fun `managed unit title takes precedence over an edited vocabulary unit field`() =
        runTest {
            importLegacy()
            val source = col.decks.selected()
            val card = col.sched.card!!
            val note = card.note(col)
            note.tags.add("Unit::987")
            note.setItem("Unit", "Unit 123")
            col.updateNote(note)
            UnitStudyService().start(source, 987)
            val reviewer = ReviewerTest.startReviewer(this@DefaultDeckTemplateUpdaterTest)
            assertEquals(card.id, reviewer.currentCardId)
            assertEquals(reviewer.getString(R.string.unit_study_unit, 987), reviewer.supportActionBar?.title)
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
    fun `exact V2 migrates once and preserves edited notes reviews and media`() =
        runTest {
            importLegacy()
            assertEquals(3, presentation.getInt("version"))
            val previous = presentation.getJSONObject("previous")
            val fingerprint = listOf("qfmt", "afmt", "css").joinToString("\u0000") { previous.getString(it) }
            val digest = MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray()).joinToString("") { "%02x".format(it) }
            assertEquals("e009e5b2e72f479a9a6e88e2aaae657a668778659ef2101612d1d78a7ebd8152", digest)
            val before = snapshotLearningData()
            for (suffix in listOf(" ", "")) {
                withCol {
                    val model = notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.deepClone()
                    model.templates[0].qfmt = previous.getString("qfmt")
                    model.templates[0].afmt = previous.getString("afmt")
                    model.css = previous.getString("css") + suffix
                    notetypes.updateDict(model)
                }
                assertEquals(suffix.isEmpty(), DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
            }
            assertFalse(DefaultDeckTemplateUpdater(targetContext).updateIfEligible())
            assertEquals(presentation.getString("css"), withCol { notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.css })
            assertEquals(before, snapshotLearningData())
        }

    @Test
    @Config(qualifiers = "zh-rCN-w400dp-h800dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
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
            for (id in listOf(R.id.new_number, R.id.learn_number, R.id.review_number)) {
                val number = reviewer.findViewById<View>(id)
                val visible = android.graphics.Rect()
                assertTrue(number.getLocalVisibleRect(visible), "initial queue number is on screen")
                assertEquals(number.width, visible.width(), "whole initial queue number fits")
            }
            val front = shadowOf(reviewer.webView!!).lastLoadDataWithBaseURL.data
            assertTrue(front.contains("playsound:q:0"), "front keeps its real offline replay action")
            val unit = reviewer.currentCard!!.note(col).getItem("Unit")
            assertEquals(unit, reviewer.supportActionBar?.title)

            fun captureNative(name: String) {
                val directory = System.getenv("BOTANICAL_PREVIEW_DIR")?.let(::File) ?: return
                directory.mkdirs()
                val root = reviewer.findViewById<View>(R.id.root_layout)
                File(directory, "$name.png").outputStream().use { root.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            captureNative("reviewer-vocabulary-front")
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            captureNative("reviewer-vocabulary-back")
            val back = shadowOf(reviewer.webView!!).lastLoadDataWithBaseURL.data
            assertTrue(back.contains("playsound:q:0"), "FrontSide replay targets the original question audio")
            assertFalse(back.contains("playsound:a:"), "the answer does not enqueue a duplicate audio field")
            System.getenv("BOTANICAL_PREVIEW_DIR")?.let { folder ->
                File(folder).mkdirs()
                File(folder, "reviewer-rendered-front.html").writeText(front)
                File(folder, "reviewer-rendered-back.html").writeText(back)
            }
            assertEquals(before, snapshotLearningData())
        }

    @Test
    fun `pronunciation feedback and clicks belong to their originating webview document and card`() =
        runTest {
            importLegacy()
            val reviewer = ReviewerTest.startReviewer(this@DefaultDeckTemplateUpdaterTest)
            val web = reviewer.webView!!

            fun document() =
                Regex("""<meta name="anki-review-audio" content="([^"]+)">""")
                    .find(shadowOf(web).lastLoadDataWithBaseURL.data)!!
                    .groupValues[1]
            val player = reviewer.cardMediaPlayer
            val front = document()
            val previous = player.onQuestionSound!!
            reviewer.displayCardAnswer()
            val back = document()
            assertTrue(back != front)
            val current = player.onQuestionSound!!
            current(SoundPlaybackState.PLAYING)
            advanceRobolectricLooper()
            val playing = shadowOf(web).lastEvaluatedJavascript
            assertTrue(playing.contains(back) && playing.contains("PLAYING"))
            previous(SoundPlaybackState.ERROR)
            advanceRobolectricLooper()
            assertEquals(playing, shadowOf(web).lastEvaluatedJavascript)

            // Drive callbacks explicitly here; the player tests exercise real job replacement and cancellation.
            player.setEnabled(false)
            reviewer.handleUrlFromJavascript("playsound:q:0#$back")
            val replay = player.onQuestionSound!!
            assertTrue(current !== replay)
            replay(SoundPlaybackState.LOADING)
            advanceRobolectricLooper()
            current(SoundPlaybackState.ERROR)
            advanceRobolectricLooper()
            assertFalse(shadowOf(web).lastEvaluatedJavascript.orEmpty().contains("'$back','ERROR'"))

            val first = reviewer.currentCardId
            reviewer.answerCard(Rating.EASY)
            advanceRobolectricLooperUntil { reviewer.currentCardId != null && reviewer.currentCardId != first }
            val next = document()
            replay(SoundPlaybackState.ERROR)
            advanceRobolectricLooper()
            assertFalse(shadowOf(web).lastEvaluatedJavascript.orEmpty().contains("'$back','ERROR'"))
            // Check the actual URL handler against an isolated player, leaving the real player owned by Reviewer.
            val mocked = mockk<CardMediaPlayer>(relaxed = true)
            reviewer.cardMediaPlayer = mocked
            try {
                reviewer.webViewClient!!.filterUrl("playsound:q:0#$back", web)
                reviewer.webViewClient!!.filterUrl("playsound:q:0#$next", WebView(reviewer))
                advanceRobolectricLooper()
                coVerify(exactly = 0) { mocked.playOne(any(), any()) }
                reviewer.webViewClient!!.filterUrl("playsound:q:0#$next", web)
                advanceRobolectricLooper()
                coVerify(exactly = 1) { mocked.playOne(any(), any()) }
            } finally {
                reviewer.cardMediaPlayer = player
            }
        }

    @Test
    fun `hidden audio preference leaves exact vocabulary documents without a replay control`() =
        runTest {
            importLegacy()
            CollectionPreferences.setHideAudioPlayButtons(true)
            val reviewer = ReviewerTest.startReviewer(this@DefaultDeckTemplateUpdaterTest)
            for (answer in listOf(false, true)) {
                if (answer) reviewer.displayCardAnswer()
                val html = shadowOf(reviewer.webView!!).lastLoadDataWithBaseURL.data
                assertTrue(html.contains("anki-review-audio"))
                assertFalse(html.contains("href=playsound:"))
            }
        }

    @Test
    fun `viewport pairing belongs to one exact front load and its first answer`() =
        runTest {
            importLegacy()
            val reviewer = ReviewerTest.startReviewer(this@DefaultDeckTemplateUpdaterTest)
            val web = reviewer.webView!!

            fun actualHtml(): String = shadowOf(web).lastLoadDataWithBaseURL.data

            fun marker(): String? =
                Regex("""<meta name="anki-review-viewport" content="([^"]+)">""").find(actualHtml())?.groupValues?.get(1)
            val initial = marker()
            assertTrue(initial?.startsWith("front:") == true, "the exact built-in front is paired")
            reviewer.fillFlashcard()
            val current = marker()!!
            assertTrue(current.startsWith("front:") && current != initial, "a same-card reload has its own token")
            val front = actualHtml()
            reviewer.displayCardAnswer()
            assertEquals(current.replaceFirst("front:", "back:"), marker())
            System.getenv("BOTANICAL_PREVIEW_DIR")?.let { folder ->
                File(folder).mkdirs()
                File(folder, "reviewer-paired-front.html").writeText(front)
                File(folder, "reviewer-paired-back.html").writeText(actualHtml())
            }
            assertFalse(reviewer.cardContent!!.contains("anki-review-viewport"), "cached HTML has no reusable transfer")
            reviewer.fillFlashcard()
            assertEquals(null, marker(), "reloading the back never repeats the handoff")
            val firstCard = reviewer.currentCardId
            reviewer.answerCard(Rating.EASY)
            advanceRobolectricLooperUntil { reviewer.currentCardId != null && reviewer.currentCardId != firstCard }
            val next = marker()
            assertTrue(next?.startsWith("front:") == true && next != current, "the next real card has a new front token")
            withCol {
                val changed = notetypes.get(DefaultDeckTemplateUpdater.MODEL_ID)!!.deepClone()
                changed.css += " "
                notetypes.updateDict(changed)
            }
            reviewer.displayCardAnswer()
            assertEquals(null, marker(), "a customized presentation cannot consume the question position")
            assertFalse(actualHtml().contains("anki-review-audio"), "a customized template retains normal replay behavior")
        }

    @Test
    fun `managed vocabulary session names its unit and original deck`() =
        runTest {
            assertEquals(DefaultDeckInstaller.InstallResult.Installed, DefaultDeckInstaller(targetContext).installIfEligible(true))
            val source = withCol { decks.id("上海初中英语词汇") }
            val filtered = UnitStudyService().start(source, 1)
            val reviewer = ReviewerTest.startReviewer(this@DefaultDeckTemplateUpdaterTest)
            assertEquals(filtered, reviewer.currentCard!!.did)
            assertEquals("Unit 1", reviewer.supportActionBar?.title)
            assertEquals("上海初中英语词汇", reviewer.findViewById<android.widget.TextView>(R.id.reviewer_deck_name).text.toString())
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
