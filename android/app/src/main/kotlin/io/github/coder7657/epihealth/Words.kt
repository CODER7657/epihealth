package io.github.coder7657.epihealth

import android.icu.text.NumberFormat
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.text.BidiFormatter
import androidx.core.text.layoutDirection
import io.github.coder7657.epihealth.core.CITY_TIME
import io.github.coder7657.epihealth.core.Gap
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

@StringRes
fun Gap.words() =
    when (this) {
        Gap.LOCATION_NOT_ALLOWED -> R.string.gap_location_not_allowed
        Gap.LOCATION_OFF -> R.string.gap_location_off
        Gap.LOCATION_NOT_FOUND -> R.string.gap_location_not_found
        Gap.LOCATION_OLD -> R.string.gap_location_old
        Gap.LOCATION_TEST -> R.string.gap_location_test
        Gap.CITY_NOT_LOADED -> R.string.gap_city_not_loaded
        Gap.ZONES_NOT_LOADED -> R.string.gap_zones_not_loaded
        Gap.ZONES_UNREADABLE -> R.string.gap_zones_unreadable
        Gap.WARNINGS_UNREADABLE -> R.string.gap_warnings_unreadable
        Gap.ZONES_OLD -> R.string.gap_zones_old
        Gap.CONDITIONS_NOT_LOADED -> R.string.gap_conditions_not_loaded
        Gap.CONDITIONS_OLD -> R.string.gap_conditions_old
        Gap.WEATHER_MISSING -> R.string.gap_weather_missing
        Gap.WEATHER_OLD -> R.string.gap_weather_old
        Gap.WEATHER_INCOMPLETE -> R.string.gap_weather_incomplete
        Gap.AIR_MISSING -> R.string.gap_air_missing
        Gap.AIR_OLD -> R.string.gap_air_old
        Gap.AIR_INCOMPLETE -> R.string.gap_air_incomplete
        Gap.SERVER_UNSURE -> R.string.gap_server_unsure
    }

/** For example "Heat. Hot market". */
@Composable
fun about(
    hazard: String,
    title: String,
): String = stringResource(R.string.hazard_and_title, hazardName(hazard), foreign(title))

/** A hazard this app doesn't know is shown with the server's own word. */
@Composable
fun hazardName(hazard: String): String =
    when (hazard) {
        "heat" -> stringResource(R.string.hazard_heat)
        "air" -> stringResource(R.string.hazard_air)
        "uv" -> stringResource(R.string.hazard_uv)
        "mosquito" -> stringResource(R.string.hazard_mosquito)
        else -> foreign(hazard)
    }

/** Text from the server inside our own sentence, which may run in the other direction. */
@Composable
fun foreign(text: String): String = BidiFormatter.getInstance(locale()).unicodeWrap(text).orEmpty()

/** The language of the texts, which is not the phone's when there is no translation. Numbers and dates follow it. */
@Composable
private fun locale(): Locale {
    val phone = LocalConfiguration.current.locales[0]
    val text = Locale.forLanguageTag(stringResource(R.string.language))
    return if (phone.language == text.language) phone else text
}

/** Lays the screen out in the direction of its texts. */
@Composable
fun InTextDirection(content: @Composable () -> Unit) {
    val isRtl = locale().layoutDirection == View.LAYOUT_DIRECTION_RTL
    val direction = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
}

/** The day and the time in the city, like the dial, also on a phone that is set to another zone. */
@Composable
fun time(moment: Instant): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale())
        .withZone(CITY_TIME)
        .format(moment)

/** For example "25 December 2026". What isn't a date stays as the server wrote it. */
@Composable
fun date(text: String): String {
    val day =
        try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            return foreign(text)
        }
    return DateTimeFormatter.ofPattern("d MMMM yyyy", locale()).format(day)
}

/** The city's time, because the dial shows the city's day. */
@Composable
fun clock(moment: Instant): String = cityTime(moment, "h:mm")

/** For example "5 pm". */
@Composable
fun fullHour(moment: Instant): String =
    if (moment.atZone(CITY_TIME).hour == 12) stringResource(R.string.noon) else cityTime(moment, "h")

@Composable
private fun cityTime(
    moment: Instant,
    pattern: String,
): String {
    val time = moment.atZone(CITY_TIME)
    val half = stringResource(if (time.hour < 12) R.string.am else R.string.pm)
    return DateTimeFormatter.ofPattern(pattern, locale()).format(time) + "\u00A0" + half
}

@Composable
fun number(
    value: Double,
    decimals: Int = 1,
): String =
    NumberFormat
        .getInstance(locale())
        .apply { maximumFractionDigits = decimals }
        .format(value)

/** For example "44.2°". A sum of rounding can end at "-0", which nobody writes. */
@Composable
fun degrees(value: Double): String = stringResource(R.string.degrees, number(Math.round(value * 10) / 10.0 + 0.0))

/** The distance to a danger is rounded down, and an accuracy is rounded up, so neither sounds safer than it is. */
@Composable
fun distance(
    metres: Double,
    roundUp: Boolean,
): String {
    val round: (Double) -> Double = if (roundUp) ::ceil else ::floor
    if (metres >= 1000) return stringResource(R.string.kilometres, number(round(metres / 100) / 10))
    return stringResource(R.string.metres, number(max(if (roundUp) 1.0 else 0.0, round(metres)), 0))
}
