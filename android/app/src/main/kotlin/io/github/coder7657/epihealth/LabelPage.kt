package io.github.coder7657.epihealth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelAnswer
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelProblem
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.answer

/** Longer texts are no number, and would only push the page apart. */
private const val LONGEST = 12

/** The label that the person is typing. It is gone when the app ends. */
class DrinkLabel {
    var label by mutableStateOf(Label())
        private set

    /** Null until the person says that the numbers are right, and again after every change. */
    var answer by mutableStateOf<LabelAnswer?>(null)
        private set

    fun change(label: Label) {
        this.label = label
        answer = null
    }

    fun confirm() {
        answer = label.answer()
    }

    fun clear() = change(Label())
}

@Composable
fun LabelPage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("label")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
) {
    val drink = shown.tools.drink
    val label = drink.label
    val paint = shown.paint
    Text(stringResource(R.string.this_drink), style = look.time)
    BigTitle(stringResource(R.string.label_title), look, Modifier.semantics { heading() })
    Text(stringResource(R.string.label_lead), Modifier.padding(bottom = 16.dp), style = look.lead)
    Part(R.string.label_sugar, R.string.label_sugar_note, paint, look) {
        val kinds = listOf(SugarKind.ADDED to R.string.added_sugar, SugarKind.TOTAL to R.string.total_sugar)
        Pick(kinds, label.kind, paint, look) { drink.change(label.copy(kind = it)) }
        NumberField(R.string.label_sugar, label.sugar, paint, look) { drink.change(label.copy(sugar = it)) }
        Text(stringResource(R.string.grams), style = look.value)
    }
    Part(R.string.label_per, R.string.label_per_note, paint, look) {
        val pers =
            listOf(
                Per.HUNDRED_ML to R.string.per_100_ml,
                Per.HUNDRED_G to R.string.per_100_g,
                Per.SERVING to R.string.per_serving,
            )
        Pick(pers, label.per, paint, look) { drink.change(label.copy(per = it)) }
    }
    if (label.per == Per.SERVING) {
        Part(R.string.label_serving, R.string.label_serving_note, paint, look) {
            NumberField(R.string.label_serving, label.serving, paint, look) { drink.change(label.copy(serving = it)) }
            Pick(MEASURES, label.servingIn, paint, look) { drink.change(label.copy(servingIn = it)) }
        }
    }
    Part(R.string.label_pack, R.string.label_pack_note, paint, look) {
        NumberField(R.string.label_pack, label.pack, paint, look) { drink.change(label.copy(pack = it)) }
        Pick(MEASURES, label.packIn, paint, look) { drink.change(label.copy(packIn = it)) }
    }
    Box(Modifier.testTag("question").semantics { liveRegion = LiveRegionMode.Assertive }) {
        (drink.answer as? LabelAnswer.Ask)?.let {
            Text(it.words(), Modifier.padding(bottom = 16.dp), style = look.lead)
        }
    }
    BigButton(R.string.these_are_right, look, paint, {
        drink.confirm()
        if (drink.answer is LabelAnswer.Sugar) shown.tools.open(Page.SUGAR)
    })
}

private val MEASURES = listOf(Measure.ML to R.string.millilitres, Measure.G to R.string.grams)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Part(
    name: Int,
    note: Int,
    paint: Paint,
    look: Look,
    content: @Composable () -> Unit,
) = Column {
    PageLine(paint)
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(stringResource(name), Modifier.semantics { heading() }, style = look.row)
        Text(stringResource(note), style = look.note)
        FlowRow(
            Modifier.padding(top = 10.dp),
            Arrangement.spacedBy(10.dp),
            Arrangement.spacedBy(10.dp),
            Alignment.CenterVertically,
        ) { content() }
    }
}

/** Nothing is chosen at the start, because a guess could be wrong. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Pick(
    choices: List<Pair<T, Int>>,
    chosen: T?,
    paint: Paint,
    look: Look,
    onPick: (T) -> Unit,
) = FlowRow(
    Modifier.selectableGroup(),
    Arrangement.spacedBy(10.dp),
    Arrangement.spacedBy(10.dp),
) {
    for ((choice, name) in choices) {
        val isChosen = choice == chosen
        Box(
            Modifier
                .clip(CircleShape)
                .then(if (isChosen) Modifier.background(paint.text) else Modifier)
                .border(2.dp, paint.text, CircleShape)
                .selectable(isChosen, role = Role.RadioButton) { onPick(choice) }
                .heightIn(min = 48.dp)
                .padding(horizontal = 18.dp, vertical = 8.dp),
            Alignment.Center,
        ) {
            Text(stringResource(name), color = if (isChosen) paint.onText else paint.text, style = look.value)
        }
    }
}

@Composable
private fun NumberField(
    name: Int,
    text: String,
    paint: Paint,
    look: Look,
    onChange: (String) -> Unit,
) {
    val description = stringResource(name)
    BasicTextField(
        text,
        { onChange(it.take(LONGEST)) },
        Modifier
            .width(96.dp * LocalDensity.current.fontScale)
            .border(2.dp, paint.text, RoundedCornerShape(12.dp))
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .semantics { contentDescription = description },
        textStyle = look.value.copy(color = paint.text),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        cursorBrush = SolidColor(paint.text),
        decorationBox = { Box(contentAlignment = Alignment.CenterStart) { it() } },
    )
}

@Composable
private fun LabelAnswer.Ask.words(): String {
    val name =
        stringResource(
            when (field) {
                LabelField.KIND, LabelField.SUGAR -> R.string.label_sugar
                LabelField.PER -> R.string.label_per
                LabelField.SERVING -> R.string.label_serving
                LabelField.PACK -> R.string.label_pack
            },
        )
    val question =
        when (problem) {
            LabelProblem.MISSING -> {
                when (field) {
                    LabelField.KIND -> R.string.ask_kind
                    LabelField.SUGAR -> R.string.ask_sugar
                    LabelField.PER -> R.string.ask_per
                    LabelField.SERVING -> R.string.ask_serving
                    LabelField.PACK -> R.string.ask_pack
                }
            }

            LabelProblem.NOT_A_NUMBER -> {
                R.string.ask_number
            }

            LabelProblem.UNCLEAR_NUMBER -> {
                R.string.ask_thousand
            }

            LabelProblem.NOT_ABOVE_ZERO -> {
                R.string.ask_above_zero
            }

            LabelProblem.TOO_LARGE -> {
                R.string.ask_too_large
            }

            LabelProblem.NO_MEASURE -> {
                R.string.ask_measure
            }

            LabelProblem.MORE_THAN_FITS -> {
                R.string.ask_more_than_fits
            }

            LabelProblem.OTHER_MEASURE -> {
                R.string.ask_other_measure
            }

            LabelProblem.LARGER_THAN_PACK -> {
                R.string.ask_larger_than_pack
            }
        }
    return stringResource(R.string.ask_about, name, stringResource(question))
}
