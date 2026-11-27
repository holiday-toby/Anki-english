// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.unitstudy

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.drawToBitmap
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.Reviewer
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.settings.PrefsRepository
import com.ichi2.anki.settings.enums.AppTheme
import com.ichi2.anki.settings.enums.DayTheme
import com.ichi2.anki.settings.enums.NightTheme
import com.ichi2.anki.ui.botanical.BotanicalTheme
import com.ichi2.themes.Themes
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class UnitStudyActivityTest : RobolectricTest() {
    @Test
    fun `dismissed committed selector refreshes the path and preserves its draft`() =
        runTest {
            val source = source(3)
            UnitStudyService().start(source, 1)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val path = controller.get()
            path.model.select(3)
            path.findViewById<View>(R.id.unit_path_choose).performClick()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val sheet =
                path.supportFragmentManager.fragments
                    .filterIsInstance<UnitStudyDialog>()
                    .single()
            sheet.viewModel.select(2)
            withBlockedCollectionQueue { release ->
                sheet.viewModel.startInScope()
                advanceUntilIdle()
                assertTrue(sheet.viewModel.ui.value.busy)
                sheet.dismissNow()
                assertEquals(
                    1,
                    path.model.ui.value.data
                        ?.activeSession
                        ?.unitNumber,
                )
                release()
                withCol { Unit }
                advanceRobolectricLooperUntil(lazyMessage = { "path still displays the previous session" }) {
                    advanceUntilIdle()
                    path.model.ui.value.data
                        ?.activeSession
                        ?.unitNumber == 2
                }
            }
            assertEquals(3, path.model.selectedUnit)
            assertNull(shadowOf(path).nextStartedActivityForResult)
        }

    @Test
    fun `path nodes expose named selection buttons and activation only changes the draft`() =
        runTest {
            val source = source(2)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val path = controller.get()
            val list = path.findViewById<UnitStudyList>(R.id.unit_path_list)

            fun node(number: Int): View {
                list.layoutAt(360, 600)
                return assertNotNull(list.findViewHolderForItemId(number.toLong())).itemView
            }

            fun checkNode(
                number: Int,
                selected: Boolean,
                enabled: Boolean,
            ) {
                val info = node(number).createAccessibilityNodeInfo()
                assertEquals(Button::class.java.name, info.className)
                assertEquals(path.getString(R.string.unit_study_unit, number), info.contentDescription)
                assertEquals(selected, info.isSelected)
                assertEquals(enabled, info.isEnabled)
                assertTrue(info.isClickable)
            }
            checkNode(1, true, true)
            checkNode(2, false, true)
            assertTrue(node(2).performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null))
            advanceUntilIdle()
            checkNode(2, true, true)
            assertNull(UnitStudyService().load(source).activeSession)
            assertNull(shadowOf(path).nextStartedActivityForResult)
            list.render(
                path.model.ui.value
                    .copy(busy = true),
            )
            checkNode(2, true, false)
        }

    @Test
    fun `path draft survives recreation and an actual reviewer return permits another explicit start`() =
        runTest {
            val source = source(10)
            val service = UnitStudyService()
            service.start(source, 2)
            val before = service.load(source)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            val original = controller.get()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val list = original.findViewById<RecyclerView>(R.id.unit_path_list)
            list.layoutAt(360, 600)
            list.scrollToPosition(9)
            list.layoutAt(360, 600)
            assertNotNull(list.findViewHolderForItemId(10)).itemView.performClick()
            assertEquals(10, original.model.selectedUnit)
            assertEquals(before.activeSession, service.load(source).activeSession)

            controller.configurationChange(
                Configuration(original.resources.configuration).apply {
                    orientation =
                        Configuration.ORIENTATION_LANDSCAPE
                },
            )
            val path = controller.get()
            assertNotSame(original, path)
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertEquals(10, path.model.selectedUnit)
            val start = path.findViewById<View>(R.id.unit_path_start)
            start.performClick()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val shadow = shadowOf(path)
            val launch = assertNotNull(shadow.nextStartedActivityForResult)
            assertEquals(Reviewer::class.java.name, launch.intent.component?.className)
            assertEquals(10, service.load(source).activeSession?.unitNumber)
            controller
                .pause()
                .stop()
                .start()
                .resume()
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertNull(shadow.nextStartedActivityForResult)
            assertFalse(start.isEnabled)
            path.activityResultRegistry.dispatchResult(launch.requestCode, Activity.RESULT_CANCELED, null)
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertTrue(start.isEnabled)
            assertNull(shadow.nextStartedActivityForResult)
            start.performClick()
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertEquals(Reviewer::class.java.name, assertNotNull(shadow.nextStartedActivityForResult).intent.component?.className)
            assertNull(shadow.nextStartedActivityForResult)
        }

    @Test
    fun `rotation while validating the reviewer return permits exactly one more explicit launch`() =
        runTest {
            val source = source(2)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val original = controller.get()
            original.findViewById<View>(R.id.unit_path_start).performClick()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val request = assertNotNull(shadowOf(original).nextStartedActivityForResult)
            withBlockedCollectionQueue { release ->
                original.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null)
                advanceUntilIdle()
                controller.configurationChange(
                    Configuration(original.resources.configuration).apply {
                        orientation =
                            Configuration.ORIENTATION_LANDSCAPE
                    },
                )
                val restored = controller.get()
                assertNotSame(original, restored)
                release()
                withCol { Unit }
                val start = restored.findViewById<View>(R.id.unit_path_start)
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    start.isEnabled && !restored.model.ui.value.loading && !restored.model.ui.value.awaitingReturn
                }
                assertNull(shadowOf(restored).nextStartedActivityForResult)
                start.performClick()
                start.performClick()
                advanceRobolectricLooperUntil {
                    advanceUntilIdle()
                    restored.model.ui.value.awaitingReturn
                }
                assertEquals(
                    Reviewer::class.java.name,
                    assertNotNull(shadowOf(restored).nextStartedActivityForResult).intent.component?.className,
                )
                assertNull(shadowOf(restored).nextStartedActivityForResult)
            }
        }

    @Test
    fun `two immediate activations open one selector draft`() =
        runTest {
            val source = source(2)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val host = controller.get()
            val trigger = host.findViewById<View>(R.id.unit_path_choose)
            trigger.performClick()
            trigger.performClick()
            host.supportFragmentManager.executePendingTransactions()
            assertEquals(
                1,
                host.supportFragmentManager.fragments
                    .filterIsInstance<UnitStudyDialog>()
                    .size,
            )
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w640dp-h280dp-land-mdpi")
    fun `short full window keeps path action inside system insets at double font`() = verifyShortPath(started = false, english = false)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-rUS-w320dp-h280dp-land-mdpi")
    fun `short English path displays the whole Start studying label at double font`() = verifyShortPath(started = false, english = true)

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-rUS-w320dp-h280dp-land-mdpi")
    fun `short English path displays the whole Continue studying label at double font`() = verifyShortPath(started = true, english = true)

    private fun verifyShortPath(
        started: Boolean,
        english: Boolean,
    ) = runTest {
        RuntimeEnvironment.setFontScale(2f)
        try {
            val source = source(4)
            if (started) UnitStudyService().start(source, 1)
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val host = controller.get()
            val root = host.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            val safe = Insets.of(16, 24, 16, 24)
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), safe).build()
            val widths = if (english) listOf(320) else listOf(640, 320)
            for (width in widths) {
                ViewCompat.dispatchApplyWindowInsets(root, insets)
                root.layoutAt(width, 280)
                assertEquals(host.px(24), root.paddingBottom)
                val button = root.findViewById<TextView>(R.id.unit_path_start)
                if (english) assertEquals(if (started) "Continue studying" else "Start studying", button.text.toString())
                assertFullLabelFits(button)
                val visible = Rect()
                assertTrue(button.getLocalVisibleRect(visible))
                assertEquals(button.height, visible.height(), "Start button is clipped in the full window")
                assertTrue(button.height >= host.px(56))
                val bounds = Rect(0, 0, button.width, button.height)
                root.offsetDescendantRectToMyCoords(button, bounds)
                assertTrue(
                    Rect(
                        root.paddingLeft,
                        root.paddingTop,
                        root.width - root.paddingRight,
                        root.height - root.paddingBottom,
                    ).contains(bounds),
                )
                val list = root.findViewById<View>(R.id.unit_path_list)
                assertTrue(list.height >= host.px(48), "The path list measured ${list.height}px at width ${width}dp")

                val filename =
                    when {
                        english && started -> "unit-path-english-continue-short-200"
                        english -> "unit-path-english-start-short-200"
                        width == 640 -> "unit-path-short-200"
                        else -> "unit-path-short-narrow-200"
                    }
                capture(root, filename)
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test
    fun `fresh path restores the last draft for this source without starting a session`() =
        runTest {
            val source = source(3)

            fun open() = Robolectric.buildActivity(UnitStudyActivity::class.java, UnitStudyActivity.intent(targetContext, source)).setup()
            val first = open()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val list = first.get().findViewById<RecyclerView>(R.id.unit_path_list)
            list.layoutAt(360, 600)
            assertNotNull(list.findViewHolderForItemId(3)).itemView.performClick()
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertEquals(3, first.get().model.selectedUnit)
            first.pause().stop().destroy()
            val second = open()
            saveControllerForCleanup(second)
            advanceUntilIdle()
            advanceRobolectricLooper()
            assertEquals(3, second.get().model.selectedUnit)
            assertNull(UnitStudyService().load(source).activeSession)
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w360dp-h740dp-mdpi")
    fun `native path and sheet keep measured controls visible in portrait and landscape`() =
        runTest {
            val source = source(30)
            for (dueNumber in listOf(2, 8, 19)) {
                col.sched.reschedCards(col.findCards("did:$source tag:Unit::$dueNumber"), 0, 0)
            }
            val controller =
                Robolectric
                    .buildActivity(
                        UnitStudyActivity::class.java,
                        UnitStudyActivity.intent(targetContext, source),
                    ).setup()
            saveControllerForCleanup(controller)
            advanceUntilIdle()
            advanceRobolectricLooper()
            val activity = controller.get()
            val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            root.layoutAt(360, 700)
            val path = root.findViewById<RecyclerView>(R.id.unit_path_list)
            assertNotNull(path.findViewHolderForItemId(2)).itemView.performClick()
            advanceUntilIdle()
            root.layoutAt(360, 700)
            assertEquals(2, activity.model.selectedUnit)
            val start = root.findViewById<View>(R.id.unit_path_start)
            assertVisibleInside(root, start)
            assertTrue(start.height >= activity.px(56))
            capture(root, "unit-path")
            root.findViewById<View>(R.id.unit_path_choose).performClick()
            activity.supportFragmentManager.executePendingTransactions()
            advanceUntilIdle()
            advanceRobolectricLooper()
            val sheet =
                activity.supportFragmentManager.fragments
                    .filterIsInstance<UnitStudyDialog>()
                    .single()
            val content = sheet.requireDialog().findViewById<ViewGroup>(R.id.unit_path_sheet_body)!!
            val grid = content.findViewById<RecyclerView>(R.id.unit_path_list)
            val action = content.findViewById<View>(R.id.unit_path_start)
            content.layoutAt(360, 620)
            assertEquals(5, (grid.layoutManager as GridLayoutManager).spanCount)
            assertEquals(2, sheet.viewModel.selectedUnit)
            capture(content, "unit-selector")
            for ((width, height) in listOf(360 to 620, 640 to 282)) {
                content.layoutAt(width, height)
                assertVisibleInside(content, action)
                assertVisibleInside(content, grid)
                assertTrue(grid.height >= activity.px(48))
                assertTrue(action.height >= activity.px(56))
                val cell = assertNotNull(grid.findViewHolderForItemId(2))
                val button = (cell.itemView as ViewGroup).children.filterIsInstance<TextView>().single()
                assertTrue(button.width >= activity.px(48))
                assertTrue(button.height >= activity.px(48))
                assertTrue(button.layout.getEllipsisCount(0) == 0)
            }
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-mdpi")
    fun `night enlarged path keeps action and unit labels reachable`() =
        runTest {
            RuntimeEnvironment.setFontScale(2f)
            PrefsRepository(targetContext).apply {
                appTheme = AppTheme.NIGHT
                nightTheme = NightTheme.DARK
            }
            try {
                val source = source(12)
                val controller =
                    Robolectric
                        .buildActivity(
                            UnitStudyActivity::class.java,
                            UnitStudyActivity.intent(targetContext, source),
                        ).setup()
                saveControllerForCleanup(controller)
                advanceUntilIdle()
                advanceRobolectricLooper()
                val activity = controller.get()
                assertTrue(BotanicalTheme.colors(activity).night)
                val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
                root.layoutAt(320, 620)
                assertVisibleInside(root, root.findViewById(R.id.unit_path_start))
                val path = root.findViewById<RecyclerView>(R.id.unit_path_list)
                val node = assertNotNull(path.findViewHolderForItemId(1)).itemView as ViewGroup
                assertTrue(node.getChildAt(0).left >= activity.px(16))
                val label = node.children.filterIsInstance<TextView>().single()
                assertEquals(label.text.length, label.layout.getLineEnd(label.layout.lineCount - 1))
                capture(root, "unit-path-night-200")
                UnitStudyService().start(source, 1)
                root.findViewById<View>(R.id.unit_path_choose).performClick()
                activity.supportFragmentManager.executePendingTransactions()
                advanceUntilIdle()
                advanceRobolectricLooper()
                val sheet =
                    activity.supportFragmentManager.fragments
                        .filterIsInstance<UnitStudyDialog>()
                        .single()
                sheet.viewModel.select(2)
                advanceUntilIdle()
                val content = sheet.requireDialog().findViewById<ViewGroup>(R.id.unit_path_sheet_body)!!
                content.layoutAt(280, 500)
                val action = content.findViewById<View>(R.id.unit_path_start)
                val grid = content.findViewById<RecyclerView>(R.id.unit_path_list)
                assertVisibleInside(content, action)
                assertVisibleInside(content, grid)
                assertTrue(action.isEnabled && action.height >= activity.px(56))
                assertTrue(grid.height >= activity.px(48))
                val footer = action.parent as ViewGroup
                val scroll = footer.children.filterIsInstance<ScrollView>().single()
                assertTrue(scroll.height > 0)
                // Measure the final position after a scroll, independently of Robolectric animation time.
                scroll.scrollTo(0, scroll.getChildAt(0).height)
                assertTrue(scroll.scrollY > 0)
                val finish =
                    ArrayList<View>()
                        .apply {
                            footer.findViewsWithText(this, activity.getString(R.string.unit_study_finish), View.FIND_VIEWS_WITH_TEXT)
                        }.single()
                assertVisibleInside(content, finish)
                assertNotNull(
                    sheet.viewModel.ui.value.data
                        ?.activeSession,
                )
            } finally {
                RuntimeEnvironment.setFontScale(1f)
            }
        }

    @Test
    fun `night and e ink use the app themes even with daytime resources`() {
        val previous = Themes.currentTheme
        try {
            Themes.currentTheme = NightTheme.entries.first()
            assertTrue(BotanicalTheme.colors(targetContext).night)
            Themes.currentTheme = DayTheme.EINK
            val ink = BotanicalTheme.colors(targetContext)
            assertTrue(ink.eink)
            assertEquals(android.graphics.Color.TRANSPARENT, ink.ink)
            assertEquals(android.graphics.Color.WHITE, ink.page)
        } finally {
            Themes.currentTheme = previous
        }
    }

    private fun View.layoutAt(
        width: Int,
        height: Int,
    ) {
        measure(
            View.MeasureSpec.makeMeasureSpec(context.px(width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(context.px(height), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun assertFullLabelFits(button: TextView) {
        assertEquals(2f, button.resources.configuration.fontScale)
        val expectedSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, button.resources.displayMetrics)
        assertEquals(expectedSize, button.textSize, .1f)
        val node = button.createAccessibilityNodeInfo()
        assertEquals(button.text.toString(), (node.contentDescription ?: node.text).toString())
        val layout = assertNotNull(button.layout)
        val last = layout.lineCount - 1
        val available = button.height - button.compoundPaddingTop - button.compoundPaddingBottom
        assertEquals(button.text.length, layout.getLineEnd(last))
        for (line in 0..last) {
            assertEquals(0, layout.getEllipsisCount(line))
            assertTrue(layout.getLineWidth(line) <= layout.width, "Line ${line + 1} overflows its content width")
        }
        assertTrue(
            layout.getLineBottom(last) <= available,
            "${button.text}: ${layout.lineCount} lines end at ${layout.getLineBottom(last)}px in ${available}px of content height",
        )
    }

    private fun assertVisibleInside(
        root: ViewGroup,
        view: View,
    ) {
        val bounds = Rect(0, 0, view.width, view.height)
        root.offsetDescendantRectToMyCoords(view, bounds)
        assertTrue(Rect(0, 0, root.width, root.height).contains(bounds), "Control bounds $bounds in ${root.width} x ${root.height}")
    }

    private fun capture(
        view: View,
        name: String,
    ) {
        val folder = System.getenv("BOTANICAL_PREVIEW_DIR")?.let(::File) ?: return
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { view.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun source(units: Int): Long {
        val deck = addDeck("上海初中英语词汇")
        val type = addStandardNoteType("Unit path fixture", arrayOf("Front", "Back"), "{{Front}}", "{{Back}}")
        for (number in 1..units) {
            val note = addNoteUsingNoteTypeName(type, "word $number", "meaning $number")
            note.tags.add("Unit::$number")
            col.updateNote(note)
            col.setDeck(listOf(note.firstCard().id), deck)
        }
        return deck
    }
}
