package io.github.coder7657.epihealth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
            EpiHealthTheme { EpiHealthScreen(ScreenState(report, "Ahmedabad", access, isBlocked), actions) }
        }
    }

    /** The large words are one piece for a screen reader, with one description. */
    private fun says(text: String) = hasText(text, substring = true) or hasContentDescription(text, substring = true)

    private fun scrollTo(text: String) = compose.onNodeWithTag("list").performScrollToNode(says(text))

    /** The large words at the top can hold the same text once more. */
    private fun sees(text: String) {
        val list = compose.onNodeWithTag("list")
        val isBelow = says(text) and !hasTestTag("status") and !hasTestTag("small status")
        if (compose.onAllNodes(isBelow).fetchSemanticsNodes().isEmpty()) {
            runCatching { list.performScrollToNode(isBelow) }.onFailure { scrollTo(text) }
        }
        compose.onAllNodes(says(text)).onFirst().assertExists()
    }

    @Test
    fun `inside a danger zone`() {
        show(known().reportAt(0))
        compose.onNodeWithTag("status").assertIsDisplayed().assert(says("Danger here"))
        sees("Location accuracy: about 10 m")
        sees("Hot market")
        sees("Danger: Heat")
        sees("Dr Test")
        sees("Weather and air in your area")
        sees("41.2 °C")
        sees("120, ")
        sees("not an official CPCB reading")
        sees("Health experts have not reviewed this advice")
    }

    @Test
    fun `the status is read aloud when it changes, and is one piece`() {
        show(known().reportAt(0))
        compose
            .onNodeWithTag("status")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assert(says("Now. Danger here. Heat. Hot market. Drink water. Advice from Health Ministry."))
            .assert(!says("Location accuracy")) // it changes every few seconds
    }

    @Test
    fun `maybe inside`() {
        show(known(lon = 72.6255, accuracy = 40.0).reportAt(0))
        sees("You may be in a danger zone")
        sees("because your location is not exact")
    }

    @Test
    fun `outside shows the distance, rounded down`() {
        show(known(conditions = Answers.CALM, lon = 72.6400).reportAt(0))
        sees("No warnings right now")
        sees("Other open zones")
        sees("You are outside, about 1.5 km from its edge.") // 1536 m
    }

    @Test
    fun `without permission it never looks safe`() {
        show(
            known(zones = Answers.NO_ZONES, conditions = Answers.CALM, where = Whereabouts.NotAllowed).reportAt(0),
            Access.NONE,
        )
        sees("We can't check everything right now")
        sees("The app is not allowed to use your location.")
        sees("Weather and air in the middle of")
        compose.onAllNodes(says("No warnings")).assertCountEquals(0)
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
        show(known(where = Whereabouts.NotAllowed).reportAt(0), Access.NONE)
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
        val old = known().reportAt(4 * 60_000L)
        var isAsking by mutableStateOf(false)
        compose.setContent {
            EpiHealthTheme { EpiHealthScreen(ScreenState(old, "Ahmedabad", Access.PRECISE, false, isAsking), actions) }
        }
        scrollTo("Try again")
        compose.onNodeWithText("Try again").performClick()
        assertEquals(listOf("again"), used)
        isAsking = true
        compose.onNodeWithText("Trying", substring = true).assertIsNotEnabled().performClick()
        assertEquals(listOf("again"), used)
    }

    @Test
    fun `the right button for each kind of access`() {
        listOf(
            Triple(Access.NONE, false, "Use my location" to "ask"),
            Triple(Access.NONE, true, "Open app settings" to "app"),
            Triple(Access.APPROXIMATE, false, "Allow precise location" to "ask"),
            Triple(Access.APPROXIMATE, true, "Open app settings" to "app"),
        ).let { cases ->
            val case = androidx.compose.runtime.mutableIntStateOf(0)
            compose.setContent {
                val (access, isBlocked) = cases[case.intValue]
                EpiHealthTheme {
                    EpiHealthScreen(
                        ScreenState(known().reportAt(0), "Ahmedabad", access, isBlocked),
                        actions,
                    )
                }
            }
            cases.forEachIndexed { index, (_, _, wanted) ->
                case.intValue = index
                compose.waitForIdle()
                scrollTo(wanted.first)
                compose.onNodeWithText(wanted.first).assertHeightIsAtLeast(48.dp).performClick()
                assertEquals(wanted.second, used.last())
            }
            assertEquals(cases.size, used.size)
        }
    }

    @Test
    fun `location off opens the phone's settings`() {
        show(known(where = Whereabouts.SwitchedOff).reportAt(0))
        scrollTo("Open location settings")
        compose.onNodeWithText("Open location settings").performClick()
        assertEquals(listOf("location"), used)
    }

    @Test
    fun `advice opens its official page only when tapped`() {
        show(known(conditions = Answers.CALM).reportAt(0))
        compose.onNodeWithTag("list").performScrollToNode(hasText("Advice from", substring = true) and hasClickAction())
        assertTrue(used.isEmpty())
        compose.onNodeWithText("Advice from", substring = true).performClick()
        assertEquals(listOf("https://example.org/a"), used)
    }

    @Test
    fun `advice without a source is not shown`() {
        val zones = Answers.ZONES.replace("https://example.org/a", "javascript:alert(1)")
        show(known(zones = zones, conditions = Answers.CALM).reportAt(0))
        sees("No advice is shown, because its official source is missing.")
        compose.onAllNodesWithText("Drink water.").assertCountEquals(0)
    }

    @Test
    fun `HTML and an unknown hazard are plain text`() {
        val title = "<b>Hot</b><img src=x onerror=alert(1)>"
        val zones = Answers.ZONES.replace("Hot market", title).replace("\"heat\"", "\"flood\"")
        show(known(zones = zones).reportAt(0))
        sees(title)
        sees("flood")
    }

    @Test
    fun `very large text, a small screen, right to left and long words still fit`() {
        val long = "x".repeat(300)
        val zones =
            Answers.ZONES
                .replace(
                    "Hot market",
                    long,
                ).replace("Dr Test", "\u0627\u0644\u062F\u0643\u062A\u0648\u0631")
        show(known(zones = zones).reportAt(0), Access.NONE, fontScale = 2f, direction = LayoutDirection.Rtl)
        sees("Danger here")
        scrollTo("Use my location")
        compose.onNodeWithText("Use my location").performClick()
        assertEquals(listOf("ask"), used)
        sees("x".repeat(200) + "\u2026")
        sees("Health experts have not reviewed")
    }

    @Test(timeout = 60_000)
    fun `five hundred zones with the same id`() {
        val many = List(500) { Answers.ZONE.replace("Hot market", "Zone number $it.") }.joinToString(",")
        show(known(zones = Answers.ZONES.replace(Answers.ZONE, many)).reportAt(0))
        sees("Zone number 499.")
    }

    @Test
    fun `a danger that arrives while reading far down is still seen and read aloud`() {
        val many =
            List(
                60,
            ) {
                Answers.ZONE
                    .replace(
                        "Hot market",
                        "Zone number $it.",
                    ).replace("72.5,", "72.4,")
                    .replace("72.625", "72.41")
            }
        val zones = Answers.ZONES.replace(Answers.ZONE, many.joinToString(","))
        val report = mutableStateOf(known(zones, Answers.CALM, lon = 72.6400).reportAt(0))
        compose.setContent {
            EpiHealthTheme {
                EpiHealthScreen(
                    ScreenState(report.value, "Ahmedabad", Access.PRECISE, false),
                    actions,
                )
            }
        }
        compose.onNodeWithTag("small status").assertDoesNotExist()
        scrollTo("Zone number 50.")
        val small = compose.onNodeWithTag("small status")
        small.assertIsDisplayed().assert(hasText("No warnings right now"))
        report.value = known(zones, lon = 72.6400).reportAt(0)
        scrollTo("Zone number 50.")
        small
            .assert(
                hasText("Take care, hot today"),
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        small.performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("status").assertIsDisplayed()
        small.assertDoesNotExist()
    }

    @Test
    fun `an older warning says that it is older`() {
        val now = AnswerReader.conditions(Answers.CALM, Area(230, 726))
        val before = Loaded(AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)), 0)
        val kept = now.copy(nothingFound = false, weather = now.weather.copy(complete = false)).keeping(before, 1)
        show(known(Answers.NO_ZONES).copy(lastConditions = Loading(Loaded(kept, 0))).reportAt(1))
        sees("Hot day")
        sees("this may be over")
    }

    @Test
    fun `a zone from an earlier list says so`() {
        val before = AnswerReader.zones(Answers.ZONES)
        val kept = AnswerReader.zones(Answers.ZONES.replace("\"danger\"", "\"extreme\"")).keeping(before)
        show(known().copy(zones = Loading(Loaded(kept, 0))).reportAt(0))
        sees("Hot market")
        sees("From an earlier list.")
        sees("Not every danger zone could be read.")
    }

    @Test
    fun `offline after a restart, it says that earlier zones are gone`() {
        show(Known(Loading(failed = true), Loading(failed = true), where = known().where).reportAt(0))
        sees("We can't check everything right now")
        sees("doesn't keep zones that you saw before it was closed")
    }

    @Test
    fun `after a no that Android remembers, asking again is still possible`() {
        show(known(where = Whereabouts.NotAllowed).reportAt(0), Access.NONE, isBlocked = true)
        scrollTo("Ask me again")
        compose.onNodeWithText("Ask me again").performClick()
        assertEquals(listOf("ask"), used)
    }

    private fun showsPlainEnglish() {
        compose.setContent {
            assertEquals(LayoutDirection.Ltr, inTextDirection())
            EpiHealthTheme {
                EpiHealthScreen(
                    ScreenState(known().reportAt(0), "Ahmedabad", Access.PRECISE, false),
                    actions,
                )
            }
        }
        sees("Location accuracy: about 10 m")
        sees("41.2 °C")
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
    fun `on a wide screen the drawing stays next to the words and the details`() {
        show(known().reportAt(0))
        compose.onNodeWithTag("status").assertIsDisplayed()
        sees("Health experts have not reviewed")
        compose.onNodeWithTag("small status").assertIsDisplayed().assert(hasText("Danger here"))
        compose.onNodeWithTag("dial").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h480dp")
    fun `the words and the button always fit, and the drawing goes below them when it must`() {
        show(known(where = Whereabouts.SwitchedOff).reportAt(0), fontScale = 1.3f)
        compose.onNodeWithTag("status").assertIsDisplayed()
        val button = compose.onNodeWithText("Open location settings").assertIsDisplayed().getBoundsInRoot()
        assertTrue(compose.onNodeWithTag("dial").getBoundsInRoot().top >= button.bottom)
    }

    /** WCAG asks for 4.5 to 1 for normal text. */
    @Test
    fun `colours are readable at every hour`() {
        listOf(LIGHT_COLOURS, DARK_COLOURS).forEach {
            listOf(it.surface, it.background).forEach { back ->
                listOf(it.onSurface, it.onSurfaceVariant, it.primary).forEach { text ->
                    assertTrue("$text on $back", contrast(back, text) >= 4.5)
                }
            }
        }
        for (mood in Mood.entries) {
            for (step in 0..20) {
                val paint = mood.paint(step / 20f)
                assertTrue("$mood $step", contrast(paint.back, paint.text) >= 6)
            }
        }
    }
}
