package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.zip.CRC32
import kotlin.random.Random

class AlertsTest {
    private val tick = 2_000_000L
    private val home = Place(23.04, 72.54)
    private val zone = Samples.zone()
    private val day = Samples.NOW.atZone(CITY_TIME).toLocalDate()

    private fun check(
        memory: AlertMemory = AlertMemory(),
        time: Instant = Samples.NOW,
        now: Long = tick,
        zones: List<Zone> = emptyList(),
        conditions: Conditions = conditionsAt(time),
        place: Place? = home,
        zoneAge: Long = 0,
        conditionsAge: Long = 0,
        zonesFailed: Boolean = false,
        conditionsFailed: Boolean = false,
        brokenIds: List<String?> = emptyList(),
        conditionsArea: Area = Area.of(place ?: home),
    ): AlertDecision {
        val fix = place?.let { Fix.of(it.lat, it.lon, it.reachMetres / ACCURACY_FACTOR, now) }
        return Known(
            city = Loading(Loaded(Samples.CITY_READ, now)),
            zones = Loading(Loaded(ZoneList(time.minusMillis(zoneAge), zones, brokenIds), now - zoneAge), zonesFailed),
            lastConditions = Loading(Loaded(conditions, now - conditionsAge), conditionsFailed),
            conditionsArea = conditionsArea,
            where = fix?.let { Whereabouts.Found(it) } ?: Whereabouts.NotFound,
        ).alertsAt(now, memory)
    }

    private fun conditionsAt(
        time: Instant,
        heat: Boolean = false,
        aqi: Int = 40,
        hours: List<HeatHour>? = null,
    ): Conditions {
        val warnings =
            buildList {
                if (heat) add(Samples.warning(Severity.DANGER))
                if (airLevel(aqi) >= AirLevel.MODERATE) {
                    val severity = if (isDangerousAir(aqi)) Severity.DANGER else Severity.CAUTION
                    add(Warning("air", severity, "Air", null, airIndex = aqi))
                }
            }
        return Conditions(
            warnings.isEmpty(),
            Samples.WEATHER.copy(observedAt = time, hours = hours),
            Samples.AIR.copy(observedAt = time, overall = AirIndex(aqi, "Air")),
            warnings,
        )
    }

    @Test
    fun firstRunAndRestartWithAllThreeDangers() {
        val danger = conditionsAt(Samples.NOW, heat = true, aqi = 301)
        val first = check(zones = listOf(zone), conditions = danger)
        assertEquals(
            listOf(Alert.Zone(zone.id, zone.hazard, zone.expiresAt), Alert.Heat(day, true), Alert.Air(301)),
            first.show,
        )
        assertTrue(first.remove.isEmpty())
        val saved = first.memory.encode()
        assertFalse(saved.contains(home.lat.toString()))
        assertFalse(saved.contains(home.lon.toString()))
        assertFalse(saved.contains(zone.title))
        val again = check(AlertMemory.decode(saved), zones = listOf(zone), conditions = danger)
        assertTrue(again.show.isEmpty())
        assertTrue(again.remove.isEmpty())
        assertEquals(saved, again.memory.encode())
        assertTrue(check().show.isEmpty())
    }

    @Test
    fun twoZonesCanEndIndependentlyAndAClosedZoneNeverStarts() {
        val second = Samples.zone("second")
        val later = Samples.zone("later", startsAt = Samples.NOW.plusSeconds(1))
        val first = check(zones = listOf(zone, second, later))
        assertEquals(setOf(AlertKey.Zone(zone.id), AlertKey.Zone(second.id)), first.show.map { it.key }.toSet())
        val remove = check(first.memory, zones = listOf(second))
        assertEquals(listOf(AlertKey.Zone(zone.id)), remove.remove)
        val end = check(remove.memory, time = second.expiresAt, zones = listOf(second))
        assertEquals(listOf(AlertKey.Zone(second.id)), end.remove)
        assertTrue(end.show.isEmpty())
        assertTrue(check(end.memory, time = second.expiresAt, zones = listOf(second)).remove.isEmpty())
    }

