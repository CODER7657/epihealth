package io.github.coder7657.epihealth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.LabelAnswer
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Readings
import io.github.coder7657.epihealth.core.dayAt
import io.github.coder7657.epihealth.core.nightness
import io.github.coder7657.epihealth.core.readings
import io.github.coder7657.epihealth.core.timeOf
import kotlinx.coroutines.delay

/** The hour of the picture before the first answer, and when the time is not known. */
private const val NOON = 12.0

/** What a button on the screen can start. */
class Actions(
    val askLocation: () -> Unit = {},
    val openAppSettings: () -> Unit = {},
    val openLocationSettings: () -> Unit = {},
    val openLink: (String) -> Unit = {},
    val tryAgain: () -> Unit = {},
    val takePhoto: () -> Unit = {},
    val choosePhoto: () -> Unit = {},
)

enum class Page { MAIN, DETAILS, SOURCES, SETTINGS, LABEL, SUGAR, COMPARE, FOOD, TIPS, SYNC, GOOD_TIME }

/** What the person did on the screen, and the pictures that are ready. It outlives a turn of the phone. */
class DayTools(
    val dial: DialState = DialState(),
    val pictures: DayPictures? = null,
    val pace: Pace = Pace(),
    val choices: Choices = Choices(),
    val reader: ReadAloud = ReadAloud(),
    val clicks: DialClicks = DialClicks(),
    val drink: DrinkLabel = DrinkLabel(),
    val opening: Opening = Opening(),
) {
    internal var sync: ChoiceSync? = null
    private var pages by mutableStateOf(listOf(Page.MAIN))
    val comparing = Comparing()
    val page get() = pages.last()

    fun open(page: Page) {
        pages += page
    }

    /** To the page that this one was opened from. */
    fun back() {
        if (pages.size > 1) pages = pages.dropLast(1)
    }

    fun home() {
        pages = listOf(Page.MAIN)
    }
}

/** The answer for one moment of the day, in every form that a page needs. */
data class Shown(
    val state: ScreenState,
    val actions: Actions,
    val tools: DayTools,
    val day: DayView,
    val words: DayWords,
    val paint: Paint,
    val readings: Readings,
    /** The words at every hour that the dial can still show. */
    val allWords: List<DayWords>,
)

@Composable
fun EpiHealthScreen(
    state: ScreenState,
    actions: Actions,
    tools: DayTools = remember { DayTools() },
) {
    val report = state.report
    val now = remember(report) { report.dayAt() }
    tools.dial.follow(now.hour.takeUnless { now.headline == Headline.AskLocation } ?: NOON, now.bands.lastIndex)
    val time by remember(report) {
        derivedStateOf { tools.dial.run { if (stop == 0) null else report.timeOf(stops.at(stop)) } }
    }
    // The pages behind the button are about now.
    val day =
        remember(report, time, tools.page) {
            if (time == null ||
                tools.page != Page.MAIN
            ) {
                now
            } else {
                report.dayAt(time)
            }
        }
    val readings = remember(day) { report.readings(day) }
    val shown =
        Shown(
            state,
            actions,
            tools,
            day,
            state.words(day, tools.choices.showPicture),
            when (tools.page) {
                Page.SUGAR -> SUGAR_PAINT
                Page.COMPARE -> COMPARE_PAINT
                else -> day.paint()
            },
            readings,
            state.wordsOfDay(now),
        )
    if (tools.choices.readAloud) {
        val words = state.words(now, tools.choices.showPicture).spoken
        val hazards = remember(report, now) { report.hazards(now) }
        LaunchedEffect(words, hazards, tools.reader.openings) { tools.reader.hear(now, words, hazards) }
    }
    Play(tools, now)
    BackHandler(tools.page != Page.MAIN) {
        tools.back()
    }
    BoxWithConstraints(
        // The benchmarks find things by their tags.
        Modifier.semantics { testTagsAsResourceId = true }.skipping(tools.opening),
    ) {
        val look = rememberLook(maxWidth, maxHeight)
        Background(shown.paint, look.isWide) {
            when (tools.page) {
                Page.MAIN -> {
                    InsideBars(look) { MainPage(shown, look) { Dial(shown, it) } }
                }

                Page.DETAILS -> {
                    InsideBars(look) { DetailsPage(shown, look) }
                }

                Page.GOOD_TIME -> {
                    InsideBars(look) { GoodTimePage(shown, look) }
                }

                Page.SOURCES -> {
                    InsideBars(look) { SourcesPage(shown, look) }
                }

                Page.SETTINGS -> {
                    InsideBars(look) { SettingsPage(shown, look) }
                }

                Page.SYNC -> {
                    InsideBars(look) { SyncPage(shown, look) }
                }

                Page.LABEL -> {
                    InsideBars(look) { LabelPage(shown, look) }
                }

                Page.COMPARE -> {
                    InsideBars(look) { ComparePage(tools.comparing, actions, look) }
                }

                Page.FOOD -> {
                    InsideBars(look) { FoodPage(shown, look) }
                }

                Page.TIPS -> {
                    InsideBars(look) { TipsPage(shown, look) }
                }

                Page.SUGAR -> {
                    InsideBars(
                        look,
                    ) { (tools.drink.answer as? LabelAnswer.Sugar)?.let { SugarPage(shown, it, look) } }
                }
            }
        }
    }
}

