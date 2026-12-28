package io.github.coder7657.epihealth

import android.app.Application
import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Whereabouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale
import android.speech.tts.Voice as PhoneVoice

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
class SettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = app.getSharedPreferences("test", Context.MODE_PRIVATE)
    private val said = mutableListOf<String>()
    private val tools =
        DayTools(
            choices = Choices(store),
            reader =
                ReadAloud(hush = { said += "(silent)" }) {
                    said +=
                        it
                },
        )
    private val here = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!)

    private fun state(
        conditions: String = Answers.CONDITIONS,
        zones: String = Answers.NO_ZONES,
    ): ScreenState {
        val known =
            Known(
                Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
                Loading(Loaded(AnswerReader.zones(zones), 0)),
                Loading(Loaded(AnswerReader.conditions(conditions, Area(230, 726)), 0)),
                where = here,
            )
        return ScreenState(
            known.copy(conditionsArea = known.weatherPlace()).reportAt(0),
            "Ahmedabad",
            Access.PRECISE,
            false,
        )
    }

    private val cantCheck =
        ScreenState(
            Known(Loading(failed = true), Loading(failed = true), Loading(failed = true), where = here).reportAt(0),
            null,
            Access.PRECISE,
            false,
        )
    private val checking = ScreenState(Known(where = here).reportAt(0), null, Access.PRECISE, false)

    private var state by mutableStateOf(state())

    private fun show(page: Page = Page.SETTINGS) {
        if (page != Page.MAIN) tools.open(page)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
    }

    private fun row(name: String) = compose.onNodeWithText(name).performScrollTo().assertHeightIsAtLeast(62.dp)

    @Test
    fun `choices are remembered after a restart, and nothing is saved before one is made`() {
        assertFalse(Choices(store).isAnySaved)
        show()
        row("Read aloud").assertIsOff().performClick().assertIsOn()
        row("3D picture").assertIsOn().performClick().assertIsOff()
        assertEquals("only the choices that were made", setOf("read_aloud", "show_picture"), store.all.keys)
        row("Dial clicks").assertIsOn().performClick().assertIsOff()
        val next = Choices(store)
        assertFalse(next.dialClicks)
        assertTrue(next.readAloud)
        assertFalse(next.showPicture)
        assertEquals("only the choices", setOf("read_aloud", "show_picture", "dial_clicks"), store.all.keys)
    }

    @Test
    fun `deleting asks first, and then clears everything`() {
        tools.choices.chooseReadAloud(true)
        tools.choices.choosePicture(false)
        tools.choices.chooseClicks(false)
        show()
        row("Delete my choices").performClick()
        compose.onNodeWithText("Keep them").performScrollTo().performClick()
        assertEquals(3, store.all.size)
        compose.onAllNodesWithText("Keep them").assertCountEquals(0)
        row("Delete my choices").performClick()
        compose
            .onAllNodesWithText("Delete")
            .onLast()
            .performScrollTo()
            .performClick()
        assertTrue(store.all.isEmpty())
        row("Read aloud").assertIsOff()
        row("3D picture").assertIsOn()
        row("Dial clicks").assertIsOn()
        row("Delete my choices").assertHasNoClickAction()
        compose.onNodeWithText("Nothing is saved on this phone", substring = true).assertExists()
    }

    @Test
    fun `the sources open, and only rows that work are shown`() {
        show(Page.DETAILS)
        compose.onNodeWithText("Settings").performScrollTo().performClick()
        for (missing in listOf("Language", "Hindi", "Second place", "Scan a food label")) {
            compose.onAllNodesWithText(missing, substring = true).assertCountEquals(0)
        }
        row("Sources and privacy").performClick()
        compose.onNodeWithTag("sources").assertExists()
        compose.runOnIdle { tools.back() }
        compose.onNodeWithTag("settings").assertExists()
    }

    @Test
    fun `without the picture there are words, colour and the button, and nothing speaks of the glass or the dial`() {
        tools.choices.choosePicture(false)
        show(Page.MAIN)
        compose.onAllNodesWithTag("dial").assertCountEquals(0)
        compose.onAllNodesWithText("Turn the dial to see later").assertCountEquals(0)
        compose.onNodeWithText("What to do").assertExists()
        state = cantCheck
        compose.waitForIdle()
        val words =
            compose
                .onNodeWithTag(
                    "status",
                ).fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .single()
        assertTrue(words, "check the heat" in words && "glass" !in words)
        compose.onNodeWithText("Try again").assertExists()
    }

    @Test
    fun `it speaks once for each opening, and not while checking`() {
        tools.choices.chooseReadAloud(true)
        state = checking
        show(Page.MAIN)
        compose.waitForIdle()
        assertTrue("$said", said.isEmpty())
        state = state()
        compose.waitForIdle()
        assertEquals("$said", 1, said.size)
        assertTrue(said[0], said[0].startsWith("Now. Take care, hot today. Drink water."))
        state = state()
        compose.waitForIdle()
        assertEquals(1, said.size)
        compose.runOnIdle { tools.reader.onClosed() }
        state = state(Answers.CONDITIONS, Answers.ZONES)
        compose.waitForIdle()
        assertEquals("nothing is said after closing, also not about a new danger", 2, said.size)
        state = state()
        compose.runOnIdle { tools.reader.onOpened() }
        compose.waitForIdle()
        assertEquals("closing makes it silent, opening says it again", listOf("(silent)", said[0]), said.drop(1))
    }

    @Test
    fun `it speaks again when it got worse or could be checked at last, and never when it is off`() {
        show(Page.MAIN)
        compose.waitForIdle()
        assertTrue(said.isEmpty())
        state = cantCheck
        compose.runOnIdle { tools.choices.chooseReadAloud(true) }
        compose.waitForIdle()
        state = state(Answers.CALM)
        compose.waitForIdle()
        state = state(Answers.CONDITIONS, Answers.ZONES)
        compose.waitForIdle()
        state = state()
        compose.waitForIdle()
        val starts = said.map { it.replace('\u2019', '\'').substringAfter("Now. ").take(12) }
        assertEquals(listOf("We can't che", "No heat warn", "Danger here."), starts)
    }

    @Test
    fun `switching it off makes it silent at once`() {
        tools.choices.chooseReadAloud(true)
        show()
        compose.waitForIdle()
        row("Read aloud").performClick()
        compose.waitForIdle()
        assertEquals("(silent)", said.last())
    }

    private var missing = 0
    private val voice = Voice(app, Locale.forLanguageTag("en-IN")) { missing++ }

    private fun engine() = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())

    @Test
    fun `the phone's voice says the newest words when it is ready`() {
        addVoice("en-IN")
        voice.say("old")
        voice.say("new")
        assertNull("not ready yet", engine().lastSpokenText)
        engine().onInitListener.onInit(TextToSpeech.SUCCESS)
        assertEquals(listOf("new"), engine().spokenTextList)
        voice.say("again")
        assertEquals("again", engine().lastSpokenText)
        voice.stop()
        assertTrue(engine().isStopped)
        assertEquals(0, missing)
    }

    private fun addVoice(
        language: String,
        name: String = language,
        needsInternet: Boolean = false,
        quality: Int = PhoneVoice.QUALITY_NORMAL,
        features: Set<String> = emptySet(),
    ) = ShadowTextToSpeech.addVoice(
        PhoneVoice(name, Locale.forLanguageTag(language), quality, PhoneVoice.LATENCY_NORMAL, needsInternet, features),
    )

    private fun start(): String? {
        voice.say("words")
        engine().onInitListener.onInit(TextToSpeech.SUCCESS)
        return engine().currentVoice?.name
    }

    @Test
    fun `it takes the best English voice that needs no internet`() {
        ShadowTextToSpeech.reset()
        addVoice("hi-IN", quality = PhoneVoice.QUALITY_VERY_HIGH)
        addVoice("en-IN", "internet", needsInternet = true, quality = PhoneVoice.QUALITY_VERY_HIGH)
        addVoice("en-IN", "not here", features = setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
        addVoice("en-US", "American", quality = PhoneVoice.QUALITY_VERY_HIGH)
        addVoice("en-IN", "Indian")
        assertEquals("Indian", start())
        assertEquals("words", engine().lastSpokenText)
        assertEquals(0, missing)
    }

    @Test
    fun `a voice with a language or a country that has no code can't crash the app`() {
        ShadowTextToSpeech.reset()
        addVoice("zz-IN", quality = PhoneVoice.QUALITY_VERY_HIGH)
        addVoice("en-419", "Latin America")
        assertEquals("Latin America", start())
        addVoice("en-IN", "Indian")
        voice.close()
        assertEquals("Indian", start())
        assertEquals(0, missing)
    }

    @Test
    fun `with English only from the internet it stays silent, and says so`() {
        ShadowTextToSpeech.reset()
        ShadowTextToSpeech.addLanguageAvailability(Locale.forLanguageTag("en-IN"))
        addVoice("en-IN", needsInternet = true)
        assertNull(start())
        assertNull(engine().lastSpokenText)
        assertEquals(1, missing)
    }

    @Test
    fun `without a voice, or without English, it says so`() {
        ShadowTextToSpeech.reset()
        voice.say("words")
        engine().onInitListener.onInit(TextToSpeech.ERROR)
        assertEquals(1, missing)
        voice.say("words")
        engine().onInitListener.onInit(TextToSpeech.SUCCESS)
        assertEquals("no English", 2, missing)
        assertNull(engine().lastSpokenText)
    }

    /** A phone without any voice answers before the object even exists. */
    @Test
    fun `a voice that fails at once is missing too`() {
        val voice =
            Voice(app, Locale.forLanguageTag("en-IN"), { context, listener ->
                listener.onInit(TextToSpeech.ERROR)
                TextToSpeech(context, null)
            }) { missing++ }
        voice.say("words")
        voice.say("words")
        assertEquals("it is tried again each time", 2, missing)
    }

    @Test
    fun `a voice that starts after the app was closed stays silent`() {
        addVoice("en-IN")
        voice.say("words")
        val engine = engine()
        voice.stop()
        engine.onInitListener.onInit(TextToSpeech.SUCCESS)
        voice.close()
        engine.onInitListener.onInit(TextToSpeech.SUCCESS)
        assertNull(engine.lastSpokenText)
        assertEquals(0, missing)
    }
}
