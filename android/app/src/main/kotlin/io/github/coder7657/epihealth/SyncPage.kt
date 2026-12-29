package io.github.coder7657.epihealth

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SyncSetting(
    shown: Shown,
    look: Look,
    sync: ChoiceSync,
) {
    PageLine(shown.paint)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 62.5.dp)
            .clickable(role = Role.Button) { shown.tools.open(Page.SYNC) }
            .padding(vertical = 14.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.sync_title), style = look.row)
        if (sync.message == R.string.sync_gone) SyncWords(R.string.sync_gone, look)
    }
}

@Composable
internal fun SyncPage(
    shown: Shown,
    look: Look,
) {
    val sync = shown.tools.sync ?: return
    val paint = shown.paint
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(look.margin, look.top, look.margin, look.bottom)
            .widthIn(max = READABLE),
        Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.app_name), style = look.time)
        BigTitle(stringResource(R.string.sync_title), look, Modifier.semantics { heading() })
        when {
            sync.message != null -> SyncWords(checkNotNull(sync.message), look)
            sync.isBusy -> SyncWords(R.string.sync_wait, look)
            sync.isLinked -> SyncWords(R.string.sync_linked, look)
        }
        if (sync.isLinked) {
            SharedActions(sync, paint, look)
        } else {
            SetUpSync(sync, paint, look)
        }
        BigButton(R.string.sync_back, look, paint, shown.tools::back, isSecond = true)
    }
}

@Composable
private fun SetUpSync(
    sync: ChoiceSync,
    paint: Paint,
    look: Look,
) {
    var isTyping by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    if (isTyping) {
        OutlinedTextField(
            value = sync.typed,
            onValueChange = { sync.typed = it.take(129) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.sync_type)) },
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                ),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedTextColor = paint.text,
                    unfocusedTextColor = paint.text,
                    focusedLabelColor = paint.text,
                    unfocusedLabelColor = paint.text,
                    focusedBorderColor = paint.text,
                    unfocusedBorderColor = paint.text,
                    cursorColor = paint.text,
                ),
        )
        Text(stringResource(R.string.sync_takes_over), style = look.row)
        BigButton(R.string.sync_join, look, paint, {
            focus.clearFocus()
            sync.join(sync.typed)
        }, isEnabled = !sync.isBusy)
        BigButton(R.string.sync_cancel_code, look, paint, {
            sync.typed = ""
            isTyping = false
        }, isEnabled = !sync.isBusy, isSecond = true)
    } else {
        BigButton(R.string.sync_make, look, paint, sync::make, isEnabled = !sync.isBusy)
        BigButton(R.string.sync_type, look, paint, { isTyping = true }, isEnabled = !sync.isBusy, isSecond = true)
    }
}

@Composable
private fun SharedActions(
    sync: ChoiceSync,
    paint: Paint,
    look: Look,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    sync.shownCode?.let { CodeToCopy(it, paint, look) }
    if (asking) {
        SyncWords(R.string.sync_delete_question, look)
        BigButton(R.string.sync_delete_confirm, look, paint, {
            asking = false
            sync.deleteShared()
        })
        BigButton(R.string.keep, look, paint, { asking = false }, isSecond = true)
    } else {
        BigButton(R.string.sync_stop, look, paint, sync::stop, isSecond = true)
        BigButton(R.string.sync_delete, look, paint, { asking = true }, isSecond = true)
    }
}

@Composable
private fun CodeToCopy(
    code: SyncCode,
    paint: Paint,
    look: Look,
) {
    var copied by remember(code) { mutableStateOf(false) }
    val context = LocalContext.current
    val label = stringResource(R.string.sync_code)
    val groups = code.grouped.split('-')
    val spoken = groups.joinToString(", ") { it.toList().joinToString(" ") }
    Column(Modifier.clearAndSetSemantics { contentDescription = "$label. $spoken" }) {
        groups.forEach {
            Text(it, style = look.lead.copy(fontFamily = FontFamily.Monospace, fontSize = 30.sp, lineHeight = 36.sp))
        }
    }
    Text(stringResource(R.string.sync_warning), style = look.row)
    BigButton(R.string.sync_copy, look, paint, {
        val clip = ClipData.newPlainText(label, code.grouped)
        clip.description.extras =
            PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        copied = true
    })
    if (copied) SyncWords(R.string.sync_copied, look)
}

@Composable
private fun SyncWords(
    text: Int,
    look: Look,
) = Text(stringResource(text), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = look.lead)