    @Test
    fun uncertainBorderCountsButUnknownAndOutsideDoNot() {
        assertTrue(check(zones = listOf(zone), place = null).show.isEmpty())
        val justOutside = Place(23.04, 72.4999)
        assertTrue(check(zones = listOf(zone), place = justOutside).show.isEmpty())
        val first = check(zones = listOf(zone), place = justOutside.copy(reachMetres = 50.0))
        assertEquals(listOf(AlertKey.Zone(zone.id)), first.show.map { it.key })
        assertTrue(check(first.memory, zones = listOf(zone), place = null).remove.isEmpty())
        assertTrue(check(first.memory, zones = listOf(zone), place = justOutside).remove.isEmpty())
        assertTrue(check(first.memory, zones = listOf(zone)).show.isEmpty())
    }

    @Test
    fun zoneWorseningAndWordChangesNotifyButTimeAndGeometryEditsDoNot() {
        val caution = zone.copy(severity = Severity.CAUTION)
        val first = check(zones = listOf(caution))
        assertTrue(first.show.isEmpty())
        val danger = check(first.memory, zones = listOf(zone))
        assertEquals(1, danger.show.size)
        val changedTime = zone.copy(expiresAt = zone.expiresAt.plusSeconds(60), shape = Samples.zone().shape)
        val same = check(danger.memory, zones = listOf(changedTime))
        assertTrue(same.show.isEmpty())
        assertEquals(listOf(Alert.Zone(zone.id, zone.hazard, changedTime.expiresAt)), same.update)
        assertTrue(check(AlertMemory.decode(same.memory.encode()), zones = listOf(changedTime)).update.isEmpty())
        val changedWords = changedTime.copy(advice = Advice(null, listOf("Stay indoors."), Samples.SOURCE))
        val update = check(same.memory, zones = listOf(changedWords))
        assertEquals(1, update.show.size)
        assertTrue("one notice is enough", update.update.isEmpty())
        assertTrue(check(update.memory, zones = listOf(changedWords)).show.isEmpty())
        val eased = check(update.memory, zones = listOf(changedWords.copy(severity = Severity.CAUTION)))
        assertEquals(listOf(AlertKey.Zone(zone.id)), eased.remove)
        val outside = check(eased.memory, zones = listOf(changedWords), place = Place(23.04, 72.48))
        assertTrue(outside.show.isEmpty())
        assertEquals(1, check(outside.memory, zones = listOf(changedWords)).show.size)
    }

    @Test
    fun heatUsesRemainingHoursOfTodayAndCanWarnAgainAtMidnight() {
        val midnight = day.atStartOfDay(CITY_TIME).toInstant()
        val hour = Samples.NOW.atZone(CITY_TIME).hour

        fun withDangerAt(dangerHour: Int): Conditions {
            val hours =
                List(24) {
                    HeatHour(
                        midnight.plusSeconds(it * 3600L),
                        if (it ==
                            dangerHour
                        ) {
                            HeatLevel.DANGER
                        } else {
                            HeatLevel.BELOW
                        },
                    )
                }
            return conditionsAt(Samples.NOW, heat = true, hours = hours)
        }
        assertTrue(check(conditions = withDangerAt(hour - 1)).show.isEmpty())
        val later = check(conditions = withDangerAt(hour + 1))
        assertEquals(listOf(Alert.Heat(day, false)), later.show)
        assertTrue(check(later.memory, conditions = withDangerAt(hour)).show.isEmpty())
        val past = withDangerAt(hour - 1)
        val measured = past.copy(weather = past.weather.copy(measuredLevel = HeatLevel.DANGER))
        assertEquals(listOf(Alert.Heat(day, true)), check(conditions = measured).show)
        val tomorrow = midnight.plusSeconds(24 * 3600L)
        val next = conditionsAt(tomorrow, heat = true)
        assertTrue(check(later.memory, time = tomorrow, conditions = next, conditionsAge = 1).show.isEmpty())
        val newDay = check(later.memory, time = tomorrow, conditions = next)
        assertEquals(listOf(Alert.Heat(day.plusDays(1), true)), newDay.show)
        assertTrue(check(newDay.memory, conditions = withDangerAt(hour)).show.isEmpty())
        val future = conditionsAt(Samples.NOW)
        val tomorrowHours = listOf(HeatHour(tomorrow, HeatLevel.DANGER))
        val forecast = future.copy(weather = future.weather.copy(tomorrow = tomorrowHours))
        assertTrue(check(conditions = forecast).show.isEmpty())
    }

