package io.github.coder7657.epihealth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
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
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.CompareIssue
import io.github.coder7657.epihealth.core.CompareProblem
import io.github.coder7657.epihealth.core.CompareResult
import io.github.coder7657.epihealth.core.Comparison
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.LabelValue
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.NutrientComparison
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.PortionAmount
import io.github.coder7657.epihealth.core.ProductSide
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.fill
import java.math.BigDecimal
import java.math.RoundingMode

internal val COMPARE_PAINT = Paint(PAPER, INK)

@Composable
fun ComparePage(
    comparing: Comparing,
    actions: Actions,
    look: Look,
) {
    val side = comparing.side
    val isAsking = comparing.offered != null
    // Each product and the result start at the top.
    key(side, isAsking) {
        Column(
            Modifier
                .testTag("compare")
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(look.margin, look.top, look.margin, look.bottom)
                .widthIn(max = READABLE),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BigTitle(stringResource(R.string.compare_title), look, Modifier.semantics { heading() })
            when {
                isAsking -> {
                    Text(stringResource(R.string.compare_old), style = look.lead)
                    BigButton(R.string.compare_start_again, look, COMPARE_PAINT, comparing::startAgain)
                    BigButton(R.string.compare_keep_old, look, COMPARE_PAINT, comparing::keepOld, isSecond = true)
                }

                side != null -> {
                    ProductBoxes(comparing, side, actions, look)
                }

                else -> {
                    CompareResults(comparing, look)
                }
            }
        }
    }
}

@Composable
private fun ProductBoxes(
    comparing: Comparing,
    side: ProductSide,
    actions: Actions,
    look: Look,
) {
    val focus = LocalFocusManager.current
    val draft = comparing.draft
    Text(
        stringResource(side.title()),
        Modifier.semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
        style = look.row,
    )
    if (comparing.isReplacing) {
        BigButton(R.string.compare_cancel, look, COMPARE_PAINT, comparing::keep, isSecond = true)
        BigButton(R.string.compare_empty, look, COMPARE_PAINT, comparing::empty, isSecond = true)
    }
    PhotoPart(comparing.photo, COMPARE_PAINT, look, actions.takePhoto, actions.choosePhoto, comparing.hasOldNumbers)
    val read = ((comparing.photo as? PhotoStep.Done)?.result as? PhotoResult.Found)?.read
    if (read != null && read.values.isEmpty()) PhotoSizes(read, look)
    // The boxes hold one column. What else the photo showed is named here, so nothing read is lost.
    PhotoNumbers(
        read?.values.orEmpty().filter { draft.fromPhoto.isNotEmpty() && !draft.isAsking }.filter {
            (if (it.perPack) Per.PACK else it.per) != draft.per || draft.entries[it.nutrient].isNullOrBlank()
        },
        look,
    )
    Text(stringResource(R.string.compare_basis), style = look.lead)
    CompareChoices(
        listOf(
            Per.HUNDRED_G to R.string.per_100_g,
            Per.HUNDRED_ML to R.string.per_100_ml,
            Per.SERVING to R.string.per_serving,
            Per.PACK to R.string.per_pack,
        ),
        draft.per,
        look,
    ) { comparing.change(draft.copy(per = it)) }
    if (draft.per == Per.SERVING || draft.per == Per.PACK) {
        val name = stringResource(if (draft.per == Per.PACK) R.string.label_pack else R.string.label_serving)
        CompareFieldInput(name, draft.size, look, numeric = true) { comparing.change(draft.copy(size = it)) }
        CompareChoices(listOf(Measure.G to R.string.grams, Measure.ML to R.string.millilitres), draft.measure, look) {
            comparing.change(draft.copy(measure = it))
        }
        Text(stringResource(R.string.compare_size_hint), style = look.note)
        PhotoMark(comparing, null, name, look)
    }
    Text(stringResource(R.string.compare_entry_hint), style = look.note)
    for (nutrient in compareNutrients) {
        val name =
            stringResource(
                R.string.compare_field,
                stringResource(nutrient.title()),
                stringResource(nutrient.entryUnit().title()),
            )
        CompareFieldInput(name, draft.entries[nutrient].orEmpty(), look, numeric = true) {
            comparing.change(draft.copy(entries = draft.entries + (nutrient to it)))
        }
        PhotoMark(comparing, nutrient, name, look)
    }
    if (draft.isAsking) WhichProduct(COMPARE_PAINT, look, comparing::sameProduct, comparing::anotherProduct)
    comparing.problem?.let {
        Text(
            draftWords(it),
            Modifier.testTag("problem").semantics { liveRegion = LiveRegionMode.Assertive },
            style = look.lead,
        )
    }
    BigButton(
        if (side ==
            ProductSide.A
        ) {
            R.string.compare_confirm_first
        } else {
            R.string.compare_confirm_second
        },
        look,
        COMPARE_PAINT,
        {
            focus.clearFocus()
            comparing.confirm()
        },
    )
    if (!comparing.isReplacing && !draft.isEmpty) {
        BigButton(R.string.compare_empty, look, COMPARE_PAINT, comparing::empty, isSecond = true)
    }
}

