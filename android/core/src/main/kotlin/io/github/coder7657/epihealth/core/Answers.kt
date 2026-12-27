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
    /** Active for as long as the server's time, which is known only roughly, could be inside its start and end. */
    fun isActive(time: ServerTime) = startsAt <= time.latest && time.earliest < expiresAt

    fun isLater(time: ServerTime) = time.latest < startsAt
}

/** An answer is on its way for a while, so the server's time now lies between these two. */
class ServerTime(
    val earliest: Instant,
    val latest: Instant,
)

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
    /** Set for a warning from an earlier answer: when it was asked for, on the phone's steady clock. */
    val keptFrom: Long? = null,
)

data class Conditions(
    /** The server found nothing, and had every value. */
    val nothingFound: Boolean,
    val weather: Weather,
    val air: Air,
    val warnings: List<Warning>,
) {
    /**
     * A warning goes only when newer, complete data doesn't have it any more. Data that is missing now
     * can't show that a danger is over, so the [last] answer's warning stays, for three hours at most.
     */
    fun keeping(
        last: Loaded<Conditions>?,
        now: Long,
    ): Conditions {
        val kept =
            last?.value?.warnings.orEmpty().mapNotNull { old ->
                val from = old.keptFrom ?: last!!.askedAt
                val isComplete = if (old.hazard == "air") air.complete else weather.complete
                old.copy(keptFrom = from).takeUnless {
                    isComplete || now - from > KEEP_WARNING_MS || warnings.any { it.hazard == old.hazard }
                }
            }
        return copy(warnings = (warnings + kept).sortedByDescending { it.severity })
    }

    private companion object {
        const val KEEP_WARNING_MS = 3 * 3_600_000L
    }
}
