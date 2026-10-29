// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.annotation.SuppressLint
import android.graphics.Color
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type.displayCutout
import androidx.core.view.WindowInsetsCompat.Type.navigationBars
import androidx.core.view.WindowInsetsCompat.Type.statusBars
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.utils.dp
import com.ichi2.anki.reviewer.FullScreenMode
import com.ichi2.testutils.insetsOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/**
 * Screenshot tests for the legacy [Reviewer]
 *
 * The card itself is a WebView, which Robolectric renders as a blank area: a placeholder fills
 * the card container so the captures show the card's bounds. The tests cover the native chrome
 * around it (toolbar, counts bar and answer buttons)
 *
 * `./gradlew :AnkiDroid:verifyRoborazziPlayDebug -Pscreenshot --tests "com.ichi2.anki.ReviewerScreenshotTest"`
 */
class ReviewerScreenshotTest : ScreenshotTest() {
    // rendering a card requires a media folder
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    /** translucent black, marking where a system bar or camera cutout sits over the content */
    private val overlayColor = Color.argb(0x80, 0x00, 0x00, 0x00)

    @Test
    fun question() =
        withReviewer { reviewer ->
            reviewer.simulateNavigationBar()
            captureScreen("question")
        }

    @Test
    fun answer() =
        withReviewer { reviewer ->
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            reviewer.simulateNavigationBar()
            captureScreen("answer")
        }

    @Test
    fun answerButtonsAtTop() {
        targetContext.sharedPrefs().edit { putString("answerButtonPosition", "top") }
        withReviewer { reviewer ->
            reviewer.simulateNavigationBar()
            captureScreen("answer_buttons_top")
        }
    }

    /**
     * Buttons at the top in landscape: should be full width
     */
    @Test
    fun landscapeAnswerButtonsAtTop() {
        RuntimeEnvironment.setQualifiers("+land")
        targetContext.sharedPrefs().edit { putString("answerButtonPosition", "top") }
        withReviewer { reviewer ->
            reviewer.simulateSideNavigationBar()
            captureScreen("landscape_answer_buttons_top")
        }
    }

    /**
     * Landscape with 3-button navigation: the navigation bar is a side inset and the camera
     * cutout is on the opposite side.
     */
    @Test
    fun landscape() {
        RuntimeEnvironment.setQualifiers("+land")
        withReviewer { reviewer ->
            reviewer.simulateSideNavigationBar()
            captureScreen("landscape")
        }
    }

    /** 'Hide the system bars', immersive mode active: only the camera cutout insets the content */
    @Test
    fun fullscreenBarsHidden() {
        setFullscreenMode(FullScreenMode.BUTTONS_ONLY)
        withReviewer { reviewer ->
            reviewer.simulateHiddenBarsWithCutout()
            captureScreen("fullscreen_bars_hidden")
        }
    }

    /**
     * 'Hide the system bars' in landscape with a camera notch: the cutout is a side inset.
     * The counts bar and the answer area clear it the same way: content inset, with their
     * backgrounds spanning the full width.
     */
    @Test
    fun fullscreenLandscape() {
        setFullscreenMode(FullScreenMode.BUTTONS_ONLY)
        RuntimeEnvironment.setQualifiers("+land")
        withReviewer { reviewer ->
            reviewer.simulateHiddenBarsWithSideCutout()
            captureScreen("fullscreen_landscape")
        }
    }

    /** 'Hide the system bars', after the user swipes the bars back into view */
    @Test
    fun fullscreenBarsRevealed() {
        setFullscreenMode(FullScreenMode.BUTTONS_ONLY)
        withReviewer { reviewer ->
            reviewer.simulateRevealedSystemBars()
            captureScreen("fullscreen_bars_revealed")
        }
    }

    /** #14201: 'Hide the system bars' with the answer buttons at the top */
    @Test
    fun fullscreenAnswerButtonsAtTop() {
        setFullscreenMode(FullScreenMode.BUTTONS_ONLY)
        targetContext.sharedPrefs().edit { putString("answerButtonPosition", "top") }
        withReviewer { reviewer ->
            reviewer.simulateHiddenBarsWithCutout()
            captureScreen("fullscreen_answer_buttons_top")
        }
    }

