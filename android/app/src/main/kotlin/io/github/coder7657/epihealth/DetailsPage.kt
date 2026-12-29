package io.github.coder7657.epihealth

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Advice
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Reading
import io.github.coder7657.epihealth.core.Report
import io.github.coder7657.epihealth.core.Severity
import io.github.coder7657.epihealth.core.Source

/** Longer lines are hard to read. */
val READABLE = 512.dp

private val NUMBER_GAP = 12.dp

/** On a very narrow phone, so that the four numbers still stand in one row. */
private val SMALL_NUMBER_GAP = 6.dp

/** The page behind the button: the official advice, the four numbers, and the way to the sources. */
@Composable
fun DetailsPage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("details")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
) {
    val isWarning =
        shown.day.headline != Headline.CantCheck && (shown.day.severity != null || shown.day.heatWarning != null)
    // The page can be open for long. A new danger is said, and changes the colour of the page.
    Text(shown.words.sentence, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = look.time)
    BigTitle(
        stringResource(if (isWarning) R.string.what_to_do else R.string.more),
        look,
        Modifier.semantics { heading() },
    )
    val main = shown.day.officialAdvice()
    val others = shown.state.report.otherAdvice(shown.day)
    main?.let { AdviceRows(it, shown, look) }
    if (isWarning && main == null) Text(stringResource(R.string.advice_missing), style = look.lead)
    Column(Modifier.padding(top = if (main == null) 8.dp else 20.dp)) {
        others.forEach { OtherAdvice(it, shown, look) }
    }
    TipsForYou(shown, look)
    if (shown.state.access == Access.APPROXIMATE) PreciseLocation(shown, look)
    Numbers(shown, look)
    Column(Modifier.padding(top = 28.dp)) {
        val pages =
            listOf(
                Page.GOOD_TIME to R.string.good_time,
                Page.LABEL to R.string.check_label,
                Page.COMPARE to R.string.compare_title,
                Page.TIPS to R.string.tips_title,
                Page.SOURCES to R.string.sources,
                Page.SETTINGS to R.string.settings,
            )
        for ((page, name) in pages) {
            PageRow(shown.paint, { shown.tools.open(page) }) { Text(stringResource(name), style = look.row) }
        }
    }
}

private class Other(
    val severity: Severity,
    val hazard: String,
    /** The name of an official zone. Null for a warning. */
    val zone: String?,
    val advice: Advice?,
)

/** Everything else that holds now, the worst first and the sun last, and the same advice only once. */
private fun Report.otherAdvice(day: DayView): List<Other> {
    val headline = day.headline
    val main =
        when (headline) {
            is Headline.InZone -> headline.zone.zone

            is Headline.Warned -> headline.warning

            // Known warnings can stand beside it, and none of them is the main one.
            Headline.CantCheck -> null

            else -> day.heatWarning
        }
    val zones =
        affecting.map { it.zone }.filter { it != main }.map {
            Other(
                it.severity,
                it.hazard,
                it.title,
                it.advice,
            )
        }
    val warnings =
        warningsHere
            .filter { it != main }
            .sortedBy { it.isQuiet }
            .map { Other(it.severity, it.hazard, null, it.advice) }
    return (zones + warnings)
        .sortedByDescending { it.severity }
        .distinctBy { it.advice?.words ?: (it.hazard to it.zone) }
        .filter { it.advice == null || it.advice.words != day.advice?.words }
}

private val Advice.words get() = items to source.name

/** One row for a whole warning. A tap opens its advice exactly as its source wrote it. */
@Composable
private fun OtherAdvice(
    other: Other,
    shown: Shown,
    look: Look,
) {
    val name = other.name()
    var isOpen by rememberSaveable(name) { mutableStateOf(false) }
    PageRow(shown.paint, { isOpen = !isOpen }) {
        Text(name, style = look.row)
        if (isOpen) {
            val advice = other.advice
            val all =
                if (advice == null) {
                    listOf(stringResource(R.string.advice_missing))
                } else {
                    listOfNotNull(advice.intro) + advice.items
                }
            for (words in all) {
                Text(words, Modifier.padding(top = 6.dp), style = look.lead)
            }
        }
    }
    if (isOpen && other.advice != null) {
        AdviceSource(other.advice.source, shown, look)
        if (other.advice.items.any(::needsDoctorNote)) DoctorNote(look)
    }
}

@Composable
private fun Other.name() =
    when {
        zone != null -> about(hazard, zone)
        hazard == "heat" -> stringResource(R.string.for_heat)
        hazard == "air" -> stringResource(R.string.for_air)
        hazard == "uv" -> stringResource(R.string.for_sun)
        else -> hazardName(hazard)
    }

@Composable
private fun AdviceRows(
    advice: Advice,
    shown: Shown,
    look: Look,
) = Column(Modifier.padding(top = 8.dp)) {
    advice.intro?.let { Text(it, Modifier.padding(bottom = 12.dp), style = look.lead) }
    advice.items.forEach { AdviceRow(it, advice.source, shown, look) }
    Text(
        stringResource(R.string.tap_for_words, shortName(advice.source)),
        Modifier.padding(top = 4.dp),
        style = look.source,
    )
}

