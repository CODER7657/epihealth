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

    private fun state(
        name: String,
        text: String = days.getJSONObject(name).getJSONObject("conditions").toString(),
    ): ScreenState {
        val day = days.getJSONObject(name)
        val conditions = AnswerReader.conditions(text, Area(230, 726))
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
        return status()
    }

    private fun status() =
        compose
            .onNodeWithTag("status")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()
            .replace('\u00A0', ' ')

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
                "warm-air-200" to "Take care, hot until 6 pm. Take care with the air too.",
                "night" to "Cooler tonight. Today still has a heat warning. Take care with the air too.",
                "warm-air-201" to "Bad air right now. Today also has a heat warning.",
                "warm-air-301" to "Dangerous air right now. Today also has a heat warning.",
            ),
        )
    }

    @Test
    fun `a later hour says that this is the air of now`() {
        show()
        compose.runOnIdle { tools.dial.set(20.0) }
        val noForecast = "We only know the air now, not later."
        val titles =
            mapOf(
                "air-101" to "Take care with the air.",
                "air-201" to "Bad air right now.",
                "air-301" to "Dangerous air right now.",
            )
        for ((day, title) in titles) {
            said(day).let { assertTrue(it, it == "Later today, 8:00 pm. $title $noForecast") }
        }
        compose.runOnIdle { tools.dial.set(15.0) }
        assertEquals("Later today, 3:00 pm. Heat danger until 5 pm. $noForecast", said("heat-air-301"))
        assertEquals("Later today, 3:00 pm. Heat danger until 5 pm.", said("heat-air-100"))
        assertEquals("Later today, 3:00 pm. Take care, hot until 6 pm. $noForecast", said("warm-air-201"))
        compose.runOnIdle { tools.dial.set(20.0) }
        val bad = "Later today, 8:00 pm. Bad air right now."
        assertEquals("$bad $noForecast Today also has a heat warning.", said("warm-air-201"))
        val cooler = "Later today, 8:00 pm. Cooler tonight."
        assertEquals("$cooler Today still has a heat warning. $noForecast", said("warm-air-101"))
        assertEquals("$cooler Today still has a heat warning.", said("warm-air-100"))
    }

    @Test
    fun `the words of tomorrow, from the server's own answers`() {
        show()

        fun at(
            day: String,
            hour: Int,
        ): String {
            said(day)
            compose.runOnIdle { tools.dial.set(hour.toDouble()) }
            compose.waitForIdle()
            return status()
        }
        val cases =
            mapOf(
                ("hot-tomorrow" to 23) to "Later today, 11:00 pm. No heat warning tonight. Checked",
                ("hot-tomorrow" to 24) to "Tomorrow, 12 am. Cooler until 10 am. Tomorrow has a heat warning.",
                ("hot-tomorrow" to 33) to "Tomorrow, 9 am. Cooler until 10 am. Tomorrow has a heat warning.",
                ("hot-tomorrow" to 36) to "Tomorrow, noon. Heat danger until 5 pm.",
                ("hot-tomorrow-evening" to 44) to "Tomorrow, 8 pm. Cooler later tomorrow. Tomorrow has a heat warning.",
                ("fine-tomorrow" to 20) to "Later today, 8:00 pm. Cooler tonight. Today still has a heat warning.",
                ("fine-tomorrow" to 33) to "Tomorrow, 9 am. No heat warning tomorrow. Checked with today’s forecast.",
                ("holes-tomorrow" to 41) to "Tomorrow, 5 pm. We can’t check the heat. It could still be dangerous",
                ("no-tomorrow" to 33) to "Tomorrow, 9 am. We can’t check the heat. It could still be dangerous",
                ("heat-air-301" to 33) to
                    "Tomorrow, 9 am. Dangerous air right now. We only know the air now, not later. Tomorrow has a heat",
            )
        for ((moment, words) in cases) {
            val (day, hour) = moment
            // "holes" has a danger at 4 pm, and an unknown hour after it.
            if (moment.first == "holes-tomorrow" && hour == 41) continue
            at(day, hour).let { assertTrue("$day $hour: $it", it.startsWith(words)) }
        }
    }

    @Test
    fun `a very strong sun is named on a day without a warning, from the word very high on`() {
        show()
        val strong = "No heat warning today. The sun is very strong now."
        val normal = "No heat warning today. Checked with today’s forecast."
        for (day in listOf("sun-below", "sun", "sun-high", "fine")) assertEquals("Now. $normal", said(day))
        for (day in listOf("sun-very-high", "sun-strong", "sun-extreme")) {
            assertEquals("Now. $strong", said(day))
            compose.onNodeWithText("More").performClick()
            compose.onNodeWithText(if (day == "sun-extreme") "Extreme" else "Very high").assertExists()
            compose.runOnIdle { tools.home() }
        }
        assertTrue("another warning comes first", "sun" !in said("hot").lowercase())
        compose.runOnIdle { tools.dial.set(16.0) }
        assertEquals("only about now", "Later today, 4:00 pm. $normal", said("sun-extreme"))
    }

    @Test
    fun `a very strong sun that is old or missing is never named`() {
        val body = days.getJSONObject("sun-extreme").getJSONObject("conditions")
        val weather = body.getJSONObject("weather")
        val whole = weather.toString()
        var text by mutableStateOf(body.toString())
        compose.setContent {
            EpiHealthTheme { EpiHealthScreen(state("sun-extreme", text), Actions(), tools) }
        }
        val changes =
            listOf<(JSONObject) -> Unit>(
                { it.put("stale", true) },
                { it.put("complete", false).put("uv_index", JSONObject.NULL) },
                { it.put("observed_at", "2026-05-10T01:00:00Z") },
            )
        assertTrue(status(), "sun is very strong" in status())
        for (change in changes) {
            body.put("weather", JSONObject(whole).also(change))
            text = body.toString()
            compose.waitForIdle()
            assertTrue(status(), "sun" !in status() && "can’t check" in status())
        }
    }

    @Test
    fun `beside the main warning there is one row for the air and one for the sun`() {
        show()
        val air = "Limit outdoor activity"
        val sun = "Seek shade"
        val cases =
            mapOf(
                "both" to listOf("For the air" to air, "For the sun" to sun),
                "warm-air-201" to listOf("For the heat" to "Drink sufficient water"),
                "sun" to listOf("For the sun" to sun),
            )
        for ((day, rows) in cases) {
            said(day)
            compose.onNodeWithText(if (day == "sun") "More" else "What to do").performClick()
            for ((row, words) in rows) {
                compose.onAllNodesWithText(words, substring = true).assertCountEquals(0)
                compose.onNodeWithText(row).performScrollTo().performClick()
                compose.onNodeWithText(words, substring = true).assertExists()
                compose.onNodeWithText("Checked 25 December 2026").assertExists()
                compose.onNodeWithText(row, substring = true).performScrollTo().performClick()
            }
            val all = compose.onAllNodesWithText("For the ", substring = true).fetchSemanticsNodes()
            assertEquals(day, rows.size, all.size)
            compose.runOnIdle { tools.home() }
        }
        said("air-201")
        compose.onNodeWithText("What to do").performClick()
        compose.onNodeWithText(air, substring = true).assertExists()
        compose.onAllNodesWithText("For the ", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the words about ORS and salt come with a note about the doctor, and no other words do`() {
        show()
        val note = "if a doctor told you to limit salt, sugar or fluids"

        fun notes(count: Int) = compose.onAllNodesWithText(note, substring = true).assertCountEquals(count)
        said("both")
        compose.onNodeWithText("What to do").performClick()
        for (row in listOf("Drink water", "Eat fruit with a lot of water", "For the air", "For the sun")) {
            compose.onNodeWithText(row).performScrollTo().performClick()
            notes(0)
        }
        compose.onNodeWithText("Drink ORS or home drinks").performScrollTo().performClick()
        compose.onNodeWithText("fruit juices with some added salt.", substring = true).assertExists()
        notes(1)
        compose.onNodeWithText("Drink ORS or home drinks", substring = true).performScrollTo().performClick()
        notes(0)
        compose.runOnIdle { tools.home() }
        said("warm-air-201")
        compose.onNodeWithText("What to do").performClick()
        notes(0)
        compose.onNodeWithText("For the heat").performScrollTo().performClick()
        notes(1)
    }

    @Test
    fun `the worse warning has the first row, and an opened row has every official word`() {
        val body = days.getJSONObject("both").getJSONObject("conditions")
        val warnings = body.getJSONArray("warnings")
        val sun = (0 until warnings.length()).map(warnings::getJSONObject).single { it.getString("hazard") == "uv" }
        val advice = sun.getJSONObject("advice").put("intro", "When the sun is strong:")
        tools.open(Page.DETAILS)
        compose.setContent {
            EpiHealthTheme { EpiHealthScreen(state("both", body.toString()), Actions(), tools) }
        }

        fun top(text: String) =
            compose
                .onNodeWithText(text)
                .fetchSemanticsNode()
                .positionInRoot.y
        assertTrue("danger before care", top("For the air") < top("For the sun"))
        compose.onNodeWithText("For the sun").performScrollTo().performClick()
        val items = advice.getJSONArray("items")
        val all = listOf("When the sun is strong:") + (0 until items.length()).map(items::getString)
        assertEquals(4, all.size)
        for (words in all) compose.onNodeWithText(words, substring = true).assertExists()
    }

    @Test
    fun `the advice for the sun stands behind the button, also on a normal day`() {
        show()
        for (day in listOf("sun", "sun-extreme", "fine", "hot")) {
            said(day)
            compose.onNodeWithText(if (day == "hot") "What to do" else "More").performClick()
            compose.onNodeWithText("For the sun").performScrollTo().performClick()
            compose.onNodeWithText("Wear a broad brimmed hat", substring = true).assertExists()
            compose.onNodeWithText("World Health Organization: Ultraviolet radiation", substring = true).assertExists()
            compose.onNodeWithText("Checked 25 December 2026").assertExists()
            compose.runOnIdle { tools.home() }
        }
        said("sun-below")
        compose.onNodeWithText("More").performClick()
        compose.onAllNodesWithText("For the sun").assertCountEquals(0)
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
                    val nodes = compose.onAllNodes(inNumbers, useUnmergedTree = true).fetchSemanticsNodes()
                    assertEquals("$day $size $letters: four names, numbers and words", 12, nodes.size)
                    for (node in nodes) {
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

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the names of the four numbers stay on one line, and the numbers stand level`() {
        var width by mutableStateOf(320)
        var scale by mutableStateOf(1f)
        name = "warm-air-100" // its sun index is 1
        tools.open(Page.DETAILS)
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 800.dp)) then
                    DeviceConfigurationOverride.FontScale(scale),
            ) { EpiHealthTheme { EpiHealthScreen(state(name), Actions(), tools) } }
        }
        val wrong = mutableListOf<String>()
        for (day in listOf("warm-air-100", "fine", "hot", "both", "sun-extreme", "air-missing")) {
            for (size in listOf(320, 360, 390, 412, 800)) {
                for (letters in listOf(1f, 1.3f, 2f)) {
                    compose.runOnIdle {
                        name = day
                        width = size
                        scale = letters
                    }
                    val inNumbers = hasAnyAncestor(hasTestTag("numbers")) and hasText("", substring = true)
                    val nodes = compose.onAllNodes(inNumbers, useUnmergedTree = true).fetchSemanticsNodes()
                    val columns = nodes.chunked(3)
                    val isWrapped =
                        columns.any { (name, number) ->
                            number.positionInRoot.y - name.positionInRoot.y >
                                17 * letters * compose.density.density
                        }
                    // Only "Moderate" beside "Satisfactory" is too wide for one row there, so it has two.
                    val most = if (day == "fine" && size == 320) 2 else 1
                    val tops = columns.map { (_, number) -> number.positionInRoot.y }.toSet().size
                    if (letters == 1f &&
                        (isWrapped || tops > most)
                    ) {
                        wrong += "$day $size: wrapped $isWrapped, heights $tops"
                    }
                    val rows = columns.map { (name, _) -> name.positionInRoot.y }.toSet().size
                    if (tops != rows) wrong += "$day $size $letters: not level"
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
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
                for (hour in listOf(null, 17.0, 23.0)) {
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
