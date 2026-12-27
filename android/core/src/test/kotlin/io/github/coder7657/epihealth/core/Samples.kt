package io.github.coder7657.epihealth.core

import java.time.Instant

/** Answers shaped like the real server's. [Samples.replace] breaks one thing at a time. */
object Samples {
    const val ADVICE =
        """{"items":["Drink water.","Seek shade."],"source":{"name":"Health Ministry","url":"https://example.org/a","checked_on":"2026-12-25"}}"""
    const val CITY =
        """{"id":"ahmedabad","name":"Ahmedabad","center":{"lat":23.0225,"lon":72.5714},"bbox":[72.35,22.85,72.85,23.25]}"""
    const val ZONE =
        """{"type":"Feature","id":"z1","geometry":{"type":"Polygon","coordinates":[[[72.5,23.0],[72.75,23.0],[72.75,23.25],[72.5,23.25],[72.5,23.0]]]},"properties":{"title":"Hot market","hazard":"heat","severity":"danger","created_by":"Dr Test","created_at":"2026-05-10T08:00:00Z","starts_at":"2026-05-10T08:00:00Z","expires_at":"2026-05-10T12:00:00Z","advice":$ADVICE}}"""
    const val ZONES = """{"type":"FeatureCollection","now":"2026-05-10T09:00:00Z","features":[$ZONE]}"""
    const val CONDITIONS =
        """{"area":{"lat":23.0,"lon":72.6},"status":"caution","weather":{"available":true,"complete":true,"temperature_c":41.2,"max_today_c":42.0,"uv_index":2.1,"observed_at":"2026-05-10T08:45:00Z","stale":false,"source":{"name":"Open-Meteo weather forecast","url":"https://open-meteo.com/"}},"air":{"available":true,"complete":true,"overall":{"index":92,"category":"Satisfactory","dominant":"PM2.5"},"note":"Estimated.","pollutants":[{"name":"PM2.5","index":92}],"observed_at":"2026-05-10T08:00:00Z","stale":false,"source":{"name":"CAMS model","url":"https://open-meteo.com/en"}},"warnings":[{"hazard":"heat","severity":"caution","title":"Hot day","advice":$ADVICE}]}"""

    /** The area that [CONDITIONS] is about. */
    val AREA = Area(230, 726)

    val NOW: Instant = Instant.parse("2026-05-10T09:00:00Z")
    val SOURCE = Source("Test source", "https://example.org/")
    val CITY_READ = City("ahmedabad", "Ahmedabad", Place(23.0225, 72.5714), 72.35, 22.85, 72.85, 23.25)

    fun square(
        west: Double,
        south: Double,
        size: Double,
    ) = doubleArrayOf(west, south, west + size, south, west + size, south + size, west, south + size, west, south)

    fun zone(
        id: String = "z",
        severity: Severity = Severity.DANGER,
        startsAt: Instant = NOW.minusSeconds(3600),
        expiresAt: Instant = NOW.plusSeconds(3600),
        west: Double = 72.5,
    ) = Zone(
        id,
        "Zone $id",
        "heat",
        severity,
        Shape(listOf(square(west, 23.0, 0.125))),
        "Dr Test",
        startsAt,
        expiresAt,
        null,
    )

    val WEATHER = Weather(true, true, false, 28.0, 30.0, 1.0, NOW.minusSeconds(600), SOURCE)
    val AIR = Air(true, true, false, AirIndex(40, "Good"), "Estimated.", NOW.minusSeconds(3600), SOURCE)
    val CALM = Conditions(true, WEATHER, AIR, emptyList())

    fun warning(
        severity: Severity,
        hazard: String = "heat",
    ) = Warning(hazard, severity, "Hot", null)
}