/** Our short title. A tap opens the sentence exactly as its source wrote it. */
@Composable
private fun AdviceRow(
    words: String,
    source: Source,
    shown: Shown,
    look: Look,
) {
    var isOpen by rememberSaveable(words) { mutableStateOf(false) }
    val title = shortTitle(words)
    PageRow(shown.paint, { isOpen = !isOpen }) {
        Text(title ?: words, style = if (title == null) look.row else look.step)
        if (isOpen && title != null) Text(words, Modifier.padding(top = 6.dp), style = look.lead)
    }
    if (isOpen) {
        AdviceSource(source, shown, look)
        if (needsDoctorNote(words)) DoctorNote(look)
    }
}

/** Our own words, so it stays apart from what the source wrote. */
@Composable
private fun DoctorNote(look: Look) =
    Text(stringResource(R.string.doctor_note), Modifier.padding(bottom = 12.dp), style = look.lead)

@Composable
private fun AdviceSource(
    source: Source,
    shown: Shown,
    look: Look,
) {
    SourceLink(stringResource(R.string.open_source, foreign(source.name)), source, shown.actions, look)
    source.checkedOn?.let {
        Text(
            stringResource(R.string.advice_checked, date(it)),
            Modifier.padding(bottom = 12.dp),
            style = look.source,
        )
    }
}

/** A line above it, and room for a finger. */
@Composable
fun PageRow(
    paint: Paint,
    onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    PageLine(paint)
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 62.5.dp)
            .padding(vertical = 11.dp),
        Arrangement.Center,
        content = content,
    )
}

@Composable
fun SourceLink(
    text: String,
    source: Source,
    actions: Actions,
    look: Look,
) {
    val url = source.url
    if (url == null) {
        Text(text, style = look.source)
    } else {
        Box(
            Modifier.clickable(role = Role.Button) { actions.openLink(url) }.heightIn(min = 48.dp),
            Alignment.CenterStart,
        ) { Text(text, style = look.body.copy(textDecoration = TextDecoration.Underline)) }
    }
}

@Composable
private fun PreciseLocation(
    shown: Shown,
    look: Look,
) = Column(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.approximate_note), style = look.lead)
    if (shown.state.isBlocked) {
        BigButton(R.string.open_app_settings, look, shown.paint, shown.actions.openAppSettings)
    } else {
        BigButton(R.string.allow_precise, look, shown.paint, shown.actions.askLocation)
    }
}

private class Number(
    val name: Int,
    val value: String?,
    val word: String?,
)

/** Four in a row, or fewer when the letters are large. */
@Composable
private fun Numbers(
    shown: Shown,
    look: Look,
) = Column(Modifier.padding(top = 20.dp)) {
    val readings = shown.readings
    val isHeatDay = shown.day.heatWarning != null
    val numbers =
        listOf(
            number(R.string.heat_now, readings.heat, { degrees(it) }) { it.word(isHeatDay) },
            number(R.string.highest, readings.highest, { degrees(it) }) { it.word(isHeatDay) },
            number(R.string.sun_now, readings.sun, { number(it.toDouble(), 0) }) { it.word() },
            number(R.string.air_now, readings.air, { number(it.toDouble(), 0) }) { it.word() },
        )
    PageLine(shown.paint, 2.dp)
    val needs = numbers.map { it.width(look) }
    BoxWithConstraints(Modifier.padding(top = 16.dp).testTag("numbers")) {
        // As many in a row as fit without breaking a word.
        val (columns, gap) =
            listOf(4 to NUMBER_GAP, 4 to SMALL_NUMBER_GAP, 2 to NUMBER_GAP, 1 to NUMBER_GAP).first { (count, gap) ->
                val room = maxWidth - gap * (count - 1)
                count == 1 || needs.chunked(count).all { row -> row.fold(0.dp, Dp::plus) <= room }
            }
        val isEven = needs.all { it <= (maxWidth - gap * (columns - 1)) / columns }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            numbers.zip(needs).chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for ((number, need) in row) {
                        NumberColumn(number, look, Modifier.weight(if (isEven || columns == 1) 1f else need.value))
                    }
                }
            }
        }
    }
}

@Composable
private fun <N, W> number(
    name: Int,
    reading: Reading<N, W>?,
    value: @Composable (N) -> String,
    word: @Composable (W) -> String,
) = Number(name, reading?.let { value(it.value) }, reading?.let { word(it.word) })

/** Its name stays on one line, so that the numbers stand level. The word under a number may break at a space. */
@Composable
private fun Number.width(look: Look): Dp {
    val measurer = rememberTextMeasurer()
    val words =
        listOf(stringResource(name) to look.numberName, (value ?: "\u2013") to look.number) +
            (word ?: stringResource(R.string.not_known)).split(' ').map { it to look.numberWord }
    val widest = words.maxOf { (text, style) -> measurer.measure(text, style, softWrap = false).size.width }
    return with(LocalDensity.current) { (widest + 1).toDp() }
}

@Composable
private fun NumberColumn(
    number: Number,
    look: Look,
    modifier: Modifier,
) = Column(modifier.semantics(mergeDescendants = true) {}) {
    Text(stringResource(number.name), style = look.numberName)
    Text(number.value ?: "\u2013", softWrap = false, style = look.number)
    Text(number.word ?: stringResource(R.string.not_known), style = look.numberWord)
}
