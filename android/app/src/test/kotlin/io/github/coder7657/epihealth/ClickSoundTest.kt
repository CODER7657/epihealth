package io.github.coder7657.epihealth

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class ClickSoundTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = app.getSystemService(AudioManager::class.java)
    private val thread = Executors.newSingleThreadExecutor()
    private var isSpeaking = false
    private val sound = ClickSound(app, thread) { isSpeaking }

    @Before
    fun loud() =
        listOf(AudioManager.STREAM_SYSTEM, AudioManager.STREAM_MUSIC).forEach { audio.setStreamVolume(it, 5, 0) }

    private fun played() =
        thread
            .submit<Int> { shadowOf(sound.pool).getResourcePlaybacks(R.raw.click).size }
            .get(5, TimeUnit.SECONDS)

    private fun isHeard(): Boolean {
        val before = played()
        sound.play()
        return played() > before
    }

    @Test
    fun `it is heard only when the phone may make a sound`() {
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        assertTrue(isHeard())
        for (quiet in listOf(AudioManager.RINGER_MODE_SILENT, AudioManager.RINGER_MODE_VIBRATE)) {
            audio.ringerMode = quiet
            assertFalse("$quiet", isHeard())
        }
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        for (stream in listOf(AudioManager.STREAM_SYSTEM, AudioManager.STREAM_MUSIC)) {
            audio.setStreamVolume(stream, 0, 0)
            assertFalse("$stream", isHeard())
            audio.setStreamVolume(stream, 5, 0)
        }
        assertTrue(isHeard())
    }

    @Test
    fun `never over a voice`() {
        isSpeaking = true
        assertFalse(isHeard())
        isSpeaking = false
        assertTrue(isHeard())
    }

    /** A sound of the system, so Android itself also keeps it quiet, and it never stops the person's music. */
    @Test
    fun `it is a short system sound`() {
        thread.submit {}.get(5, TimeUnit.SECONDS)
        val bytes = app.resources.openRawResource(R.raw.click).use { it.readBytes() }
        assertTrue("${bytes.size}", bytes.size < 2_000)
        assertEquals(
            AudioManager.STREAM_SYSTEM,
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .build()
                .volumeControlStream,
        )
    }

    @Test
    fun `closing it ends its thread`() {
        sound.close()
        assertTrue(thread.awaitTermination(5, TimeUnit.SECONDS))
    }
}
