package io.github.coder7657.epihealth.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** All times called "steady" are milliseconds since the phone started. Nobody can change that clock by hand. */
const val TRUST_ZONES_MS = 3 * 60_000L
const val TRUST_CONDITIONS_MS = 15 * 60_000L
const val TRUST_FIX_MS = 2 * 60_000L
private val DATA_IS_OLD_AFTER = Duration.ofHours(3)

/** The server allows its data to be 20 minutes ahead of its own clock. */
private val DATA_MAY_BE_AHEAD = Duration.ofMinutes(30)

/** "Highest today" ends at midnight there. The server doesn't send a time zone; its cities are all in India. */
private val CITY_TIME = ZoneId.of("Asia/Kolkata")

/**
 * Android says there is a 68% chance that the real place is inside its accuracy circle. That is too little
 * before saying "outside". Twice the radius is about 99%, if the errors are spread normally.
 */
const val ACCURACY_FACTOR = 2.0

/** One location from the phone. */
class Fix private constructor(
    val place: Place,
    val takenAt: Long,
    val isTest: Boolean,
) {
    /**
     * A newer location wins, unless it only says less: its circle holds every place that the person
     * can have reached from the [last] one, at 30 metres a second.
     */
    fun replaces(last: Fix): Boolean {
        val seconds = (takenAt - last.takenAt) / 1000.0
        val apart = place.metresTo(last.place)
        return seconds >= 0 && apart + last.place.reachMetres + 30 * seconds >= place.reachMetres
    }

    companion object {
        /** Null when the numbers can't be right, so that a broken location is never used. */
        fun of(
            lat: Double,
            lon: Double,
            accuracy: Double?,
            takenAt: Long,
            isTest: Boolean = false,
        ): Fix? {
            if (accuracy == null || !accuracy.isFinite() || accuracy < 0 || !onEarth(lat, lon)) return null
            return Fix(Place(lat, lon, accuracy * ACCURACY_FACTOR), takenAt, isTest)
        }
    }
}

sealed interface Whereabouts {
    data object NotAsked : Whereabouts

    data object Finding : Whereabouts

    data object NotAllowed : Whereabouts

    data object SwitchedOff : Whereabouts

    data object NotFound : Whereabouts

    class Found(
        val fix: Fix,
    ) : Whereabouts
}

/** An answer that could be read, when it was asked for, and when it came. */
class Loaded<T>(
    val value: T,
    val askedAt: Long,
    val at: Long = askedAt,
)

/** The last good answer, and if a newer try failed. */
data class Loading<T>(
    val last: Loaded<T>? = null,
    val failed: Boolean = false,
) {
    val isWaiting get() = last == null && !failed

    fun failed() = copy(failed = true)

    fun isFresh(
        now: Long,
        trust: Long,
    ) = last != null && !failed && now - last.askedAt in 0..trust
}

enum class Heading {
    DANGER,
    CAUTION,
    MAYBE_DANGER,
    MAYBE_CAUTION,
    NOTHING_FOUND,
    CANT_CHECK,
    CHECKING,
    ASK_LOCATION,
    NOT_COVERED,
}

/** Why the app can't say that there are no warnings. */
enum class Gap {
    LOCATION_NOT_ALLOWED,
    LOCATION_OFF,
    LOCATION_NOT_FOUND,
    LOCATION_OLD,
    LOCATION_TEST,
    CITY_NOT_LOADED,
    ZONES_NOT_LOADED,
    ZONES_OLD,
    CONDITIONS_NOT_LOADED,
    CONDITIONS_OLD,
    WEATHER_MISSING,
    WEATHER_OLD,
    WEATHER_INCOMPLETE,
    AIR_MISSING,
    AIR_OLD,
    AIR_INCOMPLETE,
    SERVER_UNSURE,
}

/** [position] is null when there is no location, or it is not good enough to say "outside". */
class CheckedZone(
    val zone: Zone,
    val position: Position?,
    val metres: Double?,
)

