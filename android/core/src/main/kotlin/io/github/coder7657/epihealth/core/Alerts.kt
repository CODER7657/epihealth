package io.github.coder7657.epihealth.core

import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import java.util.zip.CRC32

sealed interface AlertKey {
    data class Zone(
        val id: String,
    ) : AlertKey

    data object Heat : AlertKey

    data object Air : AlertKey
}

sealed interface Alert {
    val key: AlertKey

    data class Zone(
        val id: String,
        val hazard: String,
        val expiresAt: Instant,
    ) : Alert {
        override val key get() = AlertKey.Zone(id)
    }

    data class Heat(
        val day: LocalDate,
        val dangerousNow: Boolean,
    ) : Alert {
        override val key get() = AlertKey.Heat
    }

    data class Air(
        val index: Int?,
    ) : Alert {
        override val key get() = AlertKey.Air
    }
}

data class AlertDecision(
    val show: List<Alert>,
    val remove: List<AlertKey>,
    val memory: AlertMemory,
    /** Zones that now end at another time. Only a notice that is still showing gets the new one, without a sound. */
    val update: List<Alert.Zone> = emptyList(),
)

private const val VERSION = "alerts-2"
private const val OLD_VERSION = "alerts-1"
private const val MAX_ZONES = 1024
private const val MAX_ID_BYTES = 128
private const val MAX_TEXT = 300_000

/** For heat and for air. A shorter calm is not over yet, so a reading near the limit gives no flood of alerts. */
private val CLEAR_FOR = Duration.ofHours(3)
private val tokenEncoder = Base64.getUrlEncoder().withoutPadding()
private val tokenDecoder = Base64.getUrlDecoder()

internal data class ZoneAlertMemory(
    val words: String,
    val severity: Severity,
    val shown: Boolean,
    /** When its notice goes away. Null when an older version saved it. */
    val expiresAt: Instant?,
)

internal data class Recovery(
    val first: Instant,
    val latest: Instant,
)

