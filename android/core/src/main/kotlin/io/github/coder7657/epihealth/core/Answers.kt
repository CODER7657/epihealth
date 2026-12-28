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

data class Zone(
    val id: String,
    val title: String,
    val hazard: String,
    val severity: Severity,
    val shape: Shape,
    val createdBy: String?,
    val startsAt: Instant,
    val expiresAt: Instant,
    val advice: Advice?,
    /** From an earlier list, because the newest one has this zone in a form that can't be read. */
    val isKept: Boolean = false,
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
    /** The ids of zones that couldn't be read. Null where the id couldn't be read either. */
    val brokenIds: List<String?> = emptyList(),
) {
    /**
     * A zone that was good before and can't be read now stays as it was. Without a readable id it could be
     * any zone that is missing now, so all of those stay. They still end at their own time.
     */
    fun keeping(last: ZoneList?): ZoneList {
        if (brokenIds.isEmpty() || last == null) return this
        val ids = zones.map { it.id }.toSet()
        val kept = last.zones.filter { it.id !in ids && (null in brokenIds || it.id in brokenIds) }
        return ZoneList(serverNow, zones + kept.map { it.copy(isKept = true) }, brokenIds)
    }
}

/** [BELOW] means under the heat limits in this hour. It never means "no warning": the whole day decides that. */
enum class HeatLevel(
    val severity: Severity? = null,
) {
    DANGER(Severity.DANGER),
    CAUTION(Severity.CAUTION),
    BELOW,
    UNKNOWN,
}

data class HeatHour(
    val at: Instant,
    val level: HeatLevel,
    val temperatureC: Double? = null,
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
    /** The hours of the city's day. Null from an older server, and empty when they can't be read. */
    val hours: List<HeatHour>? = null,
    /** Of the last measurement alone. Null when there is none, or when the server doesn't say it. */
    val measuredLevel: HeatLevel? = null,
    /** The hours of the next day. Null from an older server. Whatever is missing in it can't be checked. */
    val tomorrow: List<HeatHour>? = null,
) {
    companion object {
        val UNREADABLE = Weather(false, false, false, null, null, null, null, Source("", null))
    }
}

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
    /** The worst number that can be read, overall or of one pollutant. */
    val worst: Int? = null,
    /** A number can't be read, and it could be worse than [worst]. */
    val hasBrokenNumbers: Boolean = false,
) {
    companion object {
        val UNREADABLE = Air(false, false, false, null, null, null, Source("", null))
    }
}

/** In the order from bad to worst. */
enum class AirTrouble { CARE, BAD, DANGEROUS }

data class Warning(
    val hazard: String,
    val severity: Severity,
    val title: String,
    val advice: Advice?,
    /** Set for a warning from an earlier answer: when it was asked for, on the phone's steady clock. */
    val keptFrom: Long? = null,
    /** The number that this warning came with, so that word and number always belong together. */
    val airIndex: Int? = null,
) {
    /** The worse of the server's level and its number. Without a number that fits, it is never called only "take care". */
    val airTrouble
        get() =
            when {
                hazard != "air" -> null
                severity == Severity.DANGER || (airIndex != null && isDangerousAir(airIndex)) -> AirTrouble.DANGEROUS
                airIndex in MODERATE_AIR -> AirTrouble.CARE
                else -> AirTrouble.BAD
            }

    /** Most sunny days have it. The page behind the button gives its advice, and the large words stay with the heat. */
    val isQuiet get() = hazard == "uv" && severity == Severity.CAUTION

    private companion object {
        /** "Moderate" for the Central Pollution Control Board of India. */
        val MODERATE_AIR = 101..200
    }
}

data class Conditions(
    /** The server found nothing, and had every value. */
    val nothingFound: Boolean,
    val weather: Weather,
    val air: Air,
    val warnings: List<Warning>,
    /** At least one warning couldn't be read, so [warnings] is not all of them. */
    val hasBrokenWarnings: Boolean = false,
    /** Its parts contradict each other, so something worse could be missing. */
    val isUnsure: Boolean = false,
    /** The server speaks of a danger that none of its readable warnings has. */
    val hidesDanger: Boolean = false,
    /** Null with an older server. */
    val serverNow: Instant? = null,
) {
    private val hasAllWarnings get() = !hasBrokenWarnings && !isUnsure

    val isComplete get() = weather.complete && air.complete && hasAllWarnings

    /** Every value is there, and nothing was found that the large words must say. */
    val isCalm
        get() = !isUnsure && (nothingFound || (isComplete && warnings.isNotEmpty() && warnings.all { it.isQuiet }))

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
                val isComplete =
                    if (old.hazard == "air") air.complete && !air.stale else weather.complete && !weather.stale
                old.copy(keptFrom = from).takeUnless {
                    (isComplete && hasAllWarnings) || now - from > KEEP_WARNING_MS ||
                        warnings.any { it.hazard == old.hazard && it.severity >= old.severity }
                }
            }
        // A kept warning is stronger than any new one for its hazard, so it takes that one's place.
        val replaced = warnings.filterNot { new -> kept.any { it.hazard == new.hazard } }
        return copy(warnings = (replaced + kept).sortedByDescending { it.severity })
    }

    private companion object {
        const val KEEP_WARNING_MS = 3 * 3_600_000L
    }
}
