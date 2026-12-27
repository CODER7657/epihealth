package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Samples.AIR
import io.github.coder7657.epihealth.core.Samples.CALM
import io.github.coder7657.epihealth.core.Samples.CITY_READ
import io.github.coder7657.epihealth.core.Samples.NOW
import io.github.coder7657.epihealth.core.Samples.WEATHER
import io.github.coder7657.epihealth.core.Samples.warning
import io.github.coder7657.epihealth.core.Samples.zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    private val start = 1_000_000L
    private val minute = 60_000L

    private fun found(
        lat: Double = 23.0625,
        lon: Double = 72.6875,
        accuracy: Double = 5.0,
        at: Long = start,
        isTest: Boolean = false,
    ) = Whereabouts.Found(Fix.of(lat, lon, accuracy, at, isTest)!!)

    private fun zones(vararg zones: Zone) = Loading(Loaded(ZoneList(NOW, zones.toList()), start))

    private fun conditions(value: Conditions = CALM) = Loading(Loaded(value, start))

    /** All fresh, and the person is outside every zone. */
    private val calm = Known(Loading(Loaded(CITY_READ, start)), zones(), conditions(), where = found())
    private val inside = found(lon = 72.5625)

    /** The weather was asked for the right area. */
    private fun Known.report(now: Long) = copy(conditionsArea = weatherPlace()).reportAt(now)

    private fun Known.heading(after: Long = 0) = report(start + after).heading

    private fun Known.gaps(after: Long = 0) = report(start + after).gaps

    @Test
    fun `nothing found needs everything`() {
        assertEquals(Heading.NOTHING_FOUND, calm.heading())
        assertEquals(emptyList<Gap>(), calm.gaps())
    }

    /** Every mix of good and bad parts. Only the one with all parts good may say that nothing was found. */
    @Test
    fun `no other mix says nothing found`() {
        val cities = listOf(calm.city, Loading(), Loading<City>().failed())
        val zoneLists =
            listOf(zones(), Loading(), Loading<ZoneList>().failed(), zones().failed(), zones(zone(west = 72.625)))
        val weathers =
            listOf(
                WEATHER,
                WEATHER.copy(available = false),
                WEATHER.copy(complete = false),
                WEATHER.copy(stale = true),
                WEATHER.copy(observedAt = null),
                WEATHER.copy(observedAt = NOW.minusSeconds(3 * 3600 + 1)),
            )
        val airs =
            listOf(
                AIR,
                AIR.copy(available = false),
                AIR.copy(complete = false),
                AIR.copy(stale = true),
                AIR.copy(observedAt = null),
                AIR.copy(observedAt = NOW.minusSeconds(3 * 3600 + 1)),
            )
        val answers =
            weathers.flatMap { weather -> airs.map { air -> conditions(CALM.copy(weather = weather, air = air)) } } +
                listOf(Loading(), Loading<Conditions>().failed(), conditions().failed()) +
                listOf(
                    conditions(CALM.copy(nothingFound = false)),
                    conditions(CALM.copy(warnings = listOf(warning(Severity.CAUTION)))),
                )
        val places =
            listOf(
                calm.where,
                found(at = start - TRUST_FIX_MS - 1),
                found(isTest = true),
                found(lat = 28.6),
                Whereabouts.NotAsked,
                Whereabouts.Finding,
                Whereabouts.NotAllowed,
                Whereabouts.SwitchedOff,
                Whereabouts.NotFound,
            )
        val safe =
            cities
                .flatMap { city ->
                    zoneLists.flatMap { zones ->
                        answers.flatMap { answer -> places.map { Known(city, zones, answer, where = it) } }
                    }
                }.filter { it.heading() == Heading.NOTHING_FOUND }
        assertEquals("only the mix of the first of each", 1, safe.size)
        assertTrue(safe.single().city === calm.city && safe.single().where === calm.where)
    }

    @Test
    fun `nothing found ends when any part gets old`() {
        // A new location arrives all the time, so only the part under test gets old.
        fun at(after: Long) = calm.copy(where = found(at = start + after))
        assertEquals(Heading.NOTHING_FOUND, at(TRUST_ZONES_MS).heading(TRUST_ZONES_MS))
        assertEquals(listOf(Gap.ZONES_OLD), at(TRUST_ZONES_MS + 1).gaps(TRUST_ZONES_MS + 1))
        assertEquals(Heading.CANT_CHECK, at(TRUST_ZONES_MS + 1).heading(TRUST_ZONES_MS + 1))
        val zonesAreNew =
            at(TRUST_CONDITIONS_MS + 1).copy(
                zones =
                    Loading(
                        Loaded(
                            ZoneList(NOW, listOf()),
                            start + TRUST_CONDITIONS_MS,
                        ),
                    ),
            )
        assertEquals(listOf(Gap.CONDITIONS_OLD), zonesAreNew.gaps(TRUST_CONDITIONS_MS + 1))
        assertEquals(listOf(Gap.LOCATION_OLD), calm.gaps(TRUST_FIX_MS + 1))
        assertEquals(Heading.CANT_CHECK, calm.heading(TRUST_FIX_MS + 1))
    }

    @Test
    fun `a clock that jumped back makes everything old`() {
        assertEquals(listOf(Gap.LOCATION_OLD, Gap.ZONES_OLD, Gap.CONDITIONS_OLD), calm.gaps(-1))
    }

    @Test
    fun `inside, maybe inside and outside`() {
        val danger = calm.copy(zones = zones(zone()))
        assertEquals(Heading.DANGER, danger.copy(where = inside).heading())
        assertEquals(Heading.NOTHING_FOUND, danger.heading())
        // 0.001 degree of longitude is about 102 m here. The circle is twice Android's number.
        assertEquals(Heading.NOTHING_FOUND, danger.copy(where = found(lon = 72.626, accuracy = 50.0)).heading())
        assertEquals(Heading.MAYBE_DANGER, danger.copy(where = found(lon = 72.626, accuracy = 52.0)).heading())
        val caution = calm.copy(zones = zones(zone(severity = Severity.CAUTION)))
        assertEquals(Heading.CAUTION, caution.copy(where = inside).heading())
        assertEquals(Heading.MAYBE_CAUTION, caution.copy(where = found(lon = 72.626, accuracy = 900.0)).heading())
    }

    @Test
    fun `danger stays visible when everything else fails`() {
        val worst =
            Known(
                Loading<City>().failed(),
                zones(zone()).failed(),
                Loading<Conditions>().failed(),
                where = found(lon = 72.5625, isTest = true),
            )
        val report = worst.report(start + 10 * minute)
        assertEquals("the location is old, so not sure", Heading.MAYBE_DANGER, report.heading)
        assertEquals(1, report.affecting.size)
        assertEquals(
            listOf(
                Gap.LOCATION_OLD,
                Gap.LOCATION_TEST,
                Gap.CITY_NOT_LOADED,
                Gap.ZONES_OLD,
                Gap.CONDITIONS_NOT_LOADED,
            ),
            report.gaps,
        )
    }

    @Test
    fun `a danger warning from the weather counts, also in incomplete data`() {
        val partial =
            CALM.copy(
                nothingFound = false,
                weather = WEATHER.copy(complete = false),
                warnings = listOf(warning(Severity.DANGER)),
            )
        assertEquals(Heading.DANGER, calm.copy(lastConditions = conditions(partial).failed()).heading())
    }

    @Test
    fun `being surely in a mild zone and maybe in a danger zone says maybe danger`() {
        val known =
            calm.copy(
                zones = zones(zone("a", Severity.CAUTION, west = 72.625), zone("b")),
                where = found(lon = 72.626, accuracy = 90.0),
            )
        assertEquals(Heading.MAYBE_DANGER, known.heading())
        assertEquals(listOf("b", "a"), known.report(start).affecting.map { it.zone.id })
    }

    @Test
    fun `an old location never says outside`() {
        val report = calm.copy(zones = zones(zone())).report(start + TRUST_FIX_MS + 1)
        assertNull(report.others.single().position)
        assertNull(report.others.single().metres)
        assertEquals(Heading.CANT_CHECK, report.heading)
    }

    @Test
    fun `zones start and end while the app is open`() {
        val known =
            calm.copy(
                zones = zones(zone(startsAt = NOW.plusSeconds(60), expiresAt = NOW.plusSeconds(120))),
                where = inside,
            )
        assertEquals(Heading.NOTHING_FOUND, known.heading(59_999))
        assertEquals(1, known.report(start + 59_999).later.size)
        assertEquals(Heading.DANGER, known.heading(60_000))
        assertEquals(0, known.report(start + 60_000).later.size)
        assertEquals(Heading.DANGER, known.heading(119_999))
        assertEquals(Heading.NOTHING_FOUND, known.heading(120_000))
    }

    @Test
    fun `without a location the zones and the city's weather still show`() {
        listOf(
            Whereabouts.NotAllowed to Gap.LOCATION_NOT_ALLOWED,
            Whereabouts.SwitchedOff to Gap.LOCATION_OFF,
            Whereabouts.NotFound to Gap.LOCATION_NOT_FOUND,
        ).forEach { (where, gap) ->
            val hot = CALM.copy(nothingFound = false, warnings = listOf(warning(Severity.DANGER)))
            val report = calm.copy(zones = zones(zone()), lastConditions = conditions(hot), where = where).report(start)
            assertEquals(Heading.CANT_CHECK, report.heading)
            assertEquals(listOf(gap), report.gaps)
            assertNull(report.others.single().position)
            assertNotNull(report.conditions)
            assertFalse("the city's weather is not the person's", report.conditionsAreHere)
        }
        assertEquals(Heading.ASK_LOCATION, calm.copy(where = Whereabouts.NotAsked).heading())
        assertEquals(Heading.CHECKING, calm.copy(where = Whereabouts.Finding).heading())
    }

    @Test
    fun `outside the city`() {
        assertEquals(Heading.NOT_COVERED, calm.copy(where = found(lat = 28.6, lon = 77.2)).heading())
        val rough = calm.copy(zones = zones(zone()), where = found(lat = 28.6, lon = 77.2, accuracy = 1e6))
        assertEquals(Heading.MAYBE_DANGER, rough.heading())
    }

    @Test
    fun `says so when the server is unsure without a reason`() {
        val known = calm.copy(lastConditions = conditions(CALM.copy(nothingFound = false)))
        assertEquals(listOf(Gap.SERVER_UNSURE), known.gaps())
        assertEquals(Heading.CANT_CHECK, known.heading())
    }

    @Test
    fun `weather of an area the person left never counts`() {
        val hot = CALM.copy(nothingFound = false, warnings = listOf(warning(Severity.DANGER)))
        val left = calm.copy(conditionsArea = Area(230, 727))
        assertEquals(Heading.CHECKING, left.reportAt(start).heading)
        assertNull(left.reportAt(start).conditions)
        assertEquals(Heading.CHECKING, left.copy(lastConditions = conditions(hot)).reportAt(start).heading)
        assertEquals(Heading.NOTHING_FOUND, left.copy(conditionsArea = Area(231, 727)).reportAt(start).heading)
    }

    @Test
    fun `a rough location replaces an exact one only after a while`() {
        val exact = found(accuracy = 5.0).fix

        fun next(
            accuracy: Double,
            seconds: Int,
        ) = found(accuracy = accuracy, at = start + seconds * 1000).fix.replaces(exact)
        assertTrue(next(5.0, 0))
        assertTrue(next(4.0, 1))
        assertTrue("a little rougher, but it can't say less", next(19.0, 1))
        assertFalse(next(1000.0, 5))
        assertTrue(next(1000.0, 70))
        // Only the circle of the newer one reaches a zone 25 m away, so it says more.
        val moved = found(lon = 72.6875 + 0.00025, accuracy = 25.0, at = start + 1000).fix
        assertTrue("may be somewhere the last one ruled out", moved.replaces(exact))
        assertFalse("older", next(1.0, -1))
    }

    @Test
    fun `lists have a useful order`() {
        val report =
            calm
                .copy(
                    zones =
                        zones(
                            zone("late", Severity.CAUTION),
                            zone("danger"),
                            zone("soon", Severity.CAUTION, expiresAt = NOW.plusSeconds(5)),
                            zone("far", west = 72.375),
                            zone("near", west = 72.71875),
                        ),
                    where = found(lon = 72.5625),
                ).report(start)
        assertEquals(listOf("danger", "soon", "late"), report.affecting.map { it.zone.id })
        assertEquals(listOf("far", "near"), report.others.map { it.zone.id })
    }

    @Test
    fun `asks for the weather of the rounded place, or of the city`() {
        assertEquals(Area(231, 727), calm.weatherPlace())
        assertEquals(Area(230, 726), calm.copy(where = Whereabouts.NotAllowed).weatherPlace())
        assertEquals(
            Area(230, 726),
            calm.copy(where = found(lat = 28.6, lon = 77.2)).weatherPlace(),
        )
        assertNull(Known(where = inside).weatherPlace())
    }

    @Test
    fun `rounds like the web page`() {
        fun round(value: Double) = Area.of(Place(value, 0.0)).lat.toString()
        assertEquals("23.0", round(23.0225123))
        assertEquals("-23.1", round(-23.07))
        assertEquals("0.0", round(-0.01))
        assertEquals("23.1", round(23.05))
        assertEquals("-23.0", round(-23.05))
        repeat(100_000) { step -> assertTrue(Regex("-?\\d{1,2}\\.\\d").matches(round(-90 + step * 0.0018))) }
    }

    @Test
    fun `an answer that took long still starts a zone in time, and ends it late`() {
        // Asked at start - 20 s, and here at start. The server's time in it can be from anywhere in between.
        fun slow(zone: Zone) =
            calm.copy(
                zones = Loading(Loaded(ZoneList(NOW, listOf(zone)), askedAt = start - 20_000, at = start)),
                where = inside,
            )
        val soon = slow(zone(startsAt = NOW.plusSeconds(15)))
        assertEquals("may have started", Heading.DANGER, soon.heading())
        assertEquals(1, slow(zone(startsAt = NOW.plusSeconds(21))).report(start).later.size)
        val ending = slow(zone(expiresAt = NOW.plusSeconds(10)))
        assertEquals("may not have ended", Heading.DANGER, ending.heading(9_999))
        assertEquals(Heading.NOTHING_FOUND, ending.heading(10_000))
        assertFalse(Gap.ZONES_OLD in soon.gaps(TRUST_ZONES_MS - 20_000))
        assertTrue(Gap.ZONES_OLD in soon.gaps(TRUST_ZONES_MS - 19_999))
    }

    @Test
    fun `yesterday's forecast is old after midnight in the city`() {
        val late = java.time.Instant.parse("2026-05-10T18:29:00Z") // 23:59 in Ahmedabad
        val fresh = CALM.copy(weather = WEATHER.copy(observedAt = late), air = AIR.copy(observedAt = late))
        val known =
            calm.copy(
                zones = Loading(Loaded(ZoneList(late, listOf()), start)),
                lastConditions = conditions(fresh),
            )
        assertEquals(Heading.NOTHING_FOUND, known.heading(59_999))
        assertEquals(listOf(Gap.CONDITIONS_OLD), known.gaps(60_000))
        assertEquals(Heading.CANT_CHECK, known.heading(60_000))
    }

    @Test
    fun `data from the future is not trusted`() {
        fun heading(minutes: Long) =
            NOW.plusSeconds(minutes * 60).let {
                val ahead = CALM.copy(weather = WEATHER.copy(observedAt = it))
                val airAhead = CALM.copy(air = AIR.copy(observedAt = it))
                listOf(ahead, airAhead).map { data -> calm.copy(lastConditions = conditions(data)).heading() }
            }
        assertEquals(listOf(Heading.NOTHING_FOUND, Heading.NOTHING_FOUND), heading(20))
        assertEquals(listOf(Heading.CANT_CHECK, Heading.CANT_CHECK), heading(31))
    }

    @Test
    fun `a test location never says outside`() {
        val report = calm.copy(zones = zones(zone()), where = found(isTest = true)).report(start)
        assertNull(report.others.single().position)
        assertEquals(Heading.CANT_CHECK, report.heading)
    }

    @Test
    fun `a warning goes only when complete data doesn't have it`() {
        val bad = CALM.copy(nothingFound = false, warnings = listOf(warning(Severity.DANGER, "air")))
        val before = Loaded(bad, start)
        val noAir = CALM.copy(nothingFound = false, air = AIR.copy(available = false, complete = false))
        val kept = noAir.keeping(before, start + minute)
        assertEquals(start, kept.warnings.single().keptFrom)
        assertEquals(Heading.DANGER, calm.copy(lastConditions = conditions(kept)).heading())

        val again = noAir.keeping(Loaded(kept, start + minute), start + 2 * minute)
        assertEquals("keeps its first time", start, again.warnings.single().keptFrom)
        assertEquals(1, noAir.keeping(Loaded(again, start), start + 180 * minute).warnings.size)
        assertEquals(0, noAir.keeping(Loaded(again, start), start + 180 * minute + 1).warnings.size)

        assertEquals("air is complete again", 0, CALM.keeping(before, start + minute).warnings.size)
        val noWeather = CALM.copy(weather = WEATHER.copy(complete = false))
        assertEquals("the weather says nothing about the air", 0, noWeather.keeping(before, start).warnings.size)
        val milder = noAir.copy(warnings = listOf(warning(Severity.CAUTION, "air")))
        assertEquals(listOf(Severity.CAUTION), milder.keeping(before, start).warnings.map { it.severity })
        val heat = Loaded(CALM.copy(warnings = listOf(warning(Severity.CAUTION))), start)
        assertEquals(1, noWeather.keeping(heat, start).warnings.size)
        assertEquals(0, noAir.keeping(heat, start).warnings.size)
        assertEquals(0, noAir.keeping(null, start).warnings.size)
    }

    @Test
    fun `refuses impossible locations`() {
        assertNotNull(Fix.of(23.0, 72.0, 0.0, 0))
        listOf(
            null,
            -1.0,
            Double.NaN,
            Double.POSITIVE_INFINITY,
        ).forEach { assertNull("$it", Fix.of(23.0, 72.0, it, 0)) }
        listOf(Double.NaN to 72.0, 91.0 to 72.0, 23.0 to 181.0, 23.0 to Double.NEGATIVE_INFINITY)
            .forEach { (lat, lon) -> assertNull(Fix.of(lat, lon, 5.0, 0)) }
        assertEquals(10.0, Fix.of(23.0, 72.0, 5.0, 0)!!.place.reachMetres, 0.0)
    }

    @Test
    fun `an exact place is never printed`() {
        val where = found()
        val text = "$where ${where.fix} ${where.fix.place} ${calm.copy(where = where)}"
        assertFalse(text, text.contains("23.06") || text.contains("72.68"))
    }
}
