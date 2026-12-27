package io.github.coder7657.epihealth

import android.app.ActivityManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope

/** Below this many megabytes for one app, a phone gets smaller pictures. */
private const val SMALL_PHONE_MB = 128

/** Keeps the dial and the pictures while the phone is turned. Nothing of it is saved. */
class TodayModel(
    context: Context,
) : ViewModel() {
    val pictures = DayPictures(viewModelScope, context.isSmallPhone(), read = DayPictures.reader(context.assets))
    val tools = DayTools(pictures = pictures)
}

private fun Context.isSmallPhone(): Boolean {
    val memory = getSystemService(ActivityManager::class.java)
    return memory.isLowRamDevice || memory.memoryClass <= SMALL_PHONE_MB
}
