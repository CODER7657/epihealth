package io.github.coder7657.epihealth

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.TRUST_FIX_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DangerAlertsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val store = app.getSharedPreferences("danger", Context.MODE_PRIVATE)
    private val alerts = DangerAlerts(app)
    private val here = Fix.of(23.04, 72.56, 5.0, 0)!!
    private val sample = AnswerReader.zones(Answers.ZONES)
    private var online = true
    private var list: String? = Answers.ZONES
    private var index = 92
    private var weather = 0
    private val server =
        object : Server {
            override suspend fun city() = if (online) AnswerReader.city(Answers.CITY) else null

            override suspend fun zones() = if (online) list?.let(AnswerReader::zones) else null

            override suspend fun conditions(area: Area) =
                if (online) {
                    weather++
                    assertEquals(Area(230, 726), area)
                    AnswerReader.conditions(Answers.CALM.replace("92", index.toString()), area)
                        .copy(serverNow = sample.serverNow)
                } else {
                    null
                }
        }

    private fun runCheck(
        current: DangerAlerts = alerts,
        at: Long = 0,
    ) = runBlocking {
        current.check(server, here) { at }
    }

    private fun enable() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        assertTrue(alerts.start())
    }

    @Test
    fun offUntilChosenAndNoPostAfterRefusalOrRemoval() {
        assertFalse(alerts.enabled)
        assertTrue(jobs.allPendingJobs.none { it.service.className == DangerJob::class.java.name })
        assertFalse(runCheck())
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        assertTrue(alerts.start())
        assertFalse(runCheck())
        assertEquals(0, weather)
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        assertFalse(runCheck())
        assertEquals(1, notices.activeNotifications.size)
        notices.cancelAll()
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        index = 350
        assertFalse(runCheck())
        assertEquals(1, weather)
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun persistedJobAndHistorySurviveRestartAndDismissal() {
        enable()
        val job = jobs.allPendingJobs.single { it.service.className == DangerJob::class.java.name }
        assertTrue(job.isPeriodic && job.isPersisted)
        assertNotNull(job.requiredNetwork)
        assertFalse(runCheck())
        val notice = notices.activeNotifications.single().notification
        assertNotNull(notice.contentIntent)
        val words = notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(words, words.contains("Drink sufficient water") && words.contains("Health Ministry"))
        notices.cancelAll()
        val restarted = DangerAlerts(app)
        assertTrue(restarted.enabled)
        assertFalse(runCheck(restarted))
        assertTrue(notices.activeNotifications.isEmpty())
        store.edit { putString("memory", "broken") }
        assertFalse(runCheck(restarted))
        assertEquals(1, notices.activeNotifications.size)
    }

    @Test
    fun offlineRetriesAndFailedListStillLetsAirThroughWithoutRemovingTheZone() {
        enable()
        assertFalse(runCheck())
        online = false
        assertTrue(runCheck())
        assertEquals(1, notices.activeNotifications.size)
        online = true
        list = null
        index = 350
        assertTrue(runCheck())
        assertEquals(2, notices.activeNotifications.size)
        list = Answers.NO_ZONES
        assertFalse(runCheck())
        val remaining = notices.activeNotifications.single().notification
        assertEquals("Dangerous air", remaining.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun interruptedSaveReplacesTheSameNoticeAndAnOldPlaceStillAllowsWithdrawal() {
        enable()
        assertFalse(runCheck())
        val tag = notices.activeNotifications.single().tag
        // The post reached Android but the last write did not reach disk.
        store.edit { remove("memory") }
        assertFalse(runCheck())
        assertEquals(tag, notices.activeNotifications.single().tag)
        list = Answers.NO_ZONES
        assertFalse(runCheck(at = TRUST_FIX_MS + 1))
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun oldPlaceCannotStartAlertsAndOffClearsEverything() {
        enable()
        assertFalse(runCheck(at = TRUST_FIX_MS + 1))
        assertTrue(notices.activeNotifications.isEmpty())
        assertEquals(0, weather)
        assertFalse(runCheck())
        assertEquals(1, notices.activeNotifications.size)
        alerts.stop()
        assertTrue(store.all.isEmpty())
        assertTrue(notices.activeNotifications.isEmpty())
        assertTrue(jobs.allPendingJobs.none { it.service.className == DangerJob::class.java.name })
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }
}