    @Test
    fun clockChangesAndRebootDoNotAdvanceEpisodes() {
        val danger = conditionsAt(Samples.NOW, heat = true, aqi = 500)
        val first = check(zones = listOf(zone), conditions = danger)
        // The wall clock is absent from Known and alertsAt. Answer times stay anchored to server time.
        val wallTimes = listOf(Samples.NOW.minusSeconds(86_400), Samples.NOW.plusSeconds(7 * 86_400))
        for ((index, wall) in wallTimes.withIndex()) {
            assertTrue(wall.atZone(CITY_TIME).toLocalDate() != day)
            val again = check(first.memory, now = tick + index * 60_000, zones = listOf(zone), conditions = danger)
            assertTrue(again.show.isEmpty())
            assertTrue(again.remove.isEmpty())
        }
        val memory = AlertMemory.decode(first.memory.encode())
        val restarted = check(memory, now = 1, zones = listOf(zone), conditions = danger)
        assertTrue(restarted.show.isEmpty())
        assertTrue(restarted.remove.isEmpty())
    }

    @Test
    fun airNeedsThreeHoursOfClearlyBetterDistinctMeasurements() {
        val first = check(conditions = conditionsAt(Samples.NOW, aqi = 301))
        val poor = check(first.memory, conditions = conditionsAt(Samples.NOW, aqi = 275))
        assertTrue(poor.remove.isEmpty())
        val better = check(poor.memory, conditions = conditionsAt(Samples.NOW, aqi = 190))
        assertTrue(better.remove.isEmpty())
        val threeHours = Samples.NOW.plusSeconds(3 * 3600L)
        val repeated = check(better.memory, time = threeHours, conditions = conditionsAt(Samples.NOW, aqi = 190))
        assertTrue(repeated.remove.isEmpty())
        val almost = threeHours.minusSeconds(1)
        val near = check(repeated.memory, time = almost, conditions = conditionsAt(almost, aqi = 190))
        assertTrue(near.remove.isEmpty())
        val memory = AlertMemory.decode(near.memory.encode())
        val clear = check(memory, time = threeHours, conditions = conditionsAt(threeHours))
        assertEquals(listOf(AlertKey.Air), clear.remove)
        val worse = conditionsAt(threeHours, aqi = 310)
        assertEquals(listOf(Alert.Air(310)), check(clear.memory, time = threeHours, conditions = worse).show)
        val later = threeHours.plusSeconds(1)
        assertTrue(check(better.memory, time = later, conditions = conditionsAt(later)).remove.isEmpty())
        val resumed = check(near.memory, time = threeHours, conditions = worse)
        assertTrue(resumed.show.isEmpty())
        assertTrue(check(resumed.memory, time = threeHours, conditions = conditionsAt(threeHours)).remove.isEmpty())
    }

    @Test
    fun worstAirNumberAndDangerWarningEachCount() {
        val base = conditionsAt(Samples.NOW)
        val withWorst = base.copy(air = base.air.copy(worst = 401))
        assertEquals(listOf(Alert.Air(401)), check(conditions = withWorst).show)
        val explicit = base.copy(nothingFound = false, warnings = listOf(Samples.warning(Severity.DANGER, "air")))
        assertEquals(listOf(Alert.Air(40)), check(conditions = explicit).show)
    }

    @Test
    fun failedOrOldZonesCanNeitherStartNorRemoveAnAlert() {
        val first = check(zones = listOf(zone))
        val changed = zone.copy(title = "New title")
        val second = Samples.zone("unseen")
        val variants =
            listOf(
                check(first.memory, zones = listOf(changed, second), zonesFailed = true),
                check(first.memory, zones = listOf(second), zoneAge = TRUST_ZONES_MS + 1),
                check(first.memory, zonesFailed = true),
            )
        for (result in variants) {
            assertTrue(result.show.isEmpty())
            assertTrue(result.remove.isEmpty())
            assertEquals(first.memory.encode(), result.memory.encode())
        }
    }

