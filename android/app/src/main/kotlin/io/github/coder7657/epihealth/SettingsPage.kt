package io.github.coder7657.epihealth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun SettingsPage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("settings")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
) {
    val tools = shown.tools
    val choices = tools.choices
    Text(stringResource(R.string.app_name), style = look.time)
    BigTitle(stringResource(R.string.settings), look, Modifier.semantics { heading() })
    tools.sync?.let { SyncSetting(shown, look, it) }
    Switch(R.string.read_aloud, R.string.read_aloud_note, choices.readAloud, shown, look) {
        choices.chooseReadAloud(it)
        // Said again at once, which also shows if the phone has a voice.
        tools.reader.stop()
    }
    Switch(R.string.picture, R.string.picture_note, choices.showPicture, shown, look) {
        choices.choosePicture(it)
        // Without the dial nobody could turn it back.
        tools.dial.reset()
        if (!it) tools.pictures?.sleep()
    }
    Switch(R.string.dial_clicks, R.string.dial_clicks_note, choices.dialClicks, shown, look, choices::chooseClicks)
    val app = LocalContext.current.applicationContext
    val alerts = remember(app) { DangerAlerts(app) }
    DangerSetting(alerts, shown, look)
    val open = Modifier.clickable(role = Role.Button) { tools.open(Page.SOURCES) }
    Setting(R.string.sources_and_privacy, R.string.sources_and_privacy_note, shown.paint, look, open) {
        Text(stringResource(R.string.open), style = look.value)
    }
    val tips = Modifier.clickable(role = Role.Button) { tools.open(Page.TIPS) }
    Setting(R.string.tips_title, R.string.tips_note, shown.paint, look, tips) {
        Text(stringResource(R.string.open), style = look.value)
    }
    DeleteChoices(shown, look, alerts)
}

/** It asks first, because the choices can't be brought back. */
@Composable
private fun DeleteChoices(
    shown: Shown,
    look: Look,
    alerts: DangerAlerts,
) {
    val tools = shown.tools
    val choices = tools.choices
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val hasChoices = choices.isAnySaved || tools.sync?.isLinked == true || alerts.enabled
    val ask =
        if (hasChoices) {
            Modifier.clickable(role = Role.Button) { isAsking = !isAsking }
        } else {
            Modifier.semantics(mergeDescendants = true) {}
        }
    val note = if (hasChoices) R.string.delete_choices_note else R.string.nothing_saved
    Setting(R.string.delete_choices, note, shown.paint, look, ask) {
        if (hasChoices) Text(stringResource(R.string.delete), style = look.value)
    }
    if (isAsking && hasChoices) {
        Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.delete_question), style = look.lead)
            if (tools.sync?.isLinked == true) Text(stringResource(R.string.sync_delete_note), style = look.row)
            BigButton(R.string.delete, look, shown.paint, {
                alerts.stop()
                choices.deleteAll()
                tools.reader.stop()
                isAsking = false
            })
            BigButton(R.string.keep, look, shown.paint, { isAsking = false }, isSecond = true)
        }
    }
}

@Composable
private fun Setting(
    name: Int,
    note: Int,
    paint: Paint,
    look: Look,
    modifier: Modifier,
    value: @Composable () -> Unit,
) = Column {
    PageLine(paint)
    Row(
        modifier.fillMaxWidth().heightIn(min = 62.5.dp).padding(vertical = 10.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(name), style = look.row)
            Text(stringResource(note), style = look.note)
        }
        value()
    }
}

/** The whole row is the switch, so that it is easy to hit. */
@Composable
fun Switch(
    name: Int,
    note: Int,
    isOn: Boolean,
    shown: Shown,
    look: Look,
    onChange: (Boolean) -> Unit,
) = Setting(name, note, shown.paint, look, Modifier.toggleable(isOn, role = Role.Switch, onValueChange = onChange)) {
    val paint = shown.paint
    Box(
        Modifier
            .size(52.dp, 32.dp)
            .then(if (isOn) Modifier.background(paint.text, CircleShape) else Modifier)
            .border(2.dp, paint.text, CircleShape)
            .padding(7.dp),
        if (isOn) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(18.dp).background(if (isOn) paint.back else paint.text, CircleShape)) }
}
