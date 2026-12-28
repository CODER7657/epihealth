package io.github.coder7657.epihealth

import android.content.ComponentCallbacks2
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The real start of the app, with no server and no permission. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `starts, asks for nothing by itself, and survives a rotation`() {
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Use my location").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
    }

    private fun today(): TodayModel {
        lateinit var model: TodayModel
        compose.activityRule.scenario.onActivity { model = ViewModelProvider(it)[TodayModel::class.java] }
        return model
    }

    @Test
    fun `a rotation keeps the hour, and leaving the app goes back to now`() {
        val tools = today().tools
        compose.runOnIdle { tools.dial.set(15.0) }
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertEquals(15.0, tools.dial.chosen!!, 1e-9)
        assertEquals(0, tools.reader.openings)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertNull(tools.dial.chosen)
        assertEquals(0, tools.reader.openings)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertEquals("the next opening is read aloud again", 1, tools.reader.openings)
    }

    @Test
    fun `the phone is turned under a finger, and the dial stands on an hour`() {
        val dial = today().tools.dial
        compose.runOnIdle {
            dial.follow(14.0, 23)
            dial.turn(2.4)
        }
        compose.activityRule.scenario.recreate()
        compose.runOnIdle { dial.release(CoroutineScope(Dispatchers.Main + Job().apply { cancel() }), 9.0) }
        compose.waitForIdle()
        assertFalse(dial.isMoving)
        assertEquals(0.0, dial.hour % 1, 0.0)
    }

    @Test
    fun `gives memory back when the phone asks for it`() {
        val pictures = today().pictures
        for (level in listOf(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)) {
            val before = pictures.version
            compose.activityRule.scenario.onActivity { it.onTrimMemory(level) }
            assertNotEquals(before, pictures.version)
            assertNull(pictures.nearest(0))
        }
    }

    @Test
    fun `pictures that are switched off are not loaded again on return`() {
        val (tools, pictures) = today().run { tools to pictures }
        for (isOn in listOf(false, true)) {
            compose.runOnIdle {
                pictures.aim(27.0)
                tools.choices.choosePicture(isOn)
            }
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.runOnIdle { pictures.sleep() }
            val before = pictures.version
            compose.activityRule.scenario.onActivity { }
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            if (isOn) {
                compose.waitUntil(10_000) { pictures.nearest(27) != null }
            } else {
                Thread.sleep(300)
                compose.waitForIdle()
                assertEquals(before, pictures.version)
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "night")
    fun `starts in dark mode`() {
        compose.onNodeWithContentDescription("Is it safe outside?", substring = true).assertIsDisplayed()
    }
}
