package io.github.coder7657.epihealth.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URISyntaxException
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

/** The answer can't be trusted. The message never holds the answer itself. */
class BadAnswer(
    message: String,
) : Exception(message)

/**
 * Reads the server's answers and refuses what it doesn't fully understand.
 * Each zone and warning is read alone: a bad one must not hide a good one, but it is counted, so that
 * the app never says "no warnings" about it.
 */
object AnswerReader {
    private val YEARS = 1970..9999
    private const val MAX_TITLE = 200
    private const val MAX_TEXT = 2_000
    private const val MAX_DEPTH = 50
    private val HOUR = Duration.ofHours(1)

    /** The server's limit of 500 zones with 500 points each needs about 770,000. */
    private const val MAX_PARTS = 1_000_000
    private val NUMBER = Regex("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?")

    fun city(text: String): City {
        val root = parse(text)
        val center = root.need("center").asObject("center")
        val box = root.need("bbox").asArray("bbox").map { it.asNumber("bbox") }
        if (box.size != 4) throw BadAnswer("bbox needs 4 numbers")
        val (west, south, east, north) = box
        val place = Place(center.need("lat").asNumber("lat"), center.need("lon").asNumber("lon"))
        val city = City(root.string("id"), clean(root.string("name"), MAX_TITLE), place, west, south, east, north)
        if (!onEarth(south, west) || !onEarth(north, east) || !city.covers(place)) throw BadAnswer("bbox is wrong")
        return city
    }

    fun zones(text: String): ZoneList {
        val root = parse(text)
        val zones = mutableListOf<Zone>()
        val brokenIds = mutableListOf<String?>()
        for (raw in root.need("features").asArray("features")) {
            val zone = orNull { zone(raw.asObject("zone")) }
            if (zone != null) zones += zone else brokenIds += (raw as? JsonObject)?.get("id").textOrNull()
        }
        return ZoneList(root.need("now").asTime("now"), zones, brokenIds)
    }

    /** Only an answer for the [area] that was asked for. */
    fun conditions(
        text: String,
        area: Area,
    ): Conditions {
        val root = parse(text)
        val about = root.need("area").asObject("area")
        if (about.need("lat").asNumber("lat") != area.lat || about.need("lon").asNumber("lon") != area.lon) {
            throw BadAnswer("the weather is for another area")
        }
        val status = root.string("status")
        val warnings = root.need("warnings").asArray("warnings").map { orNull { warning(it.asObject("warning")) } }
        val rawAir = root.need("air")
        val numbers = airNumbers(rawAir)
        // The numbers count also when the rest of the air can't be read.
        val air =
            (orNull { air(rawAir.asObject("air")) } ?: Air.UNREADABLE)
                .copy(worst = numbers.filterNotNull().maxOrNull(), hasBrokenNumbers = null in numbers)
                .let { it.copy(complete = it.complete && !it.hasBrokenNumbers) }
        val weather = orNull { weather(root.need("weather").asObject("weather")) } ?: Weather.UNREADABLE
        val found = warnings.filterNotNull().map { if (it.hazard == "air") it.withNumber(air) else it }
        return Conditions(
            nothingFound = status == "none",
            weather = weather,
            air = air,
            warnings = found,
            hasBrokenWarnings = null in warnings,
            isUnsure = isContradiction(status, weather, air, found),
            hidesDanger =
                (status == "danger" || weather.measuredLevel == HeatLevel.DANGER) &&
                    found.none { it.severity == Severity.DANGER },
            serverNow = orNull { root.need("now").asTime("now") },
        )
    }

    /** The worse of the server's level and its number counts. */
    private fun Warning.withNumber(air: Air): Warning {
        // A number that can't be read could be worse, but it can't make a dangerous one better.
        val isSure = air.available && !air.hasBrokenNumbers
        val warning = copy(airIndex = air.worst?.takeIf { isSure || isDangerousAir(it) })
        return if (warning.airTrouble == AirTrouble.DANGEROUS) warning.copy(severity = Severity.DANGER) else warning
    }

