package io.github.coder7657.epihealth

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.HeatHour
import io.github.coder7657.epihealth.core.HeatLevel
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.Whereabouts
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
class GoodTimePageTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        level: HeatLevel = HeatLevel.BELOW,
        warnings: List<Warning> = emptyList(),
        scale: Float = 1f,
        latitude: Double = 23.04,
    ) {
        val midnight = Instant.parse("2026-05-09T18:30:00Z")
        val hours = List(48) { HeatHour(midnight.plusSeconds(it * 3600L), level, 30.0) }
        val area = Area(230, 726)
        val calm = AnswerReader.conditions(Answers.CALM, area)
        val conditions =
            calm.copy(
                weather = calm.weather.copy(hours = hours.take(24), tomorrow = hours.drop(24)),
                nothingFound = warnings.isEmpty(),
                warnings = warnings,
            )
        val known =
            Known(
                city = Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                zones = Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
                lastConditions = Loading(Loaded(conditions, 0)),
                conditionsArea = area,
                where = Whereabouts.Found(Fix.of(latitude, 72.56, 5.0, 0)!!),
            )
        val state = ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, false)
        val tools = DayTools()
        tools.open(Page.DETAILS)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) }
            }
        }
        compose.onNodeWithText("Good time to be outside").performScrollTo().performClick()
        compose.onNodeWithText("We only know the air now.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun bothDaysCanBeReachedWithLargeText() {
        show(scale = 2f)
        for (words in listOf("Today", "Now to midnight", "Tomorrow", "midnight to midnight")) {
            compose.onNodeWithText(words).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun goodHoursAreNeverCalledSafe() {
        show()
        compose.onNodeWithText("That doesn’t mean they are safe.", substring = true).assertExists()
    }

    @Test
    fun outsideTheCitySaysWhy() {
        show(latitude = 19.07)
        compose.onNodeWithText("We don’t cover this place yet", substring = true).assertExists()
        compose.onAllNodesWithText("We can’t say. We couldn’t check everything.").assertCountEquals(2)
    }

    @Test
    fun airCareNamesThePeopleFromTheOfficialLine() {
        show(warnings = listOf(Warning("air", Severity.CAUTION, "Air", null, airIndex = 150)))
        compose.onNodeWithText("Protect children, elderly individuals", substring = true).assertExists()
        compose.onNodeWithText("Central Pollution Control Board, India").assertHasClickAction()
        compose.onNodeWithText("Now to midnight").assertExists()
        // The air is a warning too.
        compose.onNodeWithText("We know of no warning for these hours.", substring = true).assertDoesNotExist()
        compose
            .onNodeWithText(
                "Apart from the air, we know of no warning for these hours.",
                substring = true,
            ).assertExists()
        compose.onNodeWithText("That doesn’t mean they are safe.", substring = true).assertExists()
    }

    @Test
    fun heatRulesOutBothDays() {
        show(HeatLevel.DANGER, listOf(Warning("heat", Severity.DANGER, "Heat", null)))
        compose.onAllNodesWithText("None. There’s a heat warning.").assertCountEquals(2)
    }

    @Test
    fun missingHoursAreUnknown() {
        show(HeatLevel.UNKNOWN)
        compose.onAllNodesWithText("We can’t say. We couldn’t check everything.").assertCountEquals(2)
        compose.onNodeWithText("We know of no warning", substring = true).assertDoesNotExist()
    }
}