class Report(
    val heading: Heading,
    val gaps: List<Gap>,
    /** Zones that hold the person, or could. Worst first. */
    val affecting: List<CheckedZone>,
    val others: List<CheckedZone>,
    val later: List<Zone>,
    val conditions: Conditions?,
    /** The conditions are for the person's own area, and not for the middle of the city. */
    val conditionsAreHere: Boolean,
    val accuracyMetres: Double?,
)

/** Everything the app knows at one moment. */
data class Known(
    val city: Loading<City> = Loading(),
    val zones: Loading<ZoneList> = Loading(),
    val lastConditions: Loading<Conditions> = Loading(),
    /** The area that [lastConditions] was asked for. */
    val conditionsArea: Area? = null,
    val where: Whereabouts = Whereabouts.NotAsked,
) {
    /** The place the weather is asked for: the person's own rounded area, or else the middle of the city. */
    fun weatherPlace(): Area? {
        val city = city.last?.value ?: return null
        val own = (where as? Whereabouts.Found)?.fix?.place?.takeIf(city::covers)
        return Area.of(own ?: city.center)
    }

    /** Weather of an area the person has left must never count, not even for a moment. */
    private val conditions get() = if (conditionsArea == weatherPlace()) lastConditions else Loading()

    fun reportAt(now: Long): Report {
        val conditions = conditions
        val fix = (where as? Whereabouts.Found)?.fix
        val fixIsOld = fix != null && now - fix.takenAt !in 0..TRUST_FIX_MS
        val time = zones.last?.serverTime(now)
        val all =
            zones.last
                ?.value
                ?.zones
                .orEmpty()
        val active =
            all.filter { time != null && it.isActive(time) }.map {
                checked(
                    it,
                    fix,
                    isSure =
                        !fixIsOld && fix?.isTest == false,
                )
            }
        val affecting = active.filter { it.position == Position.INSIDE || it.position == Position.MAYBE }
        val isCovered = fix != null && city.last?.value?.covers(fix.place) == true
        val warnings =
            if (isCovered) {
                conditions.last
                    ?.value
                    ?.warnings
                    .orEmpty()
            } else {
                emptyList()
            }
        val gaps = gaps(now, time?.latest, fix, fixIsOld)

        val sure =
            affecting.filter { it.position == Position.INSIDE }.map { it.zone.severity } + warnings.map { it.severity }
        val possible = affecting.map { it.zone.severity }
        val heading =
            when {
                Severity.DANGER in sure -> Heading.DANGER

                Severity.DANGER in possible -> Heading.MAYBE_DANGER

                Severity.CAUTION in sure -> Heading.CAUTION

                Severity.CAUTION in possible -> Heading.MAYBE_CAUTION

                where == Whereabouts.NotAsked -> Heading.ASK_LOCATION

                isWaiting(isCovered) -> Heading.CHECKING

                fix != null && city.last != null && !isCovered -> Heading.NOT_COVERED

                gaps.isNotEmpty() -> Heading.CANT_CHECK

                // Everything is known here. The checks are repeated, because this answer must never be wrong.
                isCovered && conditions.last?.value?.nothingFound == true -> Heading.NOTHING_FOUND

                else -> Heading.CANT_CHECK
            }
        return Report(
            heading = heading,
            gaps = gaps,
            affecting = affecting.sortedWith(WORST_FIRST),
            others = (active - affecting.toSet()).sortedWith(compareBy({ it.metres }, { it.zone.expiresAt })),
            later = all.filter { time != null && it.isLater(time) }.sortedBy { it.startsAt },
            conditions = conditions.last?.value,
            conditionsAreHere = isCovered,
            accuracyMetres = fix?.place?.reachMetres,
        )
    }

    private fun Loaded<ZoneList>.serverTime(now: Long) =
        ServerTime(value.serverNow.plusMillis(now - at), value.serverNow.plusMillis(now - askedAt))

    private fun isWaiting(isCovered: Boolean) =
        where == Whereabouts.Finding || city.isWaiting || zones.isWaiting || (isCovered && conditions.isWaiting)

    private fun checked(
        zone: Zone,
        fix: Fix?,
        isSure: Boolean,
    ): CheckedZone {
        if (fix == null) return CheckedZone(zone, null, null)
        val position = zone.shape.position(fix.place)
        return when {
            isSure -> CheckedZone(zone, position, zone.shape.metresToBorder(fix.place))

            position == Position.OUTSIDE -> CheckedZone(zone, null, null)

            // the person may be somewhere else
            else -> CheckedZone(zone, Position.MAYBE, null)
        }
    }

    private fun gaps(
        now: Long,
        serverNow: Instant?,
        fix: Fix?,
        fixIsOld: Boolean,
    ) = buildList {
        when (where) {
            Whereabouts.NotAllowed -> add(Gap.LOCATION_NOT_ALLOWED)
            Whereabouts.SwitchedOff -> add(Gap.LOCATION_OFF)
            Whereabouts.NotFound -> add(Gap.LOCATION_NOT_FOUND)
            Whereabouts.NotAsked, Whereabouts.Finding, is Whereabouts.Found -> Unit
        }
        if (fixIsOld) add(Gap.LOCATION_OLD)
        if (fix?.isTest == true) add(Gap.LOCATION_TEST)
        if (city.failed && city.last == null) add(Gap.CITY_NOT_LOADED)
        if (zones.failed && zones.last == null) {
            add(Gap.ZONES_NOT_LOADED)
        } else if (zones.last != null && !zones.isFresh(now, TRUST_ZONES_MS)) {
            add(Gap.ZONES_OLD)
        }
        addAll(conditionGaps(conditions, now, serverNow))
    }

    private fun conditionGaps(
        conditions: Loading<Conditions>,
        now: Long,
        serverNow: Instant?,
    ): List<Gap> {
        val found =
            conditions.last?.value ?: return if (conditions.failed) listOf(Gap.CONDITIONS_NOT_LOADED) else listOf()
        val (weather, air) = found.weather to found.air
        val gaps =
            listOfNotNull(
                Gap.CONDITIONS_OLD.takeUnless {
                    conditions.isFresh(now, TRUST_CONDITIONS_MS) &&
                        isFromToday(now - conditions.last.askedAt, serverNow)
                },
                when {
                    !weather.available -> Gap.WEATHER_MISSING
                    weather.stale || isOld(weather.observedAt, serverNow) -> Gap.WEATHER_OLD
                    !weather.complete -> Gap.WEATHER_INCOMPLETE
                    else -> null
                },
                when {
                    !air.available -> Gap.AIR_MISSING
                    air.stale || isOld(air.observedAt, serverNow) -> Gap.AIR_OLD
                    !air.complete -> Gap.AIR_INCOMPLETE
                    else -> null
                },
            )
        val isUnsure = gaps.isEmpty() && found.warnings.isEmpty() && !found.nothingFound
        return if (isUnsure) listOf(Gap.SERVER_UNSURE) else gaps
    }

    private fun isOld(
        observed: Instant?,
        serverNow: Instant?,
    ): Boolean {
        if (observed == null) return true
        val age = Duration.between(observed, serverNow ?: return false)
        return age > DATA_IS_OLD_AFTER || age < DATA_MAY_BE_AHEAD.negated()
    }

    /** Without the server's time this can't be checked, but then the zones are missing too. */
    private fun isFromToday(
        age: Long,
        serverNow: Instant?,
    ): Boolean {
        if (serverNow == null) return true
        return serverNow.minusMillis(age).atZone(CITY_TIME).toLocalDate() == serverNow.atZone(CITY_TIME).toLocalDate()
    }

    private companion object {
        val WORST_FIRST =
            compareByDescending<CheckedZone> { it.zone.severity }
                .thenBy { it.position }
                .thenBy { it.zone.expiresAt }
    }
}

/**
 * About 11 km wide. This is the only form of the place that ever leaves the phone.
 * It holds whole tenths of a degree, so an exact place doesn't fit in it.
 */
data class Area(
    val latTenths: Int,
    val lonTenths: Int,
) {
    val lat get() = latTenths / 10.0
    val lon get() = lonTenths / 10.0

    companion object {
        /** Rounds like the web page's Math.round. */
        fun of(place: Place) = Area(Math.round(place.lat * 10).toInt(), Math.round(place.lon * 10).toInt())
    }
}
