package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Headline
import kotlin.math.roundToInt

private val SMALLEST_DIAL = 170.dp

/** Its page has more buttons. */
private val SMALLEST_FOG = 150.dp
val WIDEST_BUTTON = 360.dp
private val SIDE_ROOM = 24.dp

/** Where Archivo's letters stand in a line that is as high as they are, from its top. */
private const val BASELINE = 0.813f

/** One page without scrolling: the words, the dial, one line and one button. Only very large text makes it scroll. */
@Composable
fun MainPage(
    shown: Shown,
    look: Look,
    dial: @Composable (Modifier) -> Unit,
) = OnePage(
    look,
    words = { TopWords(shown.words, look, shown.tools.dial.isMoving) },
    under = { UnderDial(shown, look) },
    longest = { shown.allWords.map { { Lines(it, look) } } },
    smallest = if (shown.day.canTurn && shown.day.headline != Headline.CantCheck) SMALLEST_DIAL else SMALLEST_FOG,
    dial = dial,
)

@Composable
fun OnePage(
    look: Look,
    words: @Composable () -> Unit,
    under: @Composable () -> Unit,
    /** Other words that this page can come to show. */
    longest: () -> List<@Composable () -> Unit> = { emptyList() },
    smallest: Dp = SMALLEST_DIAL,
    dial: @Composable (Modifier) -> Unit,
) {
    if (look.isWide) {
        Row(
            Modifier.fillMaxSize().padding(look.margin, look.top, look.margin, look.bottom),
            Arrangement.spacedBy(40.dp),
        ) {
            BoxWithConstraints(Modifier.weight(look.wordShare).fillMaxHeight()) {
                val height = maxHeight
                Column(
                    Modifier.testTag("page").verticalScroll(rememberScrollState()).heightIn(min = height),
                    Arrangement.Center,
                ) {
                    words()
                    under()
                }
            }
            dial(Modifier.weight(1f).fillMaxHeight().wider(SIDE_ROOM))
        }
    } else {
        BoxWithConstraints {
            val height = maxHeight
            Column(Modifier.testTag("page").verticalScroll(rememberScrollState())) {
                val sides = Modifier.padding(horizontal = look.margin)
                Stack(
                    height,
                    smallest,
                    { Box(sides.padding(top = look.top)) { words() } },
                    { longest().forEach { Box(sides.padding(top = look.top)) { it() } } },
                    { Box(sides.padding(bottom = look.bottom)) { under() } },
                    { dial(Modifier.fillMaxSize()) },
                )
            }
        }
    }
}

/** The dial may use the empty space beside its column, because its picture has air on both sides. */
private fun Modifier.wider(side: Dp) =
    layout { dial, constraints ->
        val more = side.roundToPx()
        val placed = dial.measure(Constraints.fixed(constraints.maxWidth + 2 * more, constraints.maxHeight))
        layout(constraints.maxWidth, constraints.maxHeight) { placed.place(-more, 0) }
    }

/**
 * The dial gets what is left of the [height]. The [longest] words of the day are only measured, so that the dial
 * keeps its size and place while it is turned and the words change. A new answer can need more or less room.
 */
@Composable
private fun Stack(
    height: Dp,
    smallest: Dp,
    words: @Composable () -> Unit,
    longest: @Composable () -> Unit,
    under: @Composable () -> Unit,
    dial: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val glide = remember { Glide(scope) }
    Layout(listOf(words, longest, under, dial)) { (words, longest, under, dial), constraints ->
        val natural = Constraints(maxWidth = constraints.maxWidth)
        val above = words.map { it.measure(natural) }
        val below = under.map { it.measure(natural) }
        val top = (above + longest.map { it.measure(natural) }).maxOf { it.height }
        val bottom = below.sumOf { it.height }
        val size = maxOf(height.roundToPx() - top - bottom, smallest.roundToPx())
        val place = glide.to(top, top + size, IntSize(constraints.maxWidth, height.roundToPx()))
        val middle = dial.map { it.measure(Constraints.fixed(constraints.maxWidth, place.height)) }
        layout(constraints.maxWidth, top + size + bottom) {
            middle.forEach { it.place(0, place.top) }
            above.forEach { it.place(0, 0) }
            below.forEach { it.place(0, top + size) }
        }
    }
}

/** For a screen reader it is one piece. It is said once the dial rests, and not at every step on the way. */
@Composable
fun TopWords(
    words: DayWords,
    look: Look,
    isMoving: Boolean,
) {
    var spoken by remember { mutableStateOf(words.spoken) }
    if (!isMoving && spoken != words.spoken) spoken = words.spoken
    Box(
        Modifier.fillMaxWidth().testTag("status").clearAndSetSemantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
            heading()
        },
    ) { Lines(words, look) }
}

@Composable
private fun Lines(
    words: DayWords,
    look: Look,
) = Column(Modifier.clearAndSetSemantics {}) {
    Text(words.time, style = look.time)
    BigTitle(listOfNotNull(words.title, words.titleEnd).joinToString("\n"), look)
    if (words.lead.isNotEmpty()) Text(words.lead, style = look.lead)
    words.source?.let { Text(it, Modifier.padding(top = 4.dp), style = look.source) }
}

