package io.github.coder7657.epihealth

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.SystemClock
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DangerJob : JobService() {
    private val scope = CoroutineScope(Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running =
            scope.launch {
                val retry =
                    withContext(Dispatchers.Default) {
                        val alerts = DangerAlerts(applicationContext)
                        // Who takes the permission away takes the saved place with it.
                        alerts.saw(null, AndroidLocation(applicationContext).access())
                        alerts.check(Api(BuildConfig.API_URL), SystemClock::elapsedRealtime)
                    }
                jobFinished(params, retry)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** A failed list can’t take away a zone. Weather with its own server time still counts. */
internal suspend fun DangerAlerts.check(
    server: Server,
    clock: () -> Long,
    wall: () -> Long = System::currentTimeMillis,
): Boolean =
    coroutineScope {
        val started = session ?: return@coroutineScope false
        if (!allowed()) return@coroutineScope false

        suspend fun <T : Any> ask(call: suspend () -> T?): Loading<T> {
            val start = clock()
            val answer = call() ?: return Loading(failed = true)
            return Loading(Loaded(answer, start, clock()))
        }

        // Even without a place a fresh list can withdraw a closed zone.
        val saved = savedPlace(clock(), wall())
        if (saved == null) losePlace(started)
        if (saved == null && !hasZoneNotice()) return@coroutineScope false
        val list = async { ask(server::zones) }
        var known = Known()
        if (saved != null) {
            known = Known(city = ask(server::city))
            val area = known.weatherPlace()
            // With no location, this is the middle of the city. Nothing about the saved place is sent.
            if (area != null && saved.inside(known.city.last?.value)) {
                known = known.copy(conditionsArea = area, lastConditions = ask { server.conditions(area) })
            }
        }
        known = known.copy(zones = list.await())
        val isPlaceNew = publish(started, known, clock(), saved, wall())
        isPlaceNew || known.zones.failed || known.city.failed || known.lastConditions.failed
    }
