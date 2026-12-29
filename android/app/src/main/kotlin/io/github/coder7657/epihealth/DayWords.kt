package io.github.coder7657.epihealth

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource
import io.github.coder7657.epihealth.core.Advice
import io.github.coder7657.epihealth.core.AirTrouble
import io.github.coder7657.epihealth.core.DangerTomorrow
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.isStrong
import io.github.coder7657.epihealth.core.readings
import java.time.Instant

/** From this hour on, the rest of the day is called tonight. */
private const val EVENING = 17

/** With only these gaps the heat itself could still be checked. */
private val NOT_ABOUT_HEAT =
    setOf(
        Gap.ZONES_NOT_LOADED,
        Gap.ZONES_OLD,
        Gap.ZONES_UNREADABLE,
        Gap.AIR_MISSING,
        Gap.AIR_OLD,
        Gap.AIR_INCOMPLETE,
        Gap.WARNINGS_UNREADABLE,
    )

/** Everything that the top of the page says. */
@Immutable
data class DayWords(
    val time: String,
    val title: String,
    /** The second large line, for example "until 5 pm". */
    val titleEnd: String?,
    /** One short text. Official advice in it is word for word. */
    val lead: String,
    /** Who wrote the advice. */
    val source: String?,
    /** For a screen reader. Without the clock, because that would be read aloud every few minutes. */
    val spoken: String,
    /** A heat danger of tomorrow, only beside the words of now. */
    val tomorrow: String? = null,
) {
    val sentence get() = listOfNotNull(title, titleEnd).joinToString(" ")
}

@Composable
fun ScreenState.words(
    day: DayView,
    hasPicture: Boolean = true,
): DayWords {
    val (title, end) = day.title(cityName.orEmpty(), report.gaps)
    val lead = lead(day, hasPicture)
    val source = day.officialAdvice()?.takeIf { day.severity != null && !day.isLater }?.let { shortName(it.source) }
    val at = day.at
    val time =
        when {
            day.headline == Headline.AskLocation -> stringResource(R.string.welcome)
            at == null || day.headline == Headline.Checking -> stringResource(R.string.now)
            day.isTomorrow -> stringResource(R.string.tomorrow_at, fullHour(at))
            day.isLater -> stringResource(R.string.later_at, clock(at))
            else -> stringResource(R.string.now_at, clock(at))
        }
    val first = if (day.isLater || day.headline == Headline.AskLocation) time else stringResource(R.string.now)
    val tomorrow = day.dangerTomorrow?.takeIf { !day.isLater }?.words()
    val spoken =
        listOfNotNull(first, listOfNotNull(title, end).joinToString(" "), lead.replace('\n', ' '), source, tomorrow)
            .filter { it.isNotEmpty() }
            .joinToString(" ") { if (it.last() in ".?") it else "$it." }
    return DayWords(time, title, end, lead, source, spoken, tomorrow)
}

@Composable
fun DangerTomorrow.words(): String {
    val from = from ?: return stringResource(R.string.danger_tomorrow)
    return stringResource(R.string.danger_tomorrow_from, fullHour(from))
}

@Composable
private fun DayView.title(
    cityName: String,
    gaps: List<Gap>,
): Pair<String, String?> =
    when (val it = headline) {
        is Headline.InZone -> {
            stringResource(zoneTitle(it.zone.zone.severity, it.zone.position == Position.INSIDE)) to null
        }

        is Headline.Heat -> {
            val title = if (it.severity == Severity.DANGER) R.string.heat_danger else R.string.heat_caution
            stringResource(title) to restOfDay(it.until)
        }

        is Headline.Cooler -> {
            stringResource(R.string.heat_cooler) to restOfDay(it.until)
        }

        is Headline.Warned -> {
            val trouble = it.warning.airTrouble
            when {
                trouble == AirTrouble.CARE -> stringResource(R.string.air_care) to stringResource(R.string.air_care_end)

                // Never an end for the air, because there is no forecast of it.
                trouble != null || !isLater -> stringResource(it.warning.title()) to stringResource(R.string.right_now)

                else -> stringResource(it.warning.title()) to stringResource(R.string.today)
            }
        }

        is Headline.NoHeat -> {
            stringResource(R.string.no_heat_warning) to restOfDay(it.until)
        }

        Headline.AskLocation -> {
            stringResource(R.string.ask_title) to stringResource(R.string.ask_title_end)
        }

        Headline.Checking -> {
            stringResource(R.string.checking) to stringResource(R.string.checking_end)
        }

        Headline.NotCovered -> {
            stringResource(R.string.heading_not_covered, foreign(cityName)) to null
        }

        Headline.CantCheck -> {
            val isHeatKnown = !isLater && gaps.isNotEmpty() && gaps.all { it in NOT_ABOUT_HEAT }
            stringResource(R.string.cant_check) to
                stringResource(if (isHeatKnown) R.string.cant_check_all else R.string.cant_check_heat)
        }
    }

@StringRes
private fun zoneTitle(
    severity: Severity,
    isSure: Boolean,
) = when (severity) {
    Severity.DANGER -> if (isSure) R.string.heading_danger else R.string.heading_maybe_danger
    Severity.CAUTION -> if (isSure) R.string.heading_caution else R.string.heading_maybe_caution
}

