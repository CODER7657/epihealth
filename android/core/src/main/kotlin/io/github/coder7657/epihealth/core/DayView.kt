package io.github.coder7657.epihealth.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate

private const val HOURS = 24
private const val STEP_SECONDS = 5 * 60L
private val STEP = Duration.ofSeconds(STEP_SECONDS)

enum class Band { PAST, DANGER, CAUTION, BELOW, UNKNOWN }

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

    /** Only for now, and only when everything was checked. */
    data object NoWarnings : Headline

    /** For a later hour. It speaks about heat alone, because nothing else is known ahead. */
    data object NoHeatLater : Headline

    data object AskLocation : Headline

    data object Checking : Headline

    data object NotCovered : Headline

    data object CantCheck : Headline
}

/** The day as the dial shows it, at the present moment or at a later one that the person chose. */
class DayView(
    /** In steps of 5 minutes. Null when the server's time isn't known. */
    val at: Instant?,
    val isLater: Boolean,
    /** One for each hour of the city's day, from midnight. */
    val bands: List<Band>,
    val headline: Headline,
    /** In the server's own words, with its source. Null when the server sent none. */
    val advice: Advice?,
    val overlay: Overlay,
    /** The heat warning of the whole day. It must be said too when [headline] is about something else. */
    val heatWarning: Warning?,
) {
    /** Without a single known hour ahead, turning the dial would tell nothing. */
    val canTurn get() = bands.any { it != Band.PAST && it != Band.UNKNOWN }

    val severity get() = headline.severity
}

val Headline.severity
    get() =
        when (this) {
            is Headline.InZone -> zone.zone.severity
            is Headline.Heat -> severity
            is Headline.Warned -> warning.severity
            else -> null
        }

/** A [chosen] time before now counts as now. One after today counts as the end of today. */
fun Report.dayAt(chosen: Instant? = null): DayView = DayMaker(this, chosen).make()

private class DayMaker(
    private val report: Report,
    chosen: Instant?,
) {
    private val now = report.serverNow?.toStep()
    private val today: LocalDate? = now?.atZone(CITY_TIME)?.toLocalDate()
    private val at = now?.let { (chosen?.toStep() ?: it).coerceIn(it, endOfDay().minus(STEP)) }
    private val isLater = at != now
    private val warnings =
        report.conditions
            ?.warnings
            .orEmpty()
            .filter { report.conditionsAreHere }
    private val heatWarning = warnings.filter { it.hazard == "heat" }.maxByOrNull { it.severity }
    private val bands = List(HOURS, ::bandOf)

    /** The hour of [at]. Without the time, no hour is known. */
    private val hour = at?.atZone(CITY_TIME)?.hour
    private val band = hour?.let(bands::get) ?: Band.UNKNOWN

    fun make(): DayView {
        val found = zones() + listOfNotNull(heat()) + otherWarnings()
        // The same order as in the report: the worst first, and a sure one before a possible one.
        val worst =
            found
                .sortedWith(
                    compareByDescending<Found> { it.headline.severity }.thenBy { !it.isSure },
                ).firstOrNull()
        val headline = worst?.headline ?: withoutWarning()
        return DayView(
            at = at,
            isLater = isLater,
            bands = bands,
            headline = headline,
            advice = if (headline is Headline.Cooler) heatWarning?.advice else worst?.advice,
            overlay =
                when {
                    headline in FOGGY -> Overlay.FOG
                    found.any { it.isAir } -> Overlay.SMOKE
                    else -> Overlay.NONE
                },
            heatWarning = heatWarning,
        )
    }

    private class Found(
        val headline: Headline,
        val advice: Advice?,
        val isAir: Boolean = false,
        val isSure: Boolean = true,
    )

    private fun bandOf(hour: Int): Band {
        val start = today?.atTime(hour, 0)?.atZone(CITY_TIME)?.toInstant() ?: return Band.UNKNOWN
        if (start.plus(Duration.ofHours(1)) <= now) return Band.PAST
        val hours =
            report.conditions
                ?.weather
                ?.hours
                .orEmpty()
        return when (hours.find { it.at == start }?.level.takeIf { report.conditionsAreHere }) {
            HeatLevel.DANGER -> Band.DANGER

            HeatLevel.CAUTION -> Band.CAUTION

            // A danger that was found stays, but only complete and fresh data can say that there is none.
            HeatLevel.BELOW -> if (report.gaps.isEmpty()) Band.BELOW else Band.UNKNOWN

            HeatLevel.UNKNOWN, null -> Band.UNKNOWN
        }
    }

    private fun zones(): List<Found> {
        val zones =
            if (isLater) {
                (report.affecting + report.others + report.later).filter {
                    it.zone.startsAt <= at && at!! < it.zone.expiresAt
                }
            } else {
                report.affecting
            }
        return zones.filter { it.position == Position.INSIDE || it.position == Position.MAYBE }.map {
            Found(Headline.InZone(it), it.zone.advice, it.zone.hazard == "air", it.position == Position.INSIDE)
        }
    }

    private fun heat(): Found? {
        val severity =
            when (band) {
                Band.DANGER -> Severity.DANGER

                Band.CAUTION -> Severity.CAUTION

                Band.BELOW -> return null

                // Which hours are hot isn't known, so the day's own warning counts for all of them.
                Band.UNKNOWN, Band.PAST -> heatWarning?.severity ?: return null
            }
        val end = endOfRun().takeIf { band != Band.UNKNOWN && bands.getOrNull(hourOf(it)) != Band.UNKNOWN }
        return Found(Headline.Heat(severity, end), heatWarning?.advice)
    }

    /** The sun index is only about now. Bad air has no forecast here, so it counts for the rest of today. */
    private fun otherWarnings() =
        warnings
            .filter { it.hazard != "heat" && !(isLater && it.hazard == "uv") }
            .map { Found(Headline.Warned(it), it.advice, it.hazard == "air") }

    private fun withoutWarning() =
        when {
            report.heading == Heading.ASK_LOCATION -> Headline.AskLocation
            report.heading == Heading.CHECKING -> Headline.Checking
            report.heading == Heading.NOT_COVERED -> Headline.NotCovered
            band == Band.BELOW && heatWarning != null -> Headline.Cooler(endOfRun())
            !isLater && report.heading == Heading.NOTHING_FOUND -> Headline.NoWarnings
            isLater && band == Band.BELOW -> Headline.NoHeatLater
            else -> Headline.CantCheck
        }

    /** When the band changes. Null when it stays the same until midnight. */
    private fun endOfRun(): Instant? {
        val first = hour ?: return null
        val end = (first until HOURS).firstOrNull { bands[it] != band } ?: return null
        return today?.atTime(end, 0)?.atZone(CITY_TIME)?.toInstant()
    }

    private fun hourOf(time: Instant?) = time?.atZone(CITY_TIME)?.hour ?: -1

    private fun endOfDay(): Instant = today!!.plusDays(1).atStartOfDay(CITY_TIME).toInstant()

    /** Rounded down, so that the clock never shows an hour that hasn't begun. */
    private fun Instant.toStep() = Instant.ofEpochSecond(Math.floorDiv(epochSecond, STEP_SECONDS) * STEP_SECONDS)

    private companion object {
        val FOGGY = setOf(Headline.AskLocation, Headline.Checking, Headline.NotCovered, Headline.CantCheck)
    }
}
