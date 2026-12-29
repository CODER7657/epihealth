package io.github.coder7657.epihealth

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.coder7657.epihealth.core.AirLevel
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.SunLevel

private const val ORS = "Use Oral Rehydration Solution"
private const val MINISTRY = "Ministry of Health and Family Welfare"

/**
 * Our short titles for sentences of the Health Ministry, by how each sentence begins. The sentence itself is always
 * one tap away. One that isn't here is shown whole.
 */
private val TITLES =
    mapOf(
        "Drink sufficient water" to R.string.do_drink,
        ORS to R.string.do_ors,
        "Eat seasonal fruits" to R.string.do_fruit,
        "Wear thin loose" to R.string.do_wear,
        "If going outdoor" to R.string.do_go_out,
    )

/** It is about salt, sugar and drinking more, which a doctor may have limited for some people. */
fun needsDoctorNote(advice: String) = advice.startsWith(ORS)

@Composable
fun shortTitle(advice: String): String? =
    TITLES.entries.firstOrNull { advice.startsWith(it.key) }?.let { stringResource(it.value) }

/** Who wrote it, without the name of the page: the details show all of it. */
@Composable
fun shortName(source: Source): String {
    val office = source.name.substringBefore(": ")
    return foreign(if (office.startsWith(MINISTRY)) stringResource(R.string.health_ministry) else office)
}

@Composable
fun Band.word(isHeatDay: Boolean): String =
    stringResource(
        when (this) {
            Band.DANGER -> R.string.severity_danger
            Band.CAUTION -> R.string.severity_caution
            Band.BELOW -> if (isHeatDay) R.string.heat_cooler else R.string.no_warning
            Band.UNKNOWN -> R.string.not_known
        },
    )

@Composable
fun SunLevel.word(): String =
    stringResource(
        when (this) {
            SunLevel.LOW -> R.string.sun_low
            SunLevel.MODERATE -> R.string.sun_moderate
            SunLevel.HIGH -> R.string.sun_high
            SunLevel.VERY_HIGH -> R.string.sun_very_high
            SunLevel.EXTREME -> R.string.sun_extreme
        },
    )

@Composable
fun AirLevel.word(): String =
    stringResource(
        when (this) {
            AirLevel.GOOD -> R.string.air_good
            AirLevel.SATISFACTORY -> R.string.air_satisfactory
            AirLevel.MODERATE -> R.string.air_moderate
            AirLevel.POOR -> R.string.air_poor
            AirLevel.VERY_POOR -> R.string.air_very_poor
            AirLevel.SEVERE -> R.string.air_severe
        },
    )

/** Inside a sentence, for example "Air very poor". */
@Composable
fun AirLevel.sentence(): String =
    stringResource(
        when (this) {
            AirLevel.GOOD -> R.string.line_air_good
            AirLevel.SATISFACTORY -> R.string.line_air_satisfactory
            AirLevel.MODERATE -> R.string.line_air_moderate
            AirLevel.POOR -> R.string.line_air_poor
            AirLevel.VERY_POOR -> R.string.line_air_very_poor
            AirLevel.SEVERE -> R.string.line_air_severe
        },
    )
