package io.github.coder7657.epihealth

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

private const val READ_ALOUD = "read_aloud"
private const val SHOW_PICTURE = "show_picture"
private const val DIAL_CLICKS = "dial_clicks"

/** What the person chose in the settings. Only this is saved on the phone. Without a [store] nothing is remembered. */
class Choices(
    private val store: SharedPreferences? = null,
) {
    var readAloud by mutableStateOf(store?.getBoolean(READ_ALOUD, false) ?: false)
        private set
    var showPicture by mutableStateOf(store?.getBoolean(SHOW_PICTURE, true) ?: true)
        private set
    var dialClicks by mutableStateOf(store?.getBoolean(DIAL_CLICKS, true) ?: true)
        private set
    var isAnySaved by mutableStateOf(store?.all.orEmpty().isNotEmpty())
        private set

    fun chooseReadAloud(isOn: Boolean) {
        readAloud = isOn
        save(READ_ALOUD, isOn)
    }

    fun choosePicture(isOn: Boolean) {
        showPicture = isOn
        save(SHOW_PICTURE, isOn)
    }

    fun chooseClicks(isOn: Boolean) {
        dialClicks = isOn
        save(DIAL_CLICKS, isOn)
    }

    fun deleteAll() {
        store?.edit { clear() }
        readAloud = false
        showPicture = true
        dialClicks = true
        isAnySaved = false
    }

    private fun save(
        name: String,
        isOn: Boolean,
    ) {
        store?.edit { putBoolean(name, isOn) }
        isAnySaved = true
    }
}
