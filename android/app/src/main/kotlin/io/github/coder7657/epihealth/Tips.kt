package io.github.coder7657.epihealth

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Report

enum class Group(
    val title: Int,
    val heat: List<OfficialLine>,
    val air: List<OfficialLine>,
) {
    OUTDOORS(R.string.tips_outdoors, listOf(Lines.L22, Lines.L23, Lines.L24), emptyList()),
    SMALL_CHILD(R.string.tips_child, listOf(Lines.L25, Lines.L26), listOf(Lines.L33)),
    OLDER(R.string.tips_older, listOf(Lines.L27), emptyList()),
    PREGNANT(R.string.tips_pregnant, listOf(Lines.L28), listOf(Lines.L32)),
    EXERCISE(R.string.tips_exercise, emptyList(), emptyList()),
}

/**
 * What the person says about themself. It is saved on this phone only and nowhere else: the app has backups
 * switched off, and nothing that talks to a server reads it. Only what is switched on is written down.
 */
class TipChoices(
    private val store: SharedPreferences? = null,
) {
    var chosen by mutableStateOf(Group.entries.filter { store?.getBoolean(it.name, false) == true }.toSet())
        private set

    fun choose(
        group: Group,
        isOn: Boolean,
    ) {
        chosen = if (isOn) chosen + group else chosen - group
        store?.edit { if (isOn) putBoolean(group.name, true) else remove(group.name) }
    }

    fun clear() {
        chosen = emptySet()
        store?.edit { clear() }
    }
}

/** Anything that says today is hot counts, also a heat that can't be checked any more but is known. */
fun Report.isHeatToday(day: DayView) =
    day.heatWarning != null ||
        day.headline is Headline.Heat ||
        day.heat == Band.DANGER ||
        day.heat == Band.CAUTION ||
        day.headline is Headline.Cooler ||
        affecting.any { it.zone.hazard == "heat" } ||
        warningsHere.any { it.hazard == "heat" && !it.isQuiet }

fun Report.isBadAirToday(day: DayView) = day.air != null || affecting.any { it.zone.hazard == "air" }

/** Below the general advice, which it never changes. Nothing shows on a day without heat or bad air. */
@Composable
fun TipsForYou(
    shown: Shown,
    look: Look,
) {
    val chosen = shown.tools.choices.tips.chosen
    val isHot = shown.state.report.isHeatToday(shown.day)
    val isBadAir = shown.state.report.isBadAirToday(shown.day)
    if (chosen.isEmpty() || !(isHot || isBadAir)) return
    Column(Modifier.testTag("tips-for-you").padding(top = 20.dp)) {
        PageLine(shown.paint, 2.dp)
        Text(
            stringResource(R.string.tips_title),
            Modifier.padding(top = 12.dp).semantics { heading() },
            style = look.row,
        )
        for (group in Group.entries.filter { it in chosen }) {
            Text(
                stringResource(group.title),
                Modifier.padding(top = 16.dp).semantics { heading() },
                style = look.value,
            )
            if (isHot) Lines(group.heat, R.string.tips_no_heat_line, shown, look)
            if (isBadAir) Lines(group.air, R.string.tips_no_air_line, shown, look)
        }
    }
}

@Composable
private fun Lines(
    lines: List<OfficialLine>,
    none: Int,
    shown: Shown,
    look: Look,
) {
    lines.forEach { OfficialLineText(it, shown, look) }
    if (lines.isEmpty()) Text(stringResource(none), Modifier.padding(top = 8.dp), style = look.lead)
}

@Composable
fun TipsPage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("choose-tips")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
) {
    val tips = shown.tools.choices.tips
    BigTitle(stringResource(R.string.tips_title), look, Modifier.semantics { heading() })
    Text(stringResource(R.string.tips_lead), Modifier.padding(bottom = 16.dp), style = look.lead)
    for (group in Group.entries) {
        Switch(group.title, R.string.tips_private, group in tips.chosen, shown, look) { tips.choose(group, it) }
    }
}