    @Test
    fun failedOldOrWrongAreaConditionsNeverChangeNotifications() {
        val hot = conditionsAt(Samples.NOW, heat = true, aqi = 320)
        val first = check(conditions = hot)
        val quiet = conditionsAt(Samples.NOW)
        for (answer in listOf(hot, quiet)) {
            val saved = if (answer == hot) AlertMemory() else first.memory
            val cases =
                listOf(
                    check(saved, conditions = answer, conditionsFailed = true),
                    check(saved, conditions = answer, conditionsAge = TRUST_CONDITIONS_MS + 1),
                    check(saved, conditions = answer, conditionsArea = Area(240, 720)),
                    check(
                        saved,
                        conditions =
                            answer.copy(
                                weather = answer.weather.copy(stale = true),
                                air = answer.air.copy(stale = true),
                            ),
                    ),
                    check(
                        saved,
                        conditions =
                            answer.copy(
                                weather = answer.weather.copy(observedAt = Samples.NOW.minusSeconds(10_801)),
                                air = answer.air.copy(observedAt = Samples.NOW.plusSeconds(1_801)),
                            ),
                    ),
                )
            for (result in cases) {
                assertTrue(result.show.isEmpty())
                assertTrue(result.remove.isEmpty())
                assertEquals(saved.encode(), result.memory.encode())
            }
        }
    }

    @Test
    fun readableZonesSurviveBrokenKeptAndDuplicateNeighboursWithoutClearingOrDowngrading() {
        val first = check(zones = listOf(zone))
        val second = Samples.zone("second")
        val caution = zone.copy(severity = Severity.CAUTION)
        val kept = Samples.zone("old").copy(isKept = true)
        val variants =
            listOf(
                check(first.memory, zones = listOf(second), brokenIds = listOf(null)),
                check(first.memory, zones = listOf(second, caution), brokenIds = listOf("broken")),
                check(first.memory, zones = listOf(caution, caution, second)),
                check(first.memory, zones = listOf(kept, second)),
            )
        for (partial in variants) {
            assertEquals(listOf(AlertKey.Zone(second.id)), partial.show.map { it.key })
            assertTrue(partial.remove.isEmpty())
            val full = check(AlertMemory.decode(partial.memory.encode()), zones = listOf(zone, second))
            assertTrue(full.show.isEmpty())
            assertTrue(full.remove.isEmpty())
            assertEquals(listOf(AlertKey.Zone(zone.id)), check(full.memory, zones = listOf(second)).remove)
        }
        val duplicate = check(zones = listOf(zone, zone, second))
        assertEquals(listOf(zone, second).map { AlertKey.Zone(it.id) }, duplicate.show.map { it.key })
    }

    private fun partialAnswers(answer: Conditions): List<Conditions> {
        val weather = answer.weather
        val midnight = day.atStartOfDay(CITY_TIME).toInstant()
        val hours = List(24) { HeatHour(midnight.plusSeconds(it * 3600L), HeatLevel.BELOW) }
        return listOf(
            answer.copy(hasBrokenWarnings = true),
            answer.copy(isUnsure = true),
            answer.copy(hidesDanger = true),
            answer.copy(weather = weather.copy(complete = false)),
            answer.copy(weather = weather.copy(complete = false, hours = hours.drop(1))),
            answer.copy(air = answer.air.copy(complete = false, hasBrokenNumbers = true)),
        )
    }

    @Test
    fun partialWarningsAndReadingsShowOnceAndNeverEstablishRecovery() {
        val danger = conditionsAt(Samples.NOW, heat = true, aqi = 320)
        val hot = danger.copy(weather = danger.weather.copy(measuredLevel = HeatLevel.DANGER))
        for (answer in partialAnswers(hot)) {
            val partial = check(conditions = answer)
            assertEquals(listOf(Alert.Heat(day, true), Alert.Air(320)), partial.show)
            val full = check(AlertMemory.decode(partial.memory.encode()), conditions = hot)
            assertTrue(full.show.isEmpty())
            assertTrue(full.remove.isEmpty())
        }

        val first = check(conditions = hot)
        val recovering = check(first.memory, conditions = conditionsAt(Samples.NOW))
        val later = Samples.NOW.plusSeconds(3 * 3600L)
        for (answer in partialAnswers(conditionsAt(later))) {
            for (saved in listOf(first.memory, recovering.memory)) {
                val partial = check(saved, time = later, conditions = answer)
                assertTrue(partial.remove.isEmpty())
                assertTrue(partial.show.isEmpty())
                assertEquals(saved.encode(), partial.memory.encode())
            }
        }
        val full = check(recovering.memory, time = later)
        assertEquals(listOf(AlertKey.Heat, AlertKey.Air), full.remove)
        val returned = conditionsAt(later, heat = true, aqi = 320)
        val again = listOf(Alert.Heat(day, true), Alert.Air(320))
        assertEquals(again, check(full.memory, time = later, conditions = returned).show)
    }

