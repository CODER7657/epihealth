package io.github.coder7657.epihealth

import android.graphics.Canvas
import android.graphics.Path
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.withTranslation
import io.github.coder7657.epihealth.core.Band
import io.github.coder7657.epihealth.core.DayView
import io.github.coder7657.epihealth.core.Headline
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Pictures
import io.github.coder7657.epihealth.core.Ring
import io.github.coder7657.epihealth.core.Run
import io.github.coder7657.epihealth.core.runs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sign

private const val ENOUGH_WIPED = 260f
private const val FOG_AGAIN_MS = 1_600L
private const val SMOKE_SECONDS = 20f

/** From the glass of the opening to the first answer. */
const val FOG_LIFTS_MS = 300
private const val COMES_FROM = 60f

/** The time is known, also while the first answer is on its way. */
fun DayView.hasHours() = hour != null && (canTurn || headline == Headline.Checking)

fun DayView.scene(): Scene {
    val isNight = hour?.let { it >= 20.5 || it < 5 } == true
    return Scene(
        runs = if (canTurn) bands.runs() else emptyList<Run>().takeIf { hasHours() },
        overlay = overlay,
        spot =
            when {
                // Beside heat, moderate air changes nothing in the picture, and in a heat danger the shade comes first.
                air != null && headline !is Headline.Heat && headline !is Headline.Cooler -> Spot.HOME

                severity != null -> Spot.SHADE

                isNight -> Spot.HOME

                else -> Spot.OUTSIDE
            },
        isHeatDay = heatWarning != null,
        isHeatTomorrow = isHeatTomorrow,
    )
}

/** Fits the drawing into any space, at the bottom and in the middle. */
private class Fit(
    size: Size,
) {
    val scale = minOf(size.width / ScenePainter.WIDTH, size.height / ScenePainter.HEIGHT)
    val left = (size.width - ScenePainter.WIDTH * scale) / 2
    val top = size.height - (ScenePainter.TOP + ScenePainter.HEIGHT) * scale

    /** From a point on the screen to one in the pictures. */
    fun x(px: Float) = ((px - left) / scale - ScenePainter.LEFT_OF_WORLD) / ScenePainter.PART

    fun y(px: Float) = ((px - top) / scale - ScenePainter.TOP_OF_WORLD) / ScenePainter.PART
}

/** The world under the glass, and the ring of hours that a finger can turn. */
@Composable
fun DayScene(
    scene: Scene,
    time: String,
    dial: DialState,
    pictures: DayPictures?,
    pace: Pace,
    clicks: DialClicks,
    /** Null when there is nothing to try again. */
    onWiped: (() -> Unit)?,
    opening: Opening,
    modifier: Modifier = Modifier,
) {
    val painter = rememberPainter(scene.isHeatDay, scene.isHeatTomorrow)
    val moment = remember { Moment() }
    val wiped = remember { Path() }
    var wipes by remember { mutableIntStateOf(0) }
    val smoke = smokeTime(scene.overlay == Overlay.SMOKE && !pace.isSlow)
    val feet by animateValueAsState(Offset(scene.spot.x, scene.spot.y), Offset.VectorConverter, spring(stiffness = 60f))
    val shown = pictures.takeUnless { pace.isSlow }

    val view = LocalView.current
    DisposableEffect(dial, clicks, view) {
        dial.onHour = { clicks.click(view) }
        onDispose { dial.onHour = {} }
    }
    LaunchedEffect(shown) {
        var last = 0.0
        if (shown == null) return@LaunchedEffect
        snapshotFlow { Pictures.positionAt(dial.hour) }.collect {
            val hour = dial.hour
            shown.aim(it, isBackwards = hour < last)
            last = hour
        }
    }
    LaunchedEffect(Unit) {
        // Only while it moves: a finger that rests on the dial costs no time.
        snapshotFlow { dial.hour }.collect {
            pace.measure()
        }
    }
    LaunchedEffect(wipes) {
        if (wipes == 0) return@LaunchedEffect
        delay(FOG_AGAIN_MS)
        wiped.rewind()
        wipes = 0
    }

    val lifting by animateFloatAsState(if (scene.overlay == Overlay.FOG) 1f else 0f, tween(FOG_LIFTS_MS))
    val turning = if (scene.runs.isNullOrEmpty()) Modifier else Modifier.turning(dial, time)
    val wiping =
        if (scene.runs == null && scene.overlay == Overlay.FOG && onWiped != null) {
            Modifier.wiping(wiped, onWiped) { wipes++ }
        } else {
            Modifier
        }
    WorldCanvas(
        modifier
            .testTag("dial")
            .comingIn(opening)
            .then(turning)
            .then(wiping),
        pace::giveUp,
    ) {
        moment.hour = dial.hour
        moment.turn = opening.turn(dial.now)
        moment.rise = opening.rise
        moment.kite = opening.kite
        moment.fog =
            if (scene.overlay == Overlay.FOG) {
                1f
            } else if (opening.isShown) {
                lifting
            } else {
                0f
            }
        moment.now = dial.now
        moment.x = feet.x
        moment.y = feet.y
        moment.height = heightAt(feet)
        moment.smoke = smoke.value
        pictures?.version // drawn again when a picture comes
        painter.draw(it, scene, moment, shown, wiped.takeIf { wipes > 0 })
    }
}

private fun Modifier.comingIn(opening: Opening) =
    graphicsLayer {
        alpha = opening.dome
        translationY = (1 - opening.dome) * COMES_FROM
    }