/** On the label page: the numbers of a photo that has no sugar, and the way to compare them. */
@Composable
internal fun PhotoNumbersWithoutSugar(
    shown: Shown,
    look: Look,
) {
    val read = shown.tools.drink.read
    if (read.values.isEmpty() || LabelField.SUGAR in read.fill().found) return
    PhotoNumbers(read.values, look)
    BigButton(
        R.string.compare_another,
        look,
        shown.paint,
        {
            shown.tools.comparing.start(draftOfRead(shown.tools.drink))
            shown.tools.open(Page.COMPARE)
        },
        isSecond = true,
    )
}

/** A photo of the front of a pack often shows nothing else. */
@Composable
private fun PhotoSizes(
    read: ReadLabel,
    look: Look,
) {
    for ((name, size) in listOf(R.string.label_serving to read.serving, R.string.label_pack to read.pack)) {
        if (size == null) continue
        val number = BigDecimal.valueOf(size.value).stripTrailingZeros().toPlainString()
        val unit = stringResource(if (size.measure == Measure.G) R.string.grams else R.string.millilitres)
        val amount = stringResource(R.string.amount_of_unit, number, unit)
        Text(stringResource(R.string.ask_about, stringResource(name), amount), style = look.value)
    }
}

@Composable
private fun PhotoNumbers(
    values: List<LabelValue>,
    look: Look,
) {
    if (values.isEmpty()) return
    Text(stringResource(R.string.compare_photo_numbers), style = look.row)
    for (value in values) {
        val number = BigDecimal.valueOf(value.value).stripTrailingZeros().toPlainString()
        val basis =
            when (if (value.perPack) Per.PACK else value.per) {
                Per.HUNDRED_G -> R.string.per_100_g
                Per.HUNDRED_ML -> R.string.per_100_ml
                Per.SERVING -> R.string.per_serving
                Per.PACK -> R.string.per_pack
                null -> R.string.compare_basis_unread
            }
        Text(
            stringResource(
                R.string.compare_photo_number,
                stringResource(value.nutrient.title()),
                if (value.isBelow) stringResource(R.string.less_than, number) else number,
                stringResource(value.unit.title()),
                stringResource(basis),
            ),
            style = look.value,
        )
    }
}

@Composable
private fun PhotoMark(
    comparing: Comparing,
    box: Nutrient?,
    name: String,
    look: Look,
) {
    if (box in comparing.draft.unsure) {
        Agree(name, COMPARE_PAINT, look) { comparing.agree(box) }
    } else if (box in comparing.draft.fromPhoto) {
        Text(stringResource(R.string.from_photo), style = look.note)
    }
}

