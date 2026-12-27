package io.github.coder7657.epihealth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.HeatHour
import io.github.coder7657.epihealth.core.HeatLevel
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.Zone
import io.github.coder7657.epihealth.core.ZoneList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.temporal.ChronoUnit

/** With more than one warning at the same time, none of them may get lost, and none may be about somewhere else. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
class EveryWarningTest {
    @get:Rule
    val compose = createComposeRule()

    private val said = mutableListOf<String>()
    private val tools = DayTools(reader = ReadAloud { said += it })
    private val calm = AnswerReader.conditions(Answers.CALM, Area(230, 726))
    private val list = AnswerReader.zones(Answers.ZONES)
    private val zone = list.zones.single()
    private val advice = zone.advice!!
    private val heat = Warning("heat", Severity.DANGER, "Heat alert", advice)
    private val air =
        Warning("air", Severity.CAUTION, "Bad air", advice.copy(items = listOf("Stay in.")), airIndex = 250)
    private val here = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!)
    private val outside = Whereabouts.Found(Fix.of(23.9, 72.5625, 5.0, 0)!!)

    private fun state(
        vararg warnings: Warning,
        zones: List<Zone> = emptyList(),
        where: Whereabouts = here,
        change: (Conditions) -> Conditions = { it },
    ): ScreenState {
        val conditions = change(calm.copy(nothingFound = warnings.isEmpty(), warnings = warnings.toList()))
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(ZoneList(list.serverNow, zones), 0)),
                Loading(Loaded(conditions, 0)),
                where = where,
            )
        val report = known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
        return ScreenState(report, "Ahmedabad", Access.PRECISE, isBlocked = false)
    }

    private var state by mutableStateOf(state())

    private fun show(first: ScreenState) {
        state = first
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
    }

    @Test
    fun `someone outside the city gets no advice about the weather of its middle`() {
        tools.open(Page.DETAILS)
        show(state(heat, air, where = outside))
        compose.onNodeWithText("Ahmedabad", substring = true).assertExists()
        for (row in listOf("For the heat", "For the air", "Drink water.")) {
            compose.onAllNodesWithText(row).assertCountEquals(0)
        }
        state = state(heat, air)
        compose.onNodeWithText("For the air").assertExists()
    }

    private val noAdvice = hasText("No advice is shown, because its official source is missing.")

    @Test
    fun `every other warning has its row, also without advice`() {
        tools.open(Page.DETAILS)
        val sun = Warning("uv", Severity.CAUTION, "Sun", null)
        val mosquito =
            zone.copy(
                id = "z2",
                title = "Lake",
                hazard = "mosquito",
                severity = Severity.CAUTION,
                advice = null,
            )
        show(state(heat, air.copy(advice = null), sun, zones = listOf(mosquito)))
        compose.onAllNodes(noAdvice).assertCountEquals(0)
        for ((index, row) in listOf("For the air", "For the sun", "Mosquito disease. Lake").withIndex()) {
            compose.onNodeWithText(row).performScrollTo().performClick()
            compose.onAllNodes(noAdvice).assertCountEquals(index + 1)
        }
        compose.onAllNodesWithText("For the heat").assertCountEquals(0)
    }

    @Test
    fun `the main warning without advice is not said twice`() {
        tools.open(Page.DETAILS)
        show(state(heat.copy(advice = null), air))
        compose.onAllNodes(noAdvice).assertCountEquals(1)
        compose.onAllNodesWithText("For the heat").assertCountEquals(0)
        compose.onNodeWithText("For the air").assertExists()
    }

    private fun counts(vararg states: ScreenState): List<Int> {
        tools.choices.chooseReadAloud(true)
        show(states.first())
        return states.map {
            state = it
            compose.waitForIdle()
            said.size
        }
    }

    @Test
    fun `it speaks again for every new hazard, also one that is not worse than the first`() {
        val lake = zone.copy(id = "z2", title = "Lake", hazard = "mosquito", severity = Severity.CAUTION)
        val counts =
            counts(
                state(heat),
                state(heat, zones = listOf(lake)),
                state(heat, zones = listOf(lake, zone)),
                state(heat, Warning("flood", Severity.CAUTION, "Flood", advice), zones = listOf(lake, zone)),
            )
        assertEquals(listOf(1, 2, 3, 4), counts)
    }

    @Test
    fun `it speaks again when one gets worse below the worst, and never when one ends`() {
        val lake = zone.copy(id = "z2", title = "Lake", hazard = "mosquito", severity = Severity.CAUTION)
        val counts =
            counts(
                state(heat, zones = listOf(lake)),
                state(heat, zones = listOf(lake.copy(severity = Severity.DANGER))),
                state(heat, zones = listOf(lake)),
                state(heat),
                state(heat, Warning("uv", Severity.CAUTION, "Sun", advice)),
                state(),
            )
        assertEquals(listOf(1, 2, 2, 2, 2, 2), counts)
    }

    @Test
    fun `at the edge of a zone it doesn't speak again and again`() {
        val inside = state(zones = listOf(zone))
        val away = state(zones = listOf(zone), where = Whereabouts.Found(Fix.of(23.2, 72.8, 5.0, 0)!!))
        assertEquals(listOf(1, 2, 2, 2, 2), counts(away, inside, away, inside, away))
    }

    @Test
    fun `a danger that no warning explains is not called mild, and the known warnings keep their rows`() {
        tools.open(Page.DETAILS)
        val warm = heat.copy(severity = Severity.CAUTION)
        show(state(warm, air) { it.copy(isUnsure = true, hidesDanger = true) })
        compose.onNodeWithText("We can\u2019t check", substring = true).assertExists()
        compose.onNodeWithText("What to do").assertDoesNotExist()
        compose.onAllNodes(noAdvice).assertCountEquals(0)
        compose.onNodeWithText("For the air").assertExists()
        compose.onNodeWithText("For the heat").performScrollTo().performClick()
        compose.onNodeWithText("Drink water.").assertExists()
    }

    @Test
    fun `a hazard that was gone for half an hour is said again`() {
        val inside = state(zones = listOf(zone))
        val away = state(zones = listOf(zone), where = Whereabouts.Found(Fix.of(23.2, 72.8, 5.0, 0)!!))
        tools.choices.chooseReadAloud(true)
        show(inside)

        fun awayFor(minutes: Long): Int {
            state = away
            compose.waitForIdle()
            ShadowSystemClock.advanceBy(Duration.ofMinutes(minutes))
            state = inside
            compose.waitForIdle()
            return said.size
        }
        assertEquals(listOf(1, 1, 2, 2), listOf(29L, 29L, 31L, 1L).map(::awayFor))
    }

    @Test
    fun `a hotter hour is a hazard of its own`() {
        val hour =
            calm.weather.observedAt!!
                .truncatedTo(ChronoUnit.HOURS)
                .plusSeconds(1800)

        fun at(level: HeatLevel) =
            state(heat, zones = listOf(zone)) {
                val hours = List(24) { n -> HeatHour(hour.plusSeconds((n - 12) * 3600L), level) }
                it.copy(weather = it.weather.copy(hours = hours))
            }
        val levels = listOf(HeatLevel.BELOW, HeatLevel.CAUTION, HeatLevel.DANGER, HeatLevel.CAUTION, HeatLevel.DANGER)
        assertEquals(listOf(1, 2, 3, 3, 3), counts(*levels.map(::at).toTypedArray()))
    }
}
