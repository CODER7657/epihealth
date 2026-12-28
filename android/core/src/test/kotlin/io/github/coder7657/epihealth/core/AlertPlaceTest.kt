package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DAY = 86_400_000L

class AlertPlaceTest {
    private val now = 2_000_000L
    private val home = Place(23.04, 72.54, 90.0)
    private val away = Place(19.07, 72.87, 90.0)
    private val zone = Samples.zone()
    private val heat = Alert.Heat(Samples.NOW.atZone(CITY_TIME).toLocalDate(), true)
    private val inZone = Alert.Zone(zone.id, zone.hazard, zone.expiresAt)

    private fun shown(
        saved: AlertPlace?,
        cityFailed: Boolean = false,
    ): List<Alert> {
        val conditions =
            Conditions(
                false,
                Samples.WEATHER.copy(observedAt = Samples.NOW, hours = null),
                Samples.AIR.copy(observedAt = Samples.NOW),
                listOf(Samples.warning(Severity.DANGER)),
            )
        val city = if (cityFailed) Loading<City>(failed = true) else Loading(Loaded(Samples.CITY_READ, now))
        return Known(
            city = city,
            zones = Loading(Loaded(ZoneList(Samples.NOW, listOf(zone)), now)),
            lastConditions = Loading(Loaded(conditions, now)),
            conditionsArea = Area.of(Samples.CITY_READ.center),
        ).alertsAt(now, saved = saved).show
    }

    @Test
    fun theLimitsAre24HoursAnd7Days() {
        assertTrue(AlertPlace(home, DAY).forZones)
        assertFalse(AlertPlace(home, DAY + 1).forZones)
        assertTrue(AlertPlace(home, 7 * DAY).forCity)
        assertFalse(AlertPlace(home, 7 * DAY + 1).forCity)
        assertFalse(AlertPlace(home, -1).forCity)
        assertFalse(AlertPlace(home, -1).forZones)
    }

    @Test
    fun aRecentPlaceWarnsOfBoth() {
        assertEquals(listOf(inZone, heat), shown(AlertPlace(home, 23 * 3_600_000L)))
    }

    @Test
    fun afterADayOnlyTheCityWideDangerIsLeft() {
        assertEquals(listOf(heat), shown(AlertPlace(home, 25 * 3_600_000L)))
        assertEquals(listOf(heat), shown(AlertPlace(home, 6 * DAY)))
        assertEquals(emptyList<Alert>(), shown(AlertPlace(home, 8 * DAY)))
    }

    @Test
    fun noPlaceOrAPlaceOutsideTheCityWarnsOfNothing() {
        assertEquals(emptyList<Alert>(), shown(null))
        assertEquals(emptyList<Alert>(), shown(AlertPlace(away, 0)))
    }

    @Test
    fun aZoneNeedsNoCityAnswer() {
        assertEquals(listOf(inZone), shown(AlertPlace(home, 0), cityFailed = true))
    }
}
