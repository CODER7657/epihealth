package io.github.coder7657.epihealth

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class DangerSettingTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val tools = DayTools()

    private fun show() {
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        tools.open(Page.SETTINGS)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
    }

    @Test
    fun aQuietLineAsksToOpenTheAppOnlyWhileAlertsAreOnWithoutAPlace() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        show()
        compose.onNodeWithText("Alerts have no place to check.", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Danger alerts").performScrollTo().performClick()
        compose.onNodeWithText("Alerts have no place to check.", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theNotePromisesOnlyWhatHappensToThePlace() {
        show()
        val words = "If you no longer allow location, it’s deleted the next time EpiHealth opens or checks."
        compose.onNodeWithText(words, substring = true).assertExists()
    }

    @Test
    fun noLineWhenAPlaceIsSaved() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        val alerts = DangerAlerts(app)
        assertTrue(alerts.start())
        val now = SystemClock.elapsedRealtime()
        alerts.saw(Fix.of(23.04, 72.56, 5.0, now)!!, Access.PRECISE)
        assertNotNull(alerts.savedPlace())
        show()
        compose.onNodeWithText("Alerts have no place to check.", substring = true).assertDoesNotExist()
    }

    @Test
    fun offByDefaultAndCanBeSwitchedOffAgain() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        show()
        val row = compose.onNodeWithText("Danger alerts").performScrollTo()
        row.assertIsOff().performClick().assertIsOn()
        assertTrue(DangerAlerts(app).enabled)
        row.performClick().assertIsOff()
    }

    @Test
    fun aFailedSwitchOffIsSaid() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        assertTrue(DangerAlerts(app).start())
        val folder = File(app.dataDir, "shared_prefs")
        // Folders with something in them can be neither written nor deleted as a file.
        for (name in listOf("danger.xml", "danger.xml.bak")) {
            File(folder, name).delete()
            assertTrue(File(folder, "$name/full").mkdirs())
        }
        show()
        compose
            .onNodeWithText("Danger alerts")
            .performScrollTo()
            .performClick()
            .assertIsOff()
        compose
            .onNodeWithText(
                "Alerts are off now, but this phone couldn’t save that.",
                substring = true,
            ).assertExists()
    }

    @Test
    fun blockedNotificationsExplainHowToChangeThemAndDeleteClearsHistory() {
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        assertTrue(DangerAlerts(app).start())
        val store = app.getSharedPreferences("danger", Context.MODE_PRIVATE)
        store.edit { putString("memory", "damaged") }
        show()
        compose.onNodeWithText("Danger alerts").assertIsOn()
        compose.onNodeWithText("This phone won’t show alerts.", substring = true).assertExists()
        compose.onNodeWithText("Open app settings").performScrollTo().assertExists()
        compose.onNodeWithText("Delete my choices").performScrollTo().performClick()
        compose
            .onAllNodesWithText("Delete")
            .onLast()
            .performScrollTo()
            .performClick()
        compose.onNodeWithText("Danger alerts").assertIsOff()
        assertTrue(store.all.isEmpty())
    }
}
