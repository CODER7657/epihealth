package io.github.coder7657.epihealth.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** All times called "steady" are milliseconds since the phone started. Nobody can change that clock by hand. */
const val TRUST_ZONES_MS = 3 * 60_000L
const val TRUST_CONDITIONS_MS = 15 * 60_000L

/** The phone gives a new location every 5 seconds or so. After a minute without one, only "can't check" is honest. */
const val TRUST_FIX_MS = 60_000L

/** 108 km/h: a fast car on the city's ring road. Used when the phone doesn't know the speed. */
private const val MAX_SPEED = 30.0

/** Metres per second, per second: a car that pulls away. */
private const val SPEED_UP = 2.0
private val DATA_IS_OLD_AFTER = Duration.ofHours(3)

/** The server allows its data to be 20 minutes ahead of its own clock. */
private val DATA_MAY_BE_AHEAD = Duration.ofMinutes(30)

/** "Highest today" ends at midnight there. The server doesn't send a time zone; its cities are all in India. */
val CITY_TIME = ZoneId.of("Asia/Kolkata")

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
    /** Metres per second. Null when the phone doesn't know. */
    private val speed: Double?,
) {
    /**
     * The person moves on after the location was taken, so the circle grows until the next one comes.
     * It stops at [TRUST_FIX_MS], because after that the location counts as old anyway.
     */
    fun placeAt(now: Long): Place {
        val seconds = (now - takenAt).coerceIn(0, TRUST_FIX_MS) / 1000.0
        return place.copy(reachMetres = place.reachMetres + travel(seconds))
    }

    /** As far as the person can get, also when they speed up. */
    private fun travel(seconds: Double): Double {
        val fastest = maxOf(speed ?: MAX_SPEED, MAX_SPEED) * seconds
        if (speed == null) return fastest
        return minOf(speed * seconds + SPEED_UP / 2 * seconds * seconds, fastest)
    }

    /**
     * A newer location wins, unless it only says less: its circle holds every place that the person
     * can have reached from the [last] one.
     */
    fun replaces(last: Fix): Boolean {
        if (takenAt < last.takenAt) return false
        val reached = last.place.reachMetres + last.travel((takenAt - last.takenAt) / 1000.0)
        return place.metresTo(last.place) + reached >= place.reachMetres
    }

    companion object {
        /** Null when the numbers can't be right, so that a broken location is never used. */
        fun of(
            lat: Double,
            lon: Double,
            accuracy: Double?,
            takenAt: Long,
            isTest: Boolean = false,
            speed: Double? = null,
        ): Fix? {
            if (accuracy == null || !accuracy.isFinite() || accuracy < 0 || !onEarth(lat, lon)) return null
            return Fix(
                Place(lat, lon, accuracy * ACCURACY_FACTOR),
                takenAt,
                isTest,
                speed?.takeIf {
                    it.isFinite() &&
                        it >= 0
                },
            )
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

enum class Heading(
    val severity: Severity? = null,
) {
    DANGER(Severity.DANGER),
    CAUTION(Severity.CAUTION),
    MAYBE_DANGER(Severity.DANGER),
    MAYBE_CAUTION(Severity.CAUTION),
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
    ZONES_UNREADABLE,
    CONDITIONS_NOT_LOADED,
    CONDITIONS_OLD,
    WARNINGS_UNREADABLE,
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
    /** The person's position in these is the one now. */
    val later: List<CheckedZone>,
    val conditions: Conditions?,
    /** The conditions are for the person's own area, and not for the middle of the city. */
    val conditionsAreHere: Boolean,
    val accuracyMetres: Double?,
    /** The server's time now, never the phone's own clock. Null before the first zones came. */
    val serverNow: Instant? = null,
) {
    /** Those of the city's middle say nothing about a person who is somewhere else. */
    val warningsHere get() = conditions?.warnings.orEmpty().filter { conditionsAreHere }
}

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
        val place = fix?.placeAt(now)
        val fixIsOld = fix != null && now - fix.takenAt !in 0..TRUST_FIX_MS
        val time = serverTime(now)
        val all =
            zones.last
                ?.value
                ?.zones
                .orEmpty()
        val isSure = !fixIsOld && fix?.isTest == false
        val active = all.filter { time != null && it.isActive(time) }.map { checked(it, place, isSure) }
        val affecting = active.filter { it.position == Position.INSIDE || it.position == Position.MAYBE }
        val isCovered = fix != null && city.last?.value?.covers(fix.place) == true
        val answer = conditions.last?.let { it.withoutOldHeat(now, time?.latest) }
        val warnings =
            if (isCovered) {
                answer
                    ?.warnings
                    .orEmpty()
            } else {
                emptyList()
            }
        val gaps = gaps(now, time?.latest, fix, fixIsOld)

        val sure =
            affecting.filter { it.position == Position.INSIDE }.map { it.zone.severity } +
                warnings.filterNot { it.isQuiet }.map { it.severity }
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
                isCovered && conditions.last?.value?.isCalm == true -> Heading.NOTHING_FOUND

                else -> Heading.CANT_CHECK
            }
        return Report(
            heading = heading,
            gaps = gaps,
            affecting = affecting.sortedWith(WORST_FIRST),
            others = (active - affecting.toSet()).sortedWith(compareBy({ it.metres }, { it.zone.expiresAt })),
            later =
                all
                    .filter { time != null && it.isLater(time) }
                    .sortedBy { it.startsAt }
                    .map { checked(it, place, isSure) },
            conditions = answer,
            conditionsAreHere = isCovered,
            accuracyMetres = fix?.place?.reachMetres,
            serverNow = time?.latest,
        )
    }

    /**
     * The weather's own time counts only after the zones have failed, so that a danger is still found. While they are
     * on their way, an hour could look calm before its zone is known.
     */
    private fun serverTime(now: Long): ServerTime? {
        zones.last?.run { return serverTime(value.serverNow, now) }
        return if (zones.failed) conditions.last?.run { value.serverNow?.let { serverTime(it, now) } } else null
    }

    private fun Loaded<*>.serverTime(
        sent: Instant,
        now: Long,
    ) = ServerTime(sent.plusMillis(now - at), sent.plusMillis(now - askedAt))

    /** A heat warning is about one day of the city. After midnight it isn't the new day's. */
    private fun Loaded<Conditions>.withoutOldHeat(
        now: Long,
        serverNow: Instant?,
    ) = value.copy(
        warnings =
            value.warnings.filterNot {
                it.hazard == "heat" && !isFromToday(now - (it.keptFrom ?: askedAt), serverNow)
            },
    )

    private fun isWaiting(isCovered: Boolean) =
        where == Whereabouts.Finding || city.isWaiting || zones.isWaiting || (isCovered && conditions.isWaiting)

    private fun checked(
        zone: Zone,
        place: Place?,
        isSure: Boolean,
    ): CheckedZone {
        if (place == null) return CheckedZone(zone, null, null)
        val position = zone.shape.position(place)
        return when {
            isSure -> CheckedZone(zone, position, zone.shape.metresToBorder(place))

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
        if (zones.last
                ?.value
                ?.brokenIds
                ?.isNotEmpty() == true
        ) {
            add(Gap.ZONES_UNREADABLE)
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
                Gap.WARNINGS_UNREADABLE.takeIf { found.hasBrokenWarnings },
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
        val isUnsure = gaps.isEmpty() && (found.isUnsure || (found.warnings.isEmpty() && !found.nothingFound))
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
