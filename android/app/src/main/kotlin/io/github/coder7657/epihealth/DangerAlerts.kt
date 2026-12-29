package io.github.coder7657.epihealth

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.coder7657.epihealth.core.Alert
import io.github.coder7657.epihealth.core.AlertKey
import io.github.coder7657.epihealth.core.AlertMemory
import io.github.coder7657.epihealth.core.AlertPlace
import io.github.coder7657.epihealth.core.CITY_TIME
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.alertsAt
import java.io.File
import java.time.Duration
import java.util.UUID

private const val CHANNEL = "danger"
private const val JOB = 1
private const val SESSION = "session"
private const val MEMORY = "memory"

/** The notice about the city now says that nobody checks any more. */
private const val UNKNOWN = "unknown"
private val lock = Any()
private val cityKeys = listOf(AlertKey.Air, AlertKey.Heat)

private val AlertKey.tag: String
    get() =
        when (this) {
            AlertKey.Heat -> "heat"
            AlertKey.Air -> "air"
            is AlertKey.Zone -> "zone:$id"
        }

internal class DangerAlerts(
    private val app: Context,
) {
    private val store = app.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val notices = app.getSystemService(NotificationManager::class.java)
    private val place = AlertPlaceFile(app)
    private var written: Pair<String, Long>? = null
    val session get() = store.getString(SESSION, null)
    var enabled by mutableStateOf(session != null)
        private set

    fun hasZoneNotice() = notices.activeNotifications.any { it.tag?.startsWith("zone:") == true }

    fun allowed() =
        (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(POST_NOTIFICATIONS) == PERMISSION_GRANTED) &&
            notices.areNotificationsEnabled() &&
            notices.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun start(): Boolean =
        synchronized(lock) {
            notices.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    app.getString(R.string.danger_alerts),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
            if (!schedule()) return false
            if (session == null) store.edit { putString(SESSION, UUID.randomUUID().toString()) }
            enabled = true
            true
        }

    /** Android can drop the job, for example after a forced stop. Opening the app puts it back. */
    fun resume() =
        synchronized(lock) {
            if (session != null && jobs.getPendingJob(JOB) == null) schedule()
        }

    private fun schedule(): Boolean {
        val job =
            JobInfo
                .Builder(JOB, ComponentName(app, DangerJob::class.java))
                .setPeriodic(15 * 60_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build()
        return jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
    }

    /** Keeps the place only while alerts are on and the app is still allowed to use the location. */
    fun saw(
        fix: Fix?,
        access: Access,
        steady: Long = SystemClock.elapsedRealtime(),
        wall: Long = System.currentTimeMillis(),
    ): Unit =
        synchronized(lock) {
            val current = session ?: return
            if (access == Access.NONE) {
                place.clear()
                written = null
            } else if (fix != null && written != current to fix.takenAt) {
                place.save(current, fix, steady, wall)
                written = current to fix.takenAt
            }
        }

    fun savedPlace(
        steady: Long = SystemClock.elapsedRealtime(),
        wall: Long = System.currentTimeMillis(),
    ): AlertPlace? = session?.let { place.read(it, steady, wall) }

    /** False when the phone could not save it. Everything is off then, but may be on after a restart. */
    @SuppressLint("UseKtx") // Its edit() does not say if the write worked.
    fun stop(): Boolean =
        synchronized(lock) {
            enabled = false
            // Written before anything else, so that a stopped process can't bring the alerts back.
            // The file is empty then, so the main thread waits only a moment.
            val isSaved = store.edit().clear().commit() || forgetFiles()
            written = null
            place.clear()
            jobs.cancel(JOB)
            notices.cancelAll()
            isSaved
        }

    /** A full phone can still delete. After a failed write Android would read the old copy at the next start. */
    private fun forgetFiles(): Boolean {
        val folder = File(app.dataDir, "shared_prefs")
        val files = listOf(File(folder, "$CHANNEL.xml.bak"), File(folder, "$CHANNEL.xml"))
        files.forEach { it.delete() }
        return files.none { it.exists() }
    }

    /**
     * A check already on its way when switched off cannot put an alert back, even after another opt-in.
     * True when the place changed since [saved] was read. Then nothing is said, and the check must run again.
     */
    @SuppressLint("MissingPermission") // allowed() checks the permission and the channel before posting.
    fun publish(
        started: String,
        known: Known,
        now: Long,
        saved: AlertPlace?,
        wall: Long,
    ): Boolean =
        synchronized(lock) {
            if (session != started || !allowed()) return false
            // The open app may have saved another place while the answers were on their way.
            saw(null, AndroidLocation(app).access())
            if (savedPlace(now, wall)?.place != saved?.place) return true
            val city = known.city.last?.value
            if (saved == null || (city != null && !known.city.failed && !saved.inside(city))) {
                losePlace(started)
            } else if (city != null && !known.city.failed && store.contains(UNKNOWN)) {
                // Before a new alert, so that it is heard.
                cityKeys.forEach { notices.cancel(it.tag, JOB) }
                store.edit { remove(UNKNOWN) }
            }
            val memory = AlertMemory.decode(store.all[MEMORY] as? String)
            val decision = known.alertsAt(now, memory, saved)
            decision.remove.forEach { notices.cancel(it.tag, JOB) }
            try {
                for (alert in decision.show) {
                    notices.notify(alert.key.tag, JOB, notification(alert, known, now))
                }
                // A notice that the person took away stays away. For the others Android makes no sound again.
                val showing = notices.activeNotifications.map { it.tag }
                for (zone in decision.update.filter { it.key.tag in showing }) {
                    notices.notify(zone.key.tag, JOB, notification(zone, known, now))
                }
            } catch (_: SecurityException) {
                return false
            }
            // A crash here can repeat a post with the same tag. Saving first could silence it forever.
            if (allowed()) store.edit { putString(MEMORY, decision.memory.encode()) }
            false
        }

    /**
     * Heat and air were about a city that the person may have left. Their notice must not stay as if it were still
     * true. It isn't just taken away either, because that would look as if the danger were over.
     */
    @SuppressLint("MissingPermission") // allowed() checks the permission and the channel before posting.
    fun losePlace(started: String): Unit =
        synchronized(lock) {
            if (session != started || !allowed()) return
            val memory = AlertMemory.decode(store.all[MEMORY] as? String)
            if (!memory.hasCityAlert) return
            val shown = cityKeys.filter { key -> notices.activeNotifications.any { it.tag == key.tag } }
            shown.drop(1).forEach { notices.cancel(it.tag, JOB) }
            try {
                shown.firstOrNull()?.let { notices.notify(it.tag, JOB, unknownNotice()) }
            } catch (_: SecurityException) {
                return
            }
            store.edit {
                if (shown.isNotEmpty()) putBoolean(UNKNOWN, true)
                putString(MEMORY, memory.withoutCityAlerts().encode())
            }
        }

    /** It takes the place of an alert with the same tag, and makes no sound. */
    private fun unknownNotice(): Notification {
        val words = app.getString(R.string.danger_unknown_note)
        return builder()
            .setContentTitle(app.getString(R.string.danger_unknown))
            .setContentText(words)
            .setStyle(Notification.BigTextStyle().bigText(words))
            .build()
    }

    private fun builder(): Notification.Builder {
        val open = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE)
        return Notification
            .Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_danger)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
    }

    private fun notification(
        alert: Alert,
        known: Known,
        now: Long,
    ): Notification {
        val builder = builder()
        val hazard =
            when (alert) {
                is Alert.Heat -> "heat"
                is Alert.Air -> "air"
                is Alert.Zone -> alert.hazard
            }
        val title =
            when (alert) {
                is Alert.Heat -> {
                    // "Today" must not stay on the phone tomorrow.
                    known.reportAt(now).serverNow?.let {
                        val midnight =
                            it
                                .atZone(CITY_TIME)
                                .toLocalDate()
                                .plusDays(1)
                                .atStartOfDay(CITY_TIME)
                        builder.setTimeoutAfter(Duration.between(it, midnight).toMillis().coerceAtLeast(1))
                    }
                    app.getString(if (alert.dangerousNow) R.string.heat_danger else R.string.heat_today)
                }

                is Alert.Air -> {
                    app.getString(R.string.air_danger)
                }

                is Alert.Zone -> {
                    val list = known.zones.last!!
                    val time = list.value.serverNow.plusMillis(now - list.at)
                    builder.setTimeoutAfter(Duration.between(time, alert.expiresAt).toMillis().coerceAtLeast(1))
                    val name =
                        when (hazard) {
                            "heat" -> R.string.hazard_heat
                            "air" -> R.string.hazard_air
                            "uv" -> R.string.hazard_uv
                            "mosquito" -> R.string.hazard_mosquito
                            else -> R.string.zone_unknown
                        }
                    app.getString(R.string.zone_alert, app.getString(name))
                }
            }
        val action =
            when (hazard) {
                "heat" -> R.string.heat_action to R.string.health_ministry
                "air" -> R.string.air_action to R.string.air_board
                "uv" -> R.string.sun_action to R.string.who_name
                "mosquito" -> R.string.mosquito_action to R.string.who_name
                else -> null
            }
        val advised =
            if (action != null) {
                app.getString(R.string.alert_action, app.getString(action.first), app.getString(action.second))
            } else {
                val advice =
                    known.zones.last
                        ?.value
                        ?.zones
                        ?.find { it.id == (alert as Alert.Zone).id }
                        ?.advice
                advice?.items?.firstOrNull()?.let { app.getString(R.string.alert_action, it, advice.source.name) }
                    ?: app.getString(R.string.advice_missing)
            }
        val words =
            if (alert is Alert.Zone) app.getString(R.string.zone_near, advised) else advised
        if (alert !is Alert.Zone) {
            builder.setSubText(
                known.city.last
                    ?.value
                    ?.name,
            )
        }
        return builder
            .setContentTitle(title)
            .setContentText(words)
            .setStyle(Notification.BigTextStyle().bigText(words))
            .build()
    }
}