    /** True when the status, a number or an hour is worse than the warnings say. This server never sends that. */
    private fun isContradiction(
        status: String,
        weather: Weather,
        air: Air,
        warnings: List<Warning>,
    ): Boolean {
        val said =
            when (status) {
                "none" -> null

                "caution" -> Severity.CAUTION

                "danger" -> Severity.DANGER

                // The right word when something is missing, and the gap for that is told apart.
                "unknown" -> if (weather.complete && air.complete) return true else null

                else -> return true
            }
        val hottest =
            weather.hours
                .orEmpty()
                .mapNotNull { it.level.severity }
                .maxOrNull()
        val hasAir = warnings.any { it.hazard == "air" }
        return said isWorseThan warnings.maxOfOrNull { it.severity } ||
            listOfNotNull(hottest, weather.measuredLevel?.severity).maxOrNull() isWorseThan
            warnings.filter { it.hazard == "heat" }.maxOfOrNull { it.severity } ||
            (!hasAir && !air.stale && air.worst != null && airLevel(air.worst) >= AirLevel.MODERATE)
    }

    private infix fun Severity?.isWorseThan(other: Severity?) = this != null && (other == null || this > other)

    private fun <T> orNull(read: () -> T): T? =
        try {
            read()
        } catch (_: BadAnswer) {
            null
        }

    private fun zone(raw: JsonObject): Zone {
        val shape = raw.need("geometry").asObject("geometry")
        if (shape.string("type") != "Polygon") throw BadAnswer("the shape is not a polygon")
        val rings = shape.need("coordinates").asArray("coordinates").map { ring(it.asArray("ring")) }
        if (rings.isEmpty()) throw BadAnswer("the shape has no outline")
        // The same outline twice would cancel out, and turn the inside into "outside".
        val outlines = rings.map { ring -> (0 until ring.size / 2).map { ring[it * 2] to ring[it * 2 + 1] }.toSet() }
        val isTwice =
            outlines.toSet().size < rings.size ||
                rings.indices.any { one -> (0 until one).any { sameBoundary(rings[one], rings[it]) } }
        if (isTwice) throw BadAnswer("the shape has the same outline twice")
        if (outlines.any { it.size < 3 }) throw BadAnswer("an outline has no inside")
        val about = raw.need("properties").asObject("properties")
        val zone =
            Zone(
                id = raw.string("id"),
                title = clean(about.string("title"), MAX_TITLE),
                hazard = clean(about.string("hazard"), MAX_TITLE),
                severity = severity(about),
                shape = Shape(rings),
                createdBy = about["created_by"].textOrNull()?.let { clean(it, MAX_TITLE) },
                startsAt = about.need("starts_at").asTime("starts_at"),
                expiresAt = about.need("expires_at").asTime("expires_at"),
                advice = advice(about["advice"]),
            )
        if (zone.expiresAt <= zone.startsAt) throw BadAnswer("a zone ends before it starts")
        return zone
    }

    /** An outline that doesn't close makes the inside check wrong, so it must end where it starts. */
    private fun ring(raw: JsonArray): DoubleArray {
        if (raw.size < 4) throw BadAnswer("an outline has too few points")
        val points = DoubleArray(raw.size * 2)
        raw.forEachIndexed { index, item ->
            val pair = item.asArray("point")
            if (pair.size != 2) throw BadAnswer("a point needs 2 numbers")
            val lon = pair[0].asNumber("point")
            val lat = pair[1].asNumber("point")
            if (!onEarth(lat, lon)) throw BadAnswer("a point is not on Earth")
            points[index * 2] = lon
            points[index * 2 + 1] = lat
        }
        if (points[0] != points[points.size - 2] || points[1] != points[points.size - 1]) {
            throw BadAnswer("an outline is open")
        }
        return points
    }

    private fun weather(raw: JsonObject): Weather {
        val sent = raw["hours"]?.let(::hours)
        val isWholeDay = sent == null || isWholeDay(sent)
        val weather =
            Weather(
                available = raw.flag("available"),
                complete = raw.flag("complete") && isWholeDay,
                stale = raw.flag("stale"),
                temperatureC = raw.numberOrNull("temperature_c"),
                maxTodayC = raw.numberOrNull("max_today_c"),
                uvIndex = raw.numberOrNull("uv_index"),
                observedAt = raw.timeOrNull("observed_at"),
                source = dataSource(raw),
                hours = sent?.sure(),
                measuredLevel =
                    when (raw["measured_level"].textOrNull()) {
                        "none" -> HeatLevel.BELOW
                        "caution" -> HeatLevel.CAUTION
                        "danger" -> HeatLevel.DANGER
                        else -> null
                    },
                // A fault in it says nothing about today, so it changes nothing else.
                tomorrow = raw["hours_tomorrow"]?.let(::hours)?.sure(),
            )
        val values = listOf(weather.temperatureC, weather.maxTodayC, weather.uvIndex, weather.observedAt)
        if (weather.complete && null in values) throw BadAnswer("the weather is not as complete as it says")
        return weather
    }

