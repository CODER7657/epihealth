package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.City
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Heading
import io.github.coder7657.epihealth.core.ZoneList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppModelTest {
    private class FakeServer : Server {
        var city: City? = AnswerReader.city(Answers.CITY)
        var zones: ZoneList? = AnswerReader.zones(Answers.NO_ZONES)
        var conditions: suspend (Area) -> Conditions? = { AnswerReader.conditions(Answers.about(it), it) }
        val asked = mutableListOf<Area>()
        var zoneCalls = 0
        var zonesTakeMs = 0L

        override suspend fun city() = city

        override suspend fun zones(): ZoneList? {
            delay(zonesTakeMs)
            return zones.also { zoneCalls++ }
        }

        override suspend fun conditions(area: Area): Conditions? {
            asked += area
            return conditions.invoke(area)
        }

        fun allFail() {
            city = null
            zones = null
            conditions = { null }
        }
    }

    private val server = FakeServer()
    private val phone = FakePhone()

    private val TestScope.model get() =
        AppModel(server, phone, {
            currentTime + BOOTED
        }, StandardTestDispatcher(testScheduler))

    /** Runs [watch] in the background, and keeps the phone's location fresh. */
    private fun TestScope.open(model: AppModel): Job = backgroundScope.launch { model.watch() }.also { runCurrent() }

    private fun TestScope.stand(
        lat: Double = 23.0625,
        lon: Double = 72.6875,
    ) {
        phone.fix.value = Fix.of(lat, lon, 5.0, currentTime + BOOTED)
        runCurrent()
    }

    private fun AppModel.heading() = stateNow().report.heading

    private fun AppModel.gaps() = stateNow().report.gaps

    @Test
    fun `finds the place, then says that there is nothing`() =
        runTest {
            val model = model
            assertEquals(Heading.ASK_LOCATION, model.heading())
            open(model)
            assertEquals(Heading.CHECKING, model.heading())
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
            assertEquals(
                "asked for the city first, then for the own area",
                listOf(Area(230, 726), Area(231, 727)),
                server.asked,
            )
        }

    @Test
    fun `a zone that an official adds or ends shows within a minute`() =
        runTest {
            val model = model
            open(model)
            stand(lon = 72.5625)
            assertEquals(Heading.NOTHING_FOUND, model.heading())
            server.zones = AnswerReader.zones(Answers.ZONES)
            advanceTimeBy(60_001)
            stand(lon = 72.5625)
            assertEquals(Heading.DANGER, model.heading())
            server.zones = AnswerReader.zones(Answers.NO_ZONES)
            advanceTimeBy(60_001)
            stand(lon = 72.5625)
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `when the server stops, a danger stays and nothing looks safe`() =
        runTest {
            server.zones = AnswerReader.zones(Answers.ZONES)
            val model = model
            open(model)
            stand(lon = 72.5625)
            server.allFail()
            advanceTimeBy(60_001)
            stand(lon = 72.5625)
            assertEquals(Heading.DANGER, model.heading())
            assertEquals(listOf(Gap.ZONES_OLD), model.gaps())
            stand()
            assertFalse(model.heading() == Heading.NOTHING_FOUND)
        }

    @Test
    fun `offline from the start, then the server comes back`() =
        runTest {
            server.allFail()
            val model = model
            open(model)
            stand()
            assertEquals(Heading.CANT_CHECK, model.heading())
            assertEquals(listOf(Gap.CITY_NOT_LOADED, Gap.ZONES_NOT_LOADED), model.gaps())
            server.city = AnswerReader.city(Answers.CITY)
            server.zones = AnswerReader.zones(Answers.NO_ZONES)
            server.conditions = { AnswerReader.conditions(Answers.about(it), it) }
            advanceTimeBy(60_001)
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `walking into another area drops the old area's weather at once, and its late answer`() =
        runTest {
            val late = CompletableDeferred<Conditions?>()
            val model = model
            open(model)
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
            server.conditions = { late.await() }
            stand(lat = 23.1875)
            assertEquals(Heading.CHECKING, model.heading())
            assertNull(model.stateNow().report.conditions)
            server.conditions = { null }
            stand(lat = 22.9375)
            late.complete(AnswerReader.conditions(Answers.about(Area(232, 727)), Area(232, 727)))
            runCurrent()
            assertEquals(listOf(Gap.CONDITIONS_NOT_LOADED), model.gaps())
        }

    @Test
    fun `moving inside one area doesn't ask again`() =
        runTest {
            open(model)
            stand()
            val before = server.asked.size
            repeat(5) { stand(lon = 72.6875 + it * 0.001) }
            assertEquals(before, server.asked.size)
        }

    @Test
    fun `nothing runs in the background, and coming back never shows an old all-clear`() =
        runTest {
            val model = model
            val job = open(model)
            stand()
            job.cancel()
            runCurrent()
            val calls = server.zoneCalls
            advanceTimeBy(3_600_000)
            assertEquals(calls, server.zoneCalls)
            server.zones = null
            assertEquals(Heading.CANT_CHECK, model.heading())
            open(model)
            assertEquals(Heading.CANT_CHECK, model.heading())
            assertTrue(Gap.LOCATION_OLD in model.gaps() && Gap.ZONES_OLD in model.gaps())
        }

    @Test
    fun `permission said no, then yes in the settings`() =
        runTest {
            phone.access = Access.NONE
            val model = model
            open(model)
            assertEquals(Heading.ASK_LOCATION, model.heading())
            model.onAnswered(isBlocked = true)
            runCurrent()
            assertEquals(listOf(Gap.LOCATION_NOT_ALLOWED), model.gaps())
            assertTrue(model.stateNow().isBlocked)
            phone.access = Access.PRECISE
            advanceTimeBy(AppModel.PHONE_MS + 1)
            assertFalse(model.stateNow().isBlocked)
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `location switched off and on again`() =
        runTest {
            val model = model
            open(model)
            stand()
            phone.switchedOn = false
            advanceTimeBy(AppModel.PHONE_MS + 1)
            assertEquals(listOf(Gap.LOCATION_OFF), model.gaps())
            assertEquals(Heading.CANT_CHECK, model.heading())
            phone.switchedOn = true
            advanceTimeBy(AppModel.PHONE_MS + 1)
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `says that it can't find the place, but keeps looking`() =
        runTest {
            val model = model
            open(model)
            advanceTimeBy(AppModel.GIVE_UP_MS - 1)
            assertEquals(Heading.CHECKING, model.heading())
            advanceTimeBy(2)
            assertEquals(listOf(Gap.LOCATION_NOT_FOUND), model.gaps())
            stand()
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `an hours-old last known place is not used`() =
        runTest {
            phone.fix.value = Fix.of(23.0625, 72.6875, 5.0, BOOTED - 3 * 3_600_000)
            val model = model
            open(model)
            assertEquals(Heading.CHECKING, model.heading())
        }

    @Test
    fun `conditions are asked for again just after midnight in the city`() =
        runTest {
            // 23:58 in Ahmedabad. The clock of the server is kept from this one answer.
            server.zones = AnswerReader.zones(Answers.NO_ZONES.replace("09:00:00Z", "18:28:00Z"))
            val model = model
            open(model)
            server.zones = null
            stand()
            val before = server.asked.size
            advanceTimeBy(2 * 60_000L)
            assertEquals("not before the day is over", before, server.asked.size)
            advanceTimeBy(AppModel.AFTER_MIDNIGHT_MS + 1)
            assertEquals(before + 1, server.asked.size)
        }

    @Test
    fun `incomplete weather is asked again soon, complete weather later`() =
        runTest {
            val incomplete = Answers.CALM.replaceFirst("\"complete\":true", "\"complete\":false")
            server.conditions = { AnswerReader.conditions(Answers.about(it, incomplete), it) }
            open(model)
            stand()
            val before = server.asked.size
            advanceTimeBy(AppModel.WEATHER_RETRY_MS + 1)
            assertEquals(before + 1, server.asked.size)
            server.conditions = { AnswerReader.conditions(Answers.about(it), it) }
            advanceTimeBy(AppModel.WEATHER_RETRY_MS + 1)
            assertEquals(before + 2, server.asked.size)
            advanceTimeBy(AppModel.WEATHER_EVERY_MS - 1000)
            assertEquals(before + 2, server.asked.size)
        }

    @Test
    fun `the screen's state changes when only time passes`() =
        runTest {
            val model = model
            val seen = mutableListOf<Heading>()
            backgroundScope.launch { model.state.collect { seen += it.report.heading } }
            val job = open(model)
            stand()
            assertEquals(Heading.NOTHING_FOUND, seen.last())
            job.cancel()
            advanceTimeBy(4 * 60_000)
            assertEquals(Heading.CANT_CHECK, seen.last())
        }

    @Test
    fun `an air danger stays when the next answer has no air data`() =
        runTest {
            val bad =
                Answers.CONDITIONS
                    .replace(
                        "\"hazard\":\"heat\"",
                        "\"hazard\":\"air\"",
                    ).replace("\"severity\":\"caution\"", "\"severity\":\"danger\"")
            server.conditions = { AnswerReader.conditions(Answers.about(it, bad), it) }
            val model = model
            open(model)
            stand()
            assertEquals(Heading.DANGER, model.heading())
            server.conditions = {
                AnswerReader.conditions(Answers.about(it), it).let { calm ->
                    calm.copy(nothingFound = false, air = calm.air.copy(available = false, complete = false))
                }
            }
            advanceTimeBy(AppModel.WEATHER_EVERY_MS + 1)
            stand()
            assertEquals(Heading.DANGER, model.heading())
            assertTrue(Gap.AIR_MISSING in model.gaps())
            server.conditions = { AnswerReader.conditions(Answers.about(it), it) }
            advanceTimeBy(AppModel.WEATHER_RETRY_MS + 1)
            stand()
            assertEquals("the air is known again", Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `a danger zone that can't be read any more stays until its end`() =
        runTest {
            server.zones = AnswerReader.zones(Answers.ZONES)
            val model = model
            open(model)
            stand(lon = 72.5625)
            server.zones = AnswerReader.zones(Answers.ZONES.replace("\"danger\"", "\"extreme\""))
            repeat(3) {
                advanceTimeBy(60_001)
                stand(lon = 72.5625)
                assertEquals(Heading.DANGER, model.heading())
                assertEquals(listOf(Gap.ZONES_UNREADABLE), model.gaps())
            }
            server.zones = AnswerReader.zones(Answers.NO_ZONES)
            advanceTimeBy(60_001)
            stand(lon = 72.5625)
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `asks again soon after a failure`() =
        runTest {
            server.allFail()
            open(model)
            assertEquals(1, server.zoneCalls)
            advanceTimeBy(AppModel.AFTER_FAILURE_MS + 1)
            assertEquals(2, server.zoneCalls)
            server.zones = AnswerReader.zones(Answers.NO_ZONES)
            advanceTimeBy(AppModel.AFTER_FAILURE_MS)
            assertEquals(3, server.zoneCalls)
            advanceTimeBy(AppModel.ZONES_EVERY_MS - 1000)
            assertEquals("no hurry any more", 3, server.zoneCalls)
        }

    @Test
    fun `try again asks at once, and many taps ask only once`() =
        runTest {
            server.allFail()
            val model = model
            open(model)
            stand()
            assertEquals(1, server.zoneCalls)
            server.city = AnswerReader.city(Answers.CITY)
            server.zones = AnswerReader.zones(Answers.NO_ZONES)
            server.conditions = { AnswerReader.conditions(Answers.about(it), it) }
            server.zonesTakeMs = 1000
            repeat(50) { model.tryAgain() }
            runCurrent()
            assertTrue(model.stateNow().isAsking)
            repeat(50) { model.tryAgain() }
            advanceTimeBy(1001)
            assertFalse(model.stateNow().isAsking)
            assertEquals(2, server.zoneCalls)
            assertEquals(Heading.NOTHING_FOUND, model.heading())
        }

    @Test
    fun `counts the age of an answer from when it was asked`() =
        runTest {
            server.zonesTakeMs = 100_000
            val model = model
            open(model)
            advanceTimeBy(100_001)
            server.zones = null
            advanceTimeBy(80_001)
            stand()
            assertEquals(listOf(Gap.ZONES_OLD), model.gaps())
        }

    private companion object {
        const val BOOTED = 100_000_000L
    }
}
