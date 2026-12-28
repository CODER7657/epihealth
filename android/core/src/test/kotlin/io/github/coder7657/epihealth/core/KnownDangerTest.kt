package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** A danger that is known is never hidden or lowered by missing, older or conflicting data. */
class KnownDangerTest {
    /** Each hour of 10 May in the city, all under the limits. */
    private val calmDay =
        List(24) {
            """{"at":"${Instant.parse("2026-05-09T18:30:00Z").plusSeconds(it * 3600L)}","level":"below"}"""
        }.joinToString(",", "[", "]")

    /** 14:10 in the city, with a measured danger from [observed] that nothing else in the answer speaks of. */
    private fun measured(
        observed: String,
        status: String = "none",
        warnings: String = "",
    ): Report {
        val raw =
            Samples.CONDITIONS
                .replace("\"status\":\"caution\"", "\"status\":\"$status\"")
                .replace("\"temperature_c\":41.2", "\"temperature_c\":44.0,\"measured_level\":\"danger\"")
                .replace("2026-05-10T08:45:00Z", observed)
                .replace("\"stale\":false", "\"stale\":false,\"hours\":$calmDay")
                .replaceAfter("\"warnings\":[", "$warnings]}")
        val known =
            Known(
                Loading(Loaded(Samples.CITY_READ, 0)),
                Loading(Loaded(ZoneList(Instant.parse("2026-05-10T08:40:00Z"), emptyList()), 0)),
                Loading(Loaded(AnswerReader.conditions(raw, Samples.AREA), 0)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
    }

    private val dangerWarning =
        """{"hazard":"heat","severity":"danger","title":"Heat","advice":${Samples.ADVICE}}"""

    @Test
    fun `a measured danger of this hour counts over a calm forecast`() {
        val day = measured("2026-05-10T08:35:00Z").dayAt()
        assertEquals(Headline.Heat(Severity.DANGER, null), day.headline)
        assertEquals(Band.DANGER, day.heat)
        val warned = measured("2026-05-10T08:35:00Z", "danger", dangerWarning).dayAt()
        assertEquals(Headline.Heat(Severity.DANGER, null), warned.headline)
    }

    @Test
    fun `a measured danger of an earlier hour without its warning is never calm`() {
        val day = measured("2026-05-10T08:00:00Z").dayAt()
        assertEquals(Headline.CantCheck, day.headline)
    }

    @Test
    fun `a weaker warning from missing data does not replace a danger`() {
        val asked = Loaded(Samples.CALM.copy(warnings = listOf(Samples.warning(Severity.DANGER))), 1_000)
        val weaker = listOf(Samples.warning(Severity.CAUTION))
        val partial =
            Samples.CALM.copy(
                nothingFound = false,
                weather = Samples.WEATHER.copy(complete = false, maxTodayC = null),
                warnings = weaker,
            )
        val kept = partial.keeping(asked, 700_000)
        assertEquals(listOf(Samples.warning(Severity.DANGER).copy(keptFrom = 1_000)), kept.warnings)
        val full = Samples.CALM.copy(nothingFound = false, warnings = weaker)
        assertEquals(weaker, full.keeping(asked, 700_000).warnings)
        assertEquals(weaker, partial.keeping(asked, 1_000 + 3 * 3_600_000L + 1).warnings)
    }

    @Test
    fun `the same outline with more points on it does not cancel a zone`() {
        val square = "[[72.5,23.0],[72.7,23.0],[72.7,23.2],[72.5,23.2],[72.5,23.0]]"
        val split = "[[72.5,23.0],[72.6,23.0],[72.7,23.0],[72.7,23.2],[72.5,23.2],[72.5,23.0]]"
        val triangle = "[[72.5,23.0],[72.8,23.1],[72.5,23.2],[72.5,23.0]]"
        val slanted = "[[72.5,23.0],[72.6,23.033333333333335],[72.8,23.1],[72.5,23.2],[72.5,23.0]]"
        for (rings in listOf("$square,$split", "$split,$square", "$triangle,$slanted")) {
            val raw = Samples.ZONES.replaceAfter("\"coordinates\":", "[$rings]},${Samples.ZONES.substringAfter("]]]},")}")
            val read = AnswerReader.zones(raw)
            assertEquals(rings, emptyList<Zone>(), read.zones)
            assertEquals(rings, listOf("z1"), read.brokenIds)
        }
        val hole = "[[72.55,23.05],[72.65,23.05],[72.65,23.15],[72.55,23.15],[72.55,23.05]]"
        val holed = Samples.ZONES.replaceAfter("\"coordinates\":", "[$square,$hole]},${Samples.ZONES.substringAfter("]]]},")}")
        assertEquals(1, AnswerReader.zones(holed).zones.size)
    }
}
