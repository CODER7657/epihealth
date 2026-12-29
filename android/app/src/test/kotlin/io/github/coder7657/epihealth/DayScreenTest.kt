package io.github.coder7657.epihealth

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Advice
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
import io.github.coder7657.epihealth.core.ZoneList
import io.github.coder7657.epihealth.core.dayAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.OffsetDateTime

/** The cases of the design's own tests (day.test.mjs and break.mjs), on the real screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
class DayScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val heard = mutableListOf<String>()
    private val tools = DayTools(reader = ReadAloud { heard += it })
    private var again = 0
    private val calm = AnswerReader.conditions(Answers.CALM, Area(230, 726))
    private val drink: Advice = AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)).warnings[0].advice!!

    private val here = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!)

    private fun moment(clock: String): Instant = OffsetDateTime.parse("2026-05-10T$clock:00+05:30").toInstant()

    private fun warning(
        hazard: String,
        severity: Severity = Severity.DANGER,
    ) = Warning(hazard, severity, "$hazard alert", drink)

    /** Danger from noon to 5 pm, with an hour to take care before and after it. */
    private fun hotDay(hour: Int) =
        when (hour) {
            in 12..16 -> HeatLevel.DANGER
            11, 17 -> HeatLevel.CAUTION
            else -> HeatLevel.BELOW
        }

    private fun state(
        now: String,
        warnings: List<Warning> = listOf(warning("heat")),
        zones: String = Answers.NO_ZONES,
        where: Whereabouts = here,
        at: Long = 0,
        temperature: Double? = 38.1,
        hidesDanger: Boolean = false,
        tomorrow: ((Int) -> HeatLevel)? = null,
        level: (Int) -> HeatLevel = ::hotDay,
    ): ScreenState {
        val time = moment(now)

        fun hours(
            first: Int,
            level: (Int) -> HeatLevel,
        ) = List(24) { HeatHour(moment("00:00").plusSeconds((first + it) * 3600L), level(it), temperature) }
        val conditions =
            calm.copy(
                nothingFound = warnings.isEmpty(),
                warnings = warnings,
                isUnsure = hidesDanger,
                hidesDanger = hidesDanger,
                weather =
                    calm.weather.copy(
                        observedAt = time,
                        hours = hours(0, level),
                        tomorrow = tomorrow?.let { hours(24, it) },
                    ),
                air = calm.air.copy(observedAt = time),
            )
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(ZoneList(time, AnswerReader.zones(zones).zones), 0)),
                Loading(Loaded(conditions, 0)),
                where = where,
            )
        return ScreenState(
            known.copy(conditionsArea = known.weatherPlace()).reportAt(at),
            "Ahmedabad",
            Access.PRECISE,
            isBlocked = false,
        )
    }

    private fun show(state: ScreenState) =
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(tryAgain = { again++ }), tools) } }

    private fun said(): String {
        compose.waitForIdle()
        return compose
            .onNodeWithTag("status")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()
            .replace('\u00A0', ' ')
    }

    private fun assertSaid(start: String) = said().let { assertTrue("$it, not $start", it.startsWith(start)) }

    private fun dial() = compose.onNodeWithTag("dial")

    @Test
    fun `turn it, go back to now, and never before now`() {
        show(state("14:00"))
        assertSaid("Now. Heat danger until 5 pm. Drink water. Health Ministry.")
        dial().performTouchInput { swipeLeft(durationMillis = 400) }
        assertTrue(said(), said().matches(Regex("Later today, .* pm\\. Cooler tonight\\. Today still has a heat.*")))
        compose.onNodeWithText("Back to now").performClick()
        assertSaid("Now. Heat danger until 5 pm.")
        compose.onAllNodesWithText("Back to now").assertCountEquals(0)
        dial().performTouchInput { swipeRight() }
        assertSaid("Now. Heat danger until 5 pm.")
        assertEquals(null, tools.dial.chosen)
    }

    @Test
    fun `just after midnight a danger still says what to do`() {
        val late =
            state(
                "23:58",
                warnings = emptyList(),
                at = 180_000,
                tomorrow = { if (it == 0) HeatLevel.DANGER else HeatLevel.BELOW },
            )
        assertEquals("00:01", late.report.serverNow, moment("23:58").plusSeconds(180))
        show(late)
        assertSaid(
            "Now. Heat danger today. Drink sufficient water whenever possible, even if you are not thirsty. Health Ministry",
        )
        tools.open(Page.DETAILS)
        compose.waitForIdle()
        compose.onAllNodesWithText("No advice is shown", substring = true).assertCountEquals(0)
        compose
            .onAllNodesWithText("Health Ministry", substring = true, useUnmergedTree = true)
            .onFirst()
            .assertExists()
    }

    @Test
    fun `the point under the finger stays under it, and the words follow in every step`() {
        show(state("14:00"))
        dial().performTouchInput {
            down(center)
            moveBy(
                androidx.compose.ui.geometry
                    .Offset(-viewConfiguration.touchSlop - 1, 0f),
            )
            repeat(20) {
                moveBy(
                    androidx.compose.ui.geometry
                        .Offset(-width / 60f, 0f),
                    16,
                )
            }
        }
        compose.onAllNodesWithText("Later today", substring = true, useUnmergedTree = true).onFirst().assertExists()
        assertSaid("Now. Heat danger until 5 pm.") // silent while it moves
        dial().performTouchInput { cancel() }
        assertSaid("Later today")
        assertFalse(tools.dial.isMoving)
    }

    @Test
    fun `a vertical swipe doesn't turn`() {
        show(state("14:00"))
        dial().performTouchInput { swipe(center, center.copy(y = center.y - 300)) }
        compose.waitForIdle()
        assertEquals(null, tools.dial.chosen)
        assertEquals(0, again)
    }

    @Test
    fun `a screen reader can turn it, and hears the time`() {
        show(state("14:00"))
        val config = dial().fetchSemanticsNode().config
        assertEquals(listOf("Time of day"), config[SemanticsProperties.ContentDescription])
        assertEquals("Now, 2:00 pm", config[SemanticsProperties.StateDescription].replace('\u00A0', ' '))
        dial().performSemanticsAction(SemanticsActions.SetProgress) { turnTo -> assertTrue(turnTo(3f)) }
        assertSaid("Later today, 5:00 pm. Take care, hot until 6 pm.")
    }

    @Test
    fun `a screen reader and a key go one hour at each step, also when now is between two hours`() {
        show(state("14:55"))
        for (hour in listOf(3, 4, 5)) {
            val (value, range, steps) =
                dial().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].let {
                    Triple(it.current, it.range, it.steps)
                }
            // What TalkBack asks for when the person swipes up.
            val next = value + (range.endInclusive - range.start) / (steps + 1)
            dial().performSemanticsAction(SemanticsActions.SetProgress) { turnTo -> assertTrue(turnTo(next)) }
            assertSaid("Later today, $hour:00 pm.")
        }
        dial().performSemanticsAction(SemanticsActions.SetProgress) { turnTo -> assertTrue(turnTo(3.05f)) }
        assertSaid("Later today, 6:00 pm.") // however small the way is
        dial().performSemanticsAction(SemanticsActions.SetProgress) { turnTo -> assertFalse(turnTo(Float.NaN)) }
        assertSaid("Later today, 6:00 pm.")
        dial().requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        assertSaid("Later today, 7:00 pm.")
        dial().performKeyInput { repeat(9) { pressKey(Key.DirectionLeft) } }
        assertSaid("Now. Heat danger until 5 pm.")
    }

    @Test
    fun `a screen reader and a key go around once, and hear that it is tomorrow`() {
        show(state("14:10", tomorrow = ::hotDay))
        dial().requestFocus().performKeyInput { repeat(9) { pressKey(Key.DirectionRight) } }
        assertSaid("Later today, 11:00 pm. Cooler tonight.")
        dial().performKeyInput { pressKey(Key.DirectionRight) }
        assertSaid("Tomorrow, 12 am. Cooler until 11 am. Tomorrow has a heat warning.")
        val range = dial().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(24f, range.range.endInclusive, 0f)
        dial().performSemanticsAction(SemanticsActions.SetProgress) { turnTo -> assertTrue(turnTo(19f)) }
        assertSaid("Tomorrow, 9 am. Cooler until 11 am.")
        assertEquals(
            "Tomorrow, 9 am",
            dial()
                .fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription]
                .replace('\u00A0', ' '),
        )
        dial().performKeyInput { repeat(9) { pressKey(Key.DirectionRight) } }
        assertSaid("Tomorrow, 2 pm. Heat danger until 5 pm.") // the end of the circle
        compose.onNodeWithText("Back to now").performClick()
        assertSaid("Now. Heat danger until 5 pm.")
    }

    @Test
    fun `a swipe rests on an hour, with a tap and a sound for the hours on its way`() {
        var sounds = 0
        var time = 0L
        val clicking =
            DayTools(clicks = DialClicks({ true }, { time.also { time += 200 } }) { sounds++ })
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            EpiHealthTheme { EpiHealthScreen(state("14:10"), Actions(), clicking) }
        }
        compose.waitForIdle()
        assertEquals("silent at the start", 0, sounds)
        dial().performTouchInput { swipeLeft(durationMillis = 400) }
        compose.waitForIdle()
        val hour = clicking.dial.hour
        assertEquals(0.0, hour % 1, 0.0)
        assertEquals((hour - 14).toInt(), sounds)
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, shadowOf(view).lastHapticFeedbackPerformed())
        assertSaid("Later today, ${hour.toInt() - 12}:00 pm.")
    }

    @Test
    fun `a zone that opens in the middle of an hour is named when the dial rests on that hour`() {
        val zones = Answers.ZONES.replace("08:00:00Z", "10:20:00Z")
        assertTrue(zones != Answers.ZONES)
        show(state("14:00", emptyList(), zones) { HeatLevel.BELOW })
        compose.runOnIdle { tools.dial.set(15.0) }
        assertSaid("Later today, 3:00 pm. Danger here.")
    }

    @Test
    fun `the rest of the day fits the clock`() {
        var state by mutableStateOf(state("09:30", emptyList()) { HeatLevel.BELOW })
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        assertSaid("Now. No heat warning today. Checked with today’s forecast.")
        compose.runOnIdle { tools.dial.set(12.0) }
        assertSaid("Later today, 12:00 pm. No heat warning today. Checked with today’s forecast.")
        compose.runOnIdle { tools.dial.set(19.0) }
        assertSaid("Later today, 7:00 pm. No heat warning tonight.")
        compose.runOnIdle { tools.dial.reset() }
        state = state("11:30")
        assertSaid("Now. Take care, hot until noon.")
        state = state("23:59")
        assertSaid("Now. Cooler tonight.")
        compose.onAllNodesWithText("Now, 11:55\u00A0pm", useUnmergedTree = true).onFirst().assertExists()
    }

    @Test
    fun `bad air never hides a heat danger, and counts for the whole day`() {
        val caution = warning("air", Severity.CAUTION)
        var state by mutableStateOf(state("14:00", listOf(warning("heat"), caution)))
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        assertSaid("Now. Heat danger until 5 pm. The air is bad too.")
        state = state("09:00", listOf(warning("heat"), caution))
        assertSaid("Now. Bad air right now. Today also has a heat warning. Drink water.")
        compose.runOnIdle { tools.dial.set(20.0) }
        assertSaid("Later today, 8:00 pm. Bad air right now. We only know the air now, not later.")
        state = state("09:00", listOf(warning("air"), warning("uv", Severity.CAUTION)))
        assertSaid(
            "Later today, 8:00 pm. Dangerous air right now. We only know the air now, not later.",
        )
    }

    @Test
    fun `an hour without data can't be checked, now and later`() {
        show(state("09:00", emptyList()) { if (it == 15) HeatLevel.UNKNOWN else HeatLevel.BELOW })
        compose.runOnIdle { tools.dial.set(15.0) }
        assertSaid(
            "Later today, 3:00 pm. We can’t check the heat. It could still be dangerous outside. We have no heat data",
        )
    }

    @Test
    fun `old data is fog, and wiping the glass tries again`() {
        show(state("09:00", emptyList(), at = 4 * 60_000L) { HeatLevel.BELOW })
        assertSaid("Now. We can’t check the heat. It could still be dangerous outside. Wipe the glass to try again.")
        compose.onNodeWithText("Try again").assertIsDisplayed()
        dial().performTouchInput {
            swipeRight(durationMillis = 300)
            swipeLeft(durationMillis = 300)
        }
        compose.waitForIdle()
        assertTrue(again >= 1)
        assertEquals("fog has no hours to turn to", null, tools.dial.chosen)
        assertSaid("Now. We can’t check the heat.")
    }

    @Test
    fun `a day that changes under the finger never breaks`() {
        val days =
            listOf(
                state("14:00"),
                state("07:00", emptyList()) { HeatLevel.UNKNOWN },
                state("09:30", emptyList()) { HeatLevel.BELOW },
                state("23:00"),
                state("11:00", listOf(warning("air"))),
                state("14:00", where = Whereabouts.NotAsked),
                state("14:00", where = Whereabouts.SwitchedOff),
                state("09:00", emptyList(), Answers.ZONES),
            )
        var state by mutableStateOf(days[0])
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        repeat(40) {
            dial().performTouchInput { swipeLeft(durationMillis = 60) }
            state = days[it % days.size]
            dial().performTouchInput { swipeRight(centerX, right, 60) }
        }
        state = days[3]
        compose.runOnIdle { tools.dial.reset() }
        assertSaid("Now. Cooler tonight.")
        state = days[0]
        assertSaid("Now. Heat danger until 5 pm.")
    }

    @Test
    fun `the person stands in the shade in a heat danger, and at home when only the air is bad`() {
        fun spot(state: ScreenState) =
            state.report
                .dayAt()
                .scene()
                .spot
        val air = warning("air")
        assertEquals(Spot.SHADE, spot(state("14:00", listOf(warning("heat"), air))))
        assertEquals(Spot.HOME, spot(state("14:00", listOf(air)) { HeatLevel.BELOW }))
        assertEquals(Spot.OUTSIDE, spot(state("09:30", emptyList()) { HeatLevel.BELOW }))
        assertEquals(Spot.HOME, spot(state("22:00")))
        val moderate = warning("air", Severity.CAUTION).copy(airIndex = 150)
        assertEquals(
            "beside heat it changes nothing",
            Spot.OUTSIDE,
            spot(state("19:00", listOf(warning("heat"), moderate))),
        )
        assertEquals(Spot.HOME, spot(state("14:00", listOf(moderate)) { HeatLevel.BELOW }))
    }

    @Test
    fun `while it checks there is no dial, no line and no button`() {
        show(ScreenState(Known(where = here).reportAt(0), null, Access.PRECISE, false))
        assertSaid("Now. Checking the heat")
        compose.onAllNodesWithTag("dial").assertCountEquals(0)
        compose.onAllNodesWithTag("line").assertCountEquals(0)
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun `without the time the picture shows noon, not midnight`() {
        val failed = Known(Loading(failed = true), Loading(failed = true), Loading(failed = true), where = here)
        show(ScreenState(failed.reportAt(0), null, Access.PRECISE, false))
        assertSaid("Now. We can’t check the heat.")
        assertEquals(12.0, tools.dial.hour, 0.0)
    }

    @Test
    fun `the page behind the button is about now, whatever hour the dial shows`() {
        show(state("14:00"))
        compose.runOnIdle {
            tools.dial.set(20.0)
            tools.open(Page.DETAILS)
        }
        compose.waitForIdle()
        compose.onNodeWithText("Heat danger until 5\u00A0pm").assertExists()
    }

    @Test
    fun `the welcome looks the same at any hour`() {
        show(state("23:00", emptyList(), where = Whereabouts.NotAsked) { HeatLevel.BELOW })
        assertSaid("Welcome. Is it safe outside?")
        assertEquals(12.0, tools.dial.hour, 0.0)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w800dp-h352dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `in a heat danger the button fits on a phone on its side`() {
        show(state("14:00"))
        compose.onNodeWithText("What to do").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val page = compose.onNodeWithTag("page").fetchSemanticsNode()
        assertEquals(0f, page.config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
    }

    @Test
    fun `back goes from the sources to the details, and then to the hour that was chosen`() {
        lateinit var phone: OnBackPressedDispatcher
        compose.setContent {
            phone = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            EpiHealthTheme { EpiHealthScreen(state("14:00"), Actions(), tools) }
        }
        compose.runOnIdle { tools.dial.set(19.0) }
        compose.runOnIdle { listOf(Page.DETAILS, Page.SETTINGS, Page.SOURCES).forEach(tools::open) }
        for (to in listOf(Page.SETTINGS, Page.DETAILS, Page.MAIN)) {
            compose.waitForIdle()
            compose.runOnIdle { phone.onBackPressed() }
            compose.waitForIdle()
            assertEquals(to, tools.page)
        }
        assertSaid("Later today, 7:00 pm. Cooler tonight.")
        compose.runOnIdle { assertFalse("then Android closes the app", phone.hasEnabledCallbacks()) }
    }

    private fun line() =
        compose
            .onNodeWithTag("line")
            .onChildren()
            .fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text] }
            .map { it.text.replace('\u00A0', ' ') }

    @Test
    fun `one line tells the heat and the air, and later only the heat of that hour`() {
        var state by mutableStateOf(state("14:00"))
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        assertEquals(listOf("38.2\u00B0 now", "Air satisfactory"), line())
        compose.runOnIdle { tools.dial.set(19.0) }
        assertEquals(listOf("38.1\u00B0 at 7:00 pm"), line())
        state = state("14:00", temperature = null)
        assertEquals("a missing number is said", listOf("Heat not known"), line())
    }

    @Test
    fun `the hint about turning goes after the first turn, and nothing moves`() {
        show(state("14:00"))
        val before = dial().getBoundsInRoot()
        compose.onNodeWithText("Turn the dial to see later").assertIsDisplayed()
        dial().performTouchInput { swipeLeft(durationMillis = 400) }
        compose.waitForIdle()
        compose.onAllNodesWithText("Turn the dial to see later").assertCountEquals(0)
        assertEquals(before, dial().getBoundsInRoot())
    }

    @Test
    fun `a danger for tomorrow that is new after a refresh is spoken, once`() {
        fun calm(hour: Int) = if (hour < 0) HeatLevel.DANGER else HeatLevel.BELOW

        fun fine(now: String) = state(now, warnings = emptyList(), tomorrow = ::calm, level = ::calm)

        fun hot(now: String) = state(now, warnings = emptyList(), tomorrow = ::hotDay, level = ::calm)
        tools.choices.chooseReadAloud(true)
        var next by mutableStateOf(fine("08:00"))
        compose.setContent { EpiHealthTheme { EpiHealthScreen(next, Actions(), tools) } }
        compose.waitForIdle()
        assertEquals("$heard", 1, heard.size)
        for (answer in listOf(hot("08:10"), hot("08:20"), fine("08:30"), hot("08:40"))) {
            next = answer
            compose.waitForIdle()
        }
        assertEquals("$heard", 2, heard.size)
        assertTrue(heard[1], heard[1].endsWith(" Heat danger tomorrow from noon."))
    }

    @Test
    fun `a heat danger of tomorrow stands on the first page, and nothing moves`() {
        // The dial doesn't reach it yet.
        show(state("08:00", tomorrow = ::hotDay))
        compose.onNodeWithTag("tomorrow").assertIsDisplayed()
        compose.onNodeWithText("Heat danger tomorrow from noon").assertIsDisplayed()
        assertTrue(said(), said().endsWith(" Heat danger tomorrow from noon."))
        compose.onAllNodesWithText("Turn the dial to see later").assertCountEquals(0)
        val before = dial().getBoundsInRoot()
        dial().performTouchInput { swipeLeft(durationMillis = 400) }
        assertFalse("later it is about the hour of the dial", "danger tomorrow" in said())
        compose.onAllNodesWithText("Heat danger tomorrow from noon").assertCountEquals(0)
        assertEquals(before, dial().getBoundsInRoot())
        compose.onNodeWithText("Back to now").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Heat danger tomorrow from noon").assertIsDisplayed()
    }

    @Test
    fun `the danger of tomorrow is said on every kind of day, and only when there is one`() {
        fun calm(
            @Suppress("UNUSED_PARAMETER") hour: Int,
        ) = HeatLevel.BELOW

        fun hole(hour: Int) = if (hour == 3) HeatLevel.UNKNOWN else hotDay(hour)
        val from = "Heat danger tomorrow from noon"
        val expected =
            listOf(
                state("14:00", emptyList(), tomorrow = ::hotDay, level = ::calm) to from,
                state("14:00", listOf(warning("air")), tomorrow = ::hotDay, level = ::calm) to from,
                state("14:00", zones = Answers.ZONES, tomorrow = ::hotDay) to from,
                state("23:55", tomorrow = ::hotDay) to from,
                state("14:00", tomorrow = ::hole) to "Heat danger tomorrow",
                // The zones are old and today isn't known, but the danger still stands.
                state("08:00", emptyList(), at = 4 * 60_000, tomorrow = ::hotDay) { HeatLevel.UNKNOWN } to
                    "Heat danger tomorrow",
                state("14:00", tomorrow = ::calm) to null,
                state("14:00") to null,
            )
        var state by mutableStateOf(expected[0].first)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
        for ((index, case) in expected.withIndex()) {
            state = case.first
            compose.waitForIdle()
            val nodes = compose.onAllNodesWithTag("tomorrow").fetchSemanticsNodes()
            val shown = nodes.map { it.config[SemanticsProperties.Text].single().text }
            assertEquals("$index", listOfNotNull(case.second), shown)
            assertEquals("$index", case.second != null, "Heat danger tomorrow" in said())
        }
    }

    @Test
    fun `one button, and it follows the moment`() {
        show(state("14:00"))
        compose.onNodeWithText("What to do").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("details").assertExists()
        compose.runOnIdle { tools.open(Page.MAIN) }
        compose.runOnIdle { tools.dial.set(18.0) }
        compose.onNodeWithText("Back to now").assertIsDisplayed()
        compose.onAllNodesWithText("What to do").assertCountEquals(0)
    }

    /** Every size that the design names, and phones on their side without their bars. Only with real letters are the measurements real. */
    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `no scrolling, nothing cut, and the dial never moves`() {
        val sizes =
            listOf(
                320 to 640,
                360 to 800,
                390 to 844,
                412 to 915,
                800 to 1280,
                1280 to 800,
                800 to 352,
                844 to 382,
            )
        var size by mutableStateOf(sizes[0])
        // Dangerous from 11 am on, which is longer than noon.
        val state =
            state("08:00", listOf(warning("heat"), warning("air", Severity.CAUTION)), tomorrow = {
                hotDay(it + 1)
            })
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(size.first.dp, size.second.dp))) {
                EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) }
            }
        }
        for (next in sizes) {
            size = next
            compose.runOnIdle { tools.dial.reset() }
            val dial = dial().getBoundsInRoot()
            assertTrue("$next $dial", dial.height >= 170.dp)
            val line = compose.onNodeWithTag("tomorrow").assertIsDisplayed().getBoundsInRoot()
            val more = compose.onNodeWithText("What to do").assertIsDisplayed().getBoundsInRoot()
            assertTrue("$next: $line $more", line.bottom <= more.top && line.height < 45.dp)
            val still = compose.onNodeWithTag("page").fetchSemanticsNode()
            assertEquals("$next", 0f, still.config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
            for (hour in 9..32) {
                compose.runOnIdle { tools.dial.set(hour.toDouble()) }
                val page = compose.onNodeWithTag("page").fetchSemanticsNode()
                assertEquals(
                    "$next at $hour scrolls",
                    0f,
                    page.config[SemanticsProperties.VerticalScrollAxisRange].maxValue(),
                )
                assertEquals("$next at $hour", dial, dial().getBoundsInRoot())
                val button = compose.onNodeWithText("Back to now").assertIsDisplayed().getBoundsInRoot()
                val words = compose.onNodeWithTag("status").assertIsDisplayed().getBoundsInRoot()
                assertTrue("$next at $hour: $words $dial", words.bottom <= dial.top || words.right <= dial.left)
                assertTrue("$next at $hour: $button $dial", button.top >= dial.bottom || button.right <= dial.left)
            }
        }
    }

    private fun cantCheck(
        where: Whereabouts,
        access: Access,
        isBlocked: Boolean = false,
    ) = state("14:00", emptyList(), where = where, level = {
        HeatLevel.BELOW
    }).let { ScreenState(it.report, it.cityName, access, isBlocked) }

    private val cantChecks =
        mapOf(
            "old" to state("14:00", emptyList(), at = 4 * 60_000, level = { HeatLevel.BELOW }),
            "offline" to
                ScreenState(
                    Known(
                        Loading(failed = true),
                        Loading(failed = true),
                        Loading(failed = true),
                        where = here,
                    ).reportAt(0),
                    null,
                    Access.PRECISE,
                    isBlocked = false,
                ),
            "switched off" to cantCheck(Whereabouts.SwitchedOff, Access.PRECISE),
            "not found" to cantCheck(Whereabouts.NotFound, Access.PRECISE),
            "not allowed" to cantCheck(Whereabouts.NotAllowed, Access.NONE),
            "blocked" to cantCheck(Whereabouts.NotAllowed, Access.NONE, isBlocked = true),
            "a hidden danger" to
                state("10:00", listOf(warning("heat", Severity.CAUTION)), hidesDanger = true) { HeatLevel.CAUTION },
            "a hidden danger, and a hot hour later" to
                state("10:00", listOf(warning("heat", Severity.CAUTION)), hidesDanger = true),
            "an hour that isn't known" to
                state("10:00", emptyList()) { if (it == 10) HeatLevel.UNKNOWN else HeatLevel.BELOW },
        )

    @Test
    fun `when it can't check, the sun advice, the sources and the settings can still be reached`() {
        var name by mutableStateOf("old")
        compose.setContent {
            EpiHealthTheme { EpiHealthScreen(cantChecks.getValue(name), Actions(tryAgain = { again++ }), tools) }
        }
        for (next in cantChecks.keys) {
            name = next
            assertSaid("Now. We can\u2019t check")
            compose.onNodeWithText("More").performScrollTo().performClick()
            compose.onNodeWithTag("details").assertExists()
            compose.onNodeWithText("Settings").performScrollTo().performClick()
            compose.onNodeWithTag("settings").assertExists()
            compose.runOnIdle { tools.home() }
        }
        assertEquals("the first button is still the other one", 0, again)
    }

    /** Only with real letters are the measurements real. */
    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `both buttons fit on a small phone when it can't check`() {
        val sizes = listOf(320 to 640, 360 to 800, 412 to 915, 800 to 1280, 1280 to 800, 800 to 352)
        var size by mutableStateOf(sizes[0])
        var name by mutableStateOf("old")
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(size.first.dp, size.second.dp))) {
                EpiHealthTheme { EpiHealthScreen(cantChecks.getValue(name), Actions(), tools) }
            }
        }
        val tooHigh = mutableListOf<String>()
        for (next in sizes) {
            for (case in cantChecks.keys) {
                size = next
                name = case
                compose.waitForIdle()
                val page = compose.onNodeWithTag("page").fetchSemanticsNode()
                val hidden = page.config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
                if (hidden > 0) tooHigh += "$next $case ${hidden / compose.density.density}"
            }
        }
        assertEquals(emptyList<String>(), tooHigh)
    }
}
