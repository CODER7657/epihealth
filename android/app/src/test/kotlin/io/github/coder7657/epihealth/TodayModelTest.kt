package io.github.coder7657.epihealth

import android.app.ActivityManager
import android.app.Application
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Known
import io.github.coder7657.epihealth.core.Loaded
import io.github.coder7657.epihealth.core.Loading
import io.github.coder7657.epihealth.core.Whereabouts
import io.github.coder7657.epihealth.core.dayAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale

/** The app's own voice, choices and memory, with the phone's real services. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class TodayModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val screenReader = shadowOf(app.getSystemService(AccessibilityManager::class.java))
    private val memory = shadowOf(app.getSystemService(ActivityManager::class.java))
    private var missing = 0
    private val model = TodayModel(app) { missing++ }

    /** With a location, because nothing is said without one. */
    private val now =
        Known(
            Loading(Loaded(AnswerReader.city(Answers.CITY), 0)),
            Loading(Loaded(AnswerReader.zones(Answers.NO_ZONES), 0)),
            Loading(Loaded(AnswerReader.conditions(Answers.CONDITIONS, Area(230, 726)), 0)),
            where = Whereabouts.Found(Fix.of(23.0625, 72.5625, 5.0, 0)!!),
        ).run { copy(conditionsArea = weatherPlace()) }.reportAt(0).dayAt()

    @Before
    fun noVoiceYet() = ShadowTextToSpeech.reset()

    @Test
    fun `a phone without a voice switches reading aloud off, and says so`() {
        model.tools.choices.chooseReadAloud(true)
        model.tools.reader.hear(now, "Take care")
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(TextToSpeech.ERROR)
        assertFalse(model.tools.choices.readAloud)
        assertEquals(1, missing)
    }

    @Test
    fun `the voice says when it speaks, also while it still starts`() {
        lateinit var phone: TextToSpeech
        val voice =
            Voice(app, Locale.UK, { context, listener -> TextToSpeech(context, listener).also { phone = it } }) {}
        assertFalse(voice.isSpeaking)
        voice.say("Take care")
        assertTrue(voice.isSpeaking)
        voice.close()
        assertFalse(voice.isSpeaking)
    }

    @Test
    fun `it stays silent while a screen reader speaks`() {
        screenReader.setTouchExplorationEnabled(true)
        model.tools.reader.hear(now, "Take care")
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        screenReader.setTouchExplorationEnabled(false)
        model.tools.reader.onClosed()
        model.tools.reader.onOpened()
        model.tools.reader.hear(now, "Take care")
        assertTrue(ShadowTextToSpeech.getLastTextToSpeechInstance() != null)
    }

    @Test
    fun `a phone with little memory is a small one`() {
        memory.setMemoryClass(256)
        memory.setIsLowRamDevice(false)
        assertFalse(app.isSmallPhone())
        memory.setIsLowRamDevice(true)
        assertTrue(app.isSmallPhone())
        memory.setIsLowRamDevice(false)
        memory.setMemoryClass(128)
        assertTrue(app.isSmallPhone())
    }
}