    /** 'Hide the system bars and answer buttons', after the user swipes the bars into view */
    @Test
    fun fullscreenAllGoneBarsRevealed() {
        setFullscreenMode(FullScreenMode.FULLSCREEN_ALL_GONE)
        withReviewer { reviewer ->
            reviewer.simulateRevealedSystemBars()
            captureScreen("fullscreen_all_gone_bars_revealed")
        }
    }

    @Test
    fun controlsWithoutAnimations() {
        Settings.Global.putFloat(targetContext.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        withReviewer { reviewer ->
            val flip = reviewer.findViewById<View>(R.id.flashcard_layout_flip)
            flip.isPressed = true
            captureScreen("flip_held_without_animations")
            flip.isPressed = false
            flip.isFocusableInTouchMode = true
            flip.requestFocus()
            captureScreen("flip_focused_without_animations")
            flip.clearFocus()
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            val ratings =
                listOf(
                    R.id.flashcard_layout_ease1,
                    R.id.flashcard_layout_ease2,
                    R.id.flashcard_layout_ease3,
                    R.id.flashcard_layout_ease4,
                ).map {
                    reviewer.findViewById<View>(it)
                }
            ratings.forEach { it.isPressed = true }
            captureScreen("ratings_held_without_animations")
            ratings.forEach { it.isPressed = false }
            ratings.first().isFocusableInTouchMode = true
            ratings.first().requestFocus()
            captureScreen("rating_focused_without_animations")
        }
    }

    @Test
    fun narrowLargeQueueCounts() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        withReviewer { reviewer ->
            for ((id, count) in listOf(R.id.new_number to "123", R.id.learn_number to "456", R.id.review_number to "???")) {
                reviewer.findViewById<TextView>(id).text = count
            }
            advanceRobolectricLooper()
            captureScreen("narrow_large_queue_counts")
        }
    }

