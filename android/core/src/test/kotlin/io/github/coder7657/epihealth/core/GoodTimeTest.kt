package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

class GoodTimeTest {
    private val midnight = Instant.parse("2026-05-09T18:30:00Z")

    private fun at(minute: Int): Instant = midnight.plusSeconds(minute * 60L)

    private fun hours(day: Int): List<HeatHour> = List(24) { HeatHour(at(day * 1440 + it * 60), HeatLevel.BELOW, 28.0) }

    private fun known(
        now: Instant,
        today: List<HeatHour> = hours(0),
        tomorrow: List<HeatHour>? = hours(1),
        warnings: List<Warning> = emptyList(),
        zones: List<Zone> = emptyList(),
        outside: Boolean = false,
        air: Air = Samples.AIR.copy(observedAt = now),
    ): Known {
        val conditions =
            Conditions(
                nothingFound = warnings.isEmpty(),
                weather = Samples.WEATHER.copy(observedAt = now, hours = today, tomorrow = tomorrow),
                air = air,
                warnings = warnings,
            )
        val known =
            Known(
                city = Loading(Loaded(Samples.CITY_READ, 0)),
                zones = Loading(Loaded(ZoneList(now, zones), 0)),
                lastConditions = Loading(Loaded(conditions, 0)),
                where = Whereabouts.Found(Fix.of(if (outside) 10.0 else 23.06, 72.56, 5.0, 0)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace())
    }

    private fun window(
        start: Int,
        end: Int,
    ) = GoodTimeWindow(at(start), at(end), start >= 1440)

    @Test
    fun `a normal day starts at the exact server time and splits at midnight`() {
        val now = at(542).plusSeconds(17)
        val result = known(now).reportAt(0).goodTime()
        assertEquals(GoodTime(listOf(GoodTimeWindow(now, at(1440), false), window(1440, 2880)), null, null), result)
        assertTrue(result.isLaterAirUnknown)
    }

    @Test
    fun `afternoon heat interrupts the run for both caution and danger`() {
        val today =
            hours(0).mapIndexed { hour, value ->
                when (hour) {
                    12, 16 -> value.copy(level = HeatLevel.CAUTION)
                    in 13..15 -> value.copy(level = HeatLevel.DANGER)
                    else -> value
                }
            }
        val heat = Samples.warning(Severity.DANGER)
        val result = known(at(540), today = today, warnings = listOf(heat)).reportAt(0).goodTime()
        assertEquals(listOf(window(540, 720), window(1020, 1440), window(1440, 2880)), result.windows)
    }

    @Test
    fun `danger for both days leaves heat as the reason`() {
        val result =
            known(
                at(540),
                today = hours(0).map { it.copy(level = HeatLevel.DANGER) },
                tomorrow = hours(1).map { it.copy(level = HeatLevel.DANGER) },
                warnings = listOf(Samples.warning(Severity.DANGER)),
            ).reportAt(0).goodTime()
        assertEquals(GoodTime(emptyList(), NoGoodTimeReason.HEAT, NoGoodTimeReason.HEAT), result)
    }

    @Test
    fun `bad and dangerous air now rule out later hours too`() {
        for (index in listOf(250, 350)) {
            val air = Samples.warning(Severity.CAUTION, "air").copy(airIndex = index)
            val result = known(at(540), warnings = listOf(air)).reportAt(0).goodTime()
            assertEquals(GoodTime(emptyList(), NoGoodTimeReason.AIR, NoGoodTimeReason.AIR), result)
            assertTrue(result.isLaterAirUnknown)
        }
    }

    @Test
    fun `moderate air alone allows windows even when the dial shows caution`() {
        val air = Samples.warning(Severity.CAUTION, "air").copy(airIndex = 150)
        val report = known(at(540), warnings = listOf(air)).reportAt(0)
        assertEquals(Band.CAUTION, report.dayAt().bands[9])
        assertEquals(Band.CAUTION, report.dayAt().bands[24])
        assertEquals(
            GoodTime(listOf(window(540, 1440), window(1440, 2880)), null, null, airNeedsCare = true),
            report.goodTime(),
        )
    }

    @Test
    fun `moderate air leaves heat caution zones and missing hours in effect`() {
        val air = Samples.warning(Severity.CAUTION, "air").copy(airIndex = 150)
        val today =
            hours(0)
                .map { if (it.at == at(600)) it.copy(level = HeatLevel.CAUTION) else it }
                .filterNot { it.at == at(660) }
        val zone = Samples.zone(severity = Severity.CAUTION, startsAt = at(727), expiresAt = at(765))
        val result = known(at(540), today = today, warnings = listOf(air), zones = listOf(zone)).reportAt(0).goodTime()
        assertEquals(
            GoodTime(listOf(window(540, 600), window(780, 1440), window(1440, 2880)), null, null, airNeedsCare = true),
            result,
        )
    }

    @Test
    fun `stale or unavailable air is unknown even with a moderate advisory`() {
        val now = at(540)
        val warning = Samples.warning(Severity.CAUTION, "air").copy(airIndex = 150)
        for (air in listOf(Air.UNREADABLE, Samples.AIR.copy(observedAt = now, stale = true))) {
            val result = known(now, warnings = listOf(warning), air = air).reportAt(0).goodTime()
            assertEquals(GoodTime(emptyList(), NoGoodTimeReason.NOT_KNOWN, NoGoodTimeReason.NOT_KNOWN), result)
        }
    }

    @Test
    fun `a zone blocks the hours it overlaps even if it opens and ends partway through them`() {
        val zone = Samples.zone(startsAt = at(612), expiresAt = at(680))
        val expected = listOf(window(540, 600), window(720, 1440), window(1440, 2880))
        assertEquals(expected, known(at(540), zones = listOf(zone)).reportAt(0).goodTime().windows)

        val allDay = zone.copy(startsAt = at(540), expiresAt = at(1440))
        val result = known(at(540), zones = listOf(allDay)).reportAt(0).goodTime()
        assertEquals(GoodTime(listOf(window(1440, 2880)), NoGoodTimeReason.ZONE, null), result)
    }

    @Test
    fun `a zone that ended earlier in the current hour leaves the remaining time available`() {
        val zone = Samples.zone(startsAt = at(500), expiresAt = at(542))
        val now = at(542).plusSeconds(1)
        val result = known(now, zones = listOf(zone)).reportAt(0).goodTime()
        assertEquals(listOf(GoodTimeWindow(now, at(1440), false), window(1440, 2880)), result.windows)
    }

    @Test
    fun `missing and unknown hours each interrupt a run`() {
        val today =
            hours(0)
                .map { if (it.at == at(660)) it.copy(level = HeatLevel.UNKNOWN) else it }
                .filterNot { it.at == at(600) }
        val result = known(at(540), today = today).reportAt(0).goodTime()
        assertEquals(listOf(window(540, 600), window(720, 1440), window(1440, 2880)), result.windows)
    }

    @Test
    fun `a hotter measurement can leave the current hour unknown`() {
        val current = known(at(542), warnings = listOf(Samples.warning(Severity.DANGER)))
        val conditions = current.lastConditions.last!!.value
        val weather = conditions.weather.copy(observedAt = at(535), measuredLevel = HeatLevel.DANGER)
        val known = current.copy(lastConditions = Loading(Loaded(conditions.copy(weather = weather), 0)))

        val result = known.reportAt(0).goodTime()

        assertEquals(listOf(window(600, 1440), window(1440, 2880)), result.windows)
    }

    @Test
    fun `without tomorrow's hours only today can be offered`() {
        for (tomorrow in listOf(null, emptyList(), hours(0))) {
            val result = known(at(540), tomorrow = tomorrow).reportAt(0).goodTime()
            assertEquals(GoodTime(listOf(window(540, 1440)), null, NoGoodTimeReason.NOT_KNOWN), result)
        }
    }

    @Test
    fun `stale and broken answers and locations outside the city cannot be checked`() {
        val current = known(at(540))
        val stale =
            current.copy(
                lastConditions = Loading(Loaded(current.lastConditions.last!!.value, -TRUST_CONDITIONS_MS - 1)),
            )
        val broken = current.copy(lastConditions = current.lastConditions.failed())
        val brokenZones = current.copy(zones = Loading(Loaded(ZoneList(at(540), emptyList(), listOf(null)), 0)))
        val expected = GoodTime(emptyList(), NoGoodTimeReason.NOT_KNOWN, NoGoodTimeReason.NOT_KNOWN)
        for (case in listOf(stale, broken, brokenZones, known(at(540), outside = true))) {
            assertEquals(expected, case.reportAt(0).goodTime())
        }
    }

    @Test
    fun `midnight switches the forecast days and invalidates yesterday's answer`() {
        val before = at(1440).minusSeconds(1)
        val current = known(before)
        assertEquals(
            listOf(GoodTimeWindow(before, at(1440), false), window(1440, 2880)),
            current.reportAt(0).goodTime().windows,
        )
        assertEquals(
            GoodTime(emptyList(), NoGoodTimeReason.NOT_KNOWN, NoGoodTimeReason.NOT_KNOWN),
            current.reportAt(2_000).goodTime(),
        )
        val after = at(1440).plusSeconds(1)
        val renewed = known(after, today = hours(1), tomorrow = hours(2)).reportAt(0).goodTime()
        assertEquals(
            listOf(GoodTimeWindow(after, at(2880), false), GoodTimeWindow(at(2880), at(4320), true)),
            renewed.windows,
        )
    }

    @Test
    fun `at an exact hour neither the preceding heat nor a zone ending there blocks the run`() {
        val today = hours(0).map { if (it.at == at(480)) it.copy(level = HeatLevel.DANGER) else it }
        val zone = Samples.zone(startsAt = at(480), expiresAt = at(540))
        val result = known(at(540), today = today, zones = listOf(zone)).reportAt(0).goodTime()
        assertEquals(listOf(window(540, 1440), window(1440, 2880)), result.windows)
    }

    @Test
    fun `runs match an independent minute by minute check`() {
        val random = Random(861)
        repeat(100) { round ->
            val now = random.nextInt(1440)
            val levels = List(48) { HeatLevel.entries.random(random).takeIf { random.nextInt(5) != 0 } }
            val airTrouble = (AirTrouble.entries + listOf(null)).random(random)
            val unknownAir = random.nextInt(6) == 0
            val brokenZones = random.nextInt(6) == 0
            val spans =
                List(random.nextInt(6)) {
                    val start = random.nextInt(2880)
                    start until minOf(2880, start + random.nextInt(1, 180))
                }
            val zones =
                spans.mapIndexed { index, minutes ->
                    Samples.zone(id = "$index", startsAt = at(minutes.first), expiresAt = at(minutes.last + 1))
                }
            val hours = levels.mapIndexedNotNull { hour, level -> level?.let { HeatHour(at(hour * 60), it, 28.0) } }
            val aqi =
                when (airTrouble) {
                    null -> 40
                    AirTrouble.CARE -> 150
                    AirTrouble.BAD -> 250
                    AirTrouble.DANGEROUS -> 350
                }
            val warning = Samples.warning(Severity.CAUTION, "air").copy(airIndex = aqi)
            val current =
                known(
                    at(now),
                    today = hours.filter { it.at < at(1440) },
                    tomorrow = hours.filter { it.at >= at(1440) },
                    warnings = if (airTrouble == null) emptyList() else listOf(warning),
                    zones = zones,
                    air = Samples.AIR.copy(overall = AirIndex(aqi, "Test"), observedAt = at(now), stale = unknownAir),
                )
            val known =
                if (brokenZones) {
                    current.copy(zones = Loading(Loaded(ZoneList(at(now), zones, listOf(null)), 0)))
                } else {
                    current
                }
            val result = known.reportAt(0).goodTime()
            assertEquals("round $round", airTrouble == AirTrouble.CARE && !unknownAir, result.airNeedsCare)

            val airAllowsWindows = !unknownAir && (airTrouble == null || airTrouble == AirTrouble.CARE)
            val offered =
                BooleanArray(2880) { minute ->
                    val time = at(minute)
                    result.windows.any { it.start <= time && time < it.end }
                }
            for (hour in now / 60 until 48) {
                val remaining = maxOf(now, hour * 60) until (hour + 1) * 60
                val clear =
                    remaining.all { minute ->
                        airAllowsWindows && !brokenZones && levels[minute / 60] == HeatLevel.BELOW &&
                            spans.none { minute in it }
                    }
                for (minute in remaining) assertEquals("round $round, minute $minute", clear, offered[minute])
            }
            assertTrue("round $round", (0 until now).none { offered[it] })
        }
    }
}