/** Bounded notification history. The saved form contains IDs, word fingerprints, dates and times. */
class AlertMemory internal constructor(
    internal val zones: Map<String, ZoneAlertMemory>,
    internal val heatDay: LocalDate?,
    internal val heatShown: Boolean,
    internal val airShown: Boolean,
    internal val recovery: Recovery?,
    internal val heatRecovery: Recovery? = null,
) {
    constructor() : this(emptyMap(), null, false, false, null)

    /** An alert about heat or air of the whole city was shown and not taken back. */
    val hasCityAlert get() = heatShown || airShown

    /** Nobody knows any more if the person is in the city. Back there, a danger is said again. */
    fun withoutCityAlerts() = AlertMemory(zones, null, false, false, null)

    fun encode() = encode(VERSION)

    private fun encode(version: String): String {
        val body =
            buildString {
                appendLine(version)
                appendLine("${heatDay ?: "-"} ${heatShown.flag()} ${airShown.flag()}")
                append("${recovery?.first ?: "-"} ${recovery?.latest ?: "-"}")
                if (version != OLD_VERSION) {
                    append(" ${heatRecovery?.first ?: "-"} ${heatRecovery?.latest ?: "-"}")
                }
                appendLine()
                for ((id, zone) in zones) {
                    val token = tokenEncoder.encodeToString(id.toByteArray(Charsets.UTF_8))
                    append("$token ${zone.words} ${zone.severity.name} ${zone.shown.flag()}")
                    if (version != OLD_VERSION) append(" ${zone.expiresAt ?: "-"}")
                    appendLine()
                }
            }
        return body + checksum(body)
    }

    companion object {
        fun decode(text: String?): AlertMemory {
            if (text == null || text.length > MAX_TEXT) return AlertMemory()
            return try {
                read(text) ?: AlertMemory()
            } catch (_: IllegalArgumentException) {
                AlertMemory()
            } catch (_: java.time.DateTimeException) {
                AlertMemory()
            }
        }

        private fun read(text: String): AlertMemory? {
            val end = text.lastIndexOf('\n') + 1
            val body = text.substring(0, end)
            if (text.substring(end) != checksum(body)) return null
            val lines = body.dropLast(1).split('\n')
            val isOld = lines[0] == OLD_VERSION
            if (lines.size !in 3..(MAX_ZONES + 3) || (!isOld && lines[0] != VERSION)) return null
            val flags = lines[1].split(' ')
            val times = lines[2].split(' ')
            if (flags.size != 3 || times.size != if (isOld) 2 else 4) return null
            val day = flags[0].takeUnless { it == "-" }?.let(LocalDate::parse)
            val heat = flags[1].flagOrNull() ?: return null
            val air = flags[2].flagOrNull() ?: return null
            if (heat && day == null) return null
            val recovery = recovery(times.take(2))
            val heatRecovery = recovery(times.drop(2))
            if ((recovery != null && !air) || (heatRecovery != null && !heat)) return null
            val zones = linkedMapOf<String, ZoneAlertMemory>()
            for (line in lines.drop(3)) {
                val fields = line.split(' ')
                if (fields.size != (if (isOld) 4 else 5) || fields[0].length > 172 ||
                    fields[1].length != 43
                ) {
                    return null
                }
                val bytes = tokenDecoder.decode(fields[0])
                val words = tokenDecoder.decode(fields[1])
                if (bytes.size !in 1..MAX_ID_BYTES || words.size != 32) return null
                val id = bytes.toString(Charsets.UTF_8)
                val severity = Severity.valueOf(fields[2])
                val shown = fields[3].flagOrNull() ?: return null
                if (shown && severity != Severity.DANGER) return null
                val expiresAt = fields.getOrNull(4)?.takeUnless { it == "-" }?.let(Instant::parse)
                if (zones.put(id, ZoneAlertMemory(fields[1], severity, shown, expiresAt)) != null) return null
            }
            return AlertMemory(zones, day, heat, air, recovery, heatRecovery).takeIf { it.encode(lines[0]) == text }
        }

        private fun recovery(times: List<String>): Recovery? {
            if (times.all { it == "-" }) return null
            val (first, latest) = times.map(Instant::parse)
            require(latest >= first && Duration.between(first, latest) < CLEAR_FOR)
            return Recovery(first, latest)
        }
    }
}

private fun Boolean.flag() = if (this) "1" else "0"

private fun String.flagOrNull() =
    when (this) {
        "1" -> true
        "0" -> false
        else -> null
    }

private fun checksum(body: String) = CRC32().apply { update(body.toByteArray(Charsets.UTF_8)) }.value.toString(16)

private fun Zone.words(): String {
    val text =
        buildString {
            appendField(title)
            appendField(hazard)
            appendField(createdBy)
            appendField(advice?.intro)
            appendField(advice?.source?.name)
            appendField(advice?.source?.url)
            appendField(advice?.source?.checkedOn)
            advice?.items.orEmpty().forEach { appendField(it) }
        }
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return tokenEncoder.encodeToString(digest)
}

private fun StringBuilder.appendField(value: String?) {
    append(value?.length ?: -1).append(':').append(value.orEmpty())
}

/**
 * Only [saved] allows notifications about a previous place. Answer ages and server time stay strict.
 * [now] is milliseconds on the phone's steady clock. Notification keys are stable across updates.
 */
