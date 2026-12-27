package io.github.coder7657.epihealth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Gap
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.nightness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w320dp-h480dp")
class ScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val used = mutableListOf<String>()
    private val actions =
        Actions({ used += "ask" }, { used += "app" }, { used += "location" }, { used += it }, {
            used +=
                "again"
        })
    private val tools = DayTools()

    private fun known(
        zones: String = Answers.ZONES,
        conditions: String = Answers.CONDITIONS,
        lon: Double = 72.5625,
        accuracy: Double = 5.0,
        where: Whereabouts = Whereabouts.Found(Fix.of(23.0625, lon, accuracy, 0)!!),
    ): Known {
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(zones), 0)),
                Loading(Loaded(AnswerReader.conditions(conditions, Area(230, 726)), 0)),
                where = where,
            )
        return known.copy(conditionsArea = known.weatherPlace())
    }

    private fun show(
        report: Report,
        access: Access = Access.PRECISE,
        isBlocked: Boolean = false,
        fontScale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) = compose.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
            LocalLayoutDirection provides direction,
        ) {
            EpiHealthTheme { EpiHealthScreen(ScreenState(report, "Ahmedabad", access, isBlocked), actions, tools) }
        }
    }

    /** The large words are one piece for a screen reader, with one description. */
    private fun says(text: String) = hasText(text, substring = true) or hasContentDescription(text, substring = true)

    private fun open(page: Page) {
        compose.runOnIdle { tools.open(page) }
        compose.waitForIdle()
    }

    /** On the main page and the one behind the button everything is there at once. The sources are a long list. */
    private fun sees(text: String) {
        if (tools.page == Page.SOURCES) compose.onNodeWithTag("sources").performScrollToNode(says(text))
        compose.onAllNodes(says(text)).onFirst().assertExists()
    }

    @Test
    fun `inside a danger zone`() {
        show(known().reportAt(0))
        compose.onNodeWithTag("status").assertIsDisplayed().assert(says("Danger here"))
        compose.onNodeWithText("What to do").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("details").assertExists()
        sees("Danger here")
        sees("Drink water.")
        compose.onNodeWithText("41.2\u00B0").assertExists()
        compose.onNodeWithText("92").assertExists()
        compose.onNodeWithText("Sources and safety").performScrollTo().performClick()
        compose.waitForIdle()
        sees("Danger. Heat. Hot market")
        sees("Dr Test")
        sees("Location accuracy: about 10 m")
        sees("not an official CPCB reading")
        sees("Health experts have not reviewed this advice")
    }

    @Test
    fun `the status is read aloud when it changes, and is one piece`() {
        show(known().reportAt(0))
        compose
            .onNodeWithTag("status")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(says("Now. Danger here. Heat. Hot market. Drink water. Health Ministry."))
            .assert(!says("Location accuracy")) // it changes every few seconds
    }

    @Test
    fun `maybe inside`() {
        show(known(lon = 72.6255, accuracy = 40.0).reportAt(0))
        sees("You may be in a danger zone")
        open(Page.SOURCES)
        sees("because your location is not exact")
    }

    @Test
    fun `outside shows the distance, rounded down`() {
        show(known(conditions = Answers.CALM, lon = 72.6400).reportAt(0))
        sees("No heat warning today")
        open(Page.SOURCES)
        sees("Other open zones")
        sees("You are outside, about 1.5 km from its edge.") // 1536 m
    }

    @Test
    fun `without permission it never looks safe`() {
        show(
            known(zones = Answers.NO_ZONES, conditions = Answers.CALM, where = Whereabouts.NotAllowed).reportAt(0),
            Access.NONE,
        )
        sees("We can’t check")
        sees("The app is not allowed to use your location.")
        compose.onAllNodes(says("No heat warning")).assertCountEquals(0)
    }

    @Test
    fun `every gap has its own words`() {
        assertEquals(
            Gap.entries.size,
            Gap.entries
                .map { it.words() }
                .toSet()
                .size,
        )
    }

    @Test
    fun `says what happens to the location next to the button that asks for it`() {
        show(known(Answers.NO_ZONES, Answers.CALM, where = Whereabouts.NotAllowed).reportAt(0), Access.NONE)
        val order =
            listOf("Use my location", "Your exact location stays on this phone").map {
                compose
                    .onAllNodesWithText(it, substring = true)
                    .onFirst()
                    .fetchSemanticsNode()
                    .positionInRoot.y
            }
        assertTrue("$order", order[1] - order[0] in 1f..100f)
    }

    @Test
    fun `try again asks once, and rests while it is trying`() {
        val old = known(Answers.NO_ZONES, Answers.CALM).reportAt(4 * 60_000L)
        var isAsking by mutableStateOf(false)
        compose.setContent {
            EpiHealthTheme { EpiHealthScreen(ScreenState(old, "Ahmedabad", Access.PRECISE, false, isAsking), actions) }
        }
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("again"), used)
        isAsking = true
        compose.onNodeWithText("Trying", substring = true).assertIsNotEnabled().performClick()
        assertEquals(listOf("again"), used)
    }

    @Test
    fun `the right button for each kind of access`() {
        val cases =
            listOf(
                Triple(Access.NONE, false, "Use my location" to "ask"),
                Triple(Access.NONE, true, "Open app settings" to "app"),
                Triple(Access.APPROXIMATE, false, "Allow precise location" to "ask"),
                Triple(Access.APPROXIMATE, true, "Open app settings" to "app"),
            )
        val case = mutableIntStateOf(0)
        compose.setContent {
            val (access, isBlocked) = cases[case.intValue]
            val where = if (access == Access.NONE) Whereabouts.NotAllowed else known().where
            // With a warning, the one button of the main page leads to its advice.
            val report = known(Answers.NO_ZONES, Answers.CALM, where = where).reportAt(0)
            EpiHealthTheme { EpiHealthScreen(ScreenState(report, "Ahmedabad", access, isBlocked), actions, tools) }
        }
        cases.forEachIndexed { index, (access, _, wanted) ->
            case.intValue = index
            open(if (access == Access.NONE) Page.MAIN else Page.DETAILS)
            compose
                .onNodeWithText(wanted.first)
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertEquals(wanted.second, used.last())
        }
        assertEquals(cases.size, used.size)
    }

    @Test
    fun `location off opens the phone's settings`() {
        show(known(Answers.NO_ZONES, Answers.CALM, where = Whereabouts.SwitchedOff).reportAt(0))
        sees("Location is switched off on this phone.")
        compose.onNodeWithText("Open location settings").performClick()
        assertEquals(listOf("location"), used)
    }

    @Test
    fun `a short title opens the exact words, and the source only when tapped`() {
        val words = "Drink sufficient water whenever possible, even if you are not thirsty."
        show(
            known(conditions = Answers.CONDITIONS.replace("Drink water.", words), zones = Answers.NO_ZONES).reportAt(0),
        )
        open(Page.DETAILS)
        compose.onAllNodesWithText(words).assertCountEquals(0)
        compose.onNodeWithText("Drink water").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(words, substring = true).assertExists()
        assertTrue(used.isEmpty())
        compose.onNodeWithText("Open the source: Health Ministry").performClick()
        assertEquals(listOf("https://example.org/a"), used)
    }

    @Test
    fun `advice without a source is not shown`() {
        val zones = Answers.ZONES.replace("https://example.org/a", "javascript:alert(1)")
        show(known(zones = zones, conditions = Answers.CALM).reportAt(0))
        sees("No advice is shown, because its official source is missing.")
        open(Page.DETAILS)
        sees("No advice is shown, because its official source is missing.")
        compose.onAllNodesWithText("Drink water.").assertCountEquals(0)
    }

    @Test
    fun `HTML and an unknown hazard are plain text`() {
        val title = "<b>Hot</b><img src=x onerror=alert(1)>"
        val zones = Answers.ZONES.replace("Hot market", title).replace("\"heat\"", "\"flood\"")
        show(known(zones = zones).reportAt(0))
        sees("flood. $title")
        open(Page.SOURCES)
        sees("flood. $title")
    }

    @Test
    fun `very large text, a small screen, right to left and long words still fit`() {
        val long = "x".repeat(300)
        val zones =
            Answers.ZONES
                .replace("Hot market", long)
                .replace("Dr Test", "\u0627\u0644\u062F\u0643\u062A\u0648\u0631")
        show(known(zones = zones).reportAt(0), Access.APPROXIMATE, fontScale = 2f, direction = LayoutDirection.Rtl)
        sees("Danger here")
        sees("x".repeat(200) + "\u2026")
        compose
            .onNodeWithText("What to do")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Allow precise location").performScrollTo().performClick()
        assertEquals(listOf("ask"), used)
        open(Page.SOURCES)
        sees("Health experts have not reviewed")
    }

    @Test(timeout = 60_000)
    fun `five hundred zones with the same id`() {
        val many = List(500) { Answers.ZONE.replace("Hot market", "Zone number $it.") }.joinToString(",")
        show(known(zones = Answers.ZONES.replace(Answers.ZONE, many)).reportAt(0))
        open(Page.SOURCES)
        sees("Zone number 499.")
    }

    @Test
    fun `a danger that arrives behind the button is still seen and read aloud`() {
        val report = mutableStateOf(known(Answers.NO_ZONES, Answers.CALM).reportAt(0))
        compose.setContent {
            EpiHealthTheme {
                EpiHealthScreen(ScreenState(report.value, "Ahmedabad", Access.PRECISE, false), actions, tools)
            }
        }
        open(Page.DETAILS)
        compose.onNodeWithText("No heat warning today").assertIsDisplayed()
        compose.onNodeWithText("More").assertIsDisplayed()
        report.value = known(Answers.NO_ZONES).reportAt(0)
        compose
            .onNodeWithText("Take care, hot today")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("What to do").assertIsDisplayed()
    }

    @Test
    fun `an older warning says that it is older`() {
        val now = AnswerReader.conditions(Answers.CALM, Area(230, 726))
        val before = Loaded(AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)), 0)
        val kept = now.copy(nothingFound = false, weather = now.weather.copy(complete = false)).keeping(before, 1)
        show(known(Answers.NO_ZONES).copy(lastConditions = Loading(Loaded(kept, 0))).reportAt(1))
        sees("Take care, hot today")
        sees("We can’t check everything.")
        open(Page.SOURCES)
        sees("Hot day")
        sees("this may be over")
    }

    @Test
    fun `a zone from an earlier list says so`() {
        val before = AnswerReader.zones(Answers.ZONES)
        val kept = AnswerReader.zones(Answers.ZONES.replace("\"danger\"", "\"extreme\"")).keeping(before)
        show(known().copy(zones = Loading(Loaded(kept, 0))).reportAt(0))
        sees("Hot market")
        open(Page.SOURCES)
        sees("From an earlier list.")
        sees("Not every danger zone could be read.")
    }

    @Test
    fun `offline after a restart, it says that earlier zones are gone`() {
        show(Known(Loading(failed = true), Loading(failed = true), where = known().where).reportAt(0))
        sees("We can’t check the heat")
        open(Page.SOURCES)
        sees("doesn’t keep zones that you saw before it was closed")
    }

    @Test
    fun `after a no that Android remembers, asking again is still possible`() {
        show(
            known(Answers.NO_ZONES, Answers.CALM, where = Whereabouts.NotAllowed).reportAt(0),
            Access.NONE,
            isBlocked = true,
        )
        compose.onNodeWithText("Ask me again").performScrollTo().performClick()
        assertEquals(listOf("ask"), used)
    }

    @Test
    fun `the times are those of the city, on a phone in any time zone`() {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Anchorage"))
            show(known().reportAt(0))
            open(Page.SOURCES)
            sees("May 10, 2026, 5:30") // the zone ends at 12:00 UTC
            compose.onAllNodes(says("4:00")).assertCountEquals(0)
        } finally {
            TimeZone.setDefault(before)
        }
    }

    private fun showsPlainEnglish() {
        compose.setContent {
            assertEquals(LayoutDirection.Ltr, inTextDirection())
            EpiHealthTheme {
                EpiHealthScreen(
                    ScreenState(known().reportAt(0), "Ahmedabad", Access.PRECISE, false),
                    actions,
                    tools,
                )
            }
        }
        sees("41.2\u00B0 now")
        open(Page.SOURCES)
        sees("Location accuracy: about 10 m")
    }

    @Composable
    private fun inTextDirection(): LayoutDirection {
        var direction = LocalLayoutDirection.current
        InTextDirection { direction = LocalLayoutDirection.current }
        return direction
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-ldrtl")
    fun `English text on an Arabic phone keeps its digits and direction`() = showsPlainEnglish()

    @Test
    @Config(sdk = [35], qualifiers = "hi-rIN")
    fun `English text on a Hindi phone`() = showsPlainEnglish()

    @Test
    @Config(sdk = [35], qualifiers = "de-rDE")
    fun `English text on a German phone`() = showsPlainEnglish()

    @Test
    @Config(sdk = [26, 35], qualifiers = "w1000dp-h600dp")
    fun `on a wide screen the dial stands beside the words`() {
        show(known().reportAt(0))
        val words = compose.onNodeWithTag("status").assertIsDisplayed().getBoundsInRoot()
        val dial = compose.onNodeWithTag("dial").assertIsDisplayed().getBoundsInRoot()
        assertTrue("$words $dial", dial.left >= words.right)
        assertEquals("it uses the space beside its column", 1000.dp - 24.dp, dial.right)
        compose.onNodeWithText("What to do").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h480dp")
    fun `on a very small screen with larger text everything can be reached`() {
        show(known(Answers.NO_ZONES, Answers.CALM, where = Whereabouts.SwitchedOff).reportAt(0), fontScale = 1.3f)
        compose.onNodeWithTag("status").assertIsDisplayed()
        compose.onNodeWithText("Open location settings").performScrollTo().assertIsDisplayed()
    }

    /** WCAG asks for 4.5 to 1 for normal text. The page is lightest behind the dial. */
    @Test
    fun `colours are readable at every hour`() {
        for (mood in Mood.entries) {
            for (step in 0 until 24 * 12) {
                val paint = mood.paint(nightness(step / 12.0).toFloat())
                assertTrue("$mood $step", contrast(paint.back, paint.text) >= 5.3)
                // At the usual text size, words get at most three quarters of the glow.
                val behindWords = mix(paint.back, paint.glow, 0.75f)
                assertTrue("$mood $step on the glow", contrast(behindWords, paint.text) >= 4.5)
                assertTrue("$mood $step button", contrast(paint.text, paint.onText) >= 4.5)
            }
        }
    }
}
