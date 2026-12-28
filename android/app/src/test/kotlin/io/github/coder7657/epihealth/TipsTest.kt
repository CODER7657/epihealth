package io.github.coder7657.epihealth

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.Whereabouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w320dp-h640dp")
class TipsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = app.getSharedPreferences("choices", Context.MODE_PRIVATE)
    private val private = app.getSharedPreferences("tips", Context.MODE_PRIVATE)
    private val tools = DayTools(choices = Choices(settings, TipChoices(private)))
    private val tips = tools.choices.tips

    private fun state(vararg hazards: String): ScreenState {
        val calm = AnswerReader.conditions(Answers.CALM, Area(230, 726))
        val advice = AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)).warnings[0].advice
        val warnings = hazards.map { Warning(it, Severity.DANGER, "$it alert", advice) }
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
                Loading(Loaded(calm.copy(warnings = warnings, nothingFound = warnings.isEmpty()), 0)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        return ScreenState(known.copy(conditionsArea = known.weatherPlace()).reportAt(0), "A", Access.PRECISE, false)
    }

    private fun show(
        state: ScreenState,
        page: Page = Page.DETAILS,
        fontScale: Float = 1f,
    ) {
        tools.open(page)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) }
            }
        }
    }

    private fun all() = Group.entries.forEach { tips.choose(it, true) }

    private fun count(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().size

    private val noHeat = "We have no official line about heat for this choice."
    private val noAir = "We have no official line about bad air for this choice."

    @Test
    fun `heat shows heat lines only, and says where there is none`() {
        all()
        show(state("heat"), fontScale = 2f)
        for (line in listOf(Lines.L22, Lines.L23, Lines.L24, Lines.L25, Lines.L26, Lines.L27, Lines.L28)) {
            assertEquals(line.id, 1, count(line.words))
        }
        assertEquals(0, count(Lines.L32.words) + count(Lines.L33.words) + count(noAir))
        assertEquals("exercise", 1, count(noHeat))
        assertEquals("the general advice stays", 1, count("Drink water."))
    }

    @Test
    fun `bad air shows air lines only`() {
        all()
        show(state("air"))
        assertEquals(1, count(Lines.L32.words))
        assertEquals(1, count(Lines.L33.words))
        assertEquals(0, count(Lines.L22.words) + count(Lines.L28.words) + count(noHeat))
        assertEquals("outdoors, older, exercise", 3, count(noAir))
    }

    @Test
    fun `heat and air together show both`() {
        tips.choose(Group.PREGNANT, true)
        show(state("heat", "air"))
        assertEquals(1, count(Lines.L28.words))
        assertEquals(1, count(Lines.L32.words))
        assertEquals("only the chosen", 0, count(Lines.L22.words) + count(Lines.L33.words))
    }

    @Test
    fun `without heat or bad air there are no tips`() {
        all()
        show(state())
        compose.onAllNodesWithTag("tips-for-you").assertCountEquals(0)
    }

    @Test
    fun `without a choice there are no tips, and all are off at first`() {
        assertTrue(tips.chosen.isEmpty())
        show(state("heat", "air"))
        compose.onAllNodesWithTag("tips-for-you").assertCountEquals(0)
        compose.onNodeWithText("Tips for you").performScrollTo().performClick()
        compose.onNodeWithText("never sent and never synced", substring = true).assertExists()
        for (name in listOf("I work outdoors", "I care for a small child", "I’m pregnant")) {
            compose.onNodeWithText(name).performScrollTo().assertIsOff()
        }
        compose
            .onNodeWithText("I’m 60 or older")
            .performScrollTo()
            .performClick()
            .assertIsOn()
        compose
            .onNodeWithText("I like to exercise outside")
            .performScrollTo()
            .performClick()
            .assertIsOn()
        assertEquals(setOf("OLDER", "EXERCISE"), private.all.keys)
        assertTrue("never beside the settings", settings.all.isEmpty())
    }

    @Test
    fun `choices are there after a restart, and are in no backup`() {
        tips.choose(Group.OLDER, true)
        tips.choose(Group.OUTDOORS, true)
        tips.choose(Group.OUTDOORS, false)
        assertEquals(setOf(Group.OLDER), TipChoices(private).chosen)
        assertEquals(setOf("OLDER"), private.all.keys)
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test
    fun `delete my choices clears them, also when they are all that is saved`() {
        tips.choose(Group.PREGNANT, true)
        show(state("heat"), Page.SETTINGS)
        compose.onNodeWithText("Delete my choices").performScrollTo().performClick()
        compose
            .onAllNodesWithText("Delete")
            .onLast()
            .performScrollTo()
            .performClick()
        assertTrue(tips.chosen.isEmpty())
        assertTrue(private.all.isEmpty())
        compose
            .onAllNodesWithText("Tips for you")
            .onFirst()
            .performScrollTo()
            .performClick()
        compose.onNodeWithText("I’m pregnant").performScrollTo().assertIsOff()
    }
}
