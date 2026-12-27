package io.github.coder7657.epihealth

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Advice
import io.github.coder7657.epihealth.core.CheckedZone
import io.github.coder7657.epihealth.core.Position
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.Warning
import io.github.coder7657.epihealth.core.Zone

@Composable
fun AffectingZone(
    checked: CheckedZone,
    actions: Actions,
) = Panel {
    val zone = checked.zone
    TopLine(zone.severity, zone.hazard, zone.title, checked.position)
    if (checked.position == Position.MAYBE) {
        Text(stringResource(if (checked.metres == null) R.string.zone_maybe_unsure else R.string.zone_maybe))
    }
    if (zone.isKept) Text(stringResource(R.string.kept_zone))
    Small(zone.byAndUntil())
    AdvicePart(zone.advice, actions)
}

@Composable
private fun Zone.byAndUntil(): String {
    val by = createdBy.orEmpty()
    if (by.isEmpty()) return stringResource(R.string.zone_until, time(expiresAt))
    return stringResource(R.string.zone_set_by_until, foreign(by), time(expiresAt))
}

@Composable
fun WeatherWarning(
    warning: Warning,
    actions: Actions,
) = Panel {
    TopLine(warning.severity, warning.hazard, warning.title, position = null)
    if (warning.keptFrom != null) Text(stringResource(R.string.kept_warning))
    AdvicePart(warning.advice, actions)
}

@Composable
fun OtherZone(checked: CheckedZone) =
    Panel {
        val metres = checked.metres
        TopLine(checked.zone.severity, checked.zone.hazard, checked.zone.title, checked.position)
        Text(
            if (metres == null) {
                stringResource(R.string.zone_not_checked)
            } else {
                stringResource(R.string.zone_outside, distance(metres, roundUp = false))
            },
        )
        if (checked.zone.isKept) Text(stringResource(R.string.kept_zone))
        Small(stringResource(R.string.zone_until, time(checked.zone.expiresAt)))
    }

@Composable
fun LaterZone(zone: Zone) =
    Panel {
        TopLine(zone.severity, zone.hazard, zone.title, position = null)
        if (zone.isKept) Text(stringResource(R.string.kept_zone))
        Text(stringResource(R.string.zone_starts, time(zone.startsAt), time(zone.expiresAt)))
    }

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), content = content)
    }

@Composable
private fun TopLine(
    severity: Severity,
    hazard: String,
    title: String,
    position: Position?,
) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Tag(severity, hazard)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
    if (position != null) PositionDrawing(position)
}

@Composable
private fun Tag(
    severity: Severity,
    hazard: String,
) {
    val isDanger = severity == Severity.DANGER
    val paint = (if (isDanger) Mood.DANGER else Mood.CAUTION).paint(if (isSystemInDarkTheme()) 1f else 0f)
    Surface(shape = MaterialTheme.shapes.small, color = paint.back, contentColor = paint.text) {
        Row(Modifier.padding(8.dp, 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            val icon = if (isDanger) R.drawable.ic_danger else R.drawable.ic_caution
            Icon(painterResource(icon), contentDescription = null, Modifier.size(18.dp))
            Text(tag(severity, hazard), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The zone as a ring and the person as a dot. The words next to it say the same, so a screen reader skips it. */
@Composable
private fun PositionDrawing(position: Position) {
    val colour = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(44.dp)) {
        val line = 3.dp.toPx()
        val radius = size.width * 0.32f
        val middle = Offset(size.width * 0.38f, size.height * 0.5f)
        val dashes =
            PathEffect.dashPathEffect(floatArrayOf(line * 1.6f, line * 1.4f)).takeIf { position == Position.MAYBE }
        val dot =
            when (position) {
                Position.INSIDE -> middle
                Position.MAYBE -> middle + Offset(radius, 0f)
                Position.OUTSIDE -> middle + Offset(radius * 1.65f, 0f)
            }
        drawCircle(colour, radius, middle, style = Stroke(line, pathEffect = dashes))
        drawCircle(colour, line * 1.5f, dot)
    }
}

@Composable
private fun AdvicePart(
    advice: Advice?,
    actions: Actions,
) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (advice == null) {
        Small(stringResource(R.string.advice_missing))
        return
    }
    advice.intro?.let { Text(it) }
    advice.items.forEach { item ->
        Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp)) {
            Text("\u2022", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(item)
        }
    }
    Link(stringResource(R.string.advice_from, foreign(advice.source.name)), advice.source, actions)
    advice.source.checkedOn?.let { Small(stringResource(R.string.advice_checked, foreign(it))) }
}

@Composable
fun Link(
    text: String,
    source: Source,
    actions: Actions,
) {
    val url = source.url
    if (url == null) {
        Small(text)
    } else {
        TextButton(
            { actions.openLink(url) },
            Modifier.heightIn(min = 48.dp),
            shape = RectangleShape, // the usual round one cuts into the first letter
            contentPadding = PaddingValues(0.dp),
        ) { Text(text) }
    }
}