/** A canvas with the units of the pictures. */
@Composable
fun WorldCanvas(
    modifier: Modifier,
    onFailure: () -> Unit = {},
    draw: (Canvas) -> Unit,
) = Spacer(
    modifier.drawWithCache {
        val fit = Fit(size)
        onDrawBehind {
            drawIntoCanvas {
                it.nativeCanvas.withTranslation(fit.left, fit.top) {
                    scale(fit.scale, fit.scale)
                    try {
                        draw(this)
                    } catch (_: RuntimeException) {
                        // The words say everything. A drawing that fails must not take them away.
                        onFailure()
                    }
                }
            }
        }
    },
)

@Composable
fun rememberPainter(
    isHeatDay: Boolean,
    isHeatTomorrow: Boolean = false,
): ScenePainter {
    val context = LocalContext.current
    val words =
        RingWords(
            bandWords(isHeatDay),
            stringResource(R.string.am),
            stringResource(R.string.pm),
            bandWords(isHeatTomorrow).mapValues { listOf(stringResource(R.string.ring_tomorrow, it.value), it.value) },
        )
    return remember(context, words) {
        ScenePainter(RingPainter(words, ResourcesCompat.getFont(context, R.font.archivo)))
    }
}

@Composable
private fun bandWords(isHeatDay: Boolean) =
    mapOf(
        Band.DANGER to stringResource(R.string.severity_danger),
        Band.CAUTION to stringResource(R.string.severity_caution),
        Band.BELOW to stringResource(if (isHeatDay) R.string.heat_cooler else R.string.no_warning),
        Band.UNKNOWN to stringResource(R.string.not_known),
    )

/** The person looks a little smaller farther back. */
private fun heightAt(feet: Offset): Float {
    val far = Spot.HOME
    val near = Spot.OUTSIDE
    return far.height + (near.height - far.height) * ((feet.y - far.y) / (near.y - far.y))
}

/** The smoke drifts for a while and then rests, so that a phone on the table isn't kept busy. */
@Composable
private fun smokeTime(isSmoky: Boolean): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isSmoky) {
        if (!isSmoky || currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        val start = withFrameNanos { it } - (time.floatValue * 1e9f).toLong()
        while (time.floatValue < SMOKE_SECONDS) {
            withFrameNanos { time.floatValue = (it - start) / 1e9f }
            delay(20) // about 30 frames each second are enough
        }
    }
    return time
}

@Composable
private fun Modifier.turning(
    dial: DialState,
    time: String,
): Modifier {
    val scope = rememberCoroutineScope()
    val name = stringResource(R.string.dial_name)
    return this
        .semantics {
            contentDescription = name
            stateDescription = time
            // In stops and not in hours, because now lies between two hours.
            val count = dial.stops.count
            if (count > 0) {
                progressBarRangeInfo = ProgressBarRangeInfo(dial.stop.toFloat(), 0f..count.toFloat(), count - 1)
                setProgress {
                    if (it.isFinite()) dial.goTo(stopFrom(dial.stop, it))
                    it.isFinite()
                }
            }
        }.onKeyEvent {
            val side =
                when (it.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> 0
                }
            if (side != 0 && it.type == KeyEventType.KeyDown) dial.goTo(dial.stop + side)
            side != 0
        }.focusable()
        .pointerInput(dial) { turnWithFinger(dial) { speed -> dial.release(scope, speed) } }
}

/** However small the way is, it is at least one stop. */
private fun stopFrom(
    stop: Int,
    wanted: Float,
): Int {
    val next = wanted.roundToInt()
    return if (next == stop) stop + sign(wanted - stop).toInt() else next
}

private suspend fun PointerInputScope.turnWithFinger(
    dial: DialState,
    onRelease: (Double) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    dial.grab()
    val fit = Fit(Size(size.width.toFloat(), size.height.toFloat()))
    val speed = VelocityTracker().apply { addPointerInputChange(down) }

    fun hours(
        from: Float,
        to: Float,
    ) = Ring.hoursBetween(fit.x(from).toDouble(), fit.x(to).toDouble())
    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
    if (start == null) return@awaitEachGesture
    var x = start.position.x
    var isLifted = false
    try {
        dial.turn(0.0)
        isLifted =
            horizontalDrag(start.id) {
                speed.addPointerInputChange(it)
                dial.turn(hours(x, it.position.x))
                x = it.position.x
                it.consume()
            }
    } finally {
        // Also when the screen is turned, or a call comes in the middle of it.
        val perSecond = if (isLifted) speed.calculateVelocity().x else 0f
        onRelease(hours(x, x + perSecond / 100) * 100)
    }
}

@Composable
private fun Modifier.wiping(
    wiped: Path,
    onWiped: () -> Unit,
    onChange: () -> Unit,
): Modifier {
    val tryAgain by rememberUpdatedState(onWiped)
    val changed by rememberUpdatedState(onChange)
    return pointerInput(wiped) {
        val fit = Fit(Size(size.width.toFloat(), size.height.toFloat()))
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val start =
                awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    ?: return@awaitEachGesture
            wiped.moveTo(fit.x(start.position.x), fit.y(start.position.y))
            var way = 0f
            horizontalDrag(start.id) {
                wiped.lineTo(fit.x(it.position.x), fit.y(it.position.y))
                val before = way
                way += it.positionChange().getDistance() / fit.scale
                if (before < ENOUGH_WIPED && way >= ENOUGH_WIPED) tryAgain()
                changed()
                it.consume()
            }
        }
    }
}