    @Test
    fun heatThatComesBackOnTheSameDayAlertsAgainOnlyAfterAConfirmedWithdrawal() {
        fun hot(time: Instant) = conditionsAt(time, heat = true)
        val first = check(conditions = hot(Samples.NOW))
        assertEquals(listOf(Alert.Heat(day, true)), first.show)
        // Around the limit: calm for a moment is not over, and the same danger is not said again and again.
        var memory = first.memory
        for (quarter in 1..8) {
            val time = Samples.NOW.plusSeconds(quarter * 900L)
            val answer = if (quarter % 2 == 0) hot(time) else conditionsAt(time)
            val result = check(memory, time = time, conditions = answer)
            assertTrue("check $quarter", result.show.isEmpty() && result.remove.isEmpty())
            memory = AlertMemory.decode(result.memory.encode())
        }
        val calmFrom = Samples.NOW.plusSeconds(9 * 900L)
        memory = check(memory, time = calmFrom, conditions = conditionsAt(calmFrom)).memory
        val calm = calmFrom.plusSeconds(3 * 3600L)
        val stale = check(memory, time = calm, conditions = conditionsAt(calmFrom))
        assertTrue("one measurement twice proves nothing", stale.remove.isEmpty())
        val withdrawn = check(AlertMemory.decode(stale.memory.encode()), time = calm, conditions = conditionsAt(calm))
        assertEquals(listOf(AlertKey.Heat), withdrawn.remove)
        val saved = AlertMemory.decode(withdrawn.memory.encode())
        val back = check(saved, time = calm.plusSeconds(900), conditions = hot(calm.plusSeconds(900)))
        assertEquals(listOf(Alert.Heat(day, true)), back.show)
        val same = check(back.memory, time = calm.plusSeconds(1800), conditions = hot(calm.plusSeconds(1800)))
        assertTrue(same.show.isEmpty())
        val yesterday = Samples.NOW.minusSeconds(86_400)
        assertTrue(
            "never for an earlier date",
            check(saved, time = yesterday, conditions = hot(yesterday)).show.isEmpty(),
        )
    }

    @Test
    fun yesterdaysHeatIsTakenBackAtOnce() {
        val first = check(conditions = conditionsAt(Samples.NOW, heat = true))
        val tomorrow = Samples.NOW.plusSeconds(86_400)
        assertEquals(listOf(AlertKey.Heat), check(first.memory, time = tomorrow).remove)
    }

    @Test
    fun memorySavedByTheVersionBeforeStillDecodes() {
        fun signed(body: String) = body + CRC32().apply { update(body.toByteArray(Charsets.UTF_8)) }.value.toString(16)
        val words = "A".repeat(43)
        val old = signed("alerts-1\n$day 1 1\n${Samples.NOW} ${Samples.NOW}\nem9uZQ $words DANGER 1\n")
        val memory = AlertMemory.decode(old)
        assertTrue(memory.hasCityAlert)
        val danger = conditionsAt(Samples.NOW, heat = true, aqi = 320)
        val next = check(memory, conditions = danger)
        assertTrue(next.show.isEmpty())
        assertEquals("the zone is remembered", listOf(AlertKey.Zone("zone")), next.remove)
        val still = check(memory, zones = listOf(zone.copy(id = "zone")), place = null)
        assertEquals("its end was not saved", listOf(zone.expiresAt), still.update.map { it.expiresAt })
    }

