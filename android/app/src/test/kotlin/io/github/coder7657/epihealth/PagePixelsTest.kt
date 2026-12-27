package io.github.coder7657.epihealth

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.Whereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole page as it is really drawn. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PagePixelsTest {
    @get:Rule
    val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    private fun tools(isBroken: Boolean = false) =
        DayTools(
            pictures =
                DayPictures(CoroutineScope(Dispatchers.Unconfined), false, Dispatchers.Unconfined) { name, _ ->
                    asked += name
                    Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { if (isBroken) recycle() }
                },
        )

    private val calm: ScreenState
        get() {
            val known =
                Known(
                    Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                    Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
                    Loading(Loaded(AnswerReader.conditions(Answers.CALM, Area(230, 726)), 0)),
                    where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
                )
            val report = known.copy(conditionsArea = known.weatherPlace()).reportAt(0)
            return ScreenState(report, "Ahmedabad", Access.PRECISE, isBlocked = false)
        }

    /** The colour of the corner, after everything was drawn. */
    private fun corner(tools: DayTools): Color {
        compose.setContent { EpiHealthTheme { EpiHealthScreen(calm, Actions(), tools) } }
        val view = (compose.onRoot().fetchSemanticsNode().root as ViewRootForTest).view
        val picture = createBitmap(view.width, view.height)
        compose.runOnIdle { view.draw(Canvas(picture)) }
        return Color(picture[0, 0])
    }

    @Test
    fun `the page about sugar has its own colour, not that of the weather`() {
        val tools = tools()
        tools.drink.change(Label(SugarKind.ADDED, "12", Per.SERVING))
        tools.drink.confirm()
        tools.open(Page.SUGAR)
        val corner = corner(tools)
        for ((seen, wanted) in listOf(
            corner.red to SUGAR_PAINT.back.red,
            corner.green to SUGAR_PAINT.back.green,
            corner.blue to SUGAR_PAINT.back.blue,
        )) {
            assertEquals(wanted, seen, 0.03f)
        }
    }

    @Test
    fun `a drawing that fails is given up, and the words stay`() {
        val tools = tools(isBroken = true)
        corner(tools)
        compose.waitForIdle()
        assertTrue(tools.pace.isSlow)
        compose.onNodeWithTag("status").assertExists()
    }

    @Test
    fun `a phone that can't keep up is asked for no pictures`() {
        val tools = tools()
        tools.pace.giveUp()
        corner(tools)
        assertEquals(emptyList<String>(), asked)
    }
}
