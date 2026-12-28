package io.github.coder7657.epihealth.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

private const val STEP_SECONDS = 5 * 60L
private const val STEPS_AN_HOUR = 12
private val HOUR = Duration.ofHours(1)
private val STEP = Duration.ofSeconds(STEP_SECONDS)

enum class Band { DANGER, CAUTION, BELOW, UNKNOWN }

/** What lies over the picture. Fog means "can't check", so that an unknown state never looks calm. */
enum class Overlay { NONE, SMOKE, FOG }

/** The one thing that the large words say. The words, the colour and the picture all follow from it. */
sealed interface Headline {
    /** The person is in an official zone, or could be. */
    data class InZone(
        val zone: CheckedZone,
    ) : Headline

    /** [until] is null when the end isn't known, or not today. */
    data class Heat(
        val severity: Severity,
        val until: Instant?,
    ) : Headline

    /** Any other warning, such as bad air. */
    data class Warned(
        val warning: Warning,
    ) : Headline

    /** Under the heat limits for some hours, on a day that has a heat warning. Never "no warnings". */
    data class Cooler(
        val until: Instant?,
    ) : Headline

    /** Only when everything was checked. It speaks about heat alone, because nothing else is known ahead. */
    data class NoHeat(
        val until: Instant?,
    ) : Headline

    data object AskLocation : Headline

    data object Checking : Headline

    data object NotCovered : Headline

    data object CantCheck : Headline
}

/** At least one hour of tomorrow is a heat danger. */
data class DangerTomorrow(
    /** Null when it could begin earlier than what is known, or when the night before is as hot. */
    val from: Instant?,
)

/** The day as the dial shows it, at the present moment or at a later one that the person chose. */
class DayView(
    /** In steps of 5 minutes. Null when the server's time isn't known. */
    val at: Instant?,
    val isLater: Boolean,
    /**
     * One for each hour that the dial can show, from midnight on. It never looks calmer than the words of any time in
     * it. Hours that are over have only their heat. A server that sends tomorrow gives as many hours as the dial needs
     * for a full circle, and otherwise it ends with today.
     */
    val bands: List<Band>,
    val headline: Headline,
    /** In the server's own words, with its source. Null when the server sent none. */
    val advice: Advice?,
    val overlay: Overlay,
    /** The heat of this hour alone. Bad air and zones never change it. */
    val heat: Band,
    /** The heat warning of today. It must be said too when [headline] is about something else. */
    val heatWarning: Warning?,
    /** False when every hour ahead would say the same, so that turning the dial would tell nothing. */
    val canTurn: Boolean,
    /** The worst of the bad air at this moment, also when [headline] is about something else. */
    val air: AirTrouble?,
    /** There is no air forecast, so a later hour has the air of now. The words must say so. */
    val isAirOfNow: Boolean,
    val isTomorrow: Boolean = false,
    /** At least one hour of tomorrow is over the heat limits. */
    val isHeatTomorrow: Boolean = false,
    /** Every hour of the day on the dial has the same band. */
    val isWholeDay: Boolean = false,
    /** For the whole of tomorrow, also for hours that the dial can't reach yet. */
    val dangerTomorrow: DangerTomorrow? = null,
) {
    val severity get() = headline.severity

    /** The day on the dial has a heat warning. */
    val isHeatDay get() = if (isTomorrow) isHeatTomorrow else heatWarning != null

    /** Hours since midnight in the city, of the day on the dial. */
    val hour: Double? = at?.atZone(CITY_TIME)?.run { hour + minute / 60.0 }
}

val Headline.severity
    get() =
        when (this) {
            is Headline.InZone -> zone.zone.severity
            is Headline.Heat -> severity
            is Headline.Warned -> warning.severity
            else -> null
        }

/** The time that is nearest to this [hour] of the dial. Null when the server's time isn't known. */
fun Report.timeOf(hour: Double): Instant? {
    val midnight =
        serverNow
            ?.atZone(CITY_TIME)
            ?.toLocalDate()
            ?.atStartOfDay(CITY_TIME)
            ?.toInstant() ?: return null
    if (!hour.isFinite()) return null
    return midnight.plusSeconds(Math.round(hour.coerceIn(0.0, 2.0 * HOURS_A_DAY) * STEPS_AN_HOUR) * STEP_SECONDS)
}

/** A [chosen] time before now counts as now. One after the end of the dial counts as its end. */
fun Report.dayAt(chosen: Instant? = null): DayView = DayMaker(this, chosen).make()

