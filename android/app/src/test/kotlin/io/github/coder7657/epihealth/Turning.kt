package io.github.coder7657.epihealth

/** Goes to the stop that is nearest to this hour. */
fun DialState.set(hour: Double) = goTo(stops.nearest(hour))
