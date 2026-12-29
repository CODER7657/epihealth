package io.github.coder7657.epihealth.core

/** A past observation for notifications only. Its circle includes both GPS error and rounding. */
class AlertPlace(
    val place: Place,
    val ageMillis: Long,
) {
    val forZones get() = ageMillis in 0..86_400_000L

    val forCity get() = ageMillis in 0..604_800_000L

    fun inside(city: City?) = forCity && city?.covers(place) == true
}