private class DayMaker(
    private val report: Report,
    chosen: Instant?,
) {
    private val now = report.serverNow?.toStep()
    private val today: LocalDate? = now?.atZone(CITY_TIME)?.toLocalDate()
    private val warnings = report.warningsHere
    private val hours = report.conditions?.weather?.hours
    private val tomorrow = report.conditions?.weather?.tomorrow
    private val nowHour = hourOf(now)

    /** The hours of the dial. With tomorrow it goes once around, and the hour that it ends on is still shown. */
    private val shown = if (tomorrow == null || now == null) HOURS_A_DAY else HOURS_A_DAY + nowHour + 1
    private val at = now?.let { (chosen?.toStep() ?: it).coerceIn(it, startOf(shown)!!.minus(STEP)) }
    private val isLater = at != now
    private val hidesDanger = report.conditionsAreHere && report.conditions?.hidesDanger == true
    private val heatWarning = warnings.filter { it.hazard == "heat" }.maxByOrNull { it.severity }

    /** Of whole days, because the words also need the hours after the end of the dial. */
    private val heatBands = List(if (tomorrow == null) HOURS_A_DAY else 2 * HOURS_A_DAY, ::heatBandOf)
    private val heatTomorrow = heatBands.drop(HOURS_A_DAY).mapNotNull { it.severity }.maxOrNull()

    /** The hour of [at], from midnight today. Without the time, no hour is known. */
    private val hour = at?.let(::hourOf)
    private val isTomorrow = hour != null && hour >= HOURS_A_DAY
    private val band = hour?.let(heatBands::get) ?: Band.UNKNOWN

    fun make(): DayView {
        val found = zones() + listOfNotNull(heat()) + otherWarnings()
        // The same order as in the report: the worst first, and a sure one before a possible one. Heat danger
        // comes before any bad air. Below that, bad air of now comes first, as in the design. Later the air isn't known.
        val worst =
            found
                .sortedWith(
                    compareByDescending<Found> { it.headline.severity }
                        .thenBy { !it.isSure }
                        .thenBy { it.headline !is Headline.InZone }
                        .thenBy { it.air != AirTrouble.BAD || isLater },
                ).firstOrNull()
        val bands = List(heatBands.size, ::bandOf)
        val known = worst?.headline ?: withoutWarning(bands)
        val headline = if (isTooMild(known)) Headline.CantCheck else known
        val air = (found.map { it.air } + warnings.map { it.airTrouble }).filterNotNull().maxOrNull()
        return DayView(
            at = at,
            isLater = isLater,
            bands = bands.take(shown),
            headline = headline,
            advice =
                when (headline) {
                    is Headline.Cooler -> heatWarning?.advice
                    Headline.CantCheck -> null
                    else -> worst?.advice
                },
            overlay =
                when {
                    headline in FOGGY -> Overlay.FOG
                    air != null && air > AirTrouble.CARE -> Overlay.SMOKE
                    else -> Overlay.NONE
                },
            heat = band,
            heatWarning = heatWarning,
            canTurn = isWorthTurning(bands.take(shown)),
            air = air,
            isAirOfNow = isLater && warnings.any { it.airTrouble != null },
            isTomorrow = isTomorrow,
            isHeatTomorrow = heatTomorrow != null,
            isWholeDay = dayOf(hour ?: 0).map(bands::get).distinct().size == 1,
            dangerTomorrow = dangerTomorrow(),
        )
    }

    private fun dangerTomorrow(): DangerTomorrow? {
        val first = (HOURS_A_DAY until heatBands.size).find { heatBands[it] == Band.DANGER } ?: return null
        val isStart = first > HOURS_A_DAY && Band.UNKNOWN !in heatBands.subList(HOURS_A_DAY, first)
        return DangerTomorrow(if (isStart) startOf(first) else null)
    }

    /** The server speaks of a danger that no warning explains. Anything milder would hide it. */
    private fun isTooMild(headline: Headline) =
        hidesDanger && headline.severity != Severity.DANGER && headline !in FOGGY

    private fun isWorthTurning(bands: List<Band>): Boolean {
        val first = maxOf(0, nowHour)
        val known = if (hidesDanger) bands else heatBands.take(shown)
        return known.drop(first).any { it != Band.UNKNOWN } || bands.drop(first).distinct().size > 1
    }

    private class Found(
        val headline: Headline,
        val advice: Advice?,
        val air: AirTrouble? = null,
        val isSure: Boolean = true,
    )

    /** The worst that the words say at any time of this hour. */
    private fun bandOf(hour: Int): Band {
        val heat = heatBands[hour]
        val start = startOf(hour)
        if (start == null || now == null) return heat
        val end = start.plus(HOUR)
        if (end <= now) return heat
        val severities =
            zonesIn(hour).map { it.zone.severity } + listOfNotNull(heatSeverity(heat, hour)) +
                otherWarnings(hour, isAhead = start > now).mapNotNull { it.headline.severity }
        return when (severities.maxOrNull()) {
            Severity.DANGER -> Band.DANGER
            Severity.CAUTION -> if (hidesDanger) Band.UNKNOWN else Band.CAUTION
            null -> heat
        }
    }

    /**
     * The last measurement was worse than this hour. Nothing newer says that it is over, so the day's own warning
     * counts.
     */
    private fun couldBeAsHot(start: Instant): Boolean {
        val weather = report.conditions?.weather ?: return false
        val measured = weather.temperatureC ?: return false
        val at = weather.observedAt ?: return false
        val level = hours.orEmpty().find { it.at == start }?.level
        weather.measuredLevel?.let { return at < start && it.severity != null && (level == null || level > it) }
        // An older server doesn't say it, so this is a careful guess.
        val (before, after) =
            hours.orEmpty().zipWithNext().find { (one, next) -> at in one.at..<next.at && next.at <= start }
                ?: return false
        val isAboveForecast = listOfNotNull(before.temperatureC, after.temperatureC).none { it >= measured }
        return isAboveForecast && before.level.severity != null && (level == null || level > before.level)
    }

    /** A danger that was measured in this hour counts, whatever the forecast says about the hour. */
    private fun isMeasuredDanger(start: Instant): Boolean {
        val weather = report.conditions?.weather ?: return false
        val at = weather.observedAt ?: return false
        return weather.measuredLevel == HeatLevel.DANGER && at >= start && at < start.plus(HOUR)
    }

    private fun startOf(hour: Int) =
        today
            ?.plusDays(hour / HOURS_A_DAY.toLong())
            ?.atTime(hour % HOURS_A_DAY, 0)
            ?.atZone(CITY_TIME)
            ?.toInstant()

    private fun dayOf(hour: Int) = if (hour < HOURS_A_DAY) 0 until HOURS_A_DAY else HOURS_A_DAY until heatBands.size

    private fun heatBandOf(hour: Int): Band {
        val start = startOf(hour) ?: return Band.UNKNOWN
        if (!report.conditionsAreHere) return Band.UNKNOWN
        if (hour == nowHour && isMeasuredDanger(start)) return Band.DANGER
        if (hour == nowHour && couldBeAsHot(start)) return Band.UNKNOWN
        // Each day has only its own hours. So after midnight an old answer about tomorrow says nothing about today.
        val sent = if (hour < HOURS_A_DAY) hours else tomorrow
        var level = sent.orEmpty().find { it.at == start }?.level
        // Only a danger is taken over from there: it names this very hour. Anything milder stays unknown.
        if (level == null && tomorrow.orEmpty().any { it.at == start && it.level == HeatLevel.DANGER }) {
            level = HeatLevel.DANGER
        }
        return when (level) {
            HeatLevel.DANGER -> Band.DANGER

            HeatLevel.CAUTION -> Band.CAUTION

            // A danger that was found stays, but only complete and fresh data can say that there is none.
            HeatLevel.BELOW -> if (report.gaps.isEmpty()) Band.BELOW else Band.UNKNOWN

            HeatLevel.UNKNOWN, null -> Band.UNKNOWN
        }
    }

    /** Every zone that holds the person, or could. */
    private fun zonesHere() =
        (report.affecting + report.later).filter { it.position == Position.INSIDE || it.position == Position.MAYBE }

    /** The dial rests only on full hours, so an hour must name every zone that is open at any time in it. */
    private fun zonesIn(hour: Int): List<CheckedZone> {
        val start = startOf(hour) ?: return emptyList()
        val from = maxOf(start, now!!)
        return zonesHere().filter { it.zone.startsAt < start.plus(HOUR) && it.zone.expiresAt > from }
    }

    private fun zones(): List<Found> {
        val zones =
            if (isLater) {
                zonesIn(hour!!)
            } else {
                report.affecting
            }
        return zones.map {
            Found(Headline.InZone(it), it.zone.advice, it.zone.airTrouble, it.position == Position.INSIDE)
        }
    }

    /** An official opened it for the air, so it is never less than bad. */
    private val Zone.airTrouble
        get() =
            when {
                hazard != "air" -> null
                severity == Severity.DANGER -> AirTrouble.DANGEROUS
                else -> AirTrouble.BAD
            }

    private fun heat(): Found? {
        val severity = heatSeverity(band, hour ?: 0) ?: return null
        // A forecast that the measurement has proved wrong can't say when the danger ends.
        val isAgainstForecast =
            hour == nowHour && band == Band.DANGER &&
                hours.orEmpty().find { it.at == startOf(nowHour) }?.level != HeatLevel.DANGER
        val end = endOfRun()?.takeIf { !isAgainstForecast && band != Band.UNKNOWN && heatBands[it] != Band.UNKNOWN }
        return Found(Headline.Heat(severity, end?.let(::startOf)), heatWarning?.advice)
    }

    private fun heatSeverity(
        band: Band,
        hour: Int,
    ) = when {
        band != Band.UNKNOWN -> band.severity

        // Which hours of today are hot isn't known, so the day's own warning counts for all of them.
        hour < HOURS_A_DAY -> heatWarning?.severity

        // Tomorrow has no warning of its own, only its hours.
        else -> null
    }

    private val Band.severity
        get() =
            when (this) {
                Band.DANGER -> Severity.DANGER
                Band.CAUTION -> Severity.CAUTION
                Band.BELOW, Band.UNKNOWN -> null
            }

    private fun isHeatDay(hour: Int) = if (hour < HOURS_A_DAY) heatWarning != null else heatTomorrow != null

    /**
     * The sun index is only about now. Bad air has no forecast here, so it counts for every later hour. Moderate air
     * is common, so on a day with a heat warning it must not hide what the heat does.
     */
    private fun otherWarnings(
        hour: Int = this.hour ?: 0,
        isAhead: Boolean = isLater,
    ) = warnings
        .filter { it.hazard != "heat" && !it.isQuiet && !(isAhead && it.hazard == "uv") }
        .filterNot { isHeatDay(hour) && it.airTrouble == AirTrouble.CARE }
        .map { Found(Headline.Warned(it), it.advice, it.airTrouble) }

    private fun withoutWarning(bands: List<Band>) =
        when {
            report.heading == Heading.ASK_LOCATION -> Headline.AskLocation

            report.heading == Heading.CHECKING -> Headline.Checking

            report.heading == Heading.NOT_COVERED -> Headline.NotCovered

            // A calm answer ends where anything else begins, also a zone or an hour without data.
            band == Band.BELOW && isHeatDay(hour ?: 0) -> Headline.Cooler(endOfRun(bands)?.let(::startOf))

            isAllChecked() -> Headline.NoHeat(endOfRun(bands)?.let(::startOf))

            else -> Headline.CantCheck
        }

    /** An older server sends no hours. Then its answer about the whole day counts for the present moment. */
    private fun isAllChecked(): Boolean {
        if (isLater) return band == Band.BELOW
        return report.heading == Heading.NOTHING_FOUND && (band == Band.BELOW || hours == null)
    }

    /** The hour when the band changes. Null when it stays the same until midnight. */
    private fun endOfRun(bands: List<Band> = heatBands): Int? {
        val first = hour ?: return null
        return (first..dayOf(first).last).firstOrNull { bands[it] != band }
    }

    /** Hours since midnight today, also after today. Without the time it is no hour. */
    private fun hourOf(time: Instant?): Int {
        val midnight = startOf(0)
        if (time == null || midnight == null) return -1
        return Duration.between(midnight, time).toHours().toInt()
    }

    /** Rounded down, so that the clock never shows an hour that hasn't begun. */
    private fun Instant.toStep() = Instant.ofEpochSecond(Math.floorDiv(epochSecond, STEP_SECONDS) * STEP_SECONDS)

    private companion object {
        val FOGGY = setOf(Headline.AskLocation, Headline.Checking, Headline.NotCovered, Headline.CantCheck)
    }
}

/** Until the next day begins in the city, when an answer about today is of no more use. Null without the time. */
fun Report.msUntilTomorrow(): Long? {
    val now = serverNow ?: return null
    val next =
        now
            .atZone(CITY_TIME)
            .toLocalDate()
            .plusDays(1)
            .atStartOfDay(CITY_TIME)
    return Duration.between(now, next).toMillis()
}
