package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Samples.AIR
import io.github.coder7657.epihealth.core.Samples.CITY_READ
import io.github.coder7657.epihealth.core.Samples.WEATHER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.random.Random

/** The dial goes around for 24 hours. What it shows of tomorrow must never look calmer than what is known. */
class TomorrowTest {
    private val midnight: Instant = OffsetDateTime.parse("2026-05-10T00:00:00+05:30").toInstant()

    private fun time(hour: Double): Instant = midnight.plusSeconds((hour * 3600).toLong())

    private fun day(
        from: Int,
        level: (Int) -> HeatLevel,
    ) = List(24) { HeatHour(time(from + it.toDouble()), level(it), 20.0 + it) }

    /** Caution at 11 and 17, danger between them. */
    private fun hot(hour: Int) =
        when (hour) {
            in 12..16 -> HeatLevel.DANGER
            11, 17 -> HeatLevel.CAUTION
            else -> HeatLevel.BELOW
        }

    private fun calm(
        @Suppress("UNUSED_PARAMETER") hour: Int,
    ) = HeatLevel.BELOW

    private fun report(
        now: Double,
        today: (Int) -> HeatLevel = ::calm,
        tomorrow: List<HeatHour>? = day(24, ::calm),
        warnings: List<Warning> = emptyList(),
        isStale: Boolean = false,
        zones: List<Zone> = emptyList(),
        /** The day that the answer calls today. */
        dayOfAnswer: Int = 0,
        /** How long ago the answer was asked for, in milliseconds. */
        age: Long = 0,
    ): Report {
        val weather =
            WEATHER.copy(
                observedAt = time(now),
                stale = isStale,
                complete = !isStale,
                hours = day(dayOfAnswer, today),
                tomorrow = tomorrow,
            )
        val conditions =
            Conditions(warnings.isEmpty() && !isStale, weather, AIR.copy(observedAt = time(now)), warnings)
        val known =
            Known(
                Loading(Loaded(CITY_READ, 0)),
                Loading(Loaded(ZoneList(time(now), zones), 0)),
                Loading(Loaded(conditions, -age)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
    }

    private fun Report.at(hour: Double) = dayAt(timeOf(hour))

    private val heat = Warning("heat", Severity.DANGER, "Heat", null)

    @Test
    fun `the dial goes around once, from any hour`() {
        for (now in listOf(0.0, 9.5, 14.0, 14 + 1 / 6.0, 23 + 11 / 12.0)) {
            val day = report(now).dayAt()
            val stops = Stops(now, day.bands.lastIndex)
            assertEquals("$now", now.toInt() + 24.0, stops.end, 0.0)
            assertEquals(24, stops.count)
            val last = report(now).at(stops.end)
            assertTrue(last.isTomorrow)
            assertEquals(now.toInt().toDouble(), last.hour!!, 0.0)
        }
    }

    @Test
    fun `a server that sends only today ends with today`() {
        val report = report(14.0, tomorrow = null)
        assertEquals(24, report.dayAt().bands.size)
        val end = report.at(33.0)
        assertFalse(end.isTomorrow)
        assertEquals(time(23 + 11 / 12.0), end.at)
    }

    @Test
    fun `the words of tomorrow, hour by hour`() {
        val report = report(22.0, tomorrow = day(24, ::hot))
        val expected =
            mapOf(
                22.0 to Headline.NoHeat(null),
                23.0 to Headline.NoHeat(null),
                24.0 to Headline.Cooler(time(35.0)),
                35.0 to Headline.Heat(Severity.CAUTION, time(36.0)),
                36.0 to Headline.Heat(Severity.DANGER, time(41.0)),
                41.0 to Headline.Heat(Severity.CAUTION, time(42.0)),
                42.0 to Headline.Cooler(null),
                46.0 to Headline.Cooler(null),
            )
        for ((hour, headline) in expected) assertEquals("$hour", headline, report.at(hour).headline)
        assertEquals("its own temperature", 33.0, report.readings(report.at(37.0)).heat!!.value, 0.0)
    }

    /** The most important rule: nothing about tomorrow may change what is said about today. */
    @Test
    fun `today is the same whatever tomorrow brings`() {
        val tomorrows =
            listOf(emptyList(), day(24, ::calm), day(24, ::hot), day(24) { HeatLevel.UNKNOWN }, day(0, ::hot))
        for (today in listOf(::calm, ::hot)) {
            val warnings = if (today(12) == HeatLevel.DANGER) listOf(heat) else emptyList()
            for (now in listOf(0.0, 9.0, 14.0, 22.5, 23.9)) {
                val old = report(now, today, null, warnings)
                for (tomorrow in tomorrows) {
                    val new = report(now, today, tomorrow, warnings)
                    assertEquals(old.heading, new.heading)
                    assertEquals(old.gaps, new.gaps)
                    assertEquals(old.dayAt().bands, new.dayAt().bands.take(24))
                    for (hour in listOf(now) + (now.toInt() + 1..23).map { it.toDouble() }) {
                        val (one, other) = old.at(hour) to new.at(hour)
                        assertEquals("$now $hour", one.headline, other.headline)
                        assertEquals(one.overlay, other.overlay)
                        assertEquals(one.heatWarning, other.heatWarning)
                        assertEquals(one.isHeatDay, other.isHeatDay)
                        assertEquals(old.readings(one).highest, new.readings(other).highest)
                        assertFalse(other.isTomorrow)
                    }
                }
            }
        }
    }

    @Test
    fun `a heat warning of today says nothing about an unknown hour of tomorrow`() {
        val report =
            report(
                14.0,
                ::hot,
                day(24) {
                    if (it in
                        9..12
                    ) {
                        HeatLevel.UNKNOWN
                    } else {
                        HeatLevel.BELOW
                    }
                },
                listOf(heat),
            )
        assertEquals(Headline.CantCheck, report.at(33.0).headline)
        assertEquals(Overlay.FOG, report.at(33.0).overlay)
        assertEquals("calm ends where nothing is known", Headline.NoHeat(time(33.0)), report.at(25.0).headline)
        assertFalse(report.at(25.0).isWholeDay)
        assertTrue(report(14.0).at(25.0).isWholeDay)
    }

    @Test
    fun `missing, broken or old hours of tomorrow are never calm`() {
        val cases =
            mapOf(
                "none" to report(14.0, tomorrow = emptyList()),
                "of another day" to report(14.0, tomorrow = day(48, ::calm)),
                "of today" to report(14.0, tomorrow = day(0, ::calm)),
                "unknown" to report(14.0, tomorrow = day(24) { HeatLevel.UNKNOWN }),
                "old" to report(14.0, isStale = true),
            )
        for ((name, report) in cases) {
            for (hour in 24..38) {
                val day = report.at(hour.toDouble())
                assertEquals("$name $hour", Headline.CantCheck, day.headline)
                assertEquals("$name $hour", Band.UNKNOWN, day.bands[hour])
                assertEquals("$name $hour", Overlay.FOG, day.overlay)
            }
        }
        val old = report(14.0, tomorrow = day(24, ::hot), isStale = true)
        assertEquals("a danger stays", Severity.DANGER, old.at(36.0).severity)
        assertEquals("next to it nothing is known", Headline.CantCheck, old.at(25.0).headline)
    }

    @Test
    fun `after midnight an old answer says nothing about the new day`() {
        val report = report(24.1, tomorrow = day(24, ::calm))
        for (hour in listOf(0.1, 3.0, 23.0, 24.0)) assertEquals("$hour", Headline.CantCheck, report.at(hour).headline)
        val renewed = report(24.1, tomorrow = day(48, ::hot), dayOfAnswer = 24)
        assertEquals(Headline.NoHeat(null), renewed.dayAt().headline)
        assertEquals(Headline.Cooler(time(59.0)), renewed.at(24.0).headline)
    }

    @Test
    fun `just after midnight a known danger stays, and yesterday's warning is not today's`() {
        val caution = listOf(Warning("heat", Severity.CAUTION, "Heat", null))
        val hotNight = day(24) { if (it == 0) HeatLevel.DANGER else HeatLevel.BELOW }
        for (warnings in listOf(caution, emptyList())) {
            val old = report(24 + 1 / 60.0, tomorrow = hotNight, warnings = warnings, age = 180_000)
            assertEquals(Headline.Heat(Severity.DANGER, null), old.dayAt().headline)
        }
        val calmNight = report(24 + 1 / 60.0, warnings = listOf(heat), age = 180_000)
        assertEquals(Headline.CantCheck, calmNight.dayAt().headline)
        assertNull(calmNight.dayAt().heatWarning)
        assertEquals(Heading.CANT_CHECK, calmNight.heading)
    }

    @Test
    fun `an old answer after midnight gives the danger of that very hour or nothing`() {
        for (level in HeatLevel.entries) {
            for (hot in listOf(0, 1, 2)) {
                val hours = day(24) { if (it == hot) level else HeatLevel.BELOW }
                for (minutes in listOf(0, 1, 59, 60, 119, 150)) {
                    for (warnings in listOf(emptyList(), listOf(heat))) {
                        val age = (minutes + 2) * 60_000L
                        val day = report(24 + minutes / 60.0, tomorrow = hours, warnings = warnings, age = age).dayAt()
                        val isDanger = level == HeatLevel.DANGER && minutes / 60 == hot
                        val name = "$level at $hot, $minutes minutes, $warnings"
                        assertEquals(name, if (isDanger) Severity.DANGER else null, day.severity)
                        if (!isDanger) assertEquals(name, Headline.CantCheck, day.headline)
                        assertNull(name, day.heatWarning)
                    }
                }
            }
        }
    }

    @Test
    fun `the time until the next day is known only with the server's time`() {
        assertEquals(120_000L, report(23 + 58 / 60.0).msUntilTomorrow())
        assertEquals(86_400_000L, report(24.0).msUntilTomorrow())
    }

    @Test
    fun `bad air of now counts for tomorrow too, and a heat danger comes first`() {
        val air = Warning("air", Severity.CAUTION, "Air", null, airIndex = 250)
        val report = report(14.0, tomorrow = day(24, ::hot), warnings = listOf(air))
        val morning = report.at(33.0)
        assertEquals(Headline.Warned(air), morning.headline)
        assertTrue(morning.isAirOfNow)
        assertEquals(Severity.DANGER, report.at(36.0).severity)
        assertTrue(report.at(36.0).headline is Headline.Heat)
        val moderate = report(14.0, tomorrow = day(24, ::hot), warnings = listOf(air.copy(airIndex = 150)))
        assertEquals("moderate air hides no heat", Headline.Cooler(time(35.0)), moderate.at(33.0).headline)
    }

    @Test
    fun `the sun of now is not the sun of tomorrow`() {
        val sun = Warning("uv", Severity.DANGER, "Sun", null)
        val report = report(14.0, warnings = listOf(sun))
        assertEquals(Headline.NoHeat(null), report.at(36.0).headline)
    }

    @Test
    fun `an official zone that is open tomorrow counts there`() {
        val zone = Samples.zone(startsAt = time(33.5), expiresAt = time(34.5))
        val report = report(14.0, zones = listOf(zone))
        assertTrue(report.at(32.0).headline is Headline.NoHeat)
        for (hour in listOf(33.0, 34.0)) {
            assertTrue("$hour", report.at(hour).headline is Headline.InZone)
            assertEquals(Band.DANGER, report.dayAt().bands[hour.toInt()])
        }
        assertTrue(report.at(35.0).headline is Headline.NoHeat)
    }

    @Test
    fun `the ring never looks calmer than the words of its hour`() {
        val random = Random(11)
        repeat(400) { round ->
            val now = random.nextInt(24 * 12) / 12.0
            val levels = List(48) { HeatLevel.entries.random(random) }
            val warnings = if (random.nextBoolean()) listOf(heat) else emptyList()
            val report =
                report(now, levels::get, day(24) { levels[24 + it] }, warnings, isStale = random.nextInt(4) == 0)
            for (hour in now.toInt() + 1..now.toInt() + 24) {
                val day = report.at(hour.toDouble())
                val band = day.bands[hour]
                val calmest =
                    when (day.severity) {
                        Severity.DANGER -> setOf(Band.DANGER)
                        Severity.CAUTION -> setOf(Band.CAUTION, Band.DANGER)
                        null -> if (day.headline == Headline.CantCheck) Band.entries - Band.BELOW else Band.entries
                    }
                assertTrue("$round $now $hour ${day.headline} $band", band in calmest)
                if (hour >= 24 && levels[hour] == HeatLevel.UNKNOWN) assertEquals(Headline.CantCheck, day.headline)
            }
        }
    }

    @Test
    fun `tells the first hour of a danger tomorrow, whatever today is like`() {
        val from11 = day(24) { if (it in 11..16) HeatLevel.DANGER else HeatLevel.BELOW }
        val expected = DangerTomorrow(time(35.0))
        // At 0 and 9 am the dial doesn't reach it yet.
        for (now in listOf(0.0, 9.0, 14.0, 23 + 11 / 12.0)) {
            assertEquals("$now", expected, report(now, tomorrow = from11).dayAt().dangerTomorrow)
            val hot = report(now, ::hot, from11, listOf(heat))
            assertEquals("$now with a warning today", expected, hot.dayAt().dangerTomorrow)
            for (hour in listOf(now, 23.95, 35.0)) assertEquals(expected, hot.at(hour).dangerTomorrow)
        }
        assertEquals("care comes before it", DangerTomorrow(time(36.0)), danger(14.0, ::hot))
    }

    private fun danger(
        now: Double,
        tomorrow: (Int) -> HeatLevel,
    ) = report(now, tomorrow = day(24, tomorrow)).dayAt().dangerTomorrow

    @Test
    fun `a danger tomorrow has no hour when it could begin earlier`() {
        fun hole(at: Int): (Int) -> HeatLevel = { if (it == at) HeatLevel.UNKNOWN else hot(it) }
        val unknownStart = DangerTomorrow(null)
        for (hour in listOf(0, 5, 11)) assertEquals("$hour", unknownStart, danger(14.0, hole(hour)))
        assertEquals("a hole after its start", DangerTomorrow(time(36.0)), danger(14.0, hole(13)))
        assertEquals("the hole hides the first hour", unknownStart, danger(14.0, hole(12)))
        assertEquals("only the danger is known", unknownStart, danger(14.0) { hole(-1)(it).orUnknown() })
        assertEquals("from midnight on", unknownStart, danger(14.0) { HeatLevel.DANGER })
        val old = report(14.0, tomorrow = day(24, ::hot), isStale = true)
        assertEquals("an old answer keeps its danger", unknownStart, old.dayAt().dangerTomorrow)
    }

    private fun HeatLevel.orUnknown() = if (this == HeatLevel.DANGER) this else HeatLevel.UNKNOWN

    @Test
    fun `nothing is said about tomorrow without a danger in its own hours`() {
        val cases =
            mapOf(
                "calm" to report(14.0),
                "only care" to report(14.0, tomorrow = day(24) { HeatLevel.CAUTION }),
                "unknown" to report(14.0, tomorrow = day(24) { HeatLevel.UNKNOWN }),
                "none" to report(14.0, tomorrow = emptyList()),
                "an older server" to report(14.0, ::hot, null, listOf(heat)),
                "danger today alone" to report(14.0, ::hot, warnings = listOf(heat)),
                "of another day" to report(14.0, tomorrow = day(48, ::hot)),
            )
        for ((name, report) in cases) assertNull(name, report.dayAt().dangerTomorrow)
    }

    @Test
    fun `at midnight the danger of tomorrow is the one of today, and never of the day after`() {
        val answer = day(24, ::hot)
        assertEquals(DangerTomorrow(time(36.0)), report(23 + 11 / 12.0, tomorrow = answer).dayAt().dangerTomorrow)
        assertNull("the old answer", report(24.0, tomorrow = answer).dayAt().dangerTomorrow)
        val renewed = report(24.1, ::hot, day(48, ::hot), listOf(heat), dayOfAnswer = 24)
        assertEquals(DangerTomorrow(time(60.0)), renewed.dayAt().dangerTomorrow)
    }

    @Test
    fun `away from the place of the answer nothing is said about tomorrow`() {
        val known =
            Known(
                Loading(Loaded(CITY_READ, 0)),
                Loading(Loaded(ZoneList(time(14.0), emptyList()), 0)),
                Loading(
                    Loaded(
                        Conditions(
                            true,
                            WEATHER.copy(observedAt = time(14.0), hours = day(0, ::calm), tomorrow = day(24, ::hot)),
                            AIR.copy(observedAt = time(14.0)),
                            emptyList(),
                        ),
                        0,
                    ),
                ),
                where = Whereabouts.Found(Fix.of(10.0, 10.0, 5.0, 0)!!),
            )
        assertNull(
            known
                .copy(conditionsArea = known.weatherPlace())
                .reportAt(0)
                .dayAt()
                .dangerTomorrow,
        )
    }

    private fun read(raw: String) =
        AnswerReader
            .conditions(
                Samples.CONDITIONS.replace("\"uv_index\":2.1,", "\"uv_index\":2.1,\"hours_tomorrow\":$raw,"),
                Samples.AREA,
            ).weather

    private fun raw(
        count: Int = 24,
        level: (Int) -> String = { "below" },
    ) = (0 until count).joinToString(",", "[", "]") {
        """{"at":"${midnight.plus(Duration.ofHours(24L + it))}","temperature_c":31.0,"level":"${level(it)}"}"""
    }

    @Test
    fun `reads the hours of tomorrow, and a fault in them changes nothing else`() {
        val without = AnswerReader.conditions(Samples.CONDITIONS, Samples.AREA).weather
        assertNull("an older server", without.tomorrow)
        assertEquals(24, read(raw()).tomorrow!!.size)
        for (text in listOf("null", "7", "{}", "[]", "[7]", raw(23), raw(25))) {
            val weather = read(text)
            assertEquals(text, emptyList<HeatHour>(), weather.tomorrow)
            assertEquals(text, without, weather.copy(tomorrow = null))
        }
        val far = "+999999999-12-31T00:00:00+05:30"
        val farAway = read(raw().replaceFirst("${midnight.plus(Duration.ofHours(24))}", far))
        assertEquals("a time at the end of all years", without, farAway.copy(tomorrow = null))
        assertEquals(emptyList<HeatHour>(), farAway.tomorrow)
        val strange =
            read(
                raw {
                    if (it == 5) {
                        "fine"
                    } else if (it == 13) {
                        "danger"
                    } else {
                        "below"
                    }
                },
            )
        assertEquals("only the danger is sure", listOf(HeatLevel.DANGER), strange.tomorrow!!.map { it.level })
        assertTrue(strange.complete)
    }
}
