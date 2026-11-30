// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.lookup

import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LookupActivityTest : RobolectricTest() {
    @Test
    fun `search alone writes no card and the save button creates exactly one across recreation`() =
        runTest {
            val controller = Robolectric.buildActivity(LookupActivity::class.java, LookupActivity.intent(targetContext)).setup()
            saveControllerForCleanup(controller)
            val activity = controller.get()
            val query = activity.findViewById<EditText>(R.id.lookup_query)
            query.setText("play")
            val before = withCol { db.queryLongScalar("SELECT count(*) FROM cards") }
            advanceRobolectricLooperUntil {
                advanceUntilIdle()
                activity.findViewById<TextView>(R.id.lookup_save) != null
            }
            assertEquals(before, withCol { db.queryLongScalar("SELECT count(*) FROM cards") })
            val save = assertNotNull(activity.findViewById<TextView>(R.id.lookup_save))
            assertTrue(save.performClick())
            advanceRobolectricLooperUntil {
                advanceUntilIdle()
                activity.findViewById<TextView>(R.id.lookup_save)?.text == activity.getText(R.string.lookup_added)
            }
            assertEquals(before + 1, withCol { db.queryLongScalar("SELECT count(*) FROM cards") })
            assertEquals(1, withCol { findCards(LookupLibrary.SAVED_SEARCH).size })
            controller.recreate()
            val reopened = controller.get()
            advanceRobolectricLooperUntil {
                advanceUntilIdle()
                reopened.findViewById<TextView>(R.id.lookup_save)?.text == reopened.getText(R.string.lookup_added)
            }
            assertEquals("play", reopened.findViewById<EditText>(R.id.lookup_query).text.toString())
            assertEquals(before + 1, withCol { db.queryLongScalar("SELECT count(*) FROM cards") })
        }
}
