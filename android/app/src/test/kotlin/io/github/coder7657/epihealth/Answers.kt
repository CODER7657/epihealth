package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Report
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/** Answers shaped like the real server's. */
object Answers {
    const val ADVICE =
        """{"items":["Drink water."],"source":{"name":"Health Ministry","url":"https://example.org/a","checked_on":"2026-12-25"}}"""
    const val CITY =
        """{"id":"ahmedabad","name":"Ahmedabad","center":{"lat":23.0225,"lon":72.5714},"bbox":[72.35,22.85,72.85,23.25]}"""

    /** A square from 72.5, 23.0 to 72.625, 23.125. */
    const val ZONE =
        """{"type":"Feature","id":"z1","geometry":{"type":"Polygon","coordinates":[[[72.5,23.0],[72.625,23.0],
        [72.625,23.125],[72.5,23.125],[72.5,23.0]]]},"properties":{"title":"Hot market","hazard":"heat",
        "severity":"danger","created_by":"Dr Test","created_at":"2026-05-10T08:00:00Z",
        "starts_at":"2026-05-10T08:00:00Z","expires_at":"2026-05-10T12:00:00Z","advice":$ADVICE}}"""
    const val ZONES = """{"type":"FeatureCollection","now":"2026-05-10T09:00:00Z","features":[$ZONE]}"""
    val NO_ZONES = ZONES.replace(ZONE, "")
    const val CONDITIONS =
        """{"area":{"lat":23.0,"lon":72.6},"status":"caution","weather":{"available":true,"complete":true,
        "temperature_c":41.2,"max_today_c":42.0,"uv_index":2.1,"observed_at":"2026-05-10T08:45:00Z","stale":false,
        "source":{"name":"Open-Meteo weather forecast","url":"https://open-meteo.com/"}},
        "air":{"available":true,"complete":true,"overall":{"index":92,"category":"Satisfactory","dominant":"PM2.5"},
        "note":"Estimated.","pollutants":[{"name":"PM2.5","index":92}],"observed_at":"2026-05-10T08:00:00Z","stale":false,
        "source":{"name":"CAMS model","url":"https://open-meteo.com/en"}},
        "warnings":[{"hazard":"heat","severity":"caution","title":"Hot day","advice":$ADVICE}]}"""
    val CALM =
        CONDITIONS
            .replace(Regex("\"warnings\":\\[.*]"), "\"warnings\":[]")
            .replace("\"caution\"", "\"none\"")
            .replace("41.2", "38.2")
            .replace("42.0", "39.0")

    /** The same answer about another area. */
    fun about(
        area: Area,
        text: String = CALM,
    ) = text.replace("\"lat\":23.0,\"lon\":72.6", "\"lat\":${area.lat},\"lon\":${area.lon}")
}

/** A phone that tests can move. */
class FakePhone(
    var access: Access = Access.PRECISE,
    var switchedOn: Boolean = true,
) : PhoneLocation {
    val fix = MutableStateFlow<Fix?>(null)

    override fun access() = access

    override fun isOn() = switchedOn

    override fun fixes(): Flow<Fix> = fix.filterNotNull()
}

fun Report.titles() = affecting.map { it.zone.title }
