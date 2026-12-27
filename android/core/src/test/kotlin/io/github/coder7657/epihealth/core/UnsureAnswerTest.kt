package io.github.coder7657.epihealth.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** The server's own answers, damaged on the way. A broken answer must never look calmer than none at all. */
class UnsureAnswerTest {
    private val days = Json.parseToJsonElement(File("../server-days.json").readText()).jsonObject

    private fun answer(name: String) =
        days
            .getValue(name)
            .jsonObject
            .getValue("conditions")
            .jsonObject

    private fun JsonObject.with(vararg changes: Pair<String, JsonElement>) = JsonObject(this + changes)

    private fun JsonObject.weather(vararg changes: Pair<String, JsonElement>) =
        with("weather" to getValue("weather").jsonObject.with(*changes))

    private fun text(value: String) = JsonPrimitive(value)

    private val nothing = JsonArray(emptyList())

    /** 14:00 in Ahmedabad, as in most samples. */
    private fun JsonObject.report(now: String = "2026-05-10T08:30:00Z"): Report {
        val known =
            Known(
                Loading(Loaded(Samples.CITY_READ, 0)),
                Loading(Loaded(ZoneList(Instant.parse(now), emptyList()), 0)),
                Loading(Loaded(AnswerReader.conditions(toString(), Samples.AREA), 0)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
    }

    private fun assertCantCheck(
        name: String,
        answer: JsonObject,
    ) {
        val day = answer.report().dayAt()
        assertEquals(name, Headline.CantCheck, day.headline)
        assertEquals(name, Overlay.FOG, day.overlay)
        assertTrue(name, day.bands.none { it == Band.BELOW })
    }

    @Test
    fun `the samples themselves are sure`() {
        assertEquals(Headline.NoHeat(null), answer("air-100").report().dayAt().headline)
        assertEquals(Headline.NoHeat(null), answer("sun").report().dayAt().headline)
        for (name in days.keys) assertFalse(name, Gap.SERVER_UNSURE in answer(name).report().gaps)
    }

    @Test
    fun `the air is as bad as the worse of its level and its number`() {
        val milder = text("caution")
        for ((name, expected) in mapOf("air-300" to AirTrouble.BAD, "air-301" to AirTrouble.DANGEROUS)) {
            val sent = answer(name)
            val warning =
                sent
                    .getValue("warnings")
                    .jsonArray
                    .single()
                    .jsonObject
            val day = sent.with("warnings" to JsonArray(listOf(warning.with("severity" to milder)))).report().dayAt()
            assertEquals(name, expected, day.air)
            assertEquals(name, expected == AirTrouble.DANGEROUS, day.severity == Severity.DANGER)
        }
    }

    @Test
    fun `one pollutant that can't be read doesn't hide a dangerous one`() {
        val sent = answer("air-301")
        val air = sent.getValue("air").jsonObject
        val rows = air.getValue("pollutants").jsonArray
        val broken = JsonArray(rows.dropLast(1) + rows.last().jsonObject.with("index" to text("?")))
        val warning =
            sent
                .getValue("warnings")
                .jsonArray
                .single()
                .jsonObject
                .with("severity" to text("caution"))
        val day =
            sent
                .with("air" to air.with("pollutants" to broken), "warnings" to JsonArray(listOf(warning)))
                .report()
                .dayAt()
        assertEquals(AirTrouble.DANGEROUS, day.air)
        assertEquals(Severity.DANGER, day.severity)
    }

    @Test
    fun `a status that no warning explains is not calm`() {
        for (status in listOf("danger", "caution", "unknown", "purple")) {
            assertCantCheck(status, answer("air-100").with("status" to text(status)))
        }
        for (status in listOf("danger", "unknown", "purple")) {
            assertCantCheck("sun, $status", answer("sun").with("status" to text(status)))
        }
    }

    @Test
    fun `a milder warning never stands for a danger that no warning explains`() {
        for (name in listOf("warm-air-100", "warm-air-201", "air-101", "air-201")) {
            val sent = answer(name).with("status" to text("danger"))
            assertCantCheck(name, sent)
            val report = sent.report()
            assertTrue(name, Gap.SERVER_UNSURE in report.gaps)
            assertTrue("$name, its warning stays", report.warningsHere.any { !it.isQuiet })
            val later = report.dayAt(Instant.parse("2026-05-10T12:30:00Z"))
            assertEquals("$name, later", Headline.CantCheck, later.headline)
            val now = report.dayAt()
            assertTrue(name, now.bands.drop(14).none { it == Band.CAUTION })
            assertFalse("$name, turning would tell nothing", now.canTurn)
        }
    }

    @Test
    fun `it says so too when something else is missing`() {
        val sent =
            answer("warm-air-100").with(
                "status" to text("danger"),
                "air" to answer("air-missing").getValue("air"),
            )
        assertEquals(Headline.CantCheck, sent.report().dayAt().headline)
    }

    @Test
    fun `a danger that is known stays the headline`() {
        for (name in listOf("heat-air-100", "air-301")) {
            val day = answer(name).with("status" to text("purple")).report().dayAt()
            assertEquals(name, Severity.DANGER, day.severity)
        }
    }

    private fun JsonObject.air(
        overall: JsonElement,
        vararg pollutants: JsonElement,
    ): JsonObject {
        val air = getValue("air").jsonObject
        val row = air.getValue("pollutants").jsonArray[0].jsonObject
        val whole = air.getValue("overall").jsonObject.with("index" to overall)
        val rows = pollutants.map { row.with("index" to it) }
        return with("air" to air.with("overall" to whole, "pollutants" to JsonArray(rows)))
    }

    private fun number(value: Int) = JsonPrimitive(value)

    @Test
    fun `the worst readable air number counts, for the warning and for the reading`() {
        val mild = answer("air-101") // "caution"
        val sent =
            mapOf(
                "the overall number is the worst" to mild.air(number(301), number(150)),
                "a pollutant is the worst" to mild.air(number(150), number(90), number(301)),
            )
        for ((name, answer) in sent) {
            val report = answer.report()
            val day = report.dayAt()
            assertEquals(name, AirTrouble.DANGEROUS, day.air)
            assertEquals(name, Severity.DANGER, day.severity)
            assertEquals(name, Reading(301, AirLevel.VERY_POOR), report.readings(day).air)
        }
        val calm = answer("air-100").air(number(250), number(80))
        assertCantCheck("no warning about it", calm)
    }

    @Test
    fun `a dangerous number counts also when the rest of the air can't be read`() {
        val sent = answer("air-101")
        val broken =
            listOf(
                sent.air(text("?"), number(320)),
                sent.air(number(320), text("?")),
                sent.air(number(320), number(150)).let {
                    it.with("air" to it.getValue("air").jsonObject.with("observed_at" to JsonNull))
                },
            )
        for (answer in broken) assertEquals(AirTrouble.DANGEROUS, answer.report().dayAt().air)
    }

    @Test
    fun `air with a number that can't be read is not calm`() {
        assertCantCheck("a pollutant", answer("air-100").air(number(80), number(80), text("?")))
        assertCantCheck("overall", answer("air-100").air(text("?"), number(80)))
    }

    @Test
    fun `bad air or a dangerous hour without a warning is not calm`() {
        for (name in listOf("air-101", "air-201", "air-301")) {
            assertCantCheck(name, answer(name).with("warnings" to nothing, "status" to text("none")))
        }
        val calm = answer("night").with("warnings" to nothing, "status" to text("none"))
        val air = answer("air-100").getValue("air")
        val day = calm.with("air" to air).report("2026-05-10T16:30:00Z").dayAt()
        assertEquals(Headline.CantCheck, day.headline)
    }

    @Test
    fun `a contradictory answer doesn't end an earlier warning`() {
        val last = AnswerReader.conditions(answer("heat-air-100").toString(), Samples.AREA)
        val calm = answer("air-100")
        val hazards =
            listOf(calm, calm.with("status" to text("danger"))).map { sent ->
                val new = AnswerReader.conditions(sent.toString(), Samples.AREA)
                new.keeping(Loaded(last, 0), 1).warnings.map { it.hazard }
            }
        assertEquals(listOf(emptyList(), listOf("heat", "uv")), hazards)
    }

    private fun damaged(hours: JsonArray) =
        mapOf(
            "empty" to nothing,
            "null" to JsonNull,
            "text" to text("x"),
            "object" to JsonObject(emptyMap()),
            "swapped" to JsonArray(listOf(hours[1], hours[0]) + hours.drop(2)),
            "twice" to JsonArray(listOf(hours[0]) + hours),
            "one without a time" to JsonArray(hours.dropLast(1) + JsonObject(emptyMap())),
            "a hole" to JsonArray(hours.take(8) + hours.drop(9)),
            "no first" to JsonArray(hours.drop(1)),
            "no last" to JsonArray(hours.dropLast(1)),
            "half an hour" to JsonArray(hours.dropLast(1) + hours.last().jsonObject.with("at" to text(HALF))),
            "no level" to hours.changed(9, "level", JsonNull),
            "a strange level" to hours.changed(9, "level", text("mild")),
        )

    private fun JsonArray.changed(
        hour: Int,
        name: String,
        value: JsonElement,
    ) = JsonArray(mapIndexed { n, it -> if (n == hour) it.jsonObject.with(name to value) else it })

    @Test
    fun `an hour that the server doesn't know is a known word`() {
        val calm = answer("air-100")
        val hours =
            calm
                .getValue("weather")
                .jsonObject
                .getValue("hours")
                .jsonArray
        val day = calm.weather("hours" to hours.changed(20, "level", text("unknown"))).report().dayAt()
        assertEquals(Headline.NoHeat(Instant.parse("2026-05-10T14:30:00Z")), day.headline)
    }

    @Test
    fun `a dangerous hour that can be read stays beside broken ones`() {
        val hot = answer("heat-air-100")
        val hours =
            hot
                .getValue("weather")
                .jsonObject
                .getValue("hours")
                .jsonArray
        for (how in listOf("a hole", "no first", "no level", "one without a time", "swapped")) {
            val day = hot.weather("hours" to damaged(hours).getValue(how)).report().dayAt()
            assertEquals(how, Band.DANGER, day.heat)
            assertTrue(how, day.bands.none { it == Band.BELOW })
        }
    }

    private fun kept(
        last: String,
        new: JsonObject,
    ) = AnswerReader
        .conditions(new.toString(), Samples.AREA)
        .keeping(Loaded(AnswerReader.conditions(answer(last).toString(), Samples.AREA), 0), 1)
        .warnings
        .map { it.hazard }

    private fun JsonObject.incomplete(name: String) =
        with(name to getValue(name).jsonObject.with("complete" to JsonPrimitive(false)))

    @Test
    fun `new data ends its own warning, also when the other part is missing`() {
        val calm = answer("air-100")
        val unknown = calm.with("status" to text("unknown"))
        assertEquals(emptyList<String>(), kept("air-301", unknown.incomplete("weather")))
        assertEquals(listOf("air"), kept("air-301", unknown.incomplete("air")))
        assertEquals(emptyList<String>(), kept("heat-air-100", unknown.incomplete("air")).filter { it == "heat" })
        assertEquals(listOf("heat"), kept("heat-air-100", unknown.incomplete("weather")).filter { it == "heat" })
        assertEquals("a contradiction", listOf("air"), kept("air-301", unknown))
        val old = calm.with("air" to calm.getValue("air").jsonObject.with("stale" to JsonPrimitive(true)))
        assertEquals("old data", listOf("air"), kept("air-301", old))
    }

    @Test
    fun `hours that were sent but can't be read are never calm`() {
        for ((name, day) in listOf("air-100", "sun").associateWith(::answer)) {
            val hours =
                day
                    .getValue("weather")
                    .jsonObject
                    .getValue("hours")
                    .jsonArray
            for ((how, broken) in damaged(hours)) assertCantCheck("$name, $how", day.weather("hours" to broken))
            val older = day.getValue("weather").jsonObject.filterKeys { it != "hours" }
            assertEquals(
                "an older server never sends them",
                Headline.NoHeat(null),
                day
                    .with("weather" to JsonObject(older))
                    .report()
                    .dayAt()
                    .headline,
            )
        }
        val hot = answer("heat-air-100")
        for ((how, broken) in damaged(
            hot
                .getValue("weather")
                .jsonObject
                .getValue("hours")
                .jsonArray,
        )) {
            val day = hot.weather("hours" to broken).report().dayAt()
            assertEquals(how, Headline.Heat(Severity.DANGER, null), day.headline)
        }
    }

    /** Only the measurement of 14:00 is dangerous, and an older server doesn't say so. The forecast is under the limits. */
    private fun measured(
        temperature: Double,
        at: String = "2026-05-10T08:30:00Z",
    ): JsonObject {
        val calm = answer("air-100")
        val hours =
            calm
                .getValue("weather")
                .jsonObject
                .getValue("hours")
                .jsonArray
                .mapIndexed { n, hour -> if (n == 14) hour.jsonObject.with("level" to text("danger")) else hour }
        return calm
            .with("status" to text("danger"), "warnings" to answer("heat-air-100").getValue("warnings"))
            .weather(
                "hours" to JsonArray(hours),
                "temperature_c" to JsonPrimitive(temperature),
                "measured_level" to JsonNull,
                "observed_at" to text(at),
            )
    }

    @Test
    fun `a measured danger doesn't end at the full hour`() {
        val answer = measured(44.2)
        assertEquals(Severity.DANGER, answer.report("2026-05-10T09:29:00Z").dayAt().severity)
        for (now in listOf("2026-05-10T09:30:00Z", "2026-05-10T09:44:00Z", "2026-05-10T10:35:00Z")) {
            assertEquals(now, Headline.Heat(Severity.DANGER, null), answer.report(now).dayAt().headline)
        }
    }

    @Test
    fun `a newer measurement ends it, and so does a forecast that was as hot`() {
        val newer = measured(33.0, at = "2026-05-10T09:30:00Z").report("2026-05-10T09:35:00Z")
        assertEquals(Headline.Cooler(null), newer.dayAt().headline)
        val expected = measured(33.0).report("2026-05-10T09:35:00Z")
        assertEquals("the measurement is not what made it", Headline.Cooler(null), expected.dayAt().headline)
    }

    @Test
    fun `the server says itself how dangerous the measurement was`() {
        fun later(
            temperature: Double,
            level: JsonElement,
        ) = measured(temperature)
            .weather("measured_level" to level)
            .report("2026-05-10T09:35:00Z")
            .dayAt()
            .headline
        val danger = Headline.Heat(Severity.DANGER, null)
        assertEquals("the forecast was as hot", danger, later(33.0, text("danger")))
        assertEquals("the forecast made it", Headline.Cooler(null), later(44.2, text("none")))
        for (missing in listOf(JsonNull, text("mild"), number(3))) {
            assertEquals("the careful guess", danger, later(44.2, missing))
        }
    }

    private companion object {
        const val HALF = "2026-05-10T17:00:00Z"
    }
}
