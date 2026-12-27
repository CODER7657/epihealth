package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Samples.AIR
import io.github.coder7657.epihealth.core.Samples.CITY_READ
import io.github.coder7657.epihealth.core.Samples.SOURCE
import io.github.coder7657.epihealth.core.Samples.WEATHER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime

/** The cases of the design's readings tests, and what the real answers add to them. */
class ReadingsTest {
    private val start = 1_000_000L
    private val hot = Warning("heat", Severity.DANGER, "Heat alert", Advice(null, listOf("Drink water."), SOURCE))
    private val air = Warning("air", Severity.CAUTION, "Air estimate is Very poor", null)

    private fun clock(text: String): Instant = OffsetDateTime.parse("2026-05-10T$text:00+05:30").toInstant()

    private fun weather(level: (Int) -> HeatLevel = { if (it in 12..16) HeatLevel.DANGER else HeatLevel.BELOW }) =
        WEATHER.copy(
            temperatureC = 44.2,
            maxTodayC = 45.6,
            uvIndex = 9.0,
            observedAt = clock("14:00"),
            hours = List(24) { HeatHour(clock("00:00").plusSeconds(it * 3600L), level(it), 20.0 + it) },
        )

    private fun report(
        weather: Weather = weather(),
        air: Air = AIR.copy(overall = AirIndex(142, "Moderate"), observedAt = clock("14:00")),
        warnings: List<Warning> = listOf(hot),
        at: Long = start,
        lon: Double = 72.5625,
    ): Report {
        val known =
            Known(
                Loading(Loaded(CITY_READ, start)),
                Loading(Loaded(ZoneList(clock("14:00"), emptyList()), start)),
                Loading(Loaded(Conditions(warnings.isEmpty(), weather, air, warnings), start)),
                where = Whereabouts.Found(Fix.of(23.0625, lon, 5.0, start)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(at)
    }

    private fun Report.read(chosen: String? = null) = readings(dayAt(chosen?.let(::clock)))

    @Test
    fun `the four numbers of a hot day, with their words`() {
        val now = report().read()
        assertEquals(Reading(44.2, Band.DANGER), now.heat)
        assertEquals(Reading(45.6, Band.DANGER), now.highest)
        assertEquals(Reading(9, SunLevel.VERY_HIGH), now.sun)
        assertEquals(Reading(142, AirLevel.MODERATE), now.air)
    }

    @Test
    fun `a later hour has its own temperature and its own level`() {
        assertEquals(Reading(39.0, Band.BELOW), report().read("19:55").heat)
        assertEquals(Reading(36.0, Band.DANGER), report().read("16:00").heat)
        val noNumbers = weather().run { copy(hours = hours!!.map { it.copy(temperatureC = null) }) }
        assertNull(report(noNumbers).read("19:00").heat)
    }

    @Test
    fun `official words at every edge`() {
        val sun =
            listOf(0 to "LOW", 2 to "LOW", 3 to "MODERATE", 5 to "MODERATE", 6 to "HIGH", 7 to "HIGH") +
                listOf(8 to "VERY_HIGH", 10 to "VERY_HIGH", 11 to "EXTREME", 25 to "EXTREME")
        sun.forEach { (index, word) -> assertEquals("$index", word, sunLevel(index).name) }
        val air =
            listOf(50 to "GOOD", 51 to "SATISFACTORY", 100 to "SATISFACTORY", 101 to "MODERATE") +
                listOf(
                    200 to "MODERATE",
                    201 to "POOR",
                    300 to "POOR",
                    301 to "VERY_POOR",
                    400 to "VERY_POOR",
                    401 to "SEVERE",
                )
        air.forEach { (index, word) -> assertEquals("$index", word, airLevel(index).name) }
        assertEquals(Reading(3, SunLevel.MODERATE), report(weather().copy(uvIndex = 2.5)).read().sun)
    }

    @Test
    fun `missing and impossible numbers are not known`() {
        val none = weather().copy(temperatureC = null, maxTodayC = null, uvIndex = null)
        val odd = weather().copy(temperatureC = 999.0, maxTodayC = -999.0, uvIndex = -1.0)
        val worse = weather().copy(temperatureC = Double.NaN, maxTodayC = Double.POSITIVE_INFINITY, uvIndex = 99.0)
        for (weather in listOf(none, odd, worse)) {
            val found = report(weather, AIR.copy(overall = null, observedAt = clock("14:00"))).read()
            assertEquals(listOf(null, null, null, null), listOf(found.heat, found.highest, found.sun, found.air))
        }
        assertNull(report(air = AIR.copy(overall = AirIndex(5000, "Severe"), observedAt = clock("14:00"))).read().air)
    }

    @Test
    fun `old numbers are not known, but the highest of today stays`() {
        val old =
            report(
                weather().copy(stale = true),
                AIR.copy(overall = AirIndex(320, "Very poor"), stale = true),
            ).read()
        assertNull(old.heat)
        assertNull(old.sun)
        assertNull(old.air)
        assertEquals(Reading(45.6, Band.DANGER), old.highest)
        val yesterday = weather().copy(observedAt = clock("14:00").minusSeconds(86_400))
        assertNull(report(yesterday).read().highest)
        val offline = report(at = start + TRUST_CONDITIONS_MS + 1).read()
        assertEquals(listOf(null, null, null, null), listOf(offline.heat, offline.highest, offline.sun, offline.air))
    }

    @Test
    fun `the numbers of the city's middle are not the person's`() {
        val away = report(lon = 80.0).read()
        assertEquals(listOf(null, null, null, null), listOf(away.heat, away.highest, away.sun, away.air))
    }

    @Test
    fun `bad air never changes the word for the heat`() {
        val foul = AIR.copy(overall = AirIndex(320, "Very poor"), observedAt = clock("14:00"))
        val found = report(weather { HeatLevel.BELOW }, foul, listOf(air)).read()
        assertEquals(Band.BELOW, found.heat?.word)
        assertEquals(Band.BELOW, found.highest?.word)
        assertEquals(AirLevel.VERY_POOR, found.air?.word)
    }

    @Test
    fun `a number without a checked level has no calm word`() {
        val unknown = report(weather { HeatLevel.UNKNOWN }, warnings = emptyList()).read()
        assertEquals(Reading(44.2, Band.UNKNOWN), unknown.heat)
        val incomplete = report(weather { HeatLevel.BELOW }.copy(complete = false), warnings = emptyList()).read()
        assertTrue(Band.BELOW !in listOf(incomplete.heat?.word, incomplete.highest?.word))
    }
}
