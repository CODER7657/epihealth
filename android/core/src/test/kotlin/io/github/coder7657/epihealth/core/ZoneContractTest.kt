package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Samples.CALM
import io.github.coder7657.epihealth.core.Samples.CITY_READ
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Duration

/** The server's answers after changes on the website, saved by backend/tests/test_zone_contract.py. */
class ZoneContractTest {
    private val answers = Json.parseToJsonElement(File("../server-zones.json").readText()).jsonObject
    private val asked = 1_000_000L

    private fun read(name: String): ZoneList {
        val response = answers.getValue(name).jsonObject
        assertEquals("200", response.getValue("status").jsonPrimitive.content)
        return AnswerReader.zones(response.getValue("body").jsonPrimitive.content)
    }

    /** The app, standing inside the drawn zones, [after] this long since it got [list]. */
    private fun report(
        list: ZoneList,
        after: Duration = Duration.ZERO,
    ): Report {
        val now = asked + after.toMillis()
        val known =
            Known(
                Loading(Loaded(CITY_READ, now)),
                Loading(Loaded(list, asked)),
                Loading(Loaded(CALM, now)),
                where = Whereabouts.Found(Fix.of(23.05, 72.55, 5.0, now, false)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(now)
    }

    private fun Report.titles() = affecting.associate { it.zone.title to it.zone.severity }

    private fun Report.inZone() = dayAt().headline as? Headline.InZone

    @Test
    fun `a new, a changed and an expired zone reach the app`() {
        val new = report(read("new"))
        assertEquals(mapOf("Market warning" to Severity.CAUTION), new.titles())
        assertEquals(Heading.CAUTION, new.heading)

        val changed = report(read("changed").keeping(read("new")))
        assertEquals(mapOf("Market danger" to Severity.DANGER, "Short warning" to Severity.CAUTION), changed.titles())
        assertEquals(Heading.DANGER, changed.heading)

        val expired = read("expired")
        assertEquals(mapOf("Market danger" to Severity.DANGER), report(expired).titles())
        // The short zone ends on the app's own count too, before a new list comes.
        assertEquals(report(expired).titles(), report(read("changed"), Duration.ofMinutes(2)).titles())
    }

    @Test
    fun `a removed zone leaves the report, and a new one inside gives the danger headline`() {
        val removed = report(read("removed").keeping(read("expired")))
        assertEquals(emptyMap<String, Severity>(), removed.titles())
        assertTrue(removed.others.isEmpty() && removed.later.isEmpty())
        assertEquals(null, removed.inZone())

        val drawn = report(read("changed").keeping(read("removed")))
        assertEquals(Heading.DANGER, drawn.heading)
        val title =
            drawn
                .inZone()
                ?.zone
                ?.zone
                ?.title
        assertEquals("Market danger", title)
        assertEquals(Severity.DANGER, drawn.dayAt().severity)
    }

    @Test
    fun `a later zone warns only from its start`() {
        val list = read("later")
        val before = report(list)
        assertEquals(emptyMap<String, Severity>(), before.titles())
        assertEquals(listOf("Later danger"), before.later.map { it.zone.title })
        assertNotEquals(Heading.DANGER, before.heading)

        val after = report(list, Duration.ofMinutes(30))
        assertEquals(mapOf("Later danger" to Severity.DANGER), after.titles())
        assertEquals(Heading.DANGER, after.heading)
        assertTrue(after.later.isEmpty())
    }

    @Test
    fun `a broken zone keeps its last warning and leaves other zones readable`() {
        val changed = read("changed")
        val broken = read("broken")
        assertEquals(listOf("00000000-0000-4000-8000-000000000002"), broken.brokenIds)
        assertEquals(mapOf("Short warning" to Severity.CAUTION), report(broken).titles())

        val kept = broken.keeping(changed)
        assertEquals(listOf("Market danger"), kept.zones.filter { it.isKept }.map { it.title })
        assertEquals(report(changed).titles(), report(kept).titles())
        assertEquals(Heading.DANGER, report(kept).heading)

        // With no earlier list, the app still must not look calm.
        val alone = ZoneList(broken.serverNow, emptyList(), broken.brokenIds)
        assertFalse(report(alone).heading == Heading.NOTHING_FOUND)
    }
}
