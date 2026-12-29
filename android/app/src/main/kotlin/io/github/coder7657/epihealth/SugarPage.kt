package io.github.coder7657.epihealth

import android.graphics.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Advice
import io.github.coder7657.epihealth.core.GRAMS_IN_CUBE
import io.github.coder7657.epihealth.core.LabelAnswer
import io.github.coder7657.epihealth.core.Overlay
import io.github.coder7657.epihealth.core.Pictures
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.dayAt
import kotlin.math.ceil
import kotlin.math.floor

/** The light of the picture. A drink has no hour. */
private const val MORNING = 9.5
private const val FALL_MS = 1_400

/** One of the "Don'ts" of the advisory, word for word. It has no number for a large amount, so we have none. */
private val DRINKS_IN_HEAT =
    Advice(
        intro = null,
        items =
            listOf(
                "Avoid alcohol, tea, coffee and carbonated soft drinks or drinks with large amount of sugar- as " +
                    "these actually, lead to loss of more body fluid or may cause stomach cramps",
            ),
        source =
            Source(
                "Ministry of Health and Family Welfare, India: Heatwave advisory 2026",
                "https://ncdc.mohfw.gov.in/uploads/pdf/" +
                    "5.%20Public%20Health%20Advisory_Extreme%20HeatHeatwave.pdf",
                "2026-12-27",
            ),
    )

/** Only for a heat that was found where the person is. */
private fun Shown.isHot() = day.heatWarning != null || state.report.affecting.any { it.zone.hazard == "heat" }

/** How much sugar is in the drink. It gives no verdict, because the official limits differ. */
@Composable
fun SugarPage(
    shown: Shown,
    sugar: LabelAnswer.Sugar,
    look: Look,
) {
    val words = sugar.words(shown.tools.choices.showPicture)
    OnePage(
        look,
        words = {
            Column {
                TopWords(words, look, isMoving = false)
                if (shown.isHot()) HeatAdvice(shown, look)
            }
        },
        under = {
            Column(
                if (look.isWide) Modifier.widthIn(max = WIDEST_BUTTON) else Modifier,
                Arrangement.spacedBy(12.dp),
            ) {
                BigButton(
                    R.string.compare_another,
                    look,
                    shown.paint,
                    {
                        shown.tools.comparing.start(draftOfLabel(shown.tools.drink))
                        shown.tools.open(Page.COMPARE)
                    },
                    isSecond = true,
                )
                BigButton(R.string.back_to_day, look, shown.paint, {
                    shown.tools.home()
                    shown.tools.drink.clear()
                })
            }
        },
    ) {
        if (shown.tools.choices.showPicture) SugarScene(sugar.cubes, shown.tools.pictures, it) else Spacer(it)
    }
}

@Composable
private fun HeatAdvice(
    shown: Shown,
    look: Look,
) = Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(2.dp)) {
    DRINKS_IN_HEAT.items.forEach { Text(it, style = look.body) }
    SourceLink(shortName(DRINKS_IN_HEAT.source), DRINKS_IN_HEAT.source, shown.actions, look)
}

@Composable
private fun LabelAnswer.Sugar.words(hasPicture: Boolean): DayWords {
    val time = stringResource(if (isWholePack) R.string.this_drink else R.string.one_serving)
    val isAdded = kind == SugarKind.ADDED
    val exact =
        when {
            grams > 0 && cubes == 0.0 -> stringResource(R.string.cubes_few)
            cubes == 0.5 -> stringResource(R.string.cubes_half)
            cubes == 1.0 -> stringResource(R.string.cubes_one)
            else -> stringResource(R.string.cubes, halves(cubes))
        }
    val title =
        when {
            !isBelow -> exact
            cubes == 0.5 -> stringResource(R.string.cubes_few)
            else -> stringResource(R.string.less_than_start, exact)
        }
    // Juice without added sugar still has sugar.
    val of = if (isAdded && grams == 0.0) R.string.of_added_sugar else R.string.of_sugar
    val sum =
        if (isBelow) {
            stringResource(R.string.less_than_start, number(ceil(grams * 10 - 1e-9) / 10.0))
        } else if (grams > 0 && Math.round(grams * 10) == 0L) {
            stringResource(R.string.less_than_start, number(0.1))
        } else {
            number(Math.round(grams * 10) / 10.0)
        }
    // The amount in a pack is worked out from the numbers on the label. Only that of a serving is what was typed.
    val amount =
        if (isWholePack) {
            stringResource(if (isAdded) R.string.pack_added else R.string.pack_total, sum, number(GRAMS_IN_CUBE))
        } else {
            stringResource(if (isAdded) R.string.serving_added else R.string.serving_total, sum)
        }
    val lead =
        listOfNotNull(
            amount,
            stringResource(R.string.picture_shows, number(DayPictures.CUBES.toDouble(), 0))
                .takeIf { hasPicture && cubes > DayPictures.CUBES },
            stringResource(R.string.only_serving).takeUnless { isWholePack },
        ).joinToString("\n")
    val end = stringResource(of)
    val spoken = "$time. $title $end. " + lead.replace('\n', ' ')
    return DayWords(time, title, end, lead, source = null, spoken = spoken)
}

/** For example "6½". */
@Composable
private fun halves(value: Double): String {
    val whole = number(floor(value), 0)
    return if (value % 1 == 0.0) whole else stringResource(R.string.and_a_half, whole)
}

private val SCENE = Scene(runs = null, Overlay.NONE, Spot.CUBES, isHeatDay = false)

@Composable
private fun SugarScene(
    cubes: Double,
    pictures: DayPictures?,
    modifier: Modifier,
) {
    val painter = rememberPainter(isHeatDay = false)
    val fall = remember { Animatable(0f) }
    val moment =
        remember {
            Moment().apply {
                hour = MORNING
                x = Spot.CUBES.x
                y = Spot.CUBES.y
                height = Spot.CUBES.height
            }
        }
    LaunchedEffect(pictures) {
        pictures?.addCubes()
        pictures?.aim(Pictures.positionAt(MORNING))
        // Android's "remove animations" puts them down at once.
        fall.animateTo(1f, tween(FALL_MS, easing = LinearEasing))
    }
    WorldCanvas(modifier.testTag("cubes")) { canvas: Canvas ->
        pictures?.version // drawn again when a picture comes
        moment.cubes = cubes
        moment.fall = fall.value
        painter.draw(canvas, SCENE, moment, pictures, null)
    }
}