    @Test
    fun aNewEndOnlyCountsFromAZoneThatCanBeTrusted() {
        val first = check(zones = listOf(zone))
        val longer = zone.copy(expiresAt = zone.expiresAt.plusSeconds(3600))
        val shorter = zone.copy(expiresAt = zone.expiresAt.minusSeconds(60))
        for (changed in listOf(longer, shorter)) {
            assertEquals(1, check(first.memory, zones = listOf(changed), brokenIds = listOf(null)).update.size)
            assertEquals(1, check(first.memory, zones = listOf(changed), place = null).update.size)
        }
        val ignored =
            listOf(
                check(first.memory, zones = listOf(longer), zonesFailed = true),
                check(first.memory, zones = listOf(longer), zoneAge = TRUST_ZONES_MS + 1),
                check(first.memory, zones = listOf(longer, shorter)),
                check(first.memory, zones = listOf(longer.copy(isKept = true))),
                check(first.memory, zones = listOf(longer.copy(severity = Severity.CAUTION))),
                check(first.memory, zones = listOf(zone.copy(expiresAt = Samples.NOW)), brokenIds = listOf(null)),
                check(zones = listOf(longer), place = null),
            )
        for (result in ignored) assertTrue(result.update.isEmpty())
    }

    @Test
    fun freshWarningsStillCountWhenAnotherWarningAndTheAirNumberAreBroken() {
        val full = conditionsAt(Samples.NOW, heat = true, aqi = 320)
        val partial =
            full.copy(
                hasBrokenWarnings = true,
                warnings = full.warnings.map { it.copy(airIndex = null) },
                air = full.air.copy(overall = null, complete = false, hasBrokenNumbers = true),
            )
        val first = check(conditions = partial)
        assertEquals(listOf(Alert.Heat(day, true), Alert.Air(null)), first.show)
        assertTrue(check(first.memory, conditions = full).show.isEmpty())
    }

    @Test
    fun remainingHotHourAndWorstPollutantCountEvenWithoutReadableWarnings() {
        val start = day.atStartOfDay(CITY_TIME).toInstant()
        val hours =
            List(24) {
                val level = if (it == 18) HeatLevel.DANGER else HeatLevel.BELOW
                HeatHour(start.plusSeconds(it * 3600L), level)
            }
        val full = conditionsAt(Samples.NOW, heat = true, aqi = 401, hours = hours)
        val partial =
            full.copy(
                warnings = emptyList(),
                hasBrokenWarnings = true,
                isUnsure = true,
                hidesDanger = true,
                weather = full.weather.copy(complete = false, hours = hours.drop(1)),
                air = Samples.AIR.copy(complete = false, hasBrokenNumbers = true, worst = 401),
            )
        val expected = listOf(Alert.Heat(day, false), Alert.Air(401))
        for (answer in listOf(partial, partial.copy(weather = partial.weather.copy(hours = listOf(hours[18]))))) {
            val first = check(conditions = answer)
            assertEquals(expected, first.show)
            assertTrue(check(first.memory, conditions = full).show.isEmpty())
            assertTrue(check(conditions = answer, conditionsFailed = true).show.isEmpty())
            assertTrue(check(conditions = answer, conditionsAge = TRUST_CONDITIONS_MS + 1).show.isEmpty())
        }
    }

    @Test
    fun keptWarningsAloneNeverTriggerAlertsOrHideNewEvidence() {
        val hot = conditionsAt(Samples.NOW, heat = true, aqi = 320)
        val kept = hot.copy(air = Samples.AIR, warnings = hot.warnings.map { it.copy(keptFrom = tick - 1) })
        assertTrue(check(conditions = kept).show.isEmpty())
        val fresh = kept.copy(weather = kept.weather.copy(measuredLevel = HeatLevel.DANGER), air = hot.air)
        assertEquals(listOf(Alert.Heat(day, true), Alert.Air(320)), check(conditions = fresh).show)
    }

    @Test
    fun manyZonesStayBoundedAndAllShownZonesCanBeRemovedAfterRestart() {
        var memory = AlertMemory()
        repeat(8) { batch ->
            val zones = List(500) { Samples.zone("batch-$batch-zone-$it-\n-नि") }
            val result = check(memory, zones = zones)
            assertEquals(500, result.show.size)
            assertEquals(if (batch == 0) 0 else 500, result.remove.size)
            val saved = result.memory.encode()
            assertTrue(saved.length < 250_000)
            memory = AlertMemory.decode(saved)
            val repeat = check(memory, zones = zones)
            assertTrue(repeat.show.isEmpty())
            assertTrue(repeat.remove.isEmpty())
        }
        assertEquals(500, check(memory).remove.size)
    }

