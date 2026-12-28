package io.github.coder7657.epihealth

import androidx.lifecycle.ViewModel
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.TRUST_FIX_MS
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.msUntilTomorrow
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the screen shows at one moment. */
class ScreenState(
    val report: Report,
    val cityName: String?,
    val access: Access,
    val isBlocked: Boolean,
    /** A question to the server is under way. */
    val isAsking: Boolean = false,
)

/** Keeps everything in memory only. Works only while [watch] runs, which is while the app is on the screen. */
class AppModel(
    private val server: Server,
    private val phone: PhoneLocation,
    private val clock: () -> Long,
    /** Checking many large zones takes longer than one frame of the screen. */
    private val background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val known = MutableStateFlow(Known())
    private val permission = MutableStateFlow(Permission())
    private val asking = MutableStateFlow(0)
    private val hurry = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private data class Permission(
        val access: Access = Access.NONE,
        val wasAsked: Boolean = false,
        val isBlocked: Boolean = false,
    )

    /** Changes with every answer and location, and every second because time itself changes the report. */
    val state: Flow<ScreenState> =
        combine(known, permission, asking, every(TICK_MS)) { known, permission, _, _ -> stateOf(known, permission) }
            .flowOn(background)

    val lastPlace get() = (known.value.where as? Whereabouts.Found)?.fix

    fun stateNow() = stateOf(known.value, permission.value)

    private fun stateOf(
        known: Known,
        permission: Permission,
    ) = ScreenState(
        report = known.reportAt(clock()),
        cityName =
            known.city.last
                ?.value
                ?.name,
        access = permission.access,
        isBlocked = permission.isBlocked,
        isAsking = asking.value > 0,
    )

    /** The person answered Android's question. [isBlocked]: Android won't show the question again. */
    fun onAnswered(isBlocked: Boolean) =
        permission.update { Permission(phone.access(), wasAsked = true, isBlocked = isBlocked) }

    /** Ends the waiting between two questions. A question that is under way is never doubled. */
    fun tryAgain() {
        hurry.tryEmit(Unit)
    }

    private suspend fun waitAtMost(millis: Long) {
        withTimeoutOrNull(millis) { hurry.first() }
    }

    suspend fun watch() =
        coroutineScope {
            launch { loadCity() }
            launch { loadZones() }
            launch {
                known.map { it.weatherPlace() }.distinctUntilChanged().collectLatest {
                    it?.let { area ->
                        loadWeather(area)
                    }
                }
            }
            launch { followPhone() }
        }

    private suspend fun loadCity() {
        while (known.value.city.last == null) {
            val answer = ask { server.city() }
            known.update { it.copy(city = it.city.after(answer)) }
            if (answer == null) waitAtMost(AFTER_FAILURE_MS)
        }
    }

    private suspend fun loadZones() {
        while (true) {
            val answer = ask { server.zones() }
            known.update {
                it.copy(zones = it.zones.after(answer?.map { new -> new.keeping(it.zones.last?.value) }))
            }
            waitAtMost(if (answer == null) AFTER_FAILURE_MS else ZONES_EVERY_MS)
        }
    }

    private suspend fun loadWeather(area: Area) {
        known.update {
            if (it.conditionsArea ==
                area
            ) {
                it
            } else {
                it.copy(lastConditions = Loading(), conditionsArea = area)
            }
        }
        while (true) {
            val answer = ask { server.conditions(area) }
            known.update {
                val merged =
                    answer?.map { new -> new.keeping(it.lastConditions.last, clock()) }
                it.copy(lastConditions = it.lastConditions.after(merged))
            }
            val wait =
                when {
                    answer == null -> AFTER_FAILURE_MS
                    answer.value.isComplete -> WEATHER_EVERY_MS
                    else -> WEATHER_RETRY_MS
                }
            // At midnight the answer's day is over, so it is asked for again at once.
            val tomorrow = known.value.reportAt(clock()).msUntilTomorrow()
            waitAtMost(minOf(wait, tomorrow?.plus(AFTER_MIDNIGHT_MS) ?: wait))
        }
    }

    private suspend fun followPhone() {
        // Asked again and again, because the person can change both in the phone's settings at any time.
        combine(every(PHONE_MS), permission.map { it.wasAsked }.distinctUntilChanged()) { _, wasAsked ->
            Triple(phone.access(), phone.isOn(), wasAsked)
        }.distinctUntilChanged().collectLatest { (access, isOn, wasAsked) ->
            permission.update { it.copy(access = access, isBlocked = it.isBlocked && access != Access.PRECISE) }
            when {
                access == Access.NONE -> moveTo(if (wasAsked) Whereabouts.NotAllowed else Whereabouts.NotAsked)
                !isOn -> moveTo(Whereabouts.SwitchedOff)
                else -> follow()
            }
        }
    }

    private suspend fun follow() =
        coroutineScope {
            known.update { if (it.where is Whereabouts.Found) it else it.copy(where = Whereabouts.Finding) }
            launch {
                delay(GIVE_UP_MS)
                known.update { if (it.where == Whereabouts.Finding) it.copy(where = Whereabouts.NotFound) else it }
            }
            // The phone first offers its last known place, which can be hours old.
            phone.fixes().filter { clock() - it.takenAt <= TRUST_FIX_MS }.collect { fix ->
                known.update {
                    val last = (it.where as? Whereabouts.Found)?.fix
                    if (last == null || fix.replaces(last)) it.copy(where = Whereabouts.Found(fix)) else it
                }
            }
        }

    private fun moveTo(where: Whereabouts) = known.update { it.copy(where = where) }

    private suspend fun <T : Any> ask(call: suspend () -> T?): Loaded<T>? {
        val askedAt = clock()
        asking.update { it + 1 }
        try {
            return call()?.let { Loaded(it, askedAt, clock()) }
        } finally {
            asking.update { it - 1 }
        }
    }

    private fun <T> Loaded<T>.map(change: (T) -> T) = Loaded(change(value), askedAt, at)

    private fun <T : Any> Loading<T>.after(answer: Loaded<T>?) = if (answer == null) failed() else Loading(answer)

    private fun every(millis: Long) =
        flow {
            while (true) {
                emit(Unit)
                delay(millis)
            }
        }

    companion object {
        const val TICK_MS = 1_000L
        const val PHONE_MS = 2_000L
        const val ZONES_EVERY_MS = 60_000L

        /** Short, because the connection can come back at any moment. */
        const val AFTER_FAILURE_MS = 15_000L
        const val WEATHER_EVERY_MS = 10 * 60_000L
        const val WEATHER_RETRY_MS = 65_000L
        const val GIVE_UP_MS = 30_000L

        /** A little after, so that the server's day has surely changed too. */
        const val AFTER_MIDNIGHT_MS = 5_000L
    }
}