    /** Null for each hour that can't be read. */
    private fun hours(raw: JsonElement): List<HeatHour?> =
        (raw as? JsonArray).orEmpty().map {
            orNull {
                val hour = it.asObject("hour")
                HeatHour(
                    hour.need("at").asTime("at"),
                    heatLevel(hour["level"].textOrNull()),
                    orNull { hour.numberOrNull("temperature_c") },
                )
            }
        }

    /** Of a broken day only a danger is sure. */
    private fun List<HeatHour?>.sure(): List<HeatHour> {
        val known = filterNotNull()
        if (isWholeDay(this)) return known
        return known.filter { it.level == HeatLevel.DANGER }.distinctBy { it.at }.sortedBy { it.at }
    }

    /** Each hour of one day in the city, in order. A hole or a strange word could hide a hot hour. */
    private fun isWholeDay(hours: List<HeatHour?>): Boolean {
        val times = hours.map { it?.at ?: return false }
        val start = times.firstOrNull()?.atZone(CITY_TIME) ?: return false
        val end = start.toLocalDate().plusDays(1).atStartOfDay(CITY_TIME)
        return start == start.toLocalDate().atStartOfDay(CITY_TIME) &&
            (times + end.toInstant()).zipWithNext().all { (one, next) -> Duration.between(one, next) == HOUR }
    }

    private fun heatLevel(name: String?) =
        when (name) {
            "danger" -> HeatLevel.DANGER
            "caution" -> HeatLevel.CAUTION
            "below" -> HeatLevel.BELOW
            "unknown" -> HeatLevel.UNKNOWN
            else -> throw BadAnswer("the level is not known")
        }

    private fun air(raw: JsonObject): Air {
        val overall = raw["overall"].takeUnless { it == null || it is JsonNull }?.asObject("overall")
        val pollutants = raw.need("pollutants").asArray("pollutants")
        val air =
            Air(
                available = raw.flag("available"),
                complete = raw.flag("complete"),
                stale = raw.flag("stale"),
                overall =
                    overall?.let {
                        AirIndex(airIndex(it), clean(it.string("category"), MAX_TITLE))
                    },
                note = raw["note"].textOrNull()?.let { clean(it, MAX_TEXT) },
                observedAt = raw.timeOrNull("observed_at"),
                source = dataSource(raw),
            )
        if (air.complete && (air.overall == null || air.observedAt == null || pollutants.isEmpty())) {
            throw BadAnswer("the air data is not as complete as it says")
        }
        return air
    }

    /** The overall number and those of the pollutants. Null for each that can't be read. */
    private fun airNumbers(raw: JsonElement): List<Int?> {
        val air = raw as? JsonObject ?: return emptyList()
        val overall = air["overall"].takeUnless { it is JsonNull }
        val pollutants = air["pollutants"] as? JsonArray
        return (listOfNotNull(overall) + pollutants.orEmpty()).map { orNull { airIndex(it.asObject("air")) } }
    }

    private fun airIndex(raw: JsonObject): Int {
        val index = raw.need("index").asNumber("index")
        if (index !in 0.0..100_000.0) throw BadAnswer("the air index is not possible")
        return index.toInt()
    }

    private fun warning(raw: JsonObject) =
        Warning(
            hazard = clean(raw.string("hazard"), MAX_TITLE),
            severity = severity(raw),
            title = clean(raw.string("title"), MAX_TITLE),
            advice = advice(raw["advice"]),
        )

    private fun severity(raw: JsonObject) =
        when (raw.string("severity")) {
            "danger" -> Severity.DANGER
            "caution" -> Severity.CAUTION
            else -> throw BadAnswer("the severity is not known")
        }

    /** Null when the advice has no official source. The warning itself still counts. */
    private fun advice(raw: JsonElement?): Advice? {
        val body = raw as? JsonObject ?: return null
        val from = body["source"] as? JsonObject ?: return null
        val name = from["name"].textOrNull()?.let { clean(it, MAX_TITLE) } ?: return null
        val url = webLink(from["url"].textOrNull()) ?: return null
        val items = (body["items"] as? JsonArray)?.map { it.textOrNull() ?: return null } ?: return null
        if (name.isEmpty() || items.isEmpty()) return null
        return Advice(
            intro = body["intro"].textOrNull()?.let { clean(it, MAX_TEXT) },
            items = items.map { clean(it, MAX_TEXT) },
            source = Source(name, url, from["checked_on"].textOrNull()?.let { clean(it, MAX_TITLE) }),
        )
    }

