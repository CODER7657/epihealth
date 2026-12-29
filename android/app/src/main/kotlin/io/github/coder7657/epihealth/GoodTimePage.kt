package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.CITY_TIME
import io.github.coder7657.epihealth.core.NoGoodTimeReason
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.goodTime
import java.time.Instant

private const val AIR_SOURCE = "https://app.cpcbccr.com/ccr_docs/About_AQI.pdf"

@Composable
fun GoodTimePage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("good_time")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
    Arrangement.spacedBy(12.dp),
) {
    val report = shown.state.report
    val hours = report.goodTime()
    Text(shown.words.sentence, style = look.time)
    BigTitle(stringResource(R.string.good_time), look, Modifier.semantics { heading() })
    Text(stringResource(R.string.air_only_now), style = look.lead)
    if (hours.airNeedsCare) {
        Text(stringResource(R.string.air_protect), style = look.lead)
        val name = stringResource(R.string.air_board)
        SourceLink(name, Source(name, AIR_SOURCE), shown.actions, look)
    }
    if (hours.windows.isNotEmpty()) {
        val words = if (hours.airNeedsCare) R.string.outside_only_air else R.string.outside_not_safe
        Text(stringResource(words), style = look.lead)
    } else {
        for (gap in report.gaps) Text(stringResource(gap.words()), style = look.lead)
    }
    for (tomorrow in listOf(false, true)) {
        PageLine(shown.paint)
        val day = if (tomorrow) R.string.outside_tomorrow else R.string.outside_today
        Text(stringResource(day), Modifier.semantics { heading() }, style = look.row)
        val reason = if (tomorrow) hours.tomorrowReason else hours.todayReason
        if (reason != null) {
            val words =
                when (reason) {
                    NoGoodTimeReason.HEAT -> R.string.outside_heat
                    NoGoodTimeReason.AIR -> R.string.outside_air
                    NoGoodTimeReason.ZONE -> R.string.outside_zone
                    NoGoodTimeReason.NOT_KNOWN -> R.string.outside_unknown
                }
            Text(stringResource(words), style = look.lead)
        }
        for (window in hours.windows.filter { it.isTomorrow == tomorrow }) {
            val from = if (window.start == report.serverNow) stringResource(R.string.now) else hourName(window.start)
            Text(stringResource(R.string.outside_hours, from, hourName(window.end)), style = look.step)
        }
    }
}

@Composable
private fun hourName(at: Instant) =
    if (at.atZone(CITY_TIME).hour == 0) stringResource(R.string.midnight) else fullHour(at)
