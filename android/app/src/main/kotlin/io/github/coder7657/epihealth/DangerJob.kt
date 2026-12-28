package io.github.coder7657.epihealth

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.SystemClock
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.TRUST_FIX_MS
import io.github.coder7657.epihealth.core.Whereabouts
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
                        val phone = AndroidLocation(applicationContext)
                        val fix = lastPlace.takeIf { phone.access() != Access.NONE && phone.isOn() }
                        val alerts = DangerAlerts(applicationContext)
                        alerts.check(Api(BuildConfig.API_URL), fix, SystemClock::elapsedRealtime)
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

    companion object {
        // Only the open app supplies this. Neither the job nor a file can bring an old place back.
        @Volatile
        var lastPlace: Fix? = null
    }
}

/** A failed list can’t take away a zone. Weather with its own server time still counts. */
internal suspend fun DangerAlerts.check(
    server: Server,
    fix: Fix?,
    clock: () -> Long,
): Boolean = coroutineScope {
    val started = session ?: return@coroutineScope false
    if (!allowed()) return@coroutineScope false

    suspend fun <T : Any> ask(call: suspend () -> T?): Loading<T> {
        val start = clock()
        val answer = call() ?: return Loading(failed = true)
        return Loading(Loaded(answer, start, clock()))
    }

    // Even after the place is forgotten a fresh list can withdraw a closed zone.
    val here = fix?.takeIf { !it.isTest && clock() - it.takenAt in 0..TRUST_FIX_MS }
    if (here == null && !hasZoneNotice()) return@coroutineScope false
    val list = async { ask(server::zones) }
    var known = Known()
    if (here != null) {
        known = Known(city = ask(server::city), where = Whereabouts.Found(here))
        val area = known.weatherPlace()
        if (area != null && known.city.last?.value?.covers(here.place) == true &&
            clock() - here.takenAt in 0..TRUST_FIX_MS
        ) {
            known = known.copy(conditionsArea = area, lastConditions = ask { server.conditions(area) })
        }
    }
    known = known.copy(zones = list.await())
    publish(started, known, clock())
    known.zones.failed || known.city.failed || known.lastConditions.failed
}
