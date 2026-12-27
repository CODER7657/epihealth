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
import kotlin.random.Random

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
        hours: List<HeatHour>? = hours(::hotDay),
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

    private fun noHours(warnings: List<Warning>) = known("14:00", null, warnings)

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

    /** Every mix of zones, warnings and unknown hours: the ring may look worse than the words, but never better. */
    @Test
    fun `the ring never looks calmer than the words`() {
        val random = Random(7)
        repeat(300) { round ->
            val zones =
                List(random.nextInt(3)) {
                    val from = random.nextInt(0, 23)
                    zoneAt("%02d:20".format(from), "%02d:40".format(random.nextInt(from, 24)))
                        .copy(severity = Severity.entries.random(random))
                }
            val warnings =
                listOf("heat", "air", "uv")
                    .filter { random.nextInt(3) == 0 }
                    .map { Warning(it, Severity.entries.random(random), it, drink) }
            val now = "%02d:%02d".format(random.nextInt(24), random.nextInt(60))
            val report = known(now, hours { HeatLevel.entries.random(random) }, warnings, zones).reportAt(start)
            for (step in 0 until 288) {
                val day = report.dayAt(clock("00:00").plusSeconds(step * 300L))
                val band = day.bands[day.hour!!.toInt()]
                val isAsBad =
                    when (day.severity) {
                        Severity.DANGER -> band == Band.DANGER
                        Severity.CAUTION -> band == Band.DANGER || band == Band.CAUTION
                        null -> day.overlay != Overlay.FOG || band != Band.BELOW
                    }
                assertTrue("round $round at ${day.at}: ${day.headline} on $band", isAsBad)
            }
        }
    }

    @Test
    fun `an official zone and bad air are on the ring too`() {
        val calm = hours { HeatLevel.BELOW }
        val zone = known("08:10", calm, emptyList(), listOf(zoneAt("10:30", "12:30"))).day()
        assertEquals(listOf(10, 11, 12), zone.bands.indices.filter { zone.bands[it] == Band.DANGER })
        val air = Warning("air", Severity.CAUTION, "Bad air", drink)
        assertEquals(
            setOf(Band.CAUTION),
            known("08:10", calm, listOf(air))
                .day()
                .bands
                .drop(8)
                .toSet(),
        )
        val sun = known("08:10", calm, listOf(air.copy(hazard = "uv", severity = Severity.DANGER))).day()
        assertEquals(listOf(8), sun.bands.indices.filter { sun.bands[it] == Band.DANGER })
    }

    @Test
    fun `a zone that starts later is worth turning to, also without hours`() {
        val day = known("08:00", emptyList(), emptyList(), listOf(zoneAt("10:00", "12:00")))
        assertTrue(day.day().canTurn)
        assertEquals("10:00-12:00", day.day("11:00").zone())
    }

    @Test
    fun `an hour of the dial is a time of today`() {
        val report = known("14:03").reportAt(start)
        assertEquals(clock("17:25"), report.timeOf(17.42))
        assertEquals(clock("17:00"), report.timeOf(16 + 58 / 60.0))
        assertEquals(clock("16:55"), report.timeOf(16 + 57 / 60.0))
        listOf(24.0, 40.0).forEach { assertEquals(clock("23:55"), report.dayAt(report.timeOf(it)).at) }
        listOf(
            -5.0,
            Double.NaN,
            Double.POSITIVE_INFINITY,
        ).forEach { assertFalse(report.dayAt(report.timeOf(it)).isLater) }
        assertEquals(17 + 25 / 60.0, report.dayAt(clock("17:25")).hour!!, 1e-9)
        assertNull(Known().reportAt(start).timeOf(9.0))
        assertNull(Known().reportAt(start).dayAt().hour)
    }

    @Test
    fun `danger can start and end at any hour`() {
        for (from in 0 until 24) {
            for (to in from + 1..24) {
                val report =
                    known(
                        "00:00",
                        hours {
                            if (it in
                                from until to
                            ) {
                                HeatLevel.DANGER
                            } else {
                                HeatLevel.BELOW
                            }
                        },
                    ).reportAt(start)
                val end = if (to == 24) null else clock("00:00").plusSeconds(to * 3600L)
                assertEquals(Headline.Heat(Severity.DANGER, end), report.dayAt(report.timeOf(from.toDouble())).headline)
                if (end != null) assertEquals(Headline.Cooler(null), report.dayAt(end).headline)
            }
        }
    }

    @Test
    fun `hours that are over keep the heat they had`() {
        assertEquals(known("00:00").day().bands, known("23:00").day().bands)
        assertEquals(Band.DANGER, known("17:00").day().bands[16])
    }

    @Test
    fun `an hour that is over and has no data isn't shown as calm`() {
        val bands = known("10:30", hours { HeatLevel.BELOW }.drop(9), emptyList()).day().bands
        assertEquals(List(9) { Band.UNKNOWN }, bands.take(9))
        assertEquals(Band.BELOW, bands[9])
    }

    @Test
    fun `bad air of now says nothing about hours that are over`() {
        val bands =
            known(
                "10:30",
                hours {
                    HeatLevel.BELOW
                },
                listOf(Warning("air", Severity.DANGER, "Bad air", drink)),
            ).day().bands
        assertEquals(List(10) { Band.BELOW }, bands.take(10))
        assertEquals(List(14) { Band.DANGER }, bands.drop(10))
    }

    @Test
    fun `the dial doesn't turn for hours that are over`() {
        assertFalse(known("20:30", hours(::hotDay).take(20), emptyList()).day().canTurn)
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
    fun `no heat warning lasts for the rest of the day, and has no advice`() {
        val calm = known("14:00", hours { HeatLevel.BELOW }, emptyList())
        assertEquals(Headline.NoHeat(null), calm.day().headline)
        assertEquals(Headline.NoHeat(null), calm.day("20:00").headline)
        assertNull(calm.day().advice)
    }

    @Test
    fun `a server without hours works as before, and the dial has nothing to tell`() {
        val hot = noHours(listOf(heat(Severity.DANGER))).day()
        assertEquals(Headline.Heat(Severity.DANGER, null), hot.headline)
        assertFalse(hot.canTurn)
        val calm = noHours(emptyList())
        assertEquals(Headline.NoHeat(null), calm.day().headline)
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
        assertEquals("nothing is promised about it", Headline.NoHeat(clock("15:00")), calm.day().headline)
        assertEquals(Headline.CantCheck, known("15:10", hours { HeatLevel.UNKNOWN }, emptyList()).day().headline)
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
    fun `an official zone comes before equally bad air`() {
        val air = Warning("air", Severity.CAUTION, "Air", drink)
        val zones = listOf(zoneAt("07:00", "20:00", Severity.CAUTION))
        assertEquals("07:00-20:00", known("08:00", hours { HeatLevel.BELOW }, listOf(air), zones).day().zone())
    }

    @Test
    fun `an hour that has just ended has only its heat`() {
        val day = known("08:00", hours { HeatLevel.BELOW }, emptyList(), listOf(zoneAt("07:00", "20:00"))).day()
        assertEquals(listOf(Band.BELOW, Band.DANGER), day.bands.subList(7, 9))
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
        assertEquals("a calm answer ends where the zone begins", Headline.NoHeat(clock("15:00")), day.day().headline)
        assertNull(day.day("14:55").zone())
        assertEquals("15:00-16:00", day.day("15:00").zone())
        assertEquals("15:00-16:00", day.day("15:55").zone())
        assertNull(day.day("16:00").zone())
    }

    @Test
    fun `cooler ends where a zone begins`() {
        val day = known("18:30", zones = listOf(zoneAt("21:15", "22:00")))
        assertEquals(Headline.Cooler(clock("21:00")), day.day().headline)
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
        assertEquals(Headline.NoHeat(null), day.day().headline)
        assertEquals(Headline.NoHeat(null), day.day("15:30").headline)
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
        val sun = Warning("uv", Severity.DANGER, "UV index is 19", null)
        val dust = Warning("dust", Severity.CAUTION, "Dust", null)
        val below = hours { HeatLevel.BELOW }
        assertEquals(Headline.Warned(sun), known("12:00", below, listOf(sun)).day().headline)
        assertEquals(Headline.NoHeat(null), known("12:00", below, listOf(sun)).day("20:00").headline)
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
                good.weather.copy(complete = false, hours = emptyList()),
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
                        val isFine = day.headline is Headline.NoHeat
                        val isCalm = isFine || day.headline is Headline.Cooler
                        if (report.gaps.isNotEmpty()) {
                            assertFalse(isCalm)
                            assertFalse(Band.BELOW in day.bands)
                        }
                        assertFalse(isFine && day.heatWarning != null)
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

    @Test
    fun `bad air of now comes before heat that is only as bad, but never before a heat danger`() {
        val air = Warning("air", Severity.CAUTION, "Bad air", drink)
        val day = known("11:30", warnings = listOf(heat(Severity.DANGER), air))
        assertEquals(Headline.Warned(air), day.day().headline)
        assertEquals(
            "the heat of that hour is known",
            Headline.Heat(Severity.CAUTION, clock("18:00")),
            day.day("17:30").headline,
        )
        for (severity in Severity.entries) {
            val both = known("12:30", warnings = listOf(air.copy(severity = severity), heat(Severity.DANGER)))
            assertEquals("$severity", Headline.Heat(Severity.DANGER, clock("17:00")), both.day().headline)
        }
    }
}
