package io.github.coder7657.epihealth

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AirTrouble
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.HeatHour
import io.github.coder7657.epihealth.core.HeatLevel
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Pictures
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.ZoneList
import io.github.coder7657.epihealth.core.dayAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.OffsetDateTime

private const val STEPS = 24 * 12
private const val STEP_SECONDS = 300L

/** Every 5 minutes of the day in every state: the words, the colour, the ring and the picture must say the same. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class EveryMomentTest {
    @get:Rule
    val compose = createComposeRule()

    private class Sample(
        val name: String,
        val step: Int,
        val nowStep: Int,
        val day: DayView,
        val words: DayWords,
        val paint: Paint,
    ) {
        val title = words.sentence
        val about = "$name, step $step, now $nowStep: ${words.spoken}"
    }

    private val midnight = OffsetDateTime.parse("2026-05-10T00:00:00+05:30").toInstant()
    private val calm = AnswerReader.conditions(Answers.CALM, Area(230, 726))
    private val advice = AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)).warnings[0].advice!!
    private val here = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!)
    private val heat = Warning("heat", Severity.DANGER, "Heat", advice)
    private val warm = Warning("heat", Severity.CAUTION, "Heat", advice)
    private val air = Warning("air", Severity.CAUTION, "Air", advice, airIndex = 250)
    private val careAir = air.copy(airIndex = 150)
    private val badAir = Warning("air", Severity.DANGER, "Air", advice, airIndex = 320)

    private fun time(step: Int): Instant = midnight.plusSeconds(step * STEP_SECONDS)

    private fun hot(hour: Int) =
        when (hour) {
            in 12..16 -> HeatLevel.DANGER
            11, 17 -> HeatLevel.CAUTION
            else -> HeatLevel.BELOW
        }

    private fun care(hour: Int) = if (hour in 11..17) HeatLevel.CAUTION else HeatLevel.BELOW

    private class Case(
        val warnings: List<Warning> = emptyList(),
        val level: (Int) -> HeatLevel = { HeatLevel.BELOW },
        val zones: String = Answers.NO_ZONES,
        val where: Whereabouts? = null,
        val age: Long = 0,
        val isOffline: Boolean = false,
        val isLoading: Boolean = false,
        val tomorrow: ((Int) -> HeatLevel)? = null,
    )

    /** The zone of the samples is open from 1:30 pm to 5:30 pm. */
    private val cases =
        mapOf(
            "danger" to Case(listOf(heat), ::hot),
            "care" to Case(listOf(warm), ::care),
            "fine" to Case(),
            "smoke" to Case(listOf(air)),
            "care for the air" to Case(listOf(careAir)),
            "care for the air and danger" to Case(listOf(heat, careAir), ::hot),
            "dangerous air" to Case(listOf(badAir)),
            "care for the air and care" to Case(listOf(warm, careAir), ::care),
            "smoke and danger" to Case(listOf(heat, air), ::hot),
            "danger tomorrow" to Case(tomorrow = ::hot),
            "danger today alone" to Case(listOf(heat), ::hot, tomorrow = { HeatLevel.BELOW }),
            "danger on both days" to Case(listOf(heat, careAir), ::hot, tomorrow = ::hot),
            "smoke and danger tomorrow" to Case(listOf(air), tomorrow = ::hot),
            "holes tomorrow" to Case(tomorrow = { if (it % 3 == 0) HeatLevel.UNKNOWN else HeatLevel.BELOW }),
            "holes" to Case(level = { if (it % 3 == 0) HeatLevel.UNKNOWN else HeatLevel.BELOW }),
            "danger with holes" to Case(listOf(heat), { if (it % 3 == 0) HeatLevel.UNKNOWN else hot(it) }),
            "inside a zone" to Case(zones = Answers.ZONES),
            "maybe inside" to
                Case(zones = Answers.ZONES, where = Whereabouts.Found(Fix.of(23.0625, 72.6255, 300.0, 0)!!)),
            "outside a zone" to
                Case(zones = Answers.ZONES, where = Whereabouts.Found(Fix.of(23.0625, 72.64, 5.0, 0)!!)),
            "old" to Case(age = 4 * 60_000L),
            "offline" to Case(isOffline = true),
            "loading" to Case(isLoading = true),
        )

    private fun hoursOfTomorrow(level: (Int) -> HeatLevel) =
        List(24) { HeatHour(midnight.plusSeconds((24 + it) * 3600L), level(it), 38.1) }

    private fun Case.at(nowStep: Int): ScreenState {
        val now = time(nowStep)
        val hours = List(24) { HeatHour(midnight.plusSeconds(it * 3600L), level(it), 38.1) }
        val conditions =
            calm.copy(
                nothingFound = warnings.isEmpty(),
                warnings = warnings,
                weather =
                    calm.weather.copy(
                        observedAt = now,
                        hours = hours,
                        tomorrow = tomorrow?.let(::hoursOfTomorrow),
                    ),
                air = calm.air.copy(observedAt = now),
            )

        fun <T> load(value: T) =
            when {
                isOffline -> Loading(failed = true)
                isLoading -> Loading()
                else -> Loading(Loaded(value, 0))
            }
        val known =
            Known(
                load(AnswerReader.city(Answers.CITY)),
                load(ZoneList(now, AnswerReader.zones(zones).zones)),
                load(conditions),
                where = where ?: here,
            )
        val report = known.copy(conditionsArea = known.weatherPlace()).reportAt(age)
        return ScreenState(report, "Ahmedabad", Access.PRECISE, isBlocked = false)
    }

    private val samples = mutableListOf<Sample>()

    /** Now at every fifth minute, and from four different hours every later moment. */
    private fun collect() {
        val nows =
            (0 until STEPS).associateWith { listOf(it) } + listOf(0, 78, 114, 170).associateWith { it until 2 * STEPS }
        compose.setContent {
            for ((name, case) in cases) {
                for ((nowStep, steps) in nows) {
                    val state = case.at(nowStep)
                    for (step in steps) {
                        val day = state.report.dayAt(time(step).takeIf { step > nowStep })
                        samples += Sample(name, step, nowStep, day, state.words(day), day.paint())
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("${samples.size}", samples.size > cases.size * STEPS * 3)
    }

    private fun check(
        what: String,
        isRight: (Sample) -> Boolean,
    ) = samples.filterNot(isRight).let { assertTrue("$what (${it.size}): ${it.firstOrNull()?.about}", it.isEmpty()) }

    @Test
    fun `the words, the colour, the ring and the picture agree`() {
        collect()
        check("danger is on red, and red is danger") {
            (it.day.severity == Severity.DANGER) == (it.paint.isOf(Mood.DANGER)) &&
                (it.day.severity == Severity.DANGER) == it.title.contains("danger", ignoreCase = true)
        }
        check("a sure or possible heat danger is the headline of its hour") {
            it.day.heat != Band.DANGER || it.day.severity == Severity.DANGER
        }
        check("care is never calm") { it.day.severity != Severity.CAUTION || it.day.mood == Mood.CAUTION }
        check("no heat warning only when all is known and nothing was found") {
            !it.title.startsWith("No heat warning") ||
                (it.day.heat == Band.BELOW && it.day.severity == null && !it.day.isHeatDay)
        }
        check("cooler only on a day with a warning, and it says so") {
            it.day.headline !is Headline.Cooler || ("Cooler" in it.title && "heat warning" in it.words.lead)
        }
        check("a danger of tomorrow is said now, and never at a later hour") {
            val isHot = it.name in setOf("danger tomorrow", "danger on both days", "smoke and danger tomorrow")
            val isSaid = "Heat danger tomorrow from noon." in it.words.spoken.replace('\u00A0', ' ')
            isSaid == (isHot && it.step == it.nowStep) && isSaid == (it.words.tomorrow != null)
        }
        check("what isn't known is never calm") {
            it.day.headline != Headline.CantCheck || (it.day.mood == Mood.UNKNOWN && "can’t check" in it.title)
        }
        check("a hole in the forecast never looks fine") {
            it.day.heat != Band.UNKNOWN || it.day.mood != Mood.CALM
        }
        check("later says later, and now says now") {
            // Without the server's time there is no later.
            val isLater = it.step > it.nowStep && it.day.at != null
            val word =
                if (it.day.isTomorrow) {
                    "Tomorrow, "
                } else if (isLater) {
                    "Later today, "
                } else {
                    "Now"
                }
            it.words.time.startsWith(word) &&
                it.day.isTomorrow == (it.step >= STEPS && cases.getValue(it.name).tomorrow != null)
        }
        check("the words of tomorrow never speak of today") {
            val said = it.title + it.words.lead
            !it.day.isTomorrow || ("oday" !in said.replace("today’s forecast", "") && "onight" !in said)
        }
        check("words can be read") { contrast(it.paint.back, it.paint.text) >= 5.3f }
        // Behind the dial it is lighter. The words stand on the darker part, except with very large letters.
        check("words can be read in the middle too") { contrast(it.paint.glow, it.paint.text) >= 4.5f }
        check("bad air is named at every moment, with its own word") {
            val word =
                when (it.day.air) {
                    null -> null
                    AirTrouble.CARE -> "with the air"
                    AirTrouble.BAD -> "bad"
                    AirTrouble.DANGEROUS -> "dangerous"
                }
            val said = it.title + " " + it.words.lead
            val isLater = it.step > it.nowStep
            word == null || ("air" in said.lowercase() && (isLater || word in said.lowercase()))
        }
        check("the glass is dirty only when the air is bad") {
            (it.day.overlay == Overlay.SMOKE) == (it.day.air != null && it.day.air != AirTrouble.CARE)
        }
        check("the air of now is never a forecast") {
            val isLater = it.step > it.nowStep && it.day.air != null
            isLater == ("We only know the air now, not later." in it.words.lead) &&
                (it.day.headline !is Headline.Warned || ("today" !in it.title && "until" !in it.title))
        }
        check("moderate air never hides what the heat does") {
            it.name !in setOf("care for the air and danger", "care for the air and care") ||
                (it.day.headline !is Headline.Warned && it.day.air == AirTrouble.CARE)
        }
        check("a later hour has no advice, and at most two short sentences") {
            val isShort = it.words.source == null && it.words.lead.count { letter -> letter == '.' } <= 2
            it.step <= it.nowStep || it.day.at == null || isShort
        }
        check("the picture is one that exists") {
            Pictures.positionAt(it.day.hour ?: 12.0).let { at -> at >= 0 && at < Pictures.COUNT }
        }
        for (name in listOf("old", "offline", "loading")) {
            check("$name never shows a danger or care") { it.name != name || it.day.severity == null }
            check("$name never looks calm") { it.name != name || it.day.mood == Mood.UNKNOWN }
        }
        check("the zone counts in all of its time") {
            val isOpen = it.name == "inside a zone" && it.step in 162 until 210 && it.nowStep in 162 until 210
            !isOpen || it.day.severity == Severity.DANGER
        }
    }

    @Test
    fun `different states never share their words`() {
        collect()
        val at = samples.filter { it.nowStep == 170 && it.step == 170 }.associate { it.name to it.title }
        val states =
            listOf(
                "danger",
                "care",
                "fine",
                "smoke",
                "care for the air",
                "dangerous air",
                "inside a zone",
                "maybe inside",
                "offline",
            )
        assertEquals("$at", states.size, states.map { at.getValue(it) }.toSet().size)
    }

    /** At any darkness between day and night. */
    private fun Paint.isOf(mood: Mood) =
        (0..100).any { step ->
            val other = mood.paint(step / 100f).back
            listOf(back.red - other.red, back.green - other.green, back.blue - other.blue).all { it in -.01f..0.01f }
        }
}