    private fun dataSource(raw: JsonObject): Source {
        val from = raw.need("source").asObject("source")
        return Source(clean(from.string("name"), MAX_TITLE), webLink(from["url"].textOrNull()))
    }

    /** Only a safe link to a site. Another one could show something else than the source says. */
    private fun webLink(raw: String?): String? {
        val link =
            try {
                URI(raw ?: return null)
            } catch (_: URISyntaxException) {
                return null
            }
        if (!link.scheme.equals("https", ignoreCase = true) || link.host.isNullOrEmpty()) return null
        if (link.rawUserInfo != null) return null // "https://who.int@example.org" is not a page of who.int
        return "https" + raw.drop("https".length) // Android only knows links that start in lower case
    }

    private fun parse(text: String): JsonObject {
        // Checked first, because these could use up the phone's memory in the parser.
        if (isTooBig(text)) throw BadAnswer("the answer has too many parts")
        val root =
            try {
                Json.parseToJsonElement(text)
            } catch (_: SerializationException) {
                throw BadAnswer("the answer is not JSON") // without the cause, which quotes the answer
            }
        return root.asObject("answer")
    }

    private fun isTooBig(text: String): Boolean {
        var depth = 0
        var parts = 0
        var quoted = false
        var index = 0
        while (index < text.length) {
            when (text[index]) {
                '\\' -> {
                    if (quoted) index++
                }

                '"' -> {
                    quoted = !quoted
                }

                ',' -> {
                    if (!quoted) parts++
                }

                '[', '{' -> {
                    if (!quoted) {
                        parts++
                        depth++
                    }
                }

                ']', '}' -> {
                    if (!quoted) depth--
                }
            }
            if (depth > MAX_DEPTH || parts > MAX_PARTS) return true
            index++
        }
        return false
    }

    private fun JsonObject.need(name: String) = this[name] ?: throw BadAnswer("$name is missing")

    private fun JsonObject.string(name: String) = need(name).textOrNull() ?: throw BadAnswer("$name is not text")

    private fun JsonObject.flag(name: String) =
        when ((need(name) as? JsonPrimitive)?.takeUnless { it.isString }?.content) {
            "true" -> true
            "false" -> false
            else -> throw BadAnswer("$name is not true or false")
        }

    private fun JsonObject.numberOrNull(name: String) = need(name).takeUnless { it is JsonNull }?.asNumber(name)

    private fun JsonObject.timeOrNull(name: String) = need(name).takeUnless { it is JsonNull }?.asTime(name)

    private fun JsonElement?.textOrNull() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement.asObject(name: String) = this as? JsonObject ?: throw BadAnswer("$name is not an object")

    private fun JsonElement.asArray(name: String) = this as? JsonArray ?: throw BadAnswer("$name is not a list")

    private fun JsonElement.asNumber(name: String): Double {
        val raw = (this as? JsonPrimitive)?.takeUnless { it.isString }?.content
        // Kotlin alone would also read "NaN", "0x1p3" and "1f".
        val number = raw?.takeIf(NUMBER::matches)?.toDouble()
        if (number == null || !number.isFinite()) throw BadAnswer("$name is not a number")
        return number
    }

    /** Only full times with a zone, like 2026-05-10T08:30:00Z. */
    private fun JsonElement.asTime(name: String): Instant =
        try {
            val time = OffsetDateTime.parse(textOrNull() ?: throw BadAnswer("$name is not a time"))
            // Java knows years so far away that the next day can't be counted.
            if (time.year !in YEARS) throw BadAnswer("$name is too far away")
            time.toInstant()
        } catch (_: DateTimeException) {
            throw BadAnswer("$name is not a time")
        }
}

fun onEarth(
    lat: Double,
    lon: Double,
) = lat in -90.0..90.0 && lon in -180.0..180.0

/** One line of plain text: no hidden control or direction characters, and not endless. */
fun clean(
    raw: String,
    max: Int,
): String {
    val text = raw.replace(HIDDEN, "").replace(SPACES, " ").trim()
    if (text.codePointCount(0, text.length) <= max) return text
    return text.substring(0, text.offsetByCodePoints(0, max)).trimEnd() + "\u2026"
}

private val SPACES = Regex("[\\s\\u0085\\u2028\\u2029]+")

// Not U+200C and U+200D: Hindi and Gujarati need them.
private val HIDDEN =
    Regex(
        "[\\u0000-\\u0008\\u000E-\\u001F\\u007F-\\u0084\\u0086-\\u009F" +
            "\\u061C\\u200B\\u200E\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]",
    )