/** Large letters have room on their left side, so they start a little farther left to stand under the small ones. */
@Composable
fun BigTitle(
    text: String,
    look: Look,
    modifier: Modifier = Modifier,
) {
    val size = with(LocalDensity.current) { look.title.fontSize.toPx() }
    Text(
        text,
        modifier.padding(top = 8.dp, bottom = 12.dp).layout { words, constraints ->
            val placed = words.measure(constraints)
            // Android keeps room above and below letters that are as high as their line. The design has none.
            val first = placed[FirstBaseline]
            val height = placed[LastBaseline] - first + size.roundToInt()
            layout(placed.width, height) {
                placed.place((-0.04f * size).roundToInt(), (BASELINE * size).roundToInt() - first)
            }
        },
        style = look.title,
    )
}

@Composable
private fun UnderDial(
    shown: Shown,
    look: Look,
) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (look.isLow) 12.dp else 16.dp)) {
    val day = shown.day
    if (day.canTurn || day.mood != Mood.UNKNOWN || day.dangerTomorrow != null) NowLine(shown, look)
    Buttons(shown, look)
    if (shown.day.headline == Headline.Checking && shown.tools.opening.isShown) RoomForAnswer(shown, look)
}

/** As high as what comes with the first answer, so that the glass doesn't move then. */
@Composable
private fun RoomForAnswer(
    shown: Shown,
    look: Look,
) = Column(Modifier.alpha(0f).clearAndSetSemantics {}, Arrangement.spacedBy(16.dp)) {
    NowLine(shown, look)
    BigButton(R.string.more, look, shown.paint, {}, isEnabled = false)
}

/** The heat and the air in a few words. Its room stays the same, so that nothing moves while the dial turns. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowLine(
    shown: Shown,
    look: Look,
) = Column(Modifier.fillMaxWidth().padding(top = look.lineSpace)) {
    val side = if (look.isWide) Alignment.Start else Alignment.CenterHorizontally
    val readings = shown.readings
    FlowRow(
        Modifier.fillMaxWidth().testTag("line"),
        Arrangement.spacedBy(24.dp, side),
    ) {
        val degrees = readings.heat?.let { degrees(it.value) }
        val at = shown.day.at
        Text(
            when {
                degrees == null -> stringResource(R.string.line_heat_unknown)
                shown.day.isLater && at != null -> stringResource(R.string.line_heat_at, degrees, clock(at))
                else -> stringResource(R.string.line_heat_now, degrees)
            },
            style = look.line,
        )
        if (!shown.day.isLater) {
            Text(readings.air?.word?.sentence() ?: stringResource(R.string.line_air_unknown), style = look.line)
        }
    }
    val danger = shown.day.dangerTomorrow
    if (danger != null) {
        UnderLine(danger.words(), look.lead, look, !shown.day.isLater, Modifier.testTag("tomorrow"))
    } else if (!look.isLow) {
        val isNew = shown.tools.choices.showPicture && shown.day.canTurn && !shown.tools.dial.wasTurned
        UnderLine(stringResource(R.string.turn_dial), look.hint, look, isNew)
    }
}

/** Its room stays when it isn't shown. */
@Composable
private fun UnderLine(
    text: String,
    style: TextStyle,
    look: Look,
    isShown: Boolean,
    modifier: Modifier = Modifier,
) = Text(
    text,
    modifier
        .fillMaxWidth()
        .padding(top = 4.dp)
        .then(if (isShown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}),
    textAlign = if (look.isWide) TextAlign.Start else TextAlign.Center,
    style = style,
)

@Composable
private fun Buttons(
    shown: Shown,
    look: Look,
) {
    val scope = rememberCoroutineScope()
    val (state, actions, tools) = shown
    val step = state.step(shown.day, tools.dial.isTurned) ?: return
    val (text, onClick) =
        when (step) {
            Step.BACK_TO_NOW -> R.string.back_to_now to { tools.dial.backToNow(scope) }
            Step.USE_LOCATION -> R.string.use_location to actions.askLocation
            Step.LOCATION_SETTINGS -> R.string.open_location_settings to actions.openLocationSettings
            Step.APP_SETTINGS -> R.string.open_app_settings to actions.openAppSettings
            Step.TRY_AGAIN -> (if (state.isAsking) R.string.trying else R.string.try_again) to actions.tryAgain
            Step.WHAT_TO_DO -> R.string.what_to_do to { tools.open(Page.DETAILS) }
            Step.MORE -> R.string.more to { tools.open(Page.DETAILS) }
        }
    Column(
        if (look.isWide) Modifier.widthIn(max = WIDEST_BUTTON) else Modifier,
        Arrangement.spacedBy(if (look.isLow) 4.dp else 12.dp),
    ) {
        BigButton(text, look, shown.paint, onClick, isEnabled = step != Step.TRY_AGAIN || !state.isAsking)
        if (step == Step.APP_SETTINGS) {
            // Android can't tell "never ask again" from a question that was only closed.
            BigButton(R.string.ask_again, look, shown.paint, actions.askLocation, isSecond = true)
        }
        if (step == Step.USE_LOCATION) Text(stringResource(R.string.privacy_note), style = look.source)
        if (shown.day.headline == Headline.CantCheck && step != Step.BACK_TO_NOW) {
            BigButton(R.string.more, look, shown.paint, { tools.open(Page.DETAILS) }, isSecond = true)
        }
    }
}
