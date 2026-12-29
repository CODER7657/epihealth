package io.github.coder7657.epihealth

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.TRUST_FIX_MS
import io.github.coder7657.epihealth.core.ZoneList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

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
    private var cityAnswers = true
    private var asked = 0

    /** What the open app does while the check waits for an answer. */
    private var meanwhile: () -> Unit = {}
    private val server =
        object : Server {
            override suspend fun city() = if (online && cityAnswers) AnswerReader.city(Answers.CITY) else null

            override suspend fun zones(): ZoneList? {
                asked++
                meanwhile()
                return if (online) list?.let(AnswerReader::zones) else null
            }

            override suspend fun conditions(area: Area) =
                if (online) {
                    weather++
                    assertEquals(Area(230, 726), area)
                    AnswerReader
                        .conditions(Answers.CALM.replace("92", index.toString()), area)
                        .copy(serverNow = sample.serverNow)
                } else {
                    null
                }
        }

    private val file = File(app.noBackupFilesDir, "alert-place")
    private val start = 1_800_000_000_000L
    private var steady = 1_000L
    private var wall = start

    @Before
    fun allowLocation() = shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)

    private fun pass(millis: Long) {
        steady += millis
        wall += millis
    }

    private fun see(
        fix: Fix? = here,
        access: Access = Access.PRECISE,
        current: DangerAlerts = alerts,
    ) = current.saw(fix, access, steady, wall)

    private fun runCheck(current: DangerAlerts = alerts) =
        runBlocking {
            current.check(server, { steady }, { wall })
        }

    private fun enable() {
        shadowOf(app).grantPermissions(POST_NOTIFICATIONS)
        assertTrue(alerts.start())
    }

    private fun titles() =
        notices.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TITLE) }

    private fun words() =
        notices.activeNotifications.map {
            it.notification.extras
                .getCharSequence(Notification.EXTRA_TEXT)
                .toString()
        }

    private fun pending() = jobs.allPendingJobs.filter { it.service.className == DangerJob::class.java.name }

    @Test
    fun offByDefaultKeepsNoPlaceAndAsksNothing() {
        assertFalse(alerts.enabled)
        see()
        assertFalse(file.exists())
        assertTrue(pending().isEmpty())
        alerts.resume()
        assertTrue(pending().isEmpty())
        assertFalse(runCheck())
        assertEquals(0, asked)
    }

    @Test
    fun refusedOrRemovedNotificationsPostNothing() {
        shadowOf(app).denyPermissions(POST_NOTIFICATIONS)
        assertTrue(alerts.start())
        see()
        assertFalse(runCheck())
        assertEquals(0, asked)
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
    fun removedLocationPermissionDeletesThePlace() {
        enable()
        see()
        assertTrue(file.exists())
        // Location only switched off: there is no new place, but the permission is still there.
        see(null)
        assertTrue(file.exists())
        see(null, Access.NONE)
        assertFalse(file.exists())
        assertFalse(runCheck())
        assertEquals(0, asked)
    }

    @Test
    fun aDamagedFileIsNoPlace() {
        enable()
        see()
        val good = file.readBytes()
        val damaged =
            listOf(
                ByteArray(0),
                good.copyOf(good.size - 1),
                good + 0,
                good.clone().also { it[20] = (it[20] + 1).toByte() },
                ByteArray(good.size) { 0x7f },
            )
        for (bytes in damaged) {
            file.writeBytes(bytes)
            assertNull(alerts.savedPlace(steady, wall))
        }
        assertFalse(runCheck())
        assertEquals(0, asked)
    }

    @Test
    fun theSavedPlaceIsRoundedAndHoldsNoExactNumbers() {
        enable()
        see(Fix.of(23.0412345, 72.5654321, 5.0, 0)!!)
        val place = alerts.savedPlace(steady, wall)!!.place
        assertEquals(23.041, place.lat, 1e-9)
        assertEquals(72.565, place.lon, 1e-9)
        assertEquals(90.0, place.reachMetres, 1e-9)
    }

    @Test
    fun testLocationsAndOldOnesAreNeverSaved() {
        enable()
        see(Fix.of(23.04, 72.56, 5.0, 0, isTest = true)!!)
        assertFalse(file.exists())
        steady = TRUST_FIX_MS + 1
        see()
        assertFalse(file.exists())
    }

    @Test
    fun aPlaceTwoMinutesOldStillWarnsAndSaysWhereItIsFrom() {
        enable()
        see()
        pass(120_000)
        assertFalse(runCheck())
        assertEquals(listOf("Heat. You may be in a danger zone"), titles())
        val text = words().single()
        assertTrue(text, text.startsWith("Near the place where you last opened EpiHealth."))
        assertTrue(text, text.contains("Drink sufficient water") && text.contains("Health Ministry"))
    }

    @Test
    fun zonesUseThePlaceFor24HoursAndCityDangerFor7Days() {
        enable()
        index = 350
        see()
        pass(23 * HOUR)
        assertFalse(runCheck())
        assertEquals(2, notices.activeNotifications.size)
        alerts.stop()

        enable()
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        pass(25 * HOUR)
        assertFalse(runCheck())
        assertEquals(listOf("Dangerous air"), titles())
        alerts.stop()

        enable()
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        pass(6 * 24 * HOUR)
        assertFalse(runCheck())
        assertEquals(listOf("Dangerous air"), titles())
        alerts.stop()

        enable()
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        pass(8 * 24 * HOUR)
        val before = asked
        assertFalse(runCheck())
        assertNull(alerts.savedPlace(steady, wall))
        assertEquals(before, asked)
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun outsideTheCityAsksNoWeatherAndWarnsOfNothing() {
        enable()
        index = 350
        see(Fix.of(19.07, 72.87, 5.0, 0)!!)
        assertFalse(runCheck())
        assertEquals(0, weather)
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun aMovedClockDoesNotTrustThePlace() {
        enable()
        see()
        for (shift in listOf(-HOUR, HOUR, 6_000L)) {
            wall += shift
            assertNull(alerts.savedPlace(steady, wall))
            wall -= shift
        }
        assertNotNull(alerts.savedPlace(steady, wall))
    }

    @Test
    fun aZoneStillWarnsWhenTheCityAnswerFails() {
        enable()
        see()
        cityAnswers = false
        assertTrue(runCheck())
        assertEquals(listOf("Heat. You may be in a danger zone"), titles())
        assertEquals(0, weather)
    }

    @Test
    fun persistedJobPlaceAndHistorySurviveRestartAndDismissal() {
        enable()
        see()
        val job = pending().single()
        assertTrue(job.isPeriodic && job.isPersisted)
        assertNotNull(job.requiredNetwork)
        assertFalse(runCheck())
        assertNotNull(
            notices.activeNotifications
                .single()
                .notification.contentIntent,
        )
        notices.cancelAll()
        jobs.cancelAll()
        val restarted = DangerAlerts(app)
        assertTrue(restarted.enabled)
        restarted.resume()
        assertEquals(1, pending().size)
        repeat(3) { assertFalse(runCheck(restarted)) }
        assertTrue(notices.activeNotifications.isEmpty())
        store.edit { putString("memory", "broken") }
        assertFalse(runCheck(restarted))
        assertEquals(1, notices.activeNotifications.size)
    }

    @Test
    fun offlineRetriesAndFailedListStillLetsAirThroughWithoutRemovingTheZone() {
        enable()
        see()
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
        assertEquals(listOf("Dangerous air"), titles())
    }

    @Test
    fun interruptedSaveReplacesTheSameNoticeAndAnOldPlaceStillAllowsWithdrawal() {
        enable()
        see()
        assertFalse(runCheck())
        val tag = notices.activeNotifications.single().tag
        // The post reached Android but the last write did not reach disk.
        store.edit { remove("memory") }
        assertFalse(runCheck())
        assertEquals(tag, notices.activeNotifications.single().tag)
        list = Answers.NO_ZONES
        pass(8 * 24 * HOUR)
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun offDeletesPlaceJobNoticesAndMemory() {
        enable()
        see()
        assertFalse(runCheck())
        assertEquals(1, notices.activeNotifications.size)
        alerts.stop()
        assertFalse(file.exists())
        assertTrue(store.all.isEmpty())
        assertTrue(notices.activeNotifications.isEmpty())
        assertTrue(pending().isEmpty())
        see()
        assertFalse(file.exists())
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
        // Choosing alerts again saves the place again, also when the location itself has not changed.
        enable()
        see()
        assertTrue(file.exists())
    }

    private fun timeout() =
        notices.activeNotifications
            .single()
            .notification.timeoutAfter

    @Test
    fun aZoneThatEndsLaterOrEarlierChangesItsNoticeSilentlyAndNeverBringsItBack() {
        enable()
        see()
        assertFalse(runCheck())
        val zone = sample.zones.single()
        val end = zone.expiresAt
        val before = timeout()

        fun endAt(at: java.time.Instant) {
            list = Answers.ZONES.replace(Regex("\"expires_at\":\"[^\"]*\""), "\"expires_at\":\"$at\"")
            assertEquals(
                at,
                AnswerReader
                    .zones(list!!)
                    .zones
                    .single()
                    .expiresAt,
            )
        }
        endAt(end.plusSeconds(6 * 3600))
        assertFalse(runCheck())
        assertEquals(before + 6 * HOUR, timeout())
        val flags =
            notices.activeNotifications
                .single()
                .notification.flags
        assertTrue("no second sound", flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        // Also when the person has moved on, because the notice is still there.
        see(null, Access.NONE)
        endAt(end.minusSeconds(60))
        assertFalse(runCheck())
        assertEquals(before - 60_000, timeout())
        notices.cancelAll()
        see()
        endAt(end.plusSeconds(3600))
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun aPlaceThatChangesDuringTheCheckGetsNoAlertAndTheNextCheckUsesTheNewOne() {
        enable()
        see()
        index = 350
        meanwhile = { see(Fix.of(19.07, 72.87, 5.0, steady)!!) }
        pass(1_000)
        assertTrue("try again", runCheck())
        assertTrue(titles().toString(), notices.activeNotifications.isEmpty())
        meanwhile = {}
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
        // The same place seen again changes nothing.
        pass(1_000)
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        meanwhile = {
            pass(1_000)
            see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        }
        assertFalse(runCheck())
        assertEquals(2, notices.activeNotifications.size)
    }

    @Test
    fun locationTakenAwayDuringTheCheckDeletesThePlaceAndPostsNothing() {
        enable()
        see()
        meanwhile = { shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION) }
        assertTrue("try again", runCheck())
        assertTrue(titles().toString(), notices.activeNotifications.isEmpty())
        assertFalse(file.exists())
    }

    private val prefs = File(app.dataDir, "shared_prefs")

    /** What a new process would find on the phone. */
    private fun consentOnDisk() =
        prefs.walk().any { it.isFile && it.name.startsWith("danger.xml") && "name=\"session\"" in it.readText() }

    private fun enableOnDisk() {
        enable()
        assertTrue(store.edit().putString("memory", "x").commit())
        assertTrue(consentOnDisk())
    }

    /** A phone that stops the process before it writes what was left for later. */
    private class StoppedEarly(
        app: Context,
    ) : ContextWrapper(app) {
        override fun getSharedPreferences(
            name: String,
            mode: Int,
        ): SharedPreferences {
            val real = super.getSharedPreferences(name, mode)
            return object : SharedPreferences by real {
                override fun edit(): SharedPreferences.Editor {
                    val editor = real.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun clear() = apply { editor.clear() }

                        override fun apply() = Unit
                    }
                }
            }
        }
    }

    @Test
    fun offIsOnTheDiskBeforeStopReturns() {
        enableOnDisk()
        assertTrue(DangerAlerts(StoppedEarly(app)).stop())
        assertFalse(consentOnDisk())
        assertFalse(DangerAlerts(app).enabled)
    }

    @Test
    fun offStaysOffWhenThePhoneCannotWriteIt() {
        enableOnDisk()
        // Android keeps the old file under this name when a write fails, and reads it at the next start.
        val file = File(prefs, "danger.xml")
        assertTrue(file.renameTo(File(prefs, "danger.xml.bak")))
        assertTrue(File(file, "full").mkdirs())
        alerts.stop()
        assertFalse(consentOnDisk())
        assertFalse(alerts.enabled)
        assertNull(alerts.session)
        assertTrue(file.deleteRecursively())
        enable()
        assertTrue(DangerAlerts(app).enabled)
    }

    private fun warnOfAir() {
        enable()
        index = 350
        list = Answers.NO_ZONES
        see()
        assertFalse(runCheck())
        assertEquals(listOf("Dangerous air"), titles())
    }

    private fun assertOnlyUnknown() {
        assertEquals(listOf("We can’t check the danger any more"), titles())
        assertTrue(words().single(), words().single().contains("This doesn’t mean that the danger is over."))
    }

    @Test
    fun anAirNoticeDoesNotStayWhenThePlaceIsTooOldAndDoesNotSoundLikeOver() {
        warnOfAir()
        pass(8 * 24 * HOUR)
        val before = asked
        assertFalse(runCheck())
        assertOnlyUnknown()
        assertEquals("nothing is sent without a place", before, asked)
        // Said once. Who takes it away does not get it again.
        assertFalse(runCheck())
        assertOnlyUnknown()
        notices.cancelAll()
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun anAirNoticeDoesNotStayOutsideTheCityAndWarnsAgainOnReturn() {
        warnOfAir()
        pass(HOUR)
        see(Fix.of(19.07, 72.87, 5.0, steady)!!)
        assertFalse(runCheck())
        assertOnlyUnknown()
        pass(HOUR)
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        assertFalse(runCheck())
        assertEquals(listOf("Dangerous air"), titles())
    }

    @Test
    fun aKnownPlaceInTheCityEndsTheNoticeAboutNotChecking() {
        warnOfAir()
        see(null, Access.NONE)
        assertFalse(runCheck())
        assertOnlyUnknown()
        index = 60
        see(Fix.of(23.04, 72.56, 5.0, steady)!!)
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }

    @Test
    fun anUnreachableServerLeavesTheAirNoticeAlone() {
        warnOfAir()
        see(Fix.of(19.07, 72.87, 5.0, steady)!!)
        cityAnswers = false
        assertTrue(runCheck())
        assertEquals(listOf("Dangerous air"), titles())
        // A notice that the person took away is not replaced by another one.
        notices.cancelAll()
        cityAnswers = true
        assertFalse(runCheck())
        assertTrue(notices.activeNotifications.isEmpty())
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