@Composable
private fun draftWords(problem: DraftProblem): String =
    when (problem) {
        DraftProblem.NoBasis -> stringResource(R.string.compare_choose_basis)
        DraftProblem.NoMeasure -> stringResource(R.string.compare_choose_measure)
        DraftProblem.NoNumber -> stringResource(R.string.compare_no_number)
        DraftProblem.NotChecked -> stringResource(R.string.compare_not_checked)
        DraftProblem.OtherProduct -> stringResource(R.string.ask_which_product)
        is DraftProblem.Wrong -> issueWords(problem.issue)
    }

@Composable
private fun CompareResults(
    comparing: Comparing,
    look: Look,
) {
    val state = comparing.products
    val result = remember(state.first.label, state.second.label) { state.results() }
    val sides = ProductSide.entries
    val defaults = sides.map { stringResource(it.title()) }
    val names =
        sides.mapIndexed {
            i,
            side,
            ->
            cleanProductName(state.product(side).name).trim().ifEmpty { defaults[i] }
        }
    val spokenNames =
        if (names[0].equals(names[1], ignoreCase = true)) {
            names.mapIndexed { i, name -> stringResource(R.string.compare_distinguish_name, name, defaults[i]) }
        } else {
            names
        }
    if (result is CompareResult.Valid) {
        Text(
            stringResource(R.string.compare_results),
            Modifier.semantics {
                heading()
                liveRegion =
                    LiveRegionMode.Polite
            },
            style = look.row,
        )
        Text(stringResource(R.string.compare_name_hint), style = look.note)
        for ((i, side) in sides.withIndex()) {
            CompareFieldInput(defaults[i], state.product(side).name, look) { comparing.rename(side, it) }
        }
        // What neither of them has would only push the page apart.
        for (row in result.value.filter { it.per100.hasA || it.per100.hasB }) CompareNutrientRow(row, spokenNames, look)
    }
    if (result is CompareResult.Invalid) {
        val side = result.issue.side ?: ProductSide.A
        Text(
            stringResource(R.string.compare_invalid_label, defaults[side.ordinal], issueWords(result.issue)),
            Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            style = look.lead,
        )
    }
    for (side in sides) {
        val title = if (side == ProductSide.A) R.string.compare_replace_first else R.string.compare_replace_second
        BigButton(title, look, COMPARE_PAINT, { comparing.replace(side) }, isSecond = true)
    }
}

@Composable
private fun CompareNutrientRow(
    row: NutrientComparison,
    names: List<String>,
    look: Look,
) {
    val amounts = row.per100
    val outcome =
        when (amounts.outcome) {
            Comparison.LOWER -> {
                stringResource(R.string.compare_less, names[0])
            }

            Comparison.HIGHER -> {
                stringResource(R.string.compare_less, names[1])
            }

            Comparison.SAME -> {
                stringResource(R.string.compare_same)
            }

            Comparison.NOT_ON_LABEL -> {
                stringResource(R.string.compare_missing)
            }

            Comparison.CANNOT_TELL -> {
                stringResource(R.string.compare_cannot_tell)
            }

            Comparison.CANNOT_COMPARE -> {
                stringResource(
                    if (amounts.a != null && amounts.b != null) R.string.compare_mixed else R.string.compare_need_size,
                )
            }
        }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PageLine(COMPARE_PAINT)
        Text(stringResource(row.nutrient.title()), style = look.row)
        Text(
            stringResource(R.string.compare_product_amount, names[0], amountWords(amounts.a, amounts.hasA)),
            style = look.value,
        )
        Text(
            stringResource(R.string.compare_product_amount, names[1], amountWords(amounts.b, amounts.hasB)),
            style = look.value,
        )
        Text(outcome, style = look.note)
    }
}

@Composable
private fun amountWords(
    amount: PortionAmount?,
    present: Boolean,
): String {
    if (amount == null) return stringResource(if (present) R.string.compare_no_size else R.string.compare_missing)
    val rounding = if (amount.isBelow) RoundingMode.CEILING else RoundingMode.HALF_UP
    val number = amount.value.setScale(2, rounding).stripTrailingZeros()
    val text =
        if (amount.isBelow) {
            stringResource(R.string.less_than, number.toPlainString())
        } else if (number.signum() == 0 && amount.value.signum() > 0) {
            stringResource(R.string.compare_tiny)
        } else if (number.compareTo(amount.value) != 0) {
            stringResource(R.string.compare_about, number.toPlainString())
        } else {
            number.toPlainString()
        }
    val words =
        stringResource(
            R.string.compare_amount,
            text,
            stringResource(amount.unit.title()),
            stringResource(if (amount.measure == Measure.G) R.string.per_100_g else R.string.per_100_ml),
        )
    return if (amount.calculated) stringResource(R.string.compare_calculated, words) else words
}

