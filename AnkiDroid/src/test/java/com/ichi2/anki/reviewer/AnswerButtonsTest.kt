// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.reviewer

import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.R
import com.ichi2.anki.ReviewerTest
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardviewer.ViewerCommand
import com.ichi2.anki.reviewer.AnswerButtons.AGAIN
import com.ichi2.anki.reviewer.AnswerButtons.EASY
import com.ichi2.anki.reviewer.AnswerButtons.GOOD
import com.ichi2.anki.reviewer.AnswerButtons.HARD
import org.hamcrest.CoreMatchers.equalTo
import org.hamcrest.MatcherAssert.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
class AnswerButtonsTest : RobolectricTest() {
    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `decorated controls still submit their actual ratings`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        val ids = listOf(R.id.flashcard_layout_ease1, R.id.flashcard_layout_ease2, R.id.flashcard_layout_ease3, R.id.flashcard_layout_ease4)
        repeat(5) { addBasicNote("Question $it", "Answer $it") }
        val reviewer = ReviewerTest.startReviewer(this)
        for ((index, id) in ids.withIndex()) {
            reviewer.displayCardAnswer()
            advanceRobolectricLooper()
            reviewer.findViewById<View>(id).performClick()
            advanceRobolectricLooper()
            assertThat(col.db.queryLongScalar("select ease from revlog order by id desc limit 1"), equalTo((index + 1).toLong()))
        }
    }

    @Test
    fun checkButtons() {
        assertThat(AGAIN.toViewerCommand(), equalTo(ViewerCommand.ANSWER_AGAIN))
        assertThat(HARD.toViewerCommand(), equalTo(ViewerCommand.ANSWER_HARD))
        assertThat(GOOD.toViewerCommand(), equalTo(ViewerCommand.ANSWER_GOOD))
        assertThat(EASY.toViewerCommand(), equalTo(ViewerCommand.ANSWER_EASY))
    }
}