fun Known.alertsAt(
    now: Long,
    memory: AlertMemory = AlertMemory(),
    saved: AlertPlace? = null,
): AlertDecision {
    val past = saved?.takeIf { where == Whereabouts.NotAsked }
    // Zones need no city answer. Heat and air are only for a person who was last seen inside the city.
    val near = past?.takeIf { it.forZones }
    val inCity = past != null && !city.failed && past.inside(city.last?.value)
    val show = mutableListOf<Alert>()
    val remove = mutableListOf<AlertKey>()
    val update = mutableListOf<Alert.Zone>()
    val loadedZones = zones.last
    val report =
        try {
            reportAt(now)
        } catch (_: IllegalArgumentException) {
            return AlertDecision(emptyList(), emptyList(), memory)
        }
    val rememberedZones = memory.zones.toMutableMap()
    if (loadedZones != null && zones.isFresh(now, TRUST_ZONES_MS) && loadedZones.at in loadedZones.askedAt..now) {
        val list = loadedZones.value
        val serverNow = list.serverNow.plusMillis(now - loadedZones.at)
        val byId = list.zones.associateBy { it.id }
        if (list.brokenIds.isEmpty() && byId.size == list.zones.size && list.zones.none { it.isKept }) {
            for ((id, before) in memory.zones) {
                val current = byId[id]
                val shown =
                    before.shown && current != null && serverNow < current.expiresAt &&
                        current.severity == Severity.DANGER
                if (before.shown && !shown) remove += AlertKey.Zone(id)
                val severity = if (current?.severity == Severity.CAUTION) Severity.CAUTION else before.severity
                rememberedZones[id] = before.copy(severity = severity, shown = shown)
            }
        }
        for (zone in list.zones) {
            val before = rememberedZones[zone.id] ?: continue
            if (!before.shown || before.expiresAt == zone.expiresAt || zone.isKept) continue
            if (zone.severity != Severity.DANGER || zone.expiresAt <= serverNow) continue
            if (list.zones.count { it.id == zone.id } > 1) continue
            rememberedZones[zone.id] = before.copy(expiresAt = zone.expiresAt)
            update += Alert.Zone(zone.id, zone.hazard, zone.expiresAt)
        }
        val here = (where as? Whereabouts.Found)?.fix
        val live = here != null && !here.isTest && now - here.takenAt in 0..TRUST_FIX_MS
        if (live || near != null) {
            // With no live fix, report.others holds all active zones, already checked against server time.
            val matches =
                if (near != null) {
                    report.others.filter { it.zone.shape.position(near.place) != Position.OUTSIDE }
                } else {
                    report.affecting
                }
            val dangers = matches.map { it.zone }.filter { !it.isKept && it.severity == Severity.DANGER }
            for (zone in dangers.distinctBy { it.id }) {
                if (!zone.id.canRemember()) continue
                val before = memory.zones[zone.id]
                val words = zone.words()
                // Its notice is gone when the zone was taken back, or went on after the end that was known then.
                val isSaid = before != null && before.shown && before.expiresAt?.let { it <= serverNow } != true
                if (isSaid && before.severity == Severity.DANGER && before.words == words) continue
                if (zone.id !in rememberedZones && rememberedZones.size >= MAX_ZONES) {
                    val forgotten =
                        rememberedZones.entries.firstOrNull { !it.value.shown && it.key !in byId }
                            ?: continue
                    rememberedZones.remove(forgotten.key)
                }
                rememberedZones[zone.id] = ZoneAlertMemory(words, zone.severity, true, zone.expiresAt)
                show += Alert.Zone(zone.id, zone.hazard, zone.expiresAt)
            }
        }
    }

    var heatDay = memory.heatDay
    var heatShown = memory.heatShown
    var airShown = memory.airShown
    var recovery = memory.recovery
    var heatRecovery = memory.heatRecovery
    val clock = report.serverNow?.takeIf { loadedZones == null || loadedZones.at in loadedZones.askedAt..now }
    val conditions = report.conditions
    val loadedConditions = lastConditions.last
    if (clock != null && conditions != null && loadedConditions != null &&
        loadedConditions.at in loadedConditions.askedAt..now && report.hasFreshConditions(inCity)
    ) {
        val today = clock.atZone(CITY_TIME).toLocalDate()
        val weather = conditions.weather
        val air = conditions.air
        val complete =
            conditions.isComplete && !conditions.hidesDanger && !air.hasBrokenNumbers &&
                conditions.warnings.none { it.keptFrom != null } && report.gaps.none { it in incompleteConditions } &&
                weather.hasWholeDay(today)
        if (weather.available && Gap.WEATHER_OLD !in report.gaps) {
            val heat = report.heatToday(today, clock, conditions)
            val measured = weather.observedAt
            if (heat != null) {
                heatRecovery = null
                // On the same day only after the alert was taken back. Dismissed by the person is not taken back.
                if (heatDay == null || today > heatDay || (today == heatDay && !heatShown)) {
                    heatDay = today
                    heatShown = true
                    show += heat
                }
            } else if (complete && heatShown && heatDay != null && today >= heatDay && measured != null) {
                val calm = heatRecovery?.advance(measured) ?: Recovery(measured, measured)
                heatRecovery = calm
                if (today > heatDay || calm.isOver) {
                    heatShown = false
                    heatRecovery = null
                    remove += AlertKey.Heat
                }
            }
        }

        val observed = air.observedAt
        if (air.available && observed != null && Gap.AIR_OLD !in report.gaps) {
            val warnings = conditions.warnings.filter { it.hazard == "air" && it.keptFrom == null }
            // A readable pollutant can survive a broken overall index.
            val index =
                air.overall?.let { maxOf(it.index, air.worst ?: 0) }?.takeIf { it in 0..1000 }
                    ?: air.worst?.takeIf { it in 0..1000 }
            val dangerous =
                (index != null && isDangerousAir(index)) ||
                    warnings.any { it.airTrouble == AirTrouble.DANGEROUS }
            if (dangerous) {
                if (!airShown) show += Alert.Air(index)
                airShown = true
                recovery = null
            } else if (complete && airShown && index != null && air.overall != null) {
                if (airLevel(index) <= AirLevel.MODERATE && warnings.all { it.airTrouble == AirTrouble.CARE }) {
                    val better = recovery?.advance(observed) ?: Recovery(observed, observed)
                    recovery = better
                    if (better.isOver) {
                        airShown = false
                        recovery = null
                        remove += AlertKey.Air
                    }
                } else {
                    recovery = null
                }
            }
        }
    }
    val next = AlertMemory(rememberedZones, heatDay, heatShown, airShown, recovery, heatRecovery)
    return AlertDecision(show, remove, next, update.filter { zone -> show.none { it.key == zone.key } })
}

