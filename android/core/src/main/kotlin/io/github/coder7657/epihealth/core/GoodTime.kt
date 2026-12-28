package io.github.coder7657.epihealth.core

import java.time.Instant

enum class NoGoodTimeReason { HEAT, AIR, ZONE, NOT_KNOWN }

/** A run of hours, starting at [start] and ending just before [end]. */
data class GoodTimeWindow(
    val start: Instant,
    val end: Instant,
    val isTomorrow: Boolean,
)

data class GoodTime(
    val windows: List<GoodTimeWindow>,
    /** Why today has no windows. Null when it has at least one. */
    val todayReason: NoGoodTimeReason?,
    /** Why tomorrow has no windows. Null when it has at least one. */
    val tomorrowReason: NoGoodTimeReason?,
    /** The current air comes with a care advisory. */
    val airNeedsCare: Boolean = false,
) {
    /** The check uses the current air for every hour. */
    val isLaterAirUnknown: Boolean get() = true
}

/** Checks the remaining hours of today and all of tomorrow using the report's server time. */
fun Report.goodTime(): GoodTime {
    val unknown = NoGoodTimeReason.NOT_KNOWN
    val unchecked = GoodTime(emptyList(), unknown, unknown)
    val now = serverNow ?: return unchecked
    val conditions = conditions ?: return unchecked
    if (!conditionsAreHere || conditions.hidesDanger) return unchecked
    val air = warningsHere.mapNotNull { it.airTrouble }.maxOrNull()
    val airNeedsCare =
        air == AirTrouble.CARE &&
            gaps.none {
                it == Gap.CONDITIONS_OLD || it == Gap.WARNINGS_UNREADABLE || it == Gap.SERVER_UNSURE ||
                    it == Gap.AIR_MISSING || it == Gap.AIR_OLD || it == Gap.AIR_INCOMPLETE
            }
    if (gaps.isNotEmpty()) return unchecked.copy(airNeedsCare = airNeedsCare)
    if (air == AirTrouble.BAD || air == AirTrouble.DANGEROUS) {
        return GoodTime(emptyList(), NoGoodTimeReason.AIR, NoGoodTimeReason.AIR)
    }

    // CARE contributes to the dial's combined bands. Remove just that advisory before checking the bands.
    val windowConditions =
        if (airNeedsCare) {
            conditions.copy(warnings = conditions.warnings.filterNot { it.airTrouble == AirTrouble.CARE })
        } else {
            conditions
        }
    val firstHour = now.atZone(CITY_TIME).hour
    val tomorrow = timeOf(HOURS_A_DAY.toDouble())!!
    val todayBands = bandsForGoodTime(now, now, windowConditions)
    val hourCount = 2 * HOURS_A_DAY
    // At the last hour of today the dial includes every hour of tomorrow.
    val bands =
        if (todayBands.size in (HOURS_A_DAY + 1) until hourCount) {
            todayBands.take(HOURS_A_DAY) +
                bandsForGoodTime(tomorrow.minusSeconds(1), now, windowConditions).drop(HOURS_A_DAY)
        } else {
            todayBands
        }

    val zones = (affecting + later).filter { it.position == Position.INSIDE || it.position == Position.MAYBE }
    val reasons =
        (firstHour until hourCount).map { hour ->
            val start = timeOf(hour.toDouble())!!
            val end = timeOf(hour + 1.0)!!
            val band = bands.getOrElse(hour) { Band.UNKNOWN }
            val heatHours = if (hour < HOURS_A_DAY) conditions.weather.hours else conditions.weather.tomorrow
            when (band) {
                Band.BELOW -> {
                    null
                }

                Band.UNKNOWN -> {
                    unknown
                }

                Band.CAUTION, Band.DANGER -> {
                    when {
                        zones.any { it.zone.startsAt < end && it.zone.expiresAt > maxOf(start, now) } -> {
                            NoGoodTimeReason.ZONE
                        }

                        heatHours
                            .orEmpty()
                            .firstOrNull { it.at == start }
                            ?.level
                            ?.severity != null -> {
                            NoGoodTimeReason.HEAT
                        }

                        else -> {
                            unknown
                        }
                    }
                }
            }
        }

    val windows =
        (List(firstHour) { Band.UNKNOWN } + reasons.map { if (it == null) Band.BELOW else Band.UNKNOWN })
            .runs()
            .filter { it.band == Band.BELOW }
            .map {
                GoodTimeWindow(maxOf(now, timeOf(it.from.toDouble())!!), timeOf(it.to.toDouble())!!, it.isTomorrow)
            }
    val todayLength = HOURS_A_DAY - firstHour
    return GoodTime(
        windows,
        reasons.take(todayLength).noGoodTimeReason(),
        reasons.drop(todayLength).noGoodTimeReason(),
        airNeedsCare,
    )
}

/** Missing information takes precedence when several different things rule out a day. */
private fun List<NoGoodTimeReason?>.noGoodTimeReason(): NoGoodTimeReason? =
    when {
        null in this -> null
        NoGoodTimeReason.NOT_KNOWN in this -> NoGoodTimeReason.NOT_KNOWN
        else -> first()
    }

/** The dial rounds down to five minutes. Remove zones that ended before the actual start of the check. */
private fun Report.bandsForGoodTime(
    anchor: Instant,
    now: Instant,
    windowConditions: Conditions,
): List<Band> =
    Report(
        heading = heading,
        gaps = gaps,
        affecting = affecting.filter { it.zone.expiresAt > now },
        others = others,
        later = later,
        conditions = windowConditions,
        conditionsAreHere = conditionsAreHere,
        accuracyMetres = accuracyMetres,
        serverNow = anchor,
    ).dayAt().bands