    @Test
    fun narrowLargeActualAnswers() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        withReviewer { reviewer ->
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            captureScreen("narrow_large_actual_answers")
        }
    }

    private fun setFullscreenMode(mode: FullScreenMode) = FullScreenMode.setPreference(targetContext.sharedPrefs(), mode)

    private fun withReviewer(block: (Reviewer) -> Unit) {
        addBasicNote("Hello", "World")
        val reviewer = ReviewerTest.startReviewer(this)
        advanceRobolectricLooper()
        reviewer.showCardPlaceholder()
        block(reviewer)
    }

    /**
     * Robolectric renders the card's WebView as a blank area: fill the card container with a
     * labelled placeholder, so the captures show the card's bounds.
     */
    private fun Reviewer.showCardPlaceholder() {
        findViewById<FrameLayout>(R.id.flashcard).addView(
            TextView(this).apply {
                text = "WebView (not rendered)"
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(
                    com.ichi2.anki.reviewer
                        .ReviewerAppearance(this@showCardPlaceholder)
                        .text,
                )
            },
        )
    }

    /**
     * Robolectric reports zero system-bar insets by default. Inject realistic ones so the app's
     * edge-to-edge layout responds as it would on a real device, and overlay a translucent band
     * where the nav bar would sit to see if content is drawn underneath it.
     */
    private fun Reviewer.simulateNavigationBar() {
        val navBarHeight = 48.dp
        val insets =
            with(targetContext) {
                WindowInsetsCompat
                    .Builder()
                    .setInsets(statusBars(), insetsOf(top = 24.dp))
                    .setInsets(navigationBars(), insetsOf(bottom = navBarHeight))
                    .build()
            }
        ViewCompat.dispatchApplyWindowInsets(window.decorView, insets)

        val decor = window.decorView as ViewGroup
        val navBarOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            navBarOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                navBarHeight.toPx(targetContext),
                Gravity.BOTTOM,
            ),
        )
    }

    /**
     * Immersive mode with the bars hidden: their insets are zero, but the camera cutout still
     * insets the content, and the stable insets still report the bars' regions (the status
     * bar's, and the navigation bar's gesture area). A translucent band marks where the
     * camera sits.
     */
    private fun Reviewer.simulateHiddenBarsWithCutout() {
        val cutoutHeight = 32.dp
        val insets =
            with(targetContext) {
                WindowInsetsCompat
                    .Builder()
                    .setInsets(displayCutout(), insetsOf(top = cutoutHeight))
                    .setInsetsIgnoringVisibility(displayCutout(), insetsOf(top = cutoutHeight))
                    .setInsetsIgnoringVisibility(statusBars(), insetsOf(top = 24.dp))
                    .setInsetsIgnoringVisibility(navigationBars(), insetsOf(bottom = 48.dp))
                    .setVisible(statusBars() or navigationBars(), false)
                    .build()
            }
        ViewCompat.dispatchApplyWindowInsets(window.decorView, insets)
        // let the overlaid controls finish fading out with the bars
        advanceRobolectricLooper()

        val decor = window.decorView as ViewGroup
        val cutoutOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            cutoutOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                cutoutHeight.toPx(targetContext),
                Gravity.TOP,
            ),
        )
    }

    /** As [simulateHiddenBarsWithCutout], but landscape: the camera notch is a side inset. */
    private fun Reviewer.simulateHiddenBarsWithSideCutout() {
        val cutoutWidth = 32.dp
        val insets =
            with(targetContext) {
                WindowInsetsCompat
                    .Builder()
                    .setInsets(displayCutout(), insetsOf(left = cutoutWidth))
                    .setInsetsIgnoringVisibility(displayCutout(), insetsOf(left = cutoutWidth))
                    .setInsetsIgnoringVisibility(statusBars(), insetsOf(top = 24.dp))
                    .setInsetsIgnoringVisibility(navigationBars(), insetsOf(bottom = 48.dp))
                    .setVisible(statusBars() or navigationBars(), false)
                    .build()
            }
        ViewCompat.dispatchApplyWindowInsets(window.decorView, insets)
        // let the overlaid controls finish fading out with the bars
        advanceRobolectricLooper()

        val decor = window.decorView as ViewGroup
        val cutoutOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            cutoutOverlay,
            FrameLayout.LayoutParams(
                cutoutWidth.toPx(targetContext),
                FrameLayout.LayoutParams.MATCH_PARENT,
                @SuppressLint("RtlHardcoded")
                Gravity.LEFT,
            ),
        )
    }

    /**
     * Immersive mode after the user swipes the system bars back into view: they overlay the
     * content. Translucent bands mark the status and navigation bars.
     */
    private fun Reviewer.simulateRevealedSystemBars() {
        val statusBarHeight = 24.dp
        val navBarHeight = 48.dp
        val insets =
            with(targetContext) {
                WindowInsetsCompat
                    .Builder()
                    .setInsets(statusBars(), insetsOf(top = statusBarHeight))
                    .setInsetsIgnoringVisibility(statusBars(), insetsOf(top = statusBarHeight))
                    .setInsets(navigationBars(), insetsOf(bottom = navBarHeight))
                    .setInsetsIgnoringVisibility(navigationBars(), insetsOf(bottom = navBarHeight))
                    .setVisible(statusBars() or navigationBars(), true)
                    .build()
            }
        ViewCompat.dispatchApplyWindowInsets(window.decorView, insets)
        // let the overlaid controls finish fading in with the bars
        advanceRobolectricLooper()

        val decor = window.decorView as ViewGroup
        val statusBarOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            statusBarOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                statusBarHeight.toPx(targetContext),
                Gravity.TOP,
            ),
        )
        val navBarOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            navBarOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                navBarHeight.toPx(targetContext),
                Gravity.BOTTOM,
            ),
        )
    }

    /**
     * As [simulateNavigationBar], but for landscape with 3-button navigation: the navigation bar
     * is a side inset, with the camera cutout on the opposite side.
     */
    private fun Reviewer.simulateSideNavigationBar() {
        val navBarWidth = 48.dp
        val insets =
            with(targetContext) {
                WindowInsetsCompat
                    .Builder()
                    .setInsets(statusBars(), insetsOf(top = 24.dp))
                    .setInsets(navigationBars(), insetsOf(right = navBarWidth))
                    .setInsets(displayCutout(), insetsOf(left = 32.dp))
                    .build()
            }
        ViewCompat.dispatchApplyWindowInsets(window.decorView, insets)

        val decor = window.decorView as ViewGroup
        val navBarOverlay =
            View(this).apply {
                setBackgroundColor(overlayColor)
            }
        decor.addView(
            navBarOverlay,
            FrameLayout.LayoutParams(
                navBarWidth.toPx(targetContext),
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.END,
            ),
        )
    }
}
