package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Report

private val CAN_TRY_AGAIN =
    setOf(
        Gap.CITY_NOT_LOADED,
        Gap.ZONES_NOT_LOADED,
        Gap.ZONES_OLD,
        Gap.CONDITIONS_NOT_LOADED,
        Gap.CONDITIONS_OLD,
    )

/** What the one button of the main page does. */
enum class Step { BACK_TO_NOW, USE_LOCATION, LOCATION_SETTINGS, APP_SETTINGS, TRY_AGAIN, WHAT_TO_DO, MORE }

/** Null while the first answer is on its way. */
fun ScreenState.step(
    day: DayView,
    isTurned: Boolean,
): Step? =
    when {
        isTurned -> Step.BACK_TO_NOW
        day.headline == Headline.Checking -> null
        day.severity != null || day.headline is Headline.Cooler -> Step.WHAT_TO_DO
        day.headline is Headline.NoHeat -> Step.MORE
        Gap.LOCATION_OFF in report.gaps -> Step.LOCATION_SETTINGS
        access == Access.NONE -> if (isBlocked) Step.APP_SETTINGS else Step.USE_LOCATION
        day.headline == Headline.NotCovered -> Step.MORE
        else -> Step.TRY_AGAIN
    }

/** Wiping the fogged glass asks the server again, so it must be able to help. */
fun DayView.canWipe(report: Report) = !canTurn && overlay == Overlay.FOG && report.gaps.any { it in CAN_TRY_AGAIN }
