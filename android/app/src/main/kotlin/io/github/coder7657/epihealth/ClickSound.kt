package io.github.coder7657.epihealth

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private const val LOUDNESS = 0.6f

/**
 * The sound of [DialClicks], ready in memory. Everything runs on its own thread, because asking the phone about its
 * volume must not hold up the ring.
 */
class ClickSound(
    context: Context,
    private val thread: ExecutorService = Executors.newSingleThreadExecutor(),
    /** True while something is spoken. */
    private val isSpeaking: () -> Boolean,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    internal lateinit var pool: SoundPool
        private set
    private var click = 0

    init {
        thread.execute {
            val use =
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            pool =
                SoundPool
                    .Builder()
                    .setMaxStreams(2)
                    .setAudioAttributes(use)
                    .build()
            click = pool.load(context, R.raw.click, 1)
        }
    }

    fun play() =
        thread.execute {
            if (isWelcome()) pool.play(click, LOUDNESS, LOUDNESS, 1, 0, 1f)
        }

    fun close() {
        thread.execute { pool.release() }
        thread.shutdown()
    }

    private fun isWelcome() =
        audio.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            audio.getStreamVolume(AudioManager.STREAM_SYSTEM) > 0 &&
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 &&
            !isSpeaking()
}
