package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AnswerReaderTest {
    private fun refuses(
        name: String,
        read: () -> Unit,
    ) {
        val error = assertThrows(name, BadAnswer::class.java) { read() }
        assertNull("$name: a cause could quote the answer in a log", error.cause)
    }

    /** Fails when the text to break isn't in the sample, so no case can pass by accident. */
    private fun String.with(
        old: String,
        new: String,
    ): String {
        assertTrue("the sample has no $old", contains(old))
        return replaceFirst(old, new)
    }

    @Test
    fun `reads a city`() = assertEquals(Samples.CITY_READ, AnswerReader.city(Samples.CITY))

    @Test
    fun `refuses a broken city`() {
        listOf(
            "[72.35,22.85,72.85,23.25]" to "[72.35,22.85,72.85]",
            "[72.35,22.85,72.85,23.25]" to "[22.85,72.35,23.25,72.85]",
            "72.85,23.25" to "72.85,\"23.25\"",
            "\"lat\":23.0225" to "\"lat\":null",
            "\"lat\":23.0225" to "\"lat\":50.0",
            "\"name\"" to "\"nom\"",
        ).forEach { (old, new) -> refuses(new) { AnswerReader.city(Samples.CITY.with(old, new)) } }
    }

    @Test
    fun `reads a zone with all its parts`() {
        val list = AnswerReader.zones(Samples.ZONES)
        assertEquals(Samples.NOW, list.serverNow)
        val zone = list.zones.single()
        assertEquals("Hot market", zone.title)
        assertEquals(Severity.DANGER, zone.severity)
        assertEquals("Dr Test", zone.createdBy)
        assertEquals("2026-05-10T12:00:00Z", zone.expiresAt.toString())
        assertEquals(listOf("Drink water.", "Seek shade."), zone.advice?.items)
        assertEquals(Source("Health Ministry", "https://example.org/a", "2026-12-25"), zone.advice?.source)
        val ring = zone.shape.rings.single()
        assertEquals("longitude comes first", listOf(72.5, 23.0), ring.take(2))
        assertEquals(10, ring.size)
    }

    @Test
    fun `reads zero zones`() {
        assertTrue(AnswerReader.zones(Samples.ZONES.with(Samples.ZONE, "")).zones.isEmpty())
    }

    @Test
    fun `reads holes`() {
        val hole = "[[72.6,23.1],[72.7,23.1],[72.7,23.2],[72.6,23.1]]"
        val text = Samples.ZONES.with("[72.5,23.0]]]", "[72.5,23.0]],$hole]")
        assertEquals(
            2,
            AnswerReader
                .zones(text)
                .zones
                .single()
                .shape.rings.size,
        )
    }

    @Test
    fun `one bad zone refuses the whole list`() {
        listOf(
            "\"severity\":\"danger\"" to "\"severity\":\"extreme\"",
            "\"severity\":\"danger\"" to "\"severity\":\"Danger\"",
            "\"severity\":\"danger\"" to "\"severity\":null",
            "\"severity\":\"danger\"," to "",
            "\"title\":\"Hot market\"" to "\"title\":5",
            "\"hazard\":\"heat\"," to "",
            "\"type\":\"Polygon\"" to "\"type\":\"MultiPolygon\"",
            "[[[72.5,23.0]" to "[[[72.51,23.0]",
            "[72.75,23.0]" to "[72.75,NaN]",
            "[72.75,23.0]" to "[72.75,1e999]",
            "[72.75,23.0]" to "[72.75,\"23.0\"]",
            "[72.75,23.0]" to "[72.75,null]",
            "[72.75,23.0]" to "[72.75,true]",
            "[72.75,23.0]" to "[72.75]",
            "[72.75,23.0]" to "[72.75,23.0,5]",
            "[72.75,23.0]" to "[72.75,91]",
            "[72.75,23.0]" to "[181,23.0]",
            "[72.75,23.0]" to "{}",
            "[72.75,23.0],[72.75,23.25],[72.5,23.25]," to "",
            "[72.75,23.25],[72.5,23.25]," to "",
            "\"coordinates\":[[[72.5,23.0],[72.75,23.0],[72.75,23.25],[72.5,23.25],[72.5,23.0]]]" to
                "\"coordinates\":[]",
            "2026-05-10T12:00:00Z" to "2026-05-10T12:00:00",
            "2026-05-10T12:00:00Z" to "2026-05-10",
            "2026-05-10T12:00:00Z" to "2026-02-30T12:00:00Z",
            "2026-05-10T12:00:00Z" to "2026-05-10T07:00:00Z",
            "\"expires_at\":\"2026-05-10T12:00:00Z\"" to "\"expires_at\":1778414400",
            "\"now\":\"2026-05-10T09:00:00Z\"," to "",
            "\"now\":\"2026-05-10T09:00:00Z\"" to "\"now\":\"soon\"",
            "\"id\":\"z1\"" to "\"id\":7",
            "\"properties\":{" to "\"props\":{",
        ).forEach { (old, new) ->
            val text = Samples.ZONES.with(old, new)
            if ("now" in old || "features" in old) {
                refuses("$old -> $new") { AnswerReader.zones(text) }
            } else {
                val list = AnswerReader.zones(text)
                assertEquals("$old -> $new", 0 to 1, list.zones.size to list.brokenIds.size)
            }
        }
        val second = Samples.ZONE.with("\"danger\"", "\"extreme\"")
        listOf("${Samples.ZONE},$second", "$second,${Samples.ZONE}").forEach {
            val list = AnswerReader.zones(Samples.ZONES.with(Samples.ZONE, it))
            assertEquals("the good one stays", listOf(Severity.DANGER), list.zones.map { zone -> zone.severity })
            assertEquals(listOf("z1"), list.brokenIds)
        }
        val worst = "5,null,[],{},{\"id\":7},$second,$second"
        val list = AnswerReader.zones(Samples.ZONES.with(Samples.ZONE, worst))
        assertEquals("all are bad", 0, list.zones.size)
        assertEquals(listOf(null, null, null, null, null, "z1", "z1"), list.brokenIds)
    }

    @Test
    fun `refuses what is not the expected JSON`() {
        listOf(
            "",
            " ",
            "null",
            "[]",
            "5",
            "\"text\"",
            "{",
            "<html>502</html>",
            "{}",
            Samples.ZONES.dropLast(5),
            Samples.ZONES + "x",
        ).forEach { text ->
            refuses("zones: $text") { AnswerReader.zones(text) }
            refuses("city: $text") { AnswerReader.city(text) }
            refuses("conditions: $text") { AnswerReader.conditions(text, Samples.AREA) }
        }
    }

    @Test(timeout = 5_000)
    fun `refuses very deep nesting without crashing`() {
        val nested = assertThrows(BadAnswer::class.java) { AnswerReader.zones("[".repeat(51) + "]".repeat(51)) }
        assertEquals("stopped before the parser", "the answer has too many parts", nested.message)
        refuses("lists") { AnswerReader.zones("[".repeat(3_000_000)) }
        refuses("objects") { AnswerReader.zones("{\"a\":".repeat(1_000_000)) }
        refuses("hidden after a quote") { AnswerReader.zones("""{"a":"\"","b":""" + "[".repeat(3_000_000)) }
    }

    @Test
    fun `refuses shapes whose inside would disappear`() {
        val ring = "[[72.5,23.0],[72.75,23.0],[72.75,23.25],[72.5,23.25],[72.5,23.0]]"
        val turned = "[[72.75,23.25],[72.75,23.0],[72.5,23.0],[72.5,23.25],[72.75,23.25]]"
        listOf("$ring,$ring", "$ring,$turned", "[[72.5,23.0],[72.75,23.0],[72.5,23.0],[72.5,23.0]]").forEach {
            assertEquals(it, listOf("z1"), AnswerReader.zones(Samples.ZONES.with(ring, it)).brokenIds)
        }
    }

    @Test(timeout = 5_000)
    fun `refuses millions of tiny parts before the parser sees them`() {
        val many = "{\"features\":[" + "[],".repeat(3_000_000) + "[]]}"
        val error = assertThrows(BadAnswer::class.java) { AnswerReader.zones(many) }
        assertEquals("the answer has too many parts", error.message)
    }

    @Test
    fun `brackets inside a title are not nesting`() {
        val title = "[".repeat(100) + "\\\"" + "{".repeat(90)
        assertEquals(
            "[".repeat(100) + "\"" + "{".repeat(90),
            AnswerReader.zones(Samples.ZONES.with("Hot market", title)).zones[0].title,
        )
    }

    @Test
    fun `keeps a zone whose advice has no official source, without the advice`() {
        listOf(
            Samples.ADVICE to "null",
            Samples.ADVICE to "\"Drink bleach\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"javascript:alert(1)\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"intent://scan/#Intent;end\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"https:///a\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"https:example.org\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"https://?a=example.org\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"https://example.org@evil.test/a\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"http://example.org/a\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":\"https://example.org/a b\"",
            "\"url\":\"https://example.org/a\"" to "\"url\":null",
            "\"name\":\"Health Ministry\"" to "\"name\":\" \\u200b\"",
            "\"name\":\"Health Ministry\"," to "",
            "[\"Drink water.\",\"Seek shade.\"]" to "[]",
            "[\"Drink water.\",\"Seek shade.\"]" to "[\"Drink water.\",5]",
        ).forEach { (old, new) ->
            val zone = AnswerReader.zones(Samples.ZONES.with(old, new)).zones.single()
            assertNull(new, zone.advice)
            assertEquals(Severity.DANGER, zone.severity)
        }
    }

    @Test
    fun `an unknown hazard and an unknown author are kept`() {
        val zone =
            AnswerReader
                .zones(
                    Samples.ZONES.with("\"heat\"", "\"flood\"").with("\"created_by\":\"Dr Test\",", ""),
                ).zones
                .single()
        assertEquals("flood", zone.hazard)
        assertNull(zone.createdBy)
    }

    @Test
    fun `a link that starts in capitals still opens on Android`() {
        val zone =
            AnswerReader
                .zones(
                    Samples.ZONES.with("https://example.org/a", "HTTPS://example.org/A"),
                ).zones
                .single()
        assertEquals("https://example.org/A", zone.advice?.source?.url)
    }

    @Test
    fun `reads the conditions`() {
        val read = AnswerReader.conditions(Samples.CONDITIONS, Samples.AREA)
        assertFalse(read.nothingFound)
        assertEquals(41.2, read.weather.temperatureC!!, 0.0)
        assertEquals(AirIndex(92, "Satisfactory"), read.air.overall)
        assertEquals("Hot day", read.warnings.single().title)
        assertNotNull(read.warnings.single().advice)
    }

    @Test
    fun `reads missing values as missing, not as zero`() {
        val read =
            AnswerReader.conditions(
                Samples.CONDITIONS
                    .with("\"temperature_c\":41.2", "\"temperature_c\":null")
                    .with("{\"index\":92,\"category\":\"Satisfactory\",\"dominant\":\"PM2.5\"}", "null")
                    .with("\"observed_at\":\"2026-05-10T08:00:00Z\"", "\"observed_at\":null")
                    .replace("\"complete\":true", "\"complete\":false"),
                Samples.AREA,
            )
        assertNull(read.weather.temperatureC)
        assertNull(read.air.overall)
        assertNull(read.air.observedAt)
    }

    @Test
    fun `only the word none means that nothing was found`() {
        fun nothingFound(status: String) =
            AnswerReader
                .conditions(
                    Samples.CONDITIONS.with("\"status\":\"caution\"", "\"status\":\"$status\""),
                    Samples.AREA,
                ).nothingFound
        assertTrue(nothingFound("none"))
        listOf("unknown", "None", "", "safe", "danger").forEach { assertFalse(it, nothingFound(it)) }
    }

    @Test
    fun `refuses broken conditions`() {
        listOf(
            "\"status\":\"caution\"" to "\"status\":null",
            "\"complete\":true" to "\"complete\":\"true\"",
            "\"complete\":true," to "",
            "\"stale\":false" to "\"stale\":0",
            "\"uv_index\":2.1" to "\"uv_index\":NaN",
            "\"uv_index\":2.1" to "\"uv_index\":\"5.1\"",
            "\"uv_index\":2.1," to "",
            "\"index\":92" to "\"index\":-1",
            "\"index\":92" to "\"index\":1e30",
            "2026-05-10T08:45:00Z" to "yesterday",
            "\"warnings\":[" to "\"alerts\":[",
            "\"severity\":\"caution\"" to "\"severity\":\"minor\"",
            "\"title\":\"Hot day\"," to "",
            // Another area
            "\"lat\":23.0" to "\"lat\":23.1",
            "\"lon\":72.6" to "\"lon\":72.7",
            "\"area\":{\"lat\":23.0,\"lon\":72.6}," to "",
            // It says that it's complete, but it isn't
            "\"temperature_c\":41.2" to "\"temperature_c\":null",
            "\"max_today_c\":42.0" to "\"max_today_c\":null",
            "\"uv_index\":2.1" to "\"uv_index\":null",
            "\"2026-05-10T08:45:00Z\"" to "null",
            "\"2026-05-10T08:00:00Z\"" to "null",
            "{\"index\":92,\"category\":\"Satisfactory\",\"dominant\":\"PM2.5\"}" to "null",
            "[{\"name\":\"PM2.5\",\"index\":92}]" to "[]",
            "\"pollutants\":[{\"name\":\"PM2.5\",\"index\":92}]," to "",
        ).forEach { (old, new) ->
            val text = Samples.CONDITIONS.with(old, new)
            if (listOf("status", "alerts", "\"lat\"", "\"lon\"").any { it in old + new }) {
                refuses("$old -> $new") { AnswerReader.conditions(text, Samples.AREA) }
            } else {
                val read = AnswerReader.conditions(text, Samples.AREA)
                assertFalse("$old -> $new", read.isComplete)
                val isPartGone = !read.weather.available || !read.air.available
                assertEquals("only the broken part is gone", 1, read.warnings.size + if (isPartGone) 0 else 1)
            }
        }
    }

    @Test
    fun `one bad warning doesn't hide the good ones`() {
        val good = Samples.CONDITIONS.substringAfter("\"warnings\":[").dropLast(2)
        val bad = good.with("\"caution\"", "\"extreme\"")
        listOf("$good,$bad", "$bad,$good", "5,$good").forEach {
            val read = AnswerReader.conditions(Samples.CONDITIONS.with(good, it), Samples.AREA)
            assertEquals(listOf("Hot day"), read.warnings.map { warning -> warning.title })
            assertTrue(read.hasBrokenWarnings)
        }
        val none = AnswerReader.conditions(Samples.CONDITIONS.with(good, bad), Samples.AREA)
        assertEquals(0, none.warnings.size)
        assertFalse(none.isComplete)
    }

    @Test
    fun `cleans text but keeps every language`() {
        assertEquals("<b>Hot</b> & now", clean("<b>Hot</b>\n\t &\u2028now ", 80))
        assertEquals("abcde", clean("a\u202Eb\u0000c\u200Bd\u2066e\uFEFF", 80))
        val hindi = "\u0915\u094D\u200D\u0937 \u0917\u0930\u094D\u092E\u0940"
        assertEquals("the joiner stays", hindi, clean(hindi, 80))
        assertEquals("\u0627\u0644\u062D\u0631", clean("\u0627\u0644\u062D\u0631", 80))
        assertEquals("aaa\u2026", clean("a".repeat(1_000_000), 3))
        assertEquals("an emoji is never cut in half", "\uD83D\uDD25\u2026", clean("\uD83D\uDD25\uD83D\uDD25", 1))
        assertEquals("", clean(" \u200B\u202E ", 3))
    }

    @Test(timeout = 20_000)
    fun `reads the largest list the server can send`() {
        val ring = (0 until 499).joinToString(",") { "[72.${100_000 + it},23.0123456789]" }
        val big =
            Samples.ZONE.with(
                "[72.5,23.0],[72.75,23.0],[72.75,23.25],[72.5,23.25],[72.5,23.0]",
                "$ring,[72.100000,23.0123456789]",
            )
        val list = AnswerReader.zones(Samples.ZONES.with(Samples.ZONE, List(500) { big }.joinToString(",")))
        assertEquals(500, list.zones.size)
        assertEquals(
            1000,
            list.zones[499]
                .shape.rings[0]
                .size,
        )
    }

    private fun hoursOf(raw: String) =
        AnswerReader
            .conditions(
                Samples.CONDITIONS.replace("\"uv_index\":2.1,", "\"uv_index\":2.1,\"hours\":$raw,"),
                Samples.AREA,
            ).weather

    private fun hour(
        at: String,
        level: String = "\"below\"",
    ) = """{"at":"2026-05-10T$at:00Z","temperature_c":30.1,"level":$level}"""

    @Test
    fun `reads the hours of the day`() {
        val start = Instant.parse("2026-05-09T18:30:00Z")
        val names = List(24) { listOf("danger", "caution", "below", "unknown")[it % 4] }

        fun raw(names: List<String?>) =
            names
                .mapIndexed {
                    index,
                    it,
                    ->
                    """{"at":"${start.plusSeconds(index * 3600L)}","level":${it?.let { "\"$it\"" }}}"""
                }.toString()
        val weather = hoursOf(raw(names))
        assertEquals(names, weather.hours!!.map { it.level.name.lowercase() })
        assertEquals(start, weather.hours[0].at)
        assertTrue(weather.complete)
        for (strange in listOf("none", "Below", "", null)) {
            val broken = hoursOf(raw(names.dropLast(1) + strange))
            assertFalse("$strange", broken.complete)
            assertEquals("the dangers stay", 6, broken.hours!!.size)
        }
    }

    @Test
    fun `hours that can't be read are none, the day stays, and it is not complete`() {
        val broken =
            listOf(
                "null",
                "{}",
                "3",
                "[3]",
                "[{}]",
                "[${hour("08:00")},${hour("08:00")}]",
                "[${hour("09:00")},${hour("08:00")}]",
                "[${hour("99:00")}]",
            )
        broken.forEach {
            val weather = hoursOf(it)
            assertEquals(it, emptyList<HeatHour>(), weather.hours)
            assertEquals(it, 42.0, weather.maxTodayC)
            assertFalse(it, weather.complete)
        }
        assertNull(AnswerReader.conditions(Samples.CONDITIONS, Samples.AREA).weather.hours)
    }

    @Test
    fun `the time of the weather is read, and an older or broken one is only missing`() {
        fun read(now: String) =
            AnswerReader.conditions(Samples.CONDITIONS.replaceFirst("{", "{$now"), Samples.AREA).serverNow
        assertEquals(Samples.NOW, read(""""now":"2026-05-10T09:00:00Z","""))
        for (broken in listOf(
            "",
            """"now":null,""",
            """"now":5,""",
            """"now":"soon",""",
        )) {
            assertEquals(null, read(broken))
        }
    }
}
