package io.github.coder7657.epihealth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.ZoneList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/** The real screen with the server's own answers, made by backend/tests/test_android_days.py. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class ServerDaysScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val tools = DayTools()
    private val days = JSONObject(File("../server-days.json").readText())
    private var name by mutableStateOf("air-100")

    private fun state(name: String): ScreenState {
        val day = days.getJSONObject(name)
        val conditions = AnswerReader.conditions(day.getJSONObject("conditions").toString(), Area(230, 726))
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(ZoneList(Instant.parse(day.getString("now")), emptyList()), 0)),
                Loading(Loaded(conditions, 0)),
                where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
            )
        val report = known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
        return ScreenState(report, "Ahmedabad", Access.PRECISE, isBlocked = false)
    }

    private fun show() = compose.setContent { EpiHealthTheme { EpiHealthScreen(state(name), Actions(), tools) } }

    private fun said(next: String): String {
        name = next
        compose.waitForIdle()
        return compose
            .onNodeWithTag("status")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()
            .replace('\u00A0', ' ')
    }

    private fun check(expected: Map<String, String>) {
        for ((day, words) in expected) said(day).let { assertTrue("$day: $it", it.startsWith("Now. $words")) }
    }

    @Test
    fun `the words for the air alone`() {
        show()
        check(
            mapOf(
                "air-100" to "No heat warning today.",
                "air-101" to "Take care with the air. Limit outdoor activity",
                "air-200" to "Take care with the air. Limit outdoor activity",
                "air-201" to "Bad air right now. Limit outdoor activity",
                "air-300" to "Bad air right now. Limit outdoor activity",
                "air-301" to "Dangerous air right now. Limit outdoor activity",
                "air-missing" to "We can’t check",
                "air-old" to "We can’t check",
            ),
        )
    }

    @Test
    fun `the words for the air beside a heat warning`() {
        show()
        val heat = "Heat danger until 5 pm."
        check(
            mapOf(
                "heat-air-100" to "$heat Drink sufficient water",
                "heat-air-101" to "$heat Take care with the air too. Drink sufficient water",
                "heat-air-200" to "$heat Take care with the air too. Drink sufficient water",
                "heat-air-201" to "$heat The air is bad too. Drink sufficient water",
                "heat-air-300" to "$heat The air is bad too. Drink sufficient water",
                "heat-air-301" to "$heat The air is dangerous too. Drink sufficient water",
                "warm-air-101" to "Take care, hot until 6 pm. Take care with the air too.",
                "warm-air-201" to "Bad air right now. Today also has a heat warning.",
                "warm-air-301" to "Dangerous air right now. Today also has a heat warning.",
            ),
        )
    }

    @Test
    fun `a later hour says that this is the air of now`() {
        show()
        compose.runOnIdle { tools.dial.set(20.0) }
        val noForecast = "This is the air now. We have no air forecast for later."
        val titles =
            mapOf(
                "air-101" to "Take care with the air.",
                "air-201" to "Bad air right now.",
                "air-301" to "Dangerous air right now.",
            )
        for ((day, title) in titles) {
            said(day).let { assertTrue(it, it.startsWith("Later today, 8:00 pm. $title $noForecast")) }
        }
        compose.runOnIdle { tools.dial.set(15.5) }
        val hot = said("heat-air-301")
        assertTrue(hot, "Heat danger until 5 pm. The air is dangerous too. $noForecast" in hot)
        assertTrue("forecast" !in said("heat-air-100"))
    }

    @Test
    fun `the advice for the sun stands behind the button, also on a normal day`() {
        show()
        for (day in listOf("sun", "sun-extreme", "fine", "hot")) {
            val words = said(day)
            assertTrue(words, "sun" !in words.lowercase())
            compose.onNodeWithText(if (day == "hot") "What to do" else "More").performClick()
            compose.onNodeWithText("Seek shade", substring = true).performScrollTo().performClick()
            compose.onNodeWithText("World Health Organization: Ultraviolet radiation", substring = true).assertExists()
            compose.onNodeWithText("Checked 25 December 2026").assertExists()
            compose.runOnIdle { tools.home() }
        }
        said("sun-below")
        compose.onNodeWithText("More").performClick()
        compose.onAllNodesWithText("Seek shade", substring = true).assertCountEquals(0)
    }

    @Test
    fun `it is read aloud again when the air gets worse, and not when it gets better`() {
        val said = mutableListOf<String>()
        val aloud = DayTools(reader = ReadAloud { said += it })
        aloud.choices.chooseReadAloud(true)
        name = "heat-air-100"
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state(name), Actions(), aloud) } }
        for (next in listOf("heat-air-101", "heat-air-201", "heat-air-300", "heat-air-301", "heat-air-201")) {
            compose.waitForIdle()
            name = next
        }
        compose.waitForIdle()
        val air = said.map { it.substringAfter("5\u00A0pm. ").substringBefore(".") }
        val expected =
            listOf(
                "Drink sufficient water whenever possible, even if you are not thirsty",
                "Take care with the air too",
                "The air is bad too",
                "The air is dangerous too",
            )
        assertEquals(expected, air)
    }

    @Test
    fun `a date is written out, and anything else stays as it came`() {
        val said = mutableMapOf<String, String>()
        compose.setContent { listOf("2026-12-05", "2026-13-41", "May 2026", "").forEach { said[it] = date(it) } }
        compose.waitForIdle()
        assertEquals("5 December 2026", said["2026-12-05"])
        for (odd in listOf("2026-13-41", "May 2026", "")) assertTrue("$said", odd in said.getValue(odd))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `no word of the four numbers is ever broken`() {
        var width by mutableStateOf(320)
        var scale by mutableStateOf(1f)
        tools.open(Page.DETAILS)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp)) then
                    DeviceConfigurationOverride.FontScale(scale),
            ) { EpiHealthTheme { EpiHealthScreen(state(name), Actions(), tools) } }
        }
        val broken = mutableListOf<String>()
        for (day in listOf("fine", "sun-extreme", "hot", "both", "air-missing")) {
            for (size in listOf(320, 360, 390, 412, 800)) {
                for (letters in listOf(1f, 1.3f, 2f)) {
                    compose.runOnIdle {
                        name = day
                        width = size
                        scale = letters
                    }
                    val inNumbers = hasAnyAncestor(hasTestTag("numbers")) and hasText("", substring = true)
                    for (node in compose.onAllNodes(inNumbers, useUnmergedTree = true).fetchSemanticsNodes()) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts))
                        val text = layouts.single()
                        val said = text.layoutInput.text.text
                        val ends = (0 until text.lineCount - 1).map { text.getLineEnd(it) }
                        if (ends.any { said[it - 1] != ' ' }) broken += "$day $size $letters: $said"
                    }
                }
            }
        }
        assertEquals(emptyList<String>(), broken)
    }

    /** Only with real letters are the measurements real. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `nothing is cut and nothing scrolls with the words for the air`() {
        val sizes =
            listOf(
                320 to 640,
                360 to 800,
                390 to 844,
                412 to 915,
                800 to 1280,
                1280 to 800,
                844 to 382,
                800 to 352,
            )
        var size by mutableStateOf(sizes[0])
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(size.first.dp, size.second.dp)),
            ) { EpiHealthTheme { EpiHealthScreen(state(name), Actions(), tools) } }
        }
        val scrolls = mutableListOf<String>()
        for (next in sizes) {
            for (day in listOf("hot", "care", "night", "air-care", "smoke", "smoke-danger", "both", "warm-air-201")) {
                compose.runOnIdle {
                    size = next
                    name = day
                    tools.dial.reset()
                }
                for (hour in listOf(null, 16.5, 23.0)) {
                    compose.runOnIdle { hour?.let(tools.dial::set) }
                    val page = compose.onNodeWithTag("page").fetchSemanticsNode()
                    val room =
                        page.config
                            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                            ?.maxValue
                            ?.invoke() ?: 0f
                    val dial = compose.onNodeWithTag("dial").getBoundsInRoot()
                    val height = (dial.bottom - dial.top).value.toInt()
                    if (room > 0f || height < 170) scrolls += "$next $day at $hour: scrolls $room, dial $height"
                }
            }
        }
        assertEquals(emptyList<String>(), scrolls)
    }
}
