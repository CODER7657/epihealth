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
    internal var onSyncChange: (Choice, Boolean) -> Unit = { _, _ -> }
    internal var beforeDelete: () -> Unit = {}

    internal fun forSync() = SyncChoices(readAloud, showPicture, dialClicks)

    /** This phone can't speak, whatever the other device chose. */
    private var hasNoVoice = false

    internal fun applySync(next: SyncChoices) {
        val read = next.read && !hasNoVoice
        store?.edit {
            putBoolean(READ_ALOUD, read)
            putBoolean(SHOW_PICTURE, next.picture)
            putBoolean(DIAL_CLICKS, next.clicks)
        }
        readAloud = read
        showPicture = next.picture
        dialClicks = next.clicks
        isAnySaved = true
    }

    var readAloud by mutableStateOf(store?.getBoolean(READ_ALOUD, false) ?: false)
        private set
    var showPicture by mutableStateOf(store?.getBoolean(SHOW_PICTURE, true) ?: true)
        private set
    var dialClicks by mutableStateOf(store?.getBoolean(DIAL_CLICKS, true) ?: true)
        private set
    var isAnySaved by mutableStateOf(store?.all.orEmpty().isNotEmpty())
        private set

    fun chooseReadAloud(isOn: Boolean) {
        hasNoVoice = false
        readAloud = isOn
        save(READ_ALOUD, isOn)
        onSyncChange(Choice.READ, isOn)
    }

    internal fun turnOffUnavailableVoice() {
        hasNoVoice = true
        readAloud = false
        save(READ_ALOUD, false)
    }

    fun choosePicture(isOn: Boolean) {
        showPicture = isOn
        save(SHOW_PICTURE, isOn)
        onSyncChange(Choice.PICTURE, isOn)
    }

    fun chooseClicks(isOn: Boolean) {
        dialClicks = isOn
        save(DIAL_CLICKS, isOn)
        onSyncChange(Choice.CLICKS, isOn)
    }

    fun deleteAll() {
        beforeDelete()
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