@StringRes
private fun Warning.title(): Int {
    val isDanger = severity == Severity.DANGER
    return when (hazard) {
        "air" -> if (isDanger) R.string.air_danger else R.string.air_caution

        // A milder one is quiet.
        "uv" -> R.string.uv_danger

        else -> if (isDanger) R.string.heading_danger else R.string.heading_caution
    }
}

@Composable
private fun DayView.restOfDay(until: Instant?): String =
    when {
        until != null -> stringResource(R.string.until, fullHour(until))

        // The heat doesn't end on that day. Anything calmer must be true for all of it.
        isTomorrow && (headline is Headline.Heat || isWholeDay) -> stringResource(R.string.tomorrow)

        isTomorrow -> stringResource(R.string.later_tomorrow)

        (hour ?: 0.0) < EVENING -> stringResource(R.string.today)

        else -> stringResource(R.string.tonight)
    }

@Composable
private fun ScreenState.lead(
    day: DayView,
    hasPicture: Boolean,
): String =
    when (day.headline) {
        Headline.AskLocation -> {
            stringResource(R.string.ask_lead)
        }

        Headline.Checking -> {
            stringResource(R.string.checking_lead)
        }

        is Headline.NoHeat -> {
            // The sun index is only about now.
            val isStrong =
                !day.isLater && report
                    .readings(day)
                    .sun
                    ?.word
                    ?.isStrong == true
            stringResource(if (isStrong) R.string.strong_sun else R.string.checked_with_forecast)
        }

        is Headline.Cooler -> {
            val ofDay = if (day.isTomorrow) R.string.tomorrow_heat_warning else R.string.still_heat_warning
            (listOf(stringResource(ofDay)) + airToo(day)).joinToString(" ")
        }

        Headline.NotCovered -> {
            stringResource(R.string.could_be_dangerous)
        }

        Headline.CantCheck -> {
            stringResource(R.string.could_be_dangerous) + "\n" + stringResource(whyNot(day, hasPicture))
        }

        is Headline.InZone, is Headline.Heat, is Headline.Warned -> {
            warningLead(day)
        }
    }

/** What the person can do about it, or else the first reason. */
private fun ScreenState.whyNot(
    day: DayView,
    hasPicture: Boolean,
): Int =
    when {
        hasPicture && day.canWipe(report) -> R.string.wipe_glass
        day.isLater || report.gaps.isEmpty() -> R.string.no_data_for_hour
        else -> report.gaps.first().words()
    }

@StringRes
private fun alsoAir(trouble: AirTrouble) =
    when (trouble) {
        AirTrouble.CARE -> R.string.also_air_care
        AirTrouble.BAD -> R.string.also_bad_air
        AirTrouble.DANGEROUS -> R.string.also_air_danger
    }

/** The air beside another warning. There is no forecast of it, and a later hour says only that. */
@Composable
private fun airToo(day: DayView): List<String> =
    when {
        day.isAirOfNow -> listOf(stringResource(R.string.air_of_now))
        else -> listOfNotNull(day.air?.let { stringResource(alsoAir(it)) })
    }

/**
 * What else is wrong, and then the first advice in the words of its source. A later hour has no advice, because its
 * button leads back to now.
 */
@Composable
private fun ScreenState.warningLead(day: DayView): String {
    val headline = day.headline
    val hazard =
        when (headline) {
            is Headline.InZone -> headline.zone.zone.hazard
            is Headline.Warned -> headline.warning.hazard
            else -> "heat"
        }
    val parts =
        buildList {
            if (headline is Headline.InZone) add(about(hazard, headline.zone.zone.title) + ".")
            // The large words name bad air and strong sun already.
            if (headline is Headline.Warned && hazard !in setOf("air", "uv")) {
                add(about(hazard, headline.warning.title) + ".")
            }
            if (hazard != "air" || day.isAirOfNow) addAll(airToo(day))
            if (day.isHeatDay && hazard != "heat") {
                add(stringResource(if (day.isTomorrow) R.string.tomorrow_heat_warning else R.string.also_heat_warning))
            }
            // Something worse could be missing then.
            if (day.severity != Severity.DANGER && report.gaps.isNotEmpty()) {
                add(stringResource(R.string.cant_check_everything))
            }
            if (!day.isLater) add(day.officialAdvice()?.first() ?: stringResource(R.string.advice_missing))
        }
    return parts.joinToString(" ")
}

/** The heat advice from the Health Ministry's page that the server also uses. */
private val HEAT_SOURCE =
    Source(
        "Ministry of Health and Family Welfare, India: Heatwave advisory 2026",
        "https://ncdc.mohfw.gov.in/uploads/pdf/5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
        "2026-12-27",
    )

/**
 * Just after midnight the hour is known to be dangerous, but the warning with its advice was yesterday's. Until the new
 * one comes, the advice that the app holds itself stands there.
 */
@Composable
internal fun DayView.officialAdvice(): Advice? {
    val isWithoutWarning = headline is Headline.Heat && severity == Severity.DANGER && heatWarning == null
    if (advice != null || !isWithoutWarning) return advice
    return Advice(null, listOf(stringResource(R.string.heat_action)), HEAT_SOURCE)
}

private fun Advice.first() = listOfNotNull(intro, items.firstOrNull()).joinToString(" ")
