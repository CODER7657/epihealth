package io.github.coder7657.epihealth

import android.app.ActivityManager
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.Locale

/** Below this many megabytes for one app, a phone gets smaller pictures. */
private const val SMALL_PHONE_MB = 128

/** Keeps the dial and the pictures while the phone is turned. Of it, only the [Choices] are saved. */
class TodayModel(
    context: Context,
    private val onNoVoice: () -> Unit,
) : ViewModel() {
    val pictures = DayPictures(viewModelScope, context.isSmallPhone(), read = DayPictures.reader(context.assets))
    private val voice =
        Voice(context, Locale.forLanguageTag(context.getString(R.string.language)), onMissing = ::switchOff)
    private val choices = Choices(context.getSharedPreferences("choices", Context.MODE_PRIVATE))
    private val screenReader = context.getSystemService(AccessibilityManager::class.java)
    val tools =
        DayTools(
            pictures = pictures,
            choices = choices,
            // A screen reader says the same words already.
            reader = ReadAloud(voice::stop) { if (!screenReader.isTouchExplorationEnabled) voice.say(it) },
        )

    /** A switch that is on but silent would be a false promise. */
    private fun switchOff() {
        choices.chooseReadAloud(false)
        onNoVoice()
    }

    override fun onCleared() = voice.close()
}

private fun Context.isSmallPhone(): Boolean {
    val memory = getSystemService(ActivityManager::class.java)
    return memory.isLowRamDevice || memory.memoryClass <= SMALL_PHONE_MB
}
