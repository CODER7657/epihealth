package io.github.coder7657.epihealth

import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.ValueAnimator
import android.app.Application
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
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
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.ZoneList
import io.github.coder7657.epihealth.core.dayAt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.OffsetDateTime
import kotlin.math.abs

/** The opening on the real page, while the first answers are fast, slow, missing or broken. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
class OpeningScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var ticks = 0
    private var tools by mutableStateOf(newTools())

    private fun newTools() = DayTools(clicks = DialClicks({ true }, { ticks * 1_000L }) { ticks++ })

    private val here = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!)
    private val nothing = Known(where = Whereabouts.Finding)
    private val timeOnly =
        nothing.copy(
            city = Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
            zones = Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
        )

    /** At 2 pm on a day that is dangerous from noon to 5 pm. */
    private val danger =
        AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)).let { answer ->
            val time = OffsetDateTime.parse("2026-05-10T14:00:00+05:30").toInstant()
            val hours =
                List(24) {
                    HeatHour(
                        time.plusSeconds((it - 14) * 3600L),
                        if (it in 12..16) HeatLevel.DANGER else HeatLevel.BELOW,
                    )
                }
            timeOnly
                .copy(
                    zones = Loading(Loaded(ZoneList(time, emptyList()), 0)),
                    lastConditions =
                        Loading(
                            Loaded(
                                answer.copy(
                                    warnings = answer.warnings.map { it.copy(severity = Severity.DANGER) },
                                    weather = answer.weather.copy(observedAt = time, hours = hours),
                                    air = answer.air.copy(observedAt = time),
                                ),
                                0,
                            ),
                        ),
                    where = here,
                ).run { copy(conditionsArea = weatherPlace()) }
        }

    private var known by mutableStateOf(nothing)

    private fun show(
        first: Known,
        frames: Int = 1,
    ) {
        showAt({ 1f }, first, frames)
    }

    private fun showAt(
        textSize: () -> Float,
        first: Known,
        frames: Int = 1,
    ) {
        known = first
        compose.mainClock.autoAdvance = false
        tools.opening.prepare()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, textSize())) {
                key(tools) {
                    EpiHealthTheme {
                        EpiHealthScreen(
                            ScreenState(known.reportAt(0), "Ahmedabad", Access.PRECISE, isBlocked = false),
                            Actions(),
                            tools,
                        )
                    }
                }
            }
        }
        repeat(frames) { compose.mainClock.advanceTimeByFrame() }
    }

    private fun answer(next: Known) {
        compose.runOnUiThread { known = next }
        Snapshot.sendApplyNotifications()
    }

    private fun later(millis: Long) = compose.mainClock.advanceTimeBy(millis)

    private fun said() =
        compose
            .onNodeWithTag("status")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .single()

    @After
    fun animationsOn() = animations(1f)

    private fun animations(speed: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java,
            "setDurationScale",
            ClassParameter.from(Float::class.java, speed),
        )
    }

    @Test
    fun `a danger that is known is said in the first frame`() {
        show(danger)
        assertTrue(tools.opening.isRunning)
        assertTrue(said(), said().startsWith("Now. Heat danger"))
        compose.onNodeWithText("What to do").assertExists()
        later(1_600)
        assertFalse(tools.opening.isRunning)
        assertEquals("one click into now", 1, ticks)
        assertEquals("the dial itself never left now", null, tools.dial.chosen)
    }

    @Test
    fun `the words come alone in the first frame, and the glass after them`() {
        show(nothing, frames = 0)
        assertTrue(said().startsWith("Now. Checking the heat"))
        compose.onAllNodesWithTag("dial").assertCountEquals(0)
        later(50)
        compose.onAllNodesWithTag("dial").assertCountEquals(1)
    }

    @Test
    fun `a danger that comes in between is said at once, and nothing is calm before it`() {
        show(nothing)
        assertTrue(said().startsWith("Now. Checking the heat"))
        assertEquals(Mood.UNKNOWN.paint(0f), known.reportAt(0).dayAt().paint())
        later(300)
        assertEquals(Mood.UNKNOWN.paint(0f), timeOnly.reportAt(0).dayAt().paint())
        answer(danger)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue(tools.opening.isRunning)
        assertTrue(said(), said().startsWith("Now. Heat danger"))
    }

    @Test
    fun `a slow answer finds the words of checking and the fogged glass, and then the fog lifts`() {
        show(timeOnly)
        later(1_600)
        assertFalse(tools.opening.isRunning)
        assertEquals("the ring knows the hour before the weather comes", 1, ticks)
        assertTrue(said().startsWith("Now. Checking the heat"))
        compose.onAllNodesWithTag("dial").assertCountEquals(1)
        later(5_000)
        assertTrue(tools.opening.isShown)
        answer(danger)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue(said().startsWith("Now. Heat danger"))
        later(500)
        assertFalse(tools.opening.isShown)
        compose.onAllNodesWithTag("dial").assertCountEquals(1)
        assertEquals("no second click", 1, ticks)
    }

    private fun glass() = compose.onNodeWithTag("dial").fetchSemanticsNode().run { boundsInRoot }

    /** The places of the glass in each frame after an answer. */
    private fun placesAfter(next: Known): List<Rect> {
        val before = glass()
        answer(next)
        return listOf(before) + List(40) { compose.mainClock.advanceTimeByFrame().run { glass() } }
    }

    private fun assertGlides(
        about: String,
        places: List<Rect>,
    ) {
        for (edge in listOf(Rect::top, Rect::bottom)) {
            val whole = edge(places.last()) - edge(places.first())
            val steps = places.zipWithNext { one, next -> (edge(next) - edge(one)) }
            val largest = steps.maxOf { abs(it) }
            assertTrue("$about: $largest of $whole in one frame", largest <= maxOf(2f, abs(whole) * 0.2f))
            assertTrue("$about: always the same way, $steps", steps.all { it * whole >= 0 })
        }
        assertEquals("$about: it has arrived", places[25], places.last())
    }

    @Test
    fun `the glass never jumps when the words of the answer need more room`() {
        var textSize by mutableFloatStateOf(1f)
        val failed = Known(Loading(failed = true), Loading(failed = true), Loading(failed = true), where = here)
        val noAnswer = failed.copy(conditionsArea = failed.weatherPlace())
        showAt({ textSize }, timeOnly)
        val ways = mutableListOf<Float>()
        for (size in listOf(1f, 1.3f, 2f)) {
            for (next in listOf(danger, noAnswer)) {
                compose.runOnUiThread {
                    textSize = size
                    tools = newTools().apply { opening.prepare() }
                }
                answer(timeOnly)
                later(2_000)
                assertTrue(said(), said().startsWith("Now. Checking the heat"))
                val places = placesAfter(next)
                assertGlides("$size ${said()}", places)
                ways += abs(places.last().top - places.first().top)
            }
        }
        assertTrue("it has a way to go: $ways", ways.max() > 20)
    }

    @Test
    fun `without animations the glass stands at its new place at once`() {
        show(timeOnly)
        later(1_600)
        animations(0f)
        val places = placesAfter(danger).distinct()
        assertTrue("$places", places.size <= 2)
    }

    @Test
    fun `without any answer there is no turn, no click and nothing that looks checked`() {
        show(nothing)
        later(1_600)
        assertEquals(0, ticks)
        val failed = Known(Loading(failed = true), Loading(failed = true), Loading(failed = true), where = here)
        answer(failed.copy(conditionsArea = failed.weatherPlace()))
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue(said(), said().contains("We can’t check"))
        later(500)
        assertFalse(tools.opening.isShown)
        assertEquals(0, ticks)
    }

    @Test
    fun `a tap on a button ends it and does its work`() {
        show(danger)
        later(300)
        compose.onNodeWithText("What to do").performClick()
        later(100)
        assertFalse(tools.opening.isRunning)
        assertEquals(Page.DETAILS, tools.page)
        later(1_600)
        assertEquals(0, ticks)
    }

    @Test
    fun `a tap beside every button ends it too`() {
        show(nothing)
        later(300)
        compose.onRoot().performTouchInput { down(center) }
        compose.mainClock.advanceTimeByFrame()
        assertFalse(tools.opening.isRunning)
        assertTrue(said().startsWith("Now. Checking the heat"))
    }

    @Test
    fun `a key ends it and turns the dial`() {
        show(danger)
        later(300)
        compose.onNodeWithTag("dial").requestFocus()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("dial").performKeyInput { pressKey(Key.DirectionRight) }
        compose.mainClock.advanceTimeByFrame()
        assertFalse(tools.opening.isRunning)
        assertEquals(1, tools.dial.stop)
    }

    private fun opened(saved: Bundle? = null): Opening {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create(saved).start()
        return ViewModelProvider(activity.get())[TodayModel::class.java].tools.opening
    }

    @Test
    fun `only a fresh start plays it`() {
        assertTrue(opened().isRunning)
        assertFalse("Android brings the app back after it ended its process", opened(Bundle()).isRunning)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
        val opening = ViewModelProvider(activity.get())[TodayModel::class.java].tools.opening
        activity.pause().stop()
        assertFalse("the app was left", opening.isRunning || opening.isShown)
        activity.start().resume()
        assertFalse("and came back", opening.isRunning || opening.isShown)
        activity.recreate()
        val after = ViewModelProvider(activity.get())[TodayModel::class.java].tools.opening
        assertFalse("the phone was turned", after.isRunning || after.isShown)
    }

    @Test
    fun `no opening without animations, without pictures or with a screen reader`() {
        animations(0f)
        assertFalse(opened().isRunning)
        animations(1f)
        val reader = shadowOf(app.getSystemService(AccessibilityManager::class.java))
        reader.setEnabled(true)
        reader.setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        assertFalse(opened().isRunning)
        reader.setEnabled(false)
        assertTrue(opened().isRunning)
        val choices = Choices(app.getSharedPreferences("choices", Application.MODE_PRIVATE))
        choices.choosePicture(false)
        assertFalse(opened().isRunning)
    }
}
