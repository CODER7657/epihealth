package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Samples.AIR
import io.github.coder7657.epihealth.core.Samples.CITY_READ
import io.github.coder7657.epihealth.core.Samples.SOURCE
import io.github.coder7657.epihealth.core.Samples.WEATHER
import io.github.coder7657.epihealth.core.Samples.zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime

class DayViewTest {
    private val start = 1_000_000L
    private val drink = Advice(null, listOf("Drink water."), SOURCE)

    /** A time of 10 May 2026 in Ahmedabad. */
    private fun clock(text: String): Instant = OffsetDateTime.parse("2026-05-10T$text:00+05:30").toInstant()

    /** Below the limits, then caution at 11, danger from 12 to 17, caution at 17, and below again. */
    private fun hotDay(hour: Int) =
        when (hour) {
            in 12..16 -> HeatLevel.DANGER
            11, 17 -> HeatLevel.CAUTION
            else -> HeatLevel.BELOW
        }

    private fun hours(level: (Int) -> HeatLevel) =
        List(24) { HeatHour(clock("00:00").plusSeconds(it * 3600L), level(it)) }

    private fun heat(severity: Severity) = Warning("heat", severity, "Heat alert", drink)

    private fun known(
        now: String,
        hours: List<HeatHour> = hours(::hotDay),
        warnings: List<Warning> = listOf(heat(Severity.DANGER)),
        zones: List<Zone> = emptyList(),
        where: Whereabouts = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, start)!!),
    ): Known {
        val time = clock(now)
        val conditions =
            Conditions(
                warnings.isEmpty(),
                WEATHER.copy(observedAt = time, hours = hours),
                AIR.copy(observedAt = time),
                warnings,
            )
        val known =
            Known(
                Loading(Loaded(CITY_READ, start)),
                Loading(Loaded(ZoneList(time, zones), start)),
                Loading(Loaded(conditions, start)),
                where = where,
            )
        return known.copy(conditionsArea = known.weatherPlace())
    }

    private fun Known.day(chosen: String? = null) = reportAt(start).dayAt(chosen?.let(::clock))

    private fun noHours(warnings: List<Warning>) = known("14:00", emptyList(), warnings)

    @Test
    fun `the words of a hot day, hour by hour`() {
        val day = known("08:00")
        val expected =
            mapOf(
                "08:00" to Headline.Cooler(clock("11:00")),
                "10:55" to Headline.Cooler(clock("11:00")),
                "11:00" to Headline.Heat(Severity.CAUTION, clock("12:00")),
                "11:55" to Headline.Heat(Severity.CAUTION, clock("12:00")),
                "12:00" to Headline.Heat(Severity.DANGER, clock("17:00")),
                "16:55" to Headline.Heat(Severity.DANGER, clock("17:00")),
                "17:00" to Headline.Heat(Severity.CAUTION, clock("18:00")),
                "18:00" to Headline.Cooler(null),
                "23:55" to Headline.Cooler(null),
            )
        expected.forEach { (time, headline) ->
            assertEquals(time, headline, day.day(time).headline)
            assertEquals(time, headline, known(time).day().headline)
        }
    }

    @Test
    fun `every 5 minutes the words, the clock and the band agree`() {
        val report = known("00:00").reportAt(start)
        for (minute in 0 until 24 * 60) {
            val time = clock("00:00").plusSeconds(minute * 60L + 59)
            val day = report.dayAt(time)
            assertEquals(clock("00:00").plusSeconds(minute / 5 * 300L), day.at)
            val expected =
                when (day.bands[minute / 60]) {
                    Band.DANGER -> Severity.DANGER
                    Band.CAUTION -> Severity.CAUTION
                    else -> null
                }
            assertEquals("$minute", expected, day.severity)
        }
    }

    @Test
    fun `an hour is over at its last second, not before`() {
        assertEquals(Band.DANGER, known("16:59").day().bands[16])
        assertEquals(Band.PAST, known("17:00").day().bands[16])
        assertEquals(17, known("17:00").day().bands.count { it == Band.PAST })
    }

    @Test
    fun `the dial can't go before now or past today`() {
        val day = known("14:03")
        listOf("00:00", "13:59", "14:00", "14:03", "14:04").forEach {
            assertEquals(it, clock("14:00"), day.day(it).at)
            assertFalse(it, day.day(it).isLater)
        }
        assertTrue(day.day("14:05").isLater)
        val report = day.reportAt(start)
        listOf(clock("23:59"), clock("23:59").plusSeconds(60), clock("14:00").plusSeconds(9 * 86_400)).forEach {
            assertEquals(clock("23:55"), report.dayAt(it).at)
            assertTrue(report.dayAt(it).isLater)
        }
        assertFalse(known("23:58").day("23:59").isLater)
    }

    @Test
    fun `a chosen time that has passed becomes now`() {
        assertEquals(clock("15:00"), known("15:00").day("14:30").at)
        assertFalse(known("15:00").day("14:30").isLater)
    }

    @Test
    fun `a cooler hour on a hot day keeps the day's warning and its advice`() {
        val day = known("20:00").day()
        assertEquals(Headline.Cooler(null), day.headline)
        assertEquals("Heat alert", day.heatWarning?.title)
        assertEquals(drink, day.advice)
        assertEquals(Overlay.NONE, day.overlay)
    }

    @Test
    fun `no warnings is said only about now, and only by the whole day`() {
        val calm = known("14:00", hours { HeatLevel.BELOW }, emptyList())
        assertEquals(Headline.NoWarnings, calm.day().headline)
        assertEquals(Headline.NoHeatLater, calm.day("20:00").headline)
        assertNull(calm.day().advice)
    }

    @Test
    fun `a server without hours works as before, and the dial has nothing to tell`() {
        val hot = noHours(listOf(heat(Severity.DANGER))).day()
        assertEquals(Headline.Heat(Severity.DANGER, null), hot.headline)
        assertFalse(hot.canTurn)
        val calm = noHours(emptyList())
        assertEquals(Headline.NoWarnings, calm.day().headline)
        assertEquals(Overlay.NONE, calm.day().overlay)
        assertEquals(Headline.CantCheck, calm.day("20:00").headline)
        assertEquals(Overlay.FOG, calm.day("20:00").overlay)
        assertTrue(known("14:00").day().canTurn)
    }

    @Test
    fun `an unknown hour has the day's warning, or can't be checked`() {
        val holes = hours { if (it == 15) HeatLevel.UNKNOWN else hotDay(it) }
        assertEquals(Headline.Heat(Severity.DANGER, null), known("13:00", holes).day("15:30").headline)
        assertEquals(
            "the end isn't known, so no end is promised",
            Headline.Heat(Severity.DANGER, null),
            known("13:00", holes).day().headline,
        )
        val calm = known("13:00", hours { if (it == 15) HeatLevel.UNKNOWN else HeatLevel.BELOW }, emptyList())
        assertEquals(Headline.CantCheck, calm.day("15:30").headline)
    }

    @Test
    fun `hours of another day count for nothing`() {
        val yesterday = hours(::hotDay).map { it.copy(at = it.at.minusSeconds(86_400)) }
        val day = known("14:00", yesterday).day()
        assertFalse(day.canTurn)
        assertEquals(Headline.Heat(Severity.DANGER, null), day.headline)
    }

    private fun zoneAt(
        from: String,
        until: String,
        severity: Severity = Severity.DANGER,
        hazard: String = "heat",
        west: Double = 72.5,
    ) = zone("$from-$until", severity, clock(from), clock(until), west).copy(hazard = hazard, advice = drink)

    private fun DayView.zone() = (headline as? Headline.InZone)?.zone?.zone?.id

    @Test
    fun `an official zone comes before an equal forecast`() {
        val day = known("08:00", zones = listOf(zoneAt("07:00", "20:00")))
        assertEquals("07:00-20:00", day.day().zone())
        assertEquals("07:00-20:00", day.day("14:00").zone())
        assertEquals(Headline.Cooler(null), day.day("20:00").headline)
    }

    @Test
    fun `a zone to take care in doesn't hide a forecast danger`() {
        val day = known("08:00", zones = listOf(zoneAt("07:00", "20:00", Severity.CAUTION)))
        assertEquals("07:00-20:00", day.day("11:00").zone())
        assertEquals(Severity.DANGER, day.day("12:00").severity)
        assertNull(day.day("12:00").zone())
    }

    @Test
    fun `a zone that starts later counts from its start to its end`() {
        val day = known("08:00", hours { HeatLevel.BELOW }, emptyList(), listOf(zoneAt("15:00", "16:00")))
        assertEquals(Headline.NoWarnings, day.day().headline)
        assertNull(day.day("14:55").zone())
        assertEquals("15:00-16:00", day.day("15:00").zone())
        assertEquals("15:00-16:00", day.day("15:55").zone())
        assertNull(day.day("16:00").zone())
    }

    @Test
    fun `a zone that surely holds the person comes before one that only may`() {
        val maybe = zoneAt("14:00", "20:00", west = 72.56252)
        val sure = zoneAt("15:00", "20:00")
        val day = known("08:00", hours { HeatLevel.BELOW }, emptyList(), listOf(maybe, sure))
        assertEquals("14:00-20:00", day.day("14:30").zone())
        assertEquals("15:00-20:00", day.day("15:30").zone())
    }

    @Test
    fun `a zone somewhere else never counts`() {
        val away = listOf(zoneAt("07:00", "20:00", west = 72.7), zoneAt("15:00", "16:00", west = 72.7))
        val day = known("08:00", hours { HeatLevel.BELOW }, emptyList(), away)
        assertEquals(Headline.NoWarnings, day.day().headline)
        assertEquals(Headline.NoHeatLater, day.day("15:30").headline)
    }

    @Test
    fun `bad air is smoke, now and later, also under a heat danger`() {
        val air = Warning("air", Severity.CAUTION, "Air estimate is Poor", null)
        val calm = known("08:00", hours { HeatLevel.BELOW }, listOf(air))
        assertEquals(Headline.Warned(air), calm.day().headline)
        assertEquals(Headline.Warned(air), calm.day("20:00").headline)
        assertEquals(Overlay.SMOKE, calm.day("20:00").overlay)
        val both = known("08:00", warnings = listOf(heat(Severity.DANGER), air)).day("13:00")
        assertEquals(Headline.Heat(Severity.DANGER, clock("17:00")), both.headline)
        assertEquals(Overlay.SMOKE, both.overlay)
        val zone = known("08:00", zones = listOf(zoneAt("07:00", "20:00", hazard = "air"))).day()
        assertEquals(Overlay.SMOKE, zone.overlay)
    }

    @Test
    fun `strong sun is only about now, and an unknown hazard stays`() {
        val sun = Warning("uv", Severity.CAUTION, "UV index is 9", null)
        val dust = Warning("dust", Severity.CAUTION, "Dust", null)
        val below = hours { HeatLevel.BELOW }
        assertEquals(Headline.Warned(sun), known("12:00", below, listOf(sun)).day().headline)
        assertEquals(Headline.NoHeatLater, known("12:00", below, listOf(sun)).day("20:00").headline)
        assertEquals(Headline.Warned(dust), known("12:00", below, listOf(dust)).day("20:00").headline)
    }

    @Test
    fun `without a place there is fog, and the city's weather says nothing about the person`() {
        val states =
            mapOf(
                Whereabouts.NotAsked to Headline.AskLocation,
                Whereabouts.Finding to Headline.Checking,
                Whereabouts.NotAllowed to Headline.CantCheck,
                Whereabouts.SwitchedOff to Headline.CantCheck,
                Whereabouts.NotFound to Headline.CantCheck,
                Whereabouts.Found(Fix.of(28.6, 77.2, 5.0, start)!!) to Headline.NotCovered,
            )
        states.forEach { (where, headline) ->
            for (chosen in listOf(null, "20:00")) {
                val day = known("08:00", where = where).day(chosen)
                assertEquals(headline, day.headline)
                assertEquals(Overlay.FOG, day.overlay)
                assertFalse(day.canTurn)
            }
        }
    }

    @Test
    fun `at the very start nothing is known, not even the time`() {
        val day = Known().reportAt(start).dayAt(clock("14:00"))
        assertNull(day.at)
        assertFalse(day.isLater)
        assertEquals(List(24) { Band.UNKNOWN }, day.bands)
        assertEquals(Headline.AskLocation, day.headline)
    }

    /** Every mix of good and bad parts, now and at each later hour. */
    @Test
    fun `nothing broken, old or missing ever looks calm, and a danger never gets lost`() {
        val base = known("08:00")
        val good = base.lastConditions.last!!.value
        val weathers =
            listOf(
                good.weather,
                good.weather.copy(available = false),
                good.weather.copy(complete = false),
                good.weather.copy(stale = true),
                good.weather.copy(observedAt = null),
                good.weather.copy(hours = emptyList()),
            )
        val airs = listOf(good.air, good.air.copy(complete = false), good.air.copy(observedAt = null))
        val warnings = listOf(emptyList(), listOf(heat(Severity.CAUTION)), listOf(heat(Severity.DANGER)))
        val answers =
            weathers.flatMap { weather ->
                airs.flatMap { air ->
                    warnings.map { Loading(Loaded(Conditions(it.isEmpty(), weather, air, it), start)) }
                }
            } + listOf(Loading(), Loading<Conditions>().failed(), base.lastConditions.failed())
        val zoneLists = listOf(base.zones, base.zones.failed(), Loading(), Loading<ZoneList>().failed())
        val places =
            listOf(
                base.where,
                Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, start, isTest = true)!!),
                Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, start - 61_000)!!),
                Whereabouts.NotAllowed,
            )
        var mixes = 0
        for (answer in answers) {
            for (zones in zoneLists) {
                for (place in places) {
                    val report = base.copy(lastConditions = answer, zones = zones, where = place).reportAt(start)
                    for (chosen in listOf(null) + (8..23).map { clock("%02d:30".format(it)) }) {
                        val day = report.dayAt(chosen)
                        mixes++
                        val calm = setOf(Headline.NoWarnings, Headline.NoHeatLater)
                        val isCalm = day.headline in calm || day.headline is Headline.Cooler
                        if (report.gaps.isNotEmpty()) {
                            assertFalse(isCalm)
                            assertFalse(Band.BELOW in day.bands)
                        }
                        assertFalse(day.headline in calm && day.heatWarning != null)
                        assertEquals(day.severity == null && !isCalm, day.overlay == Overlay.FOG)
                        val isNow = chosen == null || !day.isLater
                        if (isNow && report.heading.severity != null && day.headline !is Headline.Cooler) {
                            assertTrue(day.severity!! >= report.heading.severity)
                        }
                    }
                }
            }
        }
        assertEquals(57 * 4 * 4 * 17, mixes)
    }
}
