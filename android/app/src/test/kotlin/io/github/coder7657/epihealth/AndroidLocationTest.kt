package io.github.coder7657.epihealth

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.location.LocationManager.GPS_PROVIDER
import android.location.LocationManager.NETWORK_PROVIDER
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Fix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLocationManager
import org.robolectric.shadows.ShadowLog
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class AndroidLocationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(LocationManager::class.java)
    private val phone = AndroidLocation(app)
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private fun at(
        lat: Double,
        accuracy: Float? = 5f,
        ageMs: Long = 0,
        provider: String = GPS_PROVIDER,
    ) = Location(provider).apply {
        latitude = lat
        longitude = 72.5714
        accuracy?.let { this.accuracy = it }
        elapsedRealtimeNanos = (SystemClock.elapsedRealtime() - ageMs) * 1_000_000
    }

    private fun collect(): MutableList<Fix> {
        val seen = mutableListOf<Fix>()
        scope.launch { phone.fixes().collect { seen += it } }
        shadowOf(Looper.getMainLooper()).idle()
        return seen
    }

    private fun move(location: Location) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
        location.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        shadowOf(manager).simulateLocation(location)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `knows which permission it has`() {
        assertEquals(Access.NONE, phone.access())
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        assertEquals(Access.APPROXIMATE, phone.access())
        shadowOf(app).grantPermissions(ACCESS_FINE_LOCATION)
        assertEquals(Access.PRECISE, phone.access())
        shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        assertEquals(Access.NONE, phone.access())
    }

    @Test
    fun `gives new places while someone listens, and stops after that`() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        shadowOf(manager).setProviderEnabled(GPS_PROVIDER, true)
        val seen = collect()
        move(at(23.1))
        assertEquals(listOf(23.1), seen.map { it.place.lat })
        move(at(23.2))
        assertEquals(listOf(23.1, 23.2), seen.map { it.place.lat })
        assertTrue(shadowOf(manager).getLocationRequests(GPS_PROVIDER).isNotEmpty())
        scope.cancel()
        assertTrue("the GPS is let go", shadowOf(manager).getLocationRequests(GPS_PROVIDER).isEmpty())
        move(at(23.0))
        assertEquals(2, seen.size)
        val logs = ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg}" }
        assertFalse("a place is in the log:\n$logs", listOf("23.1", "23.2", "72.57").any { it in logs })
    }

    /** Robolectric's own version never refuses. */
    @Implements(LocationManager::class)
    class StrictLocationManager : ShadowLocationManager() {
        @Implementation
        override fun getLastKnownLocation(provider: String): Location? {
            if (provider == GPS_PROVIDER) throw SecurityException("needs the precise permission")
            return super.getLastKnownLocation(provider)
        }
    }

    @Test
    @Config(shadows = [StrictLocationManager::class])
    fun `when Android refuses one source, the others still work`() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION)
        shadowOf(manager).setProviderEnabled(NETWORK_PROVIDER, true)
        val seen = collect()
        move(at(23.1, provider = NETWORK_PROVIDER))
        assertEquals(listOf(23.1), seen.map { it.place.lat })
        scope.cancel()
    }

    @Test
    fun `starts with the last known place, with its real age`() {
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofHours(2))
        shadowOf(manager).setProviderEnabled(NETWORK_PROVIDER, true)
        shadowOf(manager).simulateLocation(at(23.1, ageMs = 60_000, provider = NETWORK_PROVIDER))
        assertEquals(60_000.0, (SystemClock.elapsedRealtime() - collect().first().takenAt).toDouble(), 5.0)
        scope.cancel()
    }

    @Test
    fun `without permission it gives nothing and doesn't crash`() {
        assertTrue(collect().isEmpty())
        scope.cancel()
    }

    @Test
    fun `refuses a broken location`() {
        assertNotNull(at(23.0).toFix())
        assertEquals("twice Android's 68 percent circle", 10.0, at(23.0).toFix()!!.place.reachMetres, 0.0)
        assertNull("no accuracy", at(23.0, accuracy = null).toFix())
        assertNull(at(23.0, accuracy = Float.NaN).toFix())
        assertNull(at(Double.NaN).toFix())
        assertNull(at(91.0).toFix())
    }

    @Test
    fun `uses the phone's speed, with twice its possible error`() {
        fun reach(change: Location.() -> Unit) =
            at(23.0).apply(change).toFix()!!.let { it.placeAt(it.takenAt + 1000).reachMetres }
        assertEquals("not known: 30 m/s", 40.0, reach {}, 0.01)
        assertEquals("standing", 11.0, reach { speed = 0f }, 0.01)
        assertEquals(
            17.0,
            reach {
                speed = 2f
                speedAccuracyMetersPerSecond = 2f
            },
            0.01,
        )
    }

    @Test
    fun `refuses a time in the future, which would make an old place look new`() {
        assertNull(at(23.0, ageMs = -3_600_000).toFix())
        assertNull(at(23.0, ageMs = -1_100).toFix())
        assertEquals(SystemClock.elapsedRealtime(), at(23.0, ageMs = -500).toFix()!!.takenAt)
    }

    @Test
    @Config(sdk = [35])
    fun `marks a test location`() {
        assertFalse(at(23.0).toFix()!!.isTest)
        assertTrue(at(23.0).apply { isMock = true }.toFix()!!.isTest)
    }
}