    @Test
    fun theLargestMemoryStillDecodes() {
        val zones = List(1024) { Samples.zone("$it-".padEnd(128, 'x')).copy(expiresAt = zone.expiresAt.plusNanos(1)) }
        val saved = check(zones = zones).memory.encode()
        assertEquals(saved, AlertMemory.decode(saved).encode())
        assertTrue(check(AlertMemory.decode(saved), zones = zones).show.isEmpty())
    }

    @Test
    fun damagedOversizedAndUnknownStateReadAsEmpty() {
        val saved = check(zones = listOf(zone)).memory.encode()
        val otherBody = saved.substring(0, saved.lastIndexOf('\n') + 1).replaceFirst(Regex("alerts-."), "alerts-9")
        val otherChecksum = CRC32().apply { update(otherBody.toByteArray(Charsets.UTF_8)) }.value.toString(16)
        val corrupt =
            listOf(
                null,
                "",
                saved.dropLast(1),
                otherBody + otherChecksum,
                saved.replaceFirst("DANGER", "CAUTION"),
                "x".repeat(300_001),
            )
        for (text in corrupt) {
            assertEquals(AlertMemory().encode(), AlertMemory.decode(text).encode())
            assertEquals(1, check(AlertMemory.decode(text), zones = listOf(zone)).show.size)
        }
    }

    @Test
    fun seededChecksEmitEachNewDangerAndNeverRepeatAnUnchangedOne() {
        val random = Random(149)
        val candidates = List(12) { Samples.zone("seed-$it") }
        val seen = mutableMapOf<String, Zone>()
        val shown = mutableSetOf<String>()
        val heatDays = mutableSetOf<LocalDate>()
        var airShown = false
        var memory = AlertMemory()
        repeat(600) { step ->
            val time = Samples.NOW.plusSeconds(step * 900L)
            val available =
                candidates.mapNotNull {
                    when (random.nextInt(5)) {
                        0 -> null
                        1 -> it.copy(severity = Severity.CAUTION, expiresAt = time.plusSeconds(3600))
                        else -> it.copy(title = "Edition ${random.nextInt(3)}", expiresAt = time.plusSeconds(3600))
                    }
                }
            val badZones = random.nextInt(8) == 0
            val badConditions = random.nextInt(8) == 0
            val partialZones = random.nextBoolean()
            val partialConditions = random.nextBoolean()
            val dangerToday = random.nextBoolean()
            val badAirNow = random.nextBoolean()
            val conditions = conditionsAt(time, heat = dangerToday, aqi = if (badAirNow) 320 else 275)
            val answer = if (partialConditions) conditions.copy(hasBrokenWarnings = true) else conditions
            val expected = mutableSetOf<AlertKey>()
            val removed = mutableSetOf<AlertKey.Zone>()
            if (!badZones && !partialZones) {
                val stillDangerous = available.filter { it.severity == Severity.DANGER }.map { it.id }.toSet()
                (shown - stillDangerous).mapTo(removed) { AlertKey.Zone(it) }
                shown.retainAll(stillDangerous)
            }
            if (!badZones) {
                for (candidate in available) {
                    if (partialZones && candidate.severity == Severity.CAUTION) continue
                    val old = seen[candidate.id]
                    // Without its notice, a danger that comes back or goes on is a new one for the person.
                    val isGone = candidate.id !in shown || (old != null && old.expiresAt <= time)
                    if (candidate.severity == Severity.DANGER &&
                        (old == null || old.severity == Severity.CAUTION || old.title != candidate.title || isGone)
                    ) {
                        assertTrue(expected.add(AlertKey.Zone(candidate.id)))
                        shown.add(candidate.id)
                    }
                    if (old != null || candidate.id in shown) seen[candidate.id] = candidate
                }
            }
            if (!badConditions) {
                if (dangerToday && heatDays.add(time.atZone(CITY_TIME).toLocalDate())) expected.add(AlertKey.Heat)
                if (badAirNow && !airShown) {
                    expected.add(AlertKey.Air)
                    airShown = true
                }
            }
            val result =
                check(
                    memory,
                    time,
                    zones = available,
                    conditions = answer,
                    brokenIds = if (partialZones) listOf(null) else emptyList(),
                    zonesFailed = badZones,
                    conditionsFailed = badConditions,
                )
            if (partialConditions) assertFalse(AlertKey.Heat in result.remove)
            assertEquals("check $step", expected, result.show.map { it.key }.toSet())
            assertEquals("check $step", expected.size, result.show.size)
            assertEquals("check $step", removed, result.remove.filterIsInstance<AlertKey.Zone>().toSet())
            memory = if (random.nextBoolean()) AlertMemory.decode(result.memory.encode()) else result.memory
        }
    }