@Composable
private fun issueWords(issue: CompareIssue): String {
    val field =
        when (issue.field) {
            CompareField.AMOUNT -> issue.nutrient?.title() ?: R.string.compare_amount_name
            CompareField.SERVING -> R.string.label_serving
            CompareField.PACK -> R.string.label_pack
        }
    val problem =
        when (issue.problem) {
            CompareProblem.NOT_A_NUMBER -> R.string.compare_number_error
            CompareProblem.UNCLEAR_NUMBER -> R.string.ask_thousand
            CompareProblem.NEGATIVE -> R.string.compare_negative
            CompareProblem.NOT_ABOVE_ZERO -> R.string.ask_above_zero
            CompareProblem.TOO_LARGE -> R.string.compare_too_large
            CompareProblem.LARGER_THAN_PACK -> R.string.ask_larger_than_pack
            CompareProblem.WRONG_UNIT -> R.string.compare_wrong_unit
            CompareProblem.MORE_THAN_FITS -> R.string.compare_more_than_fits
        }
    return stringResource(R.string.ask_about, stringResource(field), stringResource(problem))
}

@Composable
private fun CompareFieldInput(
    name: String,
    value: String,
    look: Look,
    numeric: Boolean = false,
    change: (String) -> Unit,
) {
    Column {
        Text(name, style = look.note)
        BasicTextField(
            value,
            { change(if (numeric) it.take(COMPARE_NUMBER_LIMIT + 1) else cleanProductName(it)) },
            Modifier
                .fillMaxWidth()
                .border(2.dp, INK, RoundedCornerShape(12.dp))
                .heightIn(min = 48.dp)
                .semantics { contentDescription = name },
            textStyle = look.value.copy(color = INK),
            keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text),
            singleLine = true,
            cursorBrush = SolidColor(INK),
            decorationBox = {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), Alignment.CenterStart) { it() }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> CompareChoices(
    choices: List<Pair<T, Int>>,
    selected: T?,
    look: Look,
    choose: (T) -> Unit,
) {
    FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
        for ((option, title) in choices) {
            val chosen = selected == option
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (chosen) INK else PAPER)
                    .border(2.dp, INK, CircleShape)
                    .selectable(chosen, role = Role.RadioButton) { choose(option) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                Alignment.Center,
            ) {
                Text(stringResource(title), color = if (chosen) PAPER else INK, style = look.value)
            }
        }
    }
}

private fun ProductSide.title(): Int = if (this == ProductSide.A) R.string.compare_first else R.string.compare_second

private fun LabelUnit.title(): Int =
    when (this) {
        LabelUnit.G -> R.string.compare_g
        LabelUnit.MG -> R.string.compare_mg
        LabelUnit.KCAL -> R.string.compare_kcal
    }

private fun Nutrient.title(): Int =
    when (this) {
        Nutrient.TOTAL_SUGAR -> R.string.total_sugar
        Nutrient.ADDED_SUGAR -> R.string.added_sugar
        Nutrient.SATURATED_FAT -> R.string.compare_sat_fat
        Nutrient.TRANS_FAT -> R.string.compare_trans_fat
        Nutrient.SODIUM -> R.string.compare_sodium
        Nutrient.TOTAL_FAT -> R.string.compare_total_fat
        Nutrient.ENERGY -> R.string.compare_energy
        Nutrient.PROTEIN -> R.string.compare_protein
        Nutrient.CARBOHYDRATE -> R.string.compare_carb
        Nutrient.SALT -> R.string.compare_salt
    }
