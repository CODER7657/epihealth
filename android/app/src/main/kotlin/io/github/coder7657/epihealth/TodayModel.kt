package io.github.coder7657.epihealth

import android.accessibilityservice.AccessibilityServiceInfo
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/** Below this many megabytes for one app, a phone gets smaller pictures. */
private const val SMALL_PHONE_MB = 128

/** Keeps the dial and the pictures while the phone is turned. Of it, only the [Choices] are saved. */
class TodayModel(
    context: Context,
    /** Finds the letters in the photo of a label. */
    letters: TextReader = Tesseract(context),
    private val onNoVoice: () -> Unit,
) : ViewModel() {
    val pictures = DayPictures(viewModelScope, context.isSmallPhone(), read = DayPictures.reader(context.assets))
    private val voice =
        Voice(context, Locale.forLanguageTag(context.getString(R.string.language)), onMissing = ::switchOff)
    private val choices =
        Choices(
            context.getSharedPreferences("choices", Context.MODE_PRIVATE),
            TipChoices(context.getSharedPreferences("tips", Context.MODE_PRIVATE)),
        )
    private val sync = ChoiceSync(choices, SyncStorage(context), SyncApi(BuildConfig.API_URL), viewModelScope, ::synced)
    private val screenReader = context.getSystemService(AccessibilityManager::class.java)
    private val sound = ClickSound(context) { voice.isSpeaking || screenReader.isSpeaking() }
    val tools =
        DayTools(
            clicks = DialClicks({ choices.dialClicks }, sound = sound::play),
            pictures = pictures,
            choices = choices,
            // A screen reader says the same words already.
            reader = ReadAloud(voice::stop) { if (!screenReader.isTouchExplorationEnabled) voice.say(it) },
        ).also { it.sync = sync }

    private fun synced() {
        if (!choices.readAloud) tools.reader.stop()
        if (choices.showPicture) {
            pictures.wake()
        } else {
            tools.dial.reset()
            pictures.sleep()
        }
    }

    private val photos = PhotoReader(letters)
    private val files = context.contentResolver
    val camera = CameraFile(context)
    private var reading: Job? = null

    /** It goes on while the phone is turned. */
    fun readPhoto(address: Uri) {
        reading?.cancel()
        val isComparing = tools.page == Page.COMPARE
        // Only one photo is read, so the other page must not wait for one.
        tools.drink.stopReading()
        tools.comparing.stopReading()
        if (isComparing) tools.comparing.startReading() else tools.drink.startReading()
        reading =
            viewModelScope.launch {
                val result =
                    photos.read {
                        try {
                            files.greyPicture(address)
                        } finally {
                            // Ours goes as soon as it is open. A chosen photo stays where it is.
                            camera.delete()
                        }
                    }
                if (isComparing) tools.comparing.onRead(result) else tools.drink.onRead(result)
            }
    }

    /** Until the app has started or come back once. After a turn of the phone all is still here. */
    private var isFresh = true

    fun save(to: Bundle) {
        to.putBundle("comparing", tools.comparing.save())
        to.putBoolean("onCompare", tools.page == Page.COMPARE)
    }

    /** Android ended the app, for example behind the camera. */
    fun restore(from: Bundle) {
        if (!isFresh) return
        isFresh = false
        from.getBundle("comparing")?.let(tools.comparing::restore)
        if (from.getBoolean("onCompare")) listOf(Page.DETAILS, Page.COMPARE).forEach(tools::open)
    }

    /** A fresh start, and not a return or a turn of the phone. */
    fun open() {
        isFresh = false
        camera.delete() // left over when the phone ended the app in between
        if (choices.showPicture && ValueAnimator.areAnimatorsEnabled() && !screenReader.isSpeaking()) {
            tools.opening.prepare()
        }
    }

    /** A switch that is on but silent would be a false promise. */
    private fun switchOff() {
        choices.turnOffUnavailableVoice()
        onNoVoice()
    }

    override fun onCleared() {
        voice.close()
        sound.close()
    }
}

/** Also one that is used with a keyboard, without touch exploration. */
private fun AccessibilityManager.isSpeaking() =
    isEnabled && getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isNotEmpty()

fun Context.isSmallPhone(): Boolean {
    val memory = getSystemService(ActivityManager::class.java)
    return memory.isLowRamDevice || memory.memoryClass <= SMALL_PHONE_MB
}
