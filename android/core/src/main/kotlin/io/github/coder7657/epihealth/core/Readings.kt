package io.github.coder7657.epihealth.core

import java.time.Duration
import kotlin.math.roundToInt

private val POSSIBLE_HEAT = -60.0..70.0
private val POSSIBLE_SUN = 0.0..25.0
private val POSSIBLE_AIR = 0..1000

/** The bands of the World Health Organization, for the rounded index. */
enum class SunLevel { LOW, MODERATE, HIGH, VERY_HIGH, EXTREME }

/** The bands of the Central Pollution Control Board of India. */
enum class AirLevel { GOOD, SATISFACTORY, MODERATE, POOR, VERY_POOR, SEVERE }

fun sunLevel(index: Int) =
    when {
        index <= 2 -> SunLevel.LOW
        index <= 5 -> SunLevel.MODERATE
        index <= 7 -> SunLevel.HIGH
        index <= 10 -> SunLevel.VERY_HIGH
        else -> SunLevel.EXTREME
    }

fun airLevel(index: Int) =
    when {
        index <= 50 -> AirLevel.GOOD
        index <= 100 -> AirLevel.SATISFACTORY
        index <= 200 -> AirLevel.MODERATE
        index <= 300 -> AirLevel.POOR
        index <= 400 -> AirLevel.VERY_POOR
        else -> AirLevel.SEVERE
    }

/** "Very poor" or worse, from which the server calls it a danger. */
fun isDangerousAir(index: Int) = airLevel(index) >= AirLevel.VERY_POOR

/** "Very high" or more for the World Health Organization. */
val SunLevel.isStrong get() = this >= SunLevel.VERY_HIGH

/** A number with the word for it. Both are missing together, so that no word stands without its number. */
data class Reading<N, W>(
    val value: N,
    val word: W,
)

/** The numbers for one moment of the day. A value that is missing, impossible or old is null. */
class Readings(
    /** The temperature of the hour on the dial, with the heat level of that hour alone. */
    val heat: Reading<Double, Band>?,
    val highest: Reading<Double, Band>?,
    val sun: Reading<Int, SunLevel>?,
    val air: Reading<Int, AirLevel>?,
)

fun Report.readings(day: DayView): Readings {
    val conditions = conditions?.takeIf { conditionsAreHere } ?: return Readings(null, null, null, null)
    val (weather, air) = conditions.weather to conditions.air
    val isWeatherOld = weather.stale || Gap.WEATHER_OLD in gaps || Gap.CONDITIONS_OLD in gaps
    val isAirOld = air.stale || Gap.AIR_OLD in gaps || Gap.CONDITIONS_OLD in gaps
    val temperature = if (day.isLater) weather.temperatureAt(day) else weather.temperatureC
    val heatOfDay =
        when {
            day.heatWarning?.severity == Severity.DANGER -> Band.DANGER
            day.heatWarning != null -> Band.CAUTION
            gaps.isEmpty() -> Band.BELOW
            else -> Band.UNKNOWN
        }
    return Readings(
        heat = temperature.heat(day.heat).takeUnless { isWeatherOld },
        // An older forecast still holds the highest of its own day.
        highest = weather.maxTodayC.heat(heatOfDay).takeIf { Gap.CONDITIONS_OLD !in gaps && isFromToday(weather) },
        sun =
            weather.uvIndex
                ?.takeIf { it in POSSIBLE_SUN && !isWeatherOld }
                ?.roundToInt()
                ?.let { Reading(it, sunLevel(it)) },
        air =
            air.overall
                ?.let { maxOf(it.index, air.worst ?: 0) }
                ?.takeIf { it in POSSIBLE_AIR && !isAirOld }
                ?.let { Reading(it, airLevel(it)) },
    )
}

private fun Report.isFromToday(weather: Weather): Boolean {
    val observed = weather.observedAt?.atZone(CITY_TIME)?.toLocalDate()
    return observed != null && observed == serverNow?.atZone(CITY_TIME)?.toLocalDate()
}

private fun Double?.heat(band: Band) = this?.takeIf { it in POSSIBLE_HEAT }?.let { Reading(it, band) }

private fun Weather.temperatureAt(day: DayView) =
    day.at
        ?.let { at ->
            (hours.orEmpty() + tomorrow.orEmpty()).find {
                Duration.between(it.at, at) in
                    Duration.ZERO..<Duration.ofHours(1)
            }
        }?.temperatureC