private fun String.canRemember(): Boolean {
    val bytes = toByteArray(Charsets.UTF_8)
    return bytes.size in 1..MAX_ID_BYTES && bytes.toString(Charsets.UTF_8) == this
}

private val Recovery.isOver get() = Duration.between(first, latest) >= CLEAR_FOR

private fun Recovery.advance(observed: Instant): Recovery =
    when {
        observed <= latest -> this
        Duration.between(latest, observed) > CLEAR_FOR -> Recovery(observed, observed)
        else -> copy(latest = observed)
    }

private fun Report.hasFreshConditions(inCity: Boolean) =
    (conditionsAreHere || inCity) && gaps.none { it in badConditions }

private val badConditions = setOf(Gap.CONDITIONS_OLD, Gap.LOCATION_OLD, Gap.LOCATION_TEST)
private val incompleteConditions =
    setOf(
        Gap.SERVER_UNSURE,
        Gap.WEATHER_MISSING,
        Gap.WEATHER_OLD,
        Gap.AIR_MISSING,
        Gap.AIR_OLD,
    )

private fun Weather.hasWholeDay(today: LocalDate): Boolean {
    val forecast = hours ?: return true // Older servers give only the day's warning.
    val start = today.atStartOfDay(CITY_TIME).toInstant()
    return forecast.size == HOURS_A_DAY &&
        forecast.withIndex().all { (hour, reading) ->
            reading.at == start.plusSeconds(hour * 3600L) && reading.level != HeatLevel.UNKNOWN
        }
}

private fun Report.heatToday(
    today: LocalDate,
    clock: Instant,
    conditions: Conditions,
): Alert.Heat? {
    val warnings = conditions.warnings.filter { it.hazard == "heat" && it.keptFrom == null }
    val local = clock.atZone(CITY_TIME)
    val heatOnly =
        Report(
            heading,
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList(),
            conditions.copy(warnings = warnings),
            true,
            accuracyMetres,
            clock,
        )
    val day = heatOnly.dayAt()
    val measured = conditions.weather.measuredLevel == HeatLevel.DANGER
    val now = measured || day.headline.severity == Severity.DANGER
    val later = Band.DANGER in day.bands.subList(local.hour, HOURS_A_DAY)
    return if (now || later) Alert.Heat(today, now) else null
}