/** A low screen, such as a phone on its side, has the words beside the dial too. */
@Composable
private fun rememberLook(
    width: Dp,
    height: Dp,
): Look {
    val fontScale = LocalDensity.current.fontScale
    val isLow = width > height && height < 600.dp
    return remember(width, fontScale, isLow) {
        Look(width, fontScale, isWide = isLow || width >= 900.dp, isLarge = width >= 600.dp && !isLow)
    }
}

/** The status bar lies over the empty top of the page, where the design has room for it. */
@Composable
private fun InsideBars(
    look: Look,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val top = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
    val bottom =
        WindowInsets.safeDrawing
            .only(WindowInsetsSides.Bottom)
            .asPaddingValues()
            .calculateBottomPadding()
    val hasKeyboard = WindowInsets.ime.getBottom(density) > 0
    val room = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    Box(
        room.padding(
            top = maxOf(0.dp, top + 4.dp - look.top),
            // The empty end of a page may lie under the bar, but a field that is typed in must not.
            bottom = if (hasKeyboard) bottom else maxOf(0.dp, bottom + 8.dp - look.bottom),
        ),
    ) { content() }
}

/** As dark as the hour, and the same whether the phone is in dark mode or not. The hour of fog isn't known. */
fun DayView.paint(): Paint {
    val isFog = overlay == Overlay.FOG && !(canTurn && headline == Headline.CantCheck)
    return mood.paint(if (isFog) 0f else hour?.let(::nightness)?.toFloat() ?: 0f)
}

/** Each different text once. */
@Composable
private fun ScreenState.wordsOfDay(now: DayView): List<DayWords> {
    if (!now.canTurn) return emptyList()
    val days =
        remember(report) {
            ((now.hour ?: 0.0).toInt() until now.bands.size)
                .map { report.dayAt(report.timeOf(it.toDouble())) }
        }
    // A later hour has fewer words, so the longest can be those of now.
    return (listOf(now) + days).map { words(it) }.distinctBy { listOf(it.sentence, it.lead, it.source) }
}

@Composable
private fun Play(
    tools: DayTools,
    now: DayView,
) {
    val opening = tools.opening
    val view = LocalView.current
    // Before the first answer the ring may already show the hour, because the server's time comes first.
    val hour by rememberUpdatedState(now.hour.takeIf { now.hasHours() })
    LaunchedEffect(opening) {
        opening.play({ tools.pictures?.isReady != false }, { hour }) { tools.clicks.click(view) }
    }
    val isOver = !opening.isRunning && now.headline != Headline.Checking
    LaunchedEffect(isOver) {
        if (!isOver || !opening.isShown) return@LaunchedEffect
        delay(FOG_LIFTS_MS.toLong())
        opening.close()
    }
}

/** Any touch or key ends the opening, and still does what it is meant to do. */
private fun Modifier.skipping(opening: Opening) =
    pointerInput(opening) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                opening.skip()
            }
        }
    }.onPreviewKeyEvent {
        opening.skip()
        false
    }

@Composable
private fun Dial(
    shown: Shown,
    modifier: Modifier,
) {
    // While the first answer is on its way there is nothing to show, except the glass of the opening.
    val isChecking = shown.day.headline == Headline.Checking
    if ((isChecking && !shown.tools.opening.isShown) || !shown.tools.choices.showPicture) return Spacer(modifier)
    DayScene(
        shown.day.scene(),
        shown.words.time,
        shown.tools.dial,
        shown.tools.pictures,
        shown.tools.pace,
        shown.tools.clicks,
        shown.actions.tryAgain.takeIf { !isChecking && shown.day.canWipe(shown.state.report) },
        shown.tools.opening,
        modifier,
    )
}
