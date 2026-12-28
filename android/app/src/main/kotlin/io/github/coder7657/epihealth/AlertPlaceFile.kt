package io.github.coder7657.epihealth

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import io.github.coder7657.epihealth.core.AlertPlace
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Place
import io.github.coder7657.epihealth.core.TRUST_FIX_MS
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt

private const val SIZE = 56
private const val GRID = 1000.0
// At most half a thousandth of a degree on each axis, even at the equator.
private const val ROUNDING_METRES = 80.0

internal class AlertPlaceFile(
    private val app: Context,
) {
    private val file get() = File(app.noBackupFilesDir, "alert-place")
    private val boot get() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun clear() {
        file.delete()
    }

    fun save(
        session: String,
        fix: Fix,
        steady: Long = SystemClock.elapsedRealtime(),
        wall: Long = System.currentTimeMillis(),
    ) {
        if (fix.isTest || fix.takenAt !in 0..steady || steady - fix.takenAt > TRUST_FIX_MS) return
        val bytes = ByteBuffer.allocate(SIZE)
        bytes.putLong(fix.takenAt)
        bytes.putLong(wall - (steady - fix.takenAt))
        bytes.putInt(boot)
        bytes.putInt((fix.place.lat * GRID).roundToInt())
        bytes.putInt((fix.place.lon * GRID).roundToInt())
        bytes.putDouble(fix.place.reachMetres)
        val id = java.util.UUID.fromString(session)
        bytes.putLong(id.mostSignificantBits)
        bytes.putLong(id.leastSignificantBits)
        bytes.putInt(checksum(bytes))
        try {
            file.writeBytes(bytes.array())
        } catch (_: IOException) {
            clear()
        }
    }

    fun read(
        session: String,
        steady: Long = SystemClock.elapsedRealtime(),
        wall: Long = System.currentTimeMillis(),
    ): AlertPlace? {
        val bytes = ByteBuffer.allocate(SIZE)
        try {
            file.inputStream().buffered().use {
                java.io.DataInputStream(it).readFully(bytes.array())
                if (it.read() != -1) return null
            }
        } catch (_: IOException) {
            return null
        }
        if (bytes.getInt(SIZE - 4) != checksum(bytes)) return null
        val taken = bytes.long
        val time = bytes.long
        val start = bytes.int
        val lat = bytes.int / GRID
        val lon = bytes.int / GRID
        val reach = bytes.double
        if (java.util.UUID(bytes.long, bytes.long).toString() != session) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || !reach.isFinite() || reach < 0) return null
        if (time !in 1..wall || taken < 0) return null
        val age = wall - time
        // Across restarts of the app, compare both clocks. After a reboot only wall time survives.
        val current = boot
        if (current == start) {
            if (taken > steady || abs(steady - taken - age) > 5_000L) return null
        } else if (current < start || age < steady) {
            return null
        }
        val elapsed = if (current == start) maxOf(age, steady - taken) else age
        return AlertPlace(Place(lat, lon, reach + ROUNDING_METRES), elapsed).takeIf { it.forCity }
    }

    private fun checksum(bytes: ByteBuffer) =
        CRC32().apply { update(bytes.array(), 0, SIZE - 4) }.value.toInt()
}
