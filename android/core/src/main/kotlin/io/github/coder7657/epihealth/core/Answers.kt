package io.github.coder7657.epihealth.core

import java.time.Instant

/** What the server answers, after [AnswerReader] checked it. */
enum class Severity { CAUTION, DANGER }

data class Source(
    val name: String,
    val url: String?,
    val checkedOn: String? = null,
)

/** Exists only together with a source that has a name and a web link. */
data class Advice(
    val intro: String?,
    val items: List<String>,
    val source: Source,
)

data class City(
    val id: String,
    val name: String,
    val center: Place,
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
) {
    fun covers(place: Place) = place.lat in south..north && place.lon in west..east
}

class Zone(
    val id: String,
    val title: String,
    val hazard: String,
    val severity: Severity,
    val shape: Shape,
    val createdBy: String?,
    val startsAt: Instant,
    val expiresAt: Instant,
    val advice: Advice?,
) {
    fun isActive(now: Instant) = startsAt <= now && now < expiresAt

    fun isLater(now: Instant) = now < startsAt
}

class ZoneList(
    val serverNow: Instant,
    val zones: List<Zone>,
)

data class Weather(
    val available: Boolean,
    val complete: Boolean,
    val stale: Boolean,
    val temperatureC: Double?,
    val maxTodayC: Double?,
    val uvIndex: Double?,
    val observedAt: Instant?,
    val source: Source,
)

data class AirIndex(
    val index: Int,
    val category: String,
)

data class Air(
    val available: Boolean,
    val complete: Boolean,
    val stale: Boolean,
    val overall: AirIndex?,
    val note: String?,
    val observedAt: Instant?,
    val source: Source,
)

data class Warning(
    val hazard: String,
    val severity: Severity,
    val title: String,
    val advice: Advice?,
)

data class Conditions(
    /** The server found nothing, and had every value. */
    val nothingFound: Boolean,
    val weather: Weather,
    val air: Air,
    val warnings: List<Warning>,
)
