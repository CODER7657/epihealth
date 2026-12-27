package io.github.coder7657.epihealth

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import io.github.coder7657.epihealth.core.Fix
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

enum class Access { NONE, APPROXIMATE, PRECISE }

/** Where the phone is. An interface, so that tests can move the phone. */
interface PhoneLocation {
    fun access(): Access

    fun isOn(): Boolean

    /** Locations while someone collects them, and none after that. */
    fun fixes(): Flow<Fix>
}

/** Android's own location service. Nothing here writes a location to a log or to storage. */
class AndroidLocation(
    private val context: Context,
) : PhoneLocation {
    private val manager = context.getSystemService(LocationManager::class.java)

    override fun access() =
        when {
            has(ACCESS_FINE_LOCATION) -> Access.PRECISE
            has(ACCESS_COARSE_LOCATION) -> Access.APPROXIMATE
            else -> Access.NONE
        }

    override fun isOn() = LocationManagerCompat.isLocationEnabled(manager)

    @SuppressLint("MissingPermission") // Checked by the caller. If it is taken away in between, that is caught.
    override fun fixes(): Flow<Fix> =
        callbackFlow {
            // The Compat version, because phones before Android 11 call methods that newer ones made optional.
            val listener = LocationListenerCompat { location -> location.toFix()?.let(::trySend) }
            for (provider in providers()) {
                try {
                    manager.getLastKnownLocation(provider)?.toFix()?.let(::trySend)
                    manager.requestLocationUpdates(provider, EVERY_MS, 0f, listener, Looper.getMainLooper())
                } catch (_: SecurityException) {
                    // This source needs the precise permission. The others still work.
                }
            }
            awaitClose { manager.removeUpdates(listener) }
        }

    private fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PERMISSION_GRANTED

    private fun providers(): List<String> {
        val fused = if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()
        return (fused + LocationManager.GPS_PROVIDER + LocationManager.NETWORK_PROVIDER).filter(
            manager.allProviders::contains,
        )
    }

    private companion object {
        const val EVERY_MS = 5_000L
    }
}

internal fun Location.toFix(): Fix? {
    val now = SystemClock.elapsedRealtime()
    val takenAt = elapsedRealtimeNanos / 1_000_000
    // A time in the future can't be right, and would make an old place look new.
    if (takenAt > now + 1_000) return null
    val accuracy = if (hasAccuracy()) accuracy.toDouble() else null
    // As with the accuracy, twice the possible error is added.
    val speedError = if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond.toDouble() else 0.0
    val speed = if (hasSpeed()) speed + 2 * speedError else null
    return Fix.of(latitude, longitude, accuracy, minOf(takenAt, now), LocationCompat.isMock(this), speed)
}