    private fun withoutZones(
        conditions: Conditions,
        failed: Boolean = true,
        now: Long = tick,
    ) = Known(
        city = Loading(Loaded(Samples.CITY_READ, tick)),
        zones = Loading(failed = failed),
        lastConditions = Loading(Loaded(conditions, tick)),
        conditionsArea = Area.of(home),
        where = Whereabouts.Found(Fix.of(home.lat, home.lon, 5.0, now)!!),
    )

    /** Its notice went away at the old end, so the danger is on nobody's phone any more. */
    @Test
    fun aZoneThatGoesOnAfterItsOldEndIsSaidAgainOnce() {
        val first = check(zones = listOf(zone))
        val longer = zone.copy(expiresAt = zone.expiresAt.plusSeconds(6 * 3600))
        val justBefore = check(first.memory, zone.expiresAt.minusSeconds(1), zones = listOf(longer))
        assertTrue(justBefore.show.isEmpty())
        assertEquals(listOf(Alert.Zone(zone.id, zone.hazard, longer.expiresAt)), justBefore.update)
        for (late in listOf(0L, 600L)) {
            val time = zone.expiresAt.plusSeconds(late)
            val again = check(first.memory, time, zones = listOf(longer))
            assertEquals(listOf(Alert.Zone(zone.id, zone.hazard, longer.expiresAt)), again.show)
            assertTrue(again.update.isEmpty())
            assertTrue(again.remove.isEmpty())
            val saved = checkNotNull(AlertMemory.decode(again.memory.encode()))
            assertTrue(check(saved, time.plusSeconds(900), zones = listOf(longer)).show.isEmpty())
        }
    }

    @Test
    fun aZoneThatWasTakenBackAndReturnsIsSaidAgain() {
        val first = check(zones = listOf(zone))
        val gone = check(first.memory, Samples.NOW.plusSeconds(60))
        assertEquals(listOf(AlertKey.Zone(zone.id)), gone.remove)
        val back = check(gone.memory, Samples.NOW.plusSeconds(120), zones = listOf(zone))
        assertEquals(listOf(Alert.Zone(zone.id, zone.hazard, zone.expiresAt)), back.show)
        assertTrue(check(back.memory, Samples.NOW.plusSeconds(180), zones = listOf(zone)).show.isEmpty())
    }

    @Test
    fun heatAndAirAreFoundWhenTheZonesFail() {
        val danger = conditionsAt(Samples.NOW, heat = true, aqi = 301)
        val expected = listOf(Alert.Heat(day, true), Alert.Air(301))
        assertEquals(expected, withoutZones(danger.copy(serverNow = Samples.NOW)).alertsAt(tick).show)
        assertTrue("an older server has no time", withoutZones(danger).alertsAt(tick).show.isEmpty())
        val shown = withoutZones(danger.copy(serverNow = Samples.NOW)).alertsAt(tick).memory
        val calm = conditionsAt(Samples.NOW).copy(serverNow = Samples.NOW)
        assertTrue(
            "no zone is ever taken away",
            withoutZones(calm).alertsAt(tick, shown).remove.none { it is AlertKey.Zone },
        )
    }

    @Test
    fun withoutZonesNoHourLooksCalm() {
        val calm = conditionsAt(Samples.NOW).copy(serverNow = Samples.NOW)
        assertEquals("the zones may still come", null, withoutZones(calm, failed = false).reportAt(tick).serverNow)
        val report = withoutZones(calm, now = tick + 60_000).reportAt(tick + 60_000)
        assertEquals("it goes on", Samples.NOW.plusSeconds(60), report.serverNow)
        assertEquals(Headline.CantCheck, report.dayAt().headline)
        assertTrue(Band.BELOW !in report.dayAt().bands)
        assertTrue(report.goodTime().windows.isEmpty())
    }
}
