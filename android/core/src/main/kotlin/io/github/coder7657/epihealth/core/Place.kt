package io.github.coder7657.epihealth.core

/**
 * A place on Earth. The real place is within [reachMetres] of it; 0 means exact.
 * It never prints its numbers, so that an exact location can't end up in a log.
 */
data class Place(
    val lat: Double,
    val lon: Double,
    val reachMetres: Double = 0.0,
) {
    override fun toString() = "Place(hidden)"
}

/** The outline of a zone: the outer ring, then any holes. A ring is lon, lat, lon, lat... and ends where it starts. */
class Shape(
    val rings: List<DoubleArray>,
) {
    /**
     * The answer for the last place. The largest list of zones takes a phone longer than one frame, but the place is
     * the same when the person comes back to the app, and then nothing has to be worked out again.
     */
    @Volatile
    private var last: Borders? = null

    internal fun bordersFrom(place: Place): Borders =
        last?.takeIf { it.lat == place.lat && it.lon == place.lon } ?: findBorders(place).also { last = it }
}

/** Where one place lies in a [Shape]. How exactly the place is known doesn't matter here. */
internal class Borders(
    val lat: Double,
    val lon: Double,
    val isInside: Boolean,
    /** To the nearest border, holes included. */
    val metres: Double,
)
