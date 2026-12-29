package io.github.coder7657.epihealth

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** "Delete my choices" says that everything saved on this phone is cleared, whichever page saved it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class DeleteEverythingTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = app.getSharedPreferences("choices", Context.MODE_PRIVATE)
    private val tipStore = app.getSharedPreferences("tips", Context.MODE_PRIVATE)
    private val choices = Choices(settings, TipChoices(tipStore))
    private val tools = DayTools(choices = choices)
    private val storage = SyncStorage(app)
    private val saved
        get() =
            app.noBackupFilesDir
                .listFiles()
                .orEmpty()
                .map(File::getName)
                .toSet()

    private val server =
        object : SyncServer {
            override suspend fun create(choices: SyncChoices) = SyncReply.Failure.OFFLINE

            override suspend fun read(code: SyncCode) = SyncReply.Failure.OFFLINE

            override suspend fun update(
                code: SyncCode,
                version: Long,
                choices: SyncChoices,
            ) = SyncReply.Failure.OFFLINE

            override suspend fun delete(code: SyncCode) = SyncReply.Failure.OFFLINE
        }

    private fun startSharing() {
        storage.write(SyncLink(SyncCode.read("ABCD-EFGH-JKMN-PQRS-TUVW-XY23")!!, madeHere = true))
        tools.sync = ChoiceSync(choices, storage, server, CoroutineScope(Dispatchers.Unconfined))
        assertTrue(tools.sync!!.isLinked)
    }

    private fun startAlerts() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        val alerts = DangerAlerts(app)
        assertTrue(alerts.start())
        alerts.saw(Fix.of(23.04, 72.56, 5.0, SystemClock.elapsedRealtime())!!, Access.PRECISE)
    }

    private fun deleteAll() {
        tools.open(Page.SETTINGS)
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        compose.onNodeWithText("Delete my choices").performScrollTo().performClick()
        compose
            .onAllNodesWithText("Delete")
            .onLast()
            .performScrollTo()
            .performClick()
        compose.onNodeWithText("Nothing is saved on this phone").performScrollTo().assertExists()
    }

    @Test
    fun `settings, tips, the sharing code, alerts and their place all go`() {
        choices.chooseClicks(false)
        choices.tips.choose(Group.PREGNANT, true)
        startSharing()
        startAlerts()
        assertEquals(setOf("shared-choices", "alert-place"), saved)
        deleteAll()
        assertTrue(settings.all.isEmpty())
        assertTrue(tipStore.all.isEmpty())
        assertTrue(app.getSharedPreferences("danger", Context.MODE_PRIVATE).all.isEmpty())
        assertEquals(emptySet<String>(), saved)
        assertFalse(tools.sync!!.isLinked)
    }

    @Test
    fun `alerts alone can be deleted too`() {
        startAlerts()
        deleteAll()
        assertEquals(emptySet<String>(), saved)
    }

    @Test
    fun `choices from the other device leave the tips of this phone alone`() {
        choices.tips.choose(Group.OLDER, true)
        choices.applySync(SyncChoices(read = true, picture = false, clicks = false))
        assertEquals(setOf(Group.OLDER), choices.tips.chosen)
        assertEquals(setOf("read_aloud", "show_picture", "dial_clicks"), settings.all.keys)
    }
}
