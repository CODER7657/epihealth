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
)
