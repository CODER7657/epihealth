package io.github.coder7657.epihealth.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant

/** The server's own answers, made by backend/tests/test_android_days.py. */
class ServerDaysTest {
    private val days = Json.parseToJsonElement(File("../server-days.json").readText()).jsonObject

    private fun conditions(name: String) =
        AnswerReader.conditions(
            days
                .getValue(name)
                .jsonObject
                .getValue("conditions")
                .toString(),
            Samples.AREA,
        )

    private fun report(
        name: String,
        conditions: Conditions = conditions(name),
        zones: List<Zone> = emptyList(),
    ): Report {
        val now =
            Instant.parse(
                days
                    .getValue(name)
                    .jsonObject
                    .getValue("now")
                    .jsonPrimitive.content,
            )
        val known =
            Known(
                Loading(Loaded(Samples.CITY_READ, 0)),
                Loading(Loaded(ZoneList(now, zones), 0)),
                Loading(Loaded(conditions, 0)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
    }

    private fun Report.later(hours: Long) = dayAt(serverNow!!.plus(Duration.ofHours(hours)))

    private val troubles =
        mapOf(
            100 to null,
            101 to AirTrouble.CARE,
            200 to AirTrouble.CARE,
            201 to AirTrouble.BAD,
            300 to AirTrouble.BAD,
            301 to AirTrouble.DANGEROUS,
        )

    private fun severity(trouble: AirTrouble?) =
        when (trouble) {
            null -> null
            AirTrouble.DANGEROUS -> Severity.DANGER
            else -> Severity.CAUTION
        }

    @Test
    fun `the air alone, on both sides of every limit, now and later`() {
        for ((index, trouble) in troubles) {
            val report = report("air-$index")
            for (day in listOf(report.dayAt(), report.later(6))) {
                assertEquals("$index", trouble, day.air)
                assertEquals("$index", severity(trouble), day.severity)
                assertEquals(
                    "$index",
                    if (trouble ==
                        null
                    ) {
                        Headline.NoHeat(null)
                    } else {
                        null
                    },
                    day.headline as? Headline.NoHeat,
                )
                val glass = if (index > 200) Overlay.SMOKE else Overlay.NONE
                assertEquals("$index", glass, day.overlay)
                assertEquals("$index", trouble != null && day.isLater, day.isAirOfNow)
            }
            val ahead = report.dayAt().bands.drop(14)
            assertEquals("$index", trouble == null, Band.BELOW in ahead)
        }
    }

    @Test
    fun `beside a heat danger the heat is said first, and the air is still known`() {
        for ((index, trouble) in troubles) {
            val day = report("heat-air-$index").dayAt()
            assertEquals("$index", Severity.DANGER, (day.headline as Headline.Heat).severity)
            assertEquals("$index", trouble, day.air)
            assertEquals("$index", if (index > 200) Overlay.SMOKE else Overlay.NONE, day.overlay)
        }
    }

    @Test
    fun `beside heat to take care of, only bad or dangerous air comes first`() {
        for ((index, trouble) in troubles) {
            val day = report("warm-air-$index").dayAt()
            assertEquals("$index", index > 200, day.headline is Headline.Warned)
            assertEquals("$index", trouble, day.air)
            assertEquals("$index", Severity.CAUTION, day.heatWarning?.severity)
        }
    }

    @Test
    fun `moderate air follows the heat in the title, the ring and the glass, and worse air does not`() {
        val plain = report("warm-air-100").dayAt()
        for ((index, trouble) in troubles) {
            val report = report("warm-air-$index")
            val later = report.later(6)
            val isMild = index <= 200
            assertEquals("$index", isMild, later.headline is Headline.Cooler)
            assertEquals("$index", isMild, report.dayAt().bands == plain.bands)
            assertEquals("$index", if (isMild) Overlay.NONE else Overlay.SMOKE, later.overlay)
            assertEquals("$index", trouble, later.air)
            assertEquals("$index", trouble != null, later.isAirOfNow)
        }
    }

    @Test
    fun `the sun is strong from very high on, for the rounded index`() {
        val strong =
            mapOf(
                "sun-below" to false,
                "sun-high" to false,
                "sun-very-high" to true,
                "sun-strong" to true,
                "sun-extreme" to true,
            )
        for ((name, isStrong) in strong) {
            val report = report(name)
            assertEquals(
                name,
                isStrong,
                report
                    .readings(report.dayAt())
                    .sun
                    ?.word
                    ?.isStrong,
            )
        }
    }

    @Test
    fun `missing or old air is never fine, and never smoke`() {
        for (name in listOf("air-missing", "air-old")) {
            val report = report(name)
            assertEquals(name, Headline.CantCheck, report.dayAt().headline)
            assertEquals(name, Headline.CantCheck, report.later(6).headline)
            assertEquals(name, Overlay.FOG, report.dayAt().overlay)
            assertNull(name, report.readings(report.dayAt()).air)
        }
        val hot = report("heat-air-missing")
        assertEquals(Severity.DANGER, hot.dayAt().severity)
        assertTrue(Gap.AIR_MISSING in hot.gaps)
        assertNull(hot.dayAt().air)
    }

    @Test
    fun `the word for the air belongs to the number of its own warning`() {
        val poor = conditions("air-201")
        val fine = conditions("air-missing")
        val kept = fine.keeping(Loaded(poor, 0), 1)
        assertEquals("kept from before, with its number", AirTrouble.BAD, kept.warnings.single().airTrouble)
        val mild = fine.keeping(Loaded(conditions("air-200"), 0), 1)
        assertEquals(AirTrouble.CARE, mild.warnings.single().airTrouble)
    }

    @Test
    fun `without a number that fits, bad air is not called milder`() {
        val warning = conditions("air-101").warnings.single()
        for (index in listOf(null, 0, 100, 201)) {
            assertEquals("$index", AirTrouble.BAD, warning.copy(airIndex = index).airTrouble)
        }
        assertEquals(
            AirTrouble.DANGEROUS,
            warning.copy(severity = Severity.DANGER, airIndex = 150).airTrouble,
        )
        assertNull(warning.copy(hazard = "dust").airTrouble)
    }

    @Test
    fun `a pollutant that can't be read could be the worst`() {
        val text =
            days
                .getValue("air-101")
                .jsonObject
                .getValue("conditions")
                .toString()
        assertEquals(
            AirTrouble.CARE,
            AnswerReader
                .conditions(text, Samples.AREA)
                .warnings
                .single()
                .airTrouble,
        )
        val broken = text.replaceFirst("\"index\":40", "\"index\":\"?\"")
        assertTrue(broken != text)
        assertEquals(
            AirTrouble.BAD,
            AnswerReader
                .conditions(broken, Samples.AREA)
                .warnings
                .single()
                .airTrouble,
        )
    }

    @Test
    fun `the sun alone leaves the day calm, but only when everything is known`() {
        for (name in listOf("sun-below", "sun", "sun-extreme")) {
            val report = report(name)
            assertEquals(name, Heading.NOTHING_FOUND, report.heading)
            assertEquals(name, Headline.NoHeat(null), report.dayAt().headline)
        }
        val sun = conditions("sun")
        assertTrue(sun.isCalm)
        assertEquals("a value is missing", false, sun.copy(weather = sun.weather.copy(complete = false)).isCalm)
        assertEquals(listOf("uv"), sun.warnings.map { it.hazard })
        val noAir = sun.copy(air = conditions("air-missing").air)
        assertEquals(Headline.CantCheck, report("sun", noAir).dayAt().headline)
        val broken = sun.copy(hasBrokenWarnings = true)
        assertEquals(Headline.CantCheck, report("sun", broken).dayAt().headline)
        val severe = sun.copy(warnings = sun.warnings.map { it.copy(severity = Severity.DANGER) })
        assertEquals(Severity.DANGER, report("sun", severe).dayAt().severity)
    }

    @Test
    fun `an official zone for the air has its own time, and no word about a forecast`() {
        val now = report("air-100").serverNow!!
        val zone =
            Samples
                .zone(
                    severity = Severity.CAUTION,
                    startsAt = now,
                    expiresAt = now.plusSeconds(7200),
                ).copy(hazard = "air")
        val report = report("air-100", zones = listOf(zone))
        for (day in listOf(report.dayAt(), report.later(1))) {
            assertEquals(AirTrouble.BAD, day.air)
            assertEquals(false, day.isAirOfNow)
        }
        assertNull(report.later(3).air)
    }
}
