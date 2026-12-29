package io.github.coder7657.epihealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.FOOD_NUTRIENTS
import io.github.coder7657.epihealth.core.FoodAnswer
import io.github.coder7657.epihealth.core.FoodProblem
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.NutrientPortions
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.PortionAmount
import io.github.coder7657.epihealth.core.Source
import io.github.coder7657.epihealth.core.isSaltPartBelow
import io.github.coder7657.epihealth.core.saltPartOfDay
import io.github.coder7657.epihealth.core.unitOf
import java.math.BigDecimal
import java.math.RoundingMode

private class Section(
    val name: Int,
    val nutrients: List<Nutrient>,
    val lines: List<OfficialLine>,
)

/** Where there are two sources with different numbers, both are shown with their names. */
private val SECTIONS =
    listOf(
        Section(R.string.total_sugar_name, listOf(Nutrient.TOTAL_SUGAR), listOf(Lines.L01, Lines.L03)),
        Section(R.string.added_sugar_name, listOf(Nutrient.ADDED_SUGAR), listOf(Lines.L01, Lines.L03, Lines.L02)),
        Section(R.string.salt_and_sodium, listOf(Nutrient.SALT, Nutrient.SODIUM), listOf(Lines.L04, Lines.L05)),
        Section(R.string.saturated_fat_name, listOf(Nutrient.SATURATED_FAT), listOf(Lines.L07, Lines.L08)),
        Section(R.string.trans_fat_name, listOf(Nutrient.TRANS_FAT), listOf(Lines.L09, Lines.L10)),
        Section(R.string.total_fat_name, listOf(Nutrient.TOTAL_FAT), listOf(Lines.L11)),
        Section(R.string.energy_name, listOf(Nutrient.ENERGY), emptyList()),
        Section(R.string.protein_name, listOf(Nutrient.PROTEIN), listOf(Lines.L14, Lines.L15, Lines.L16)),
    )

private val SIZE_MEASURES = listOf(Measure.ML to R.string.millilitres, Measure.G to R.string.grams)

/** Every number of a food label, and beside each what the official sources say. It gives no verdict. */
@Composable
fun FoodPage(
    shown: Shown,
    look: Look,
) = Column(
    Modifier
        .testTag("food")
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(look.margin, look.top, look.margin, look.bottom)
        .widthIn(max = READABLE),
) {
    val food = shown.tools.drink.food
    BigTitle(stringResource(R.string.food_title), look, Modifier.semantics { heading() })
    Text(stringResource(R.string.food_lead), Modifier.padding(bottom = 16.dp), style = look.lead)
    if (shown.tools.drink.hasOldNumbers) {
        Text(stringResource(R.string.photo_before), Modifier.padding(bottom = 16.dp), style = look.lead)
    }
    OfficialLineText(Lines.L20, shown, look)
    Basis(shown, look)
    for (nutrient in FOOD_NUTRIENTS) NutrientField(nutrient, shown, look)
    Size(CompareField.SERVING, shown, look)
    Size(CompareField.PACK, shown, look)
    if (food.doubt != null) {
        val drink = shown.tools.drink
        WhichProduct(shown.paint, look, drink::sameProduct, drink::anotherProduct)
    }
    Column(Modifier.testTag("question").semantics { liveRegion = LiveRegionMode.Assertive }) {
        (food.answer as? FoodAnswer.Ask)?.let {
            Text(it.words(), Modifier.padding(vertical = 12.dp), style = look.lead)
        }
    }
    Column(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
        BigButton(R.string.food_are_right, look, shown.paint, food::confirm)
        BigButton(R.string.food_clear, look, shown.paint, food::clear, isSecond = true)
    }
    (food.answer as? FoodAnswer.Known)?.let { Results(it.portions, shown, look) }
    if (food.doubt == null) Printed(shown, look)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Field(
    name: String,
    shown: Shown,
    look: Look,
    content: @Composable () -> Unit,
) = Column(Modifier.padding(bottom = 4.dp)) {
    PageLine(shown.paint)
    Text(name, Modifier.padding(top = 10.dp), style = look.row)
    FlowRow(
        Modifier.padding(top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(10.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Basis(
    shown: Shown,
    look: Look,
) {
    val food = shown.tools.drink.food
    Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(8.dp)) {
        PageLine(shown.paint)
        Text(stringResource(R.string.food_per), Modifier.semantics { heading() }, style = look.row)
        val pers =
            listOf(
                Per.HUNDRED_ML to R.string.per_100_ml,
                Per.HUNDRED_G to R.string.per_100_g,
                Per.SERVING to R.string.per_serving,
                Per.PACK to R.string.per_pack,
            )
        Pick(pers, food.entry.per, shown.paint, look) { food.change(food.entry.copy(per = it)) }
    }
}

@Composable
private fun NutrientField(
    nutrient: Nutrient,
    shown: Shown,
    look: Look,
) {
    val food = shown.tools.drink.food
    val name = stringResource(nutrient.label())
    Field(name, shown, look) {
        NumberField(nutrient.label(), food.entry.amounts[nutrient].orEmpty(), shown.paint, look) {
            food.change(food.entry.copy(amounts = food.entry.amounts + (nutrient to it)))
        }
        Text(stringResource(unitOf(nutrient).label()), style = look.value)
        if (nutrient in food.unsure) Agree(name, shown.paint, look) { food.agree(nutrient) }
    }
}

@Composable
private fun Size(
    size: CompareField,
    shown: Shown,
    look: Look,
) {
    val food = shown.tools.drink.food
    val entry = food.entry
    val isServing = size == CompareField.SERVING
    val title = if (isServing) R.string.label_serving else R.string.label_pack
    val name = stringResource(title)
    Field(name, shown, look) {
        NumberField(title, if (isServing) entry.serving else entry.pack, shown.paint, look) {
            food.change(if (isServing) entry.copy(serving = it) else entry.copy(pack = it))
        }
        Pick(SIZE_MEASURES, if (isServing) entry.servingIn else entry.packIn, shown.paint, look) {
            food.change(if (isServing) entry.copy(servingIn = it) else entry.copy(packIn = it))
        }
        if (size in food.unsureSizes) Agree(name, shown.paint, look) { food.agree(size) }
    }
}

private fun Nutrient.label() =
    when (this) {
        Nutrient.TOTAL_SUGAR -> R.string.total_sugar_name
        Nutrient.ADDED_SUGAR -> R.string.added_sugar_name
        Nutrient.SALT -> R.string.salt_name
        Nutrient.SODIUM -> R.string.sodium_name
        Nutrient.SATURATED_FAT -> R.string.saturated_fat_name
        Nutrient.TRANS_FAT -> R.string.trans_fat_name
        Nutrient.TOTAL_FAT -> R.string.total_fat_name
        Nutrient.ENERGY -> R.string.energy_name
        Nutrient.PROTEIN -> R.string.protein_name
        Nutrient.CARBOHYDRATE -> R.string.food_title
    }

private fun LabelUnit.label() =
    when (this) {
        LabelUnit.G -> R.string.grams
        LabelUnit.MG -> R.string.milligrams
        LabelUnit.KCAL -> R.string.kilocalories
    }

@Composable
private fun FoodAnswer.Ask.words(): String {
    val name =
        nutrient?.let { stringResource(it.label()) } ?: when (size) {
            CompareField.SERVING -> stringResource(R.string.label_serving)
            CompareField.PACK -> stringResource(R.string.label_pack)
            else -> null
        }
    val question =
        stringResource(
            when (problem) {
                FoodProblem.NOTHING_TYPED -> R.string.food_nothing
                FoodProblem.NO_BASIS -> R.string.ask_per
                FoodProblem.NOT_A_NUMBER -> R.string.ask_number
                FoodProblem.UNCLEAR_NUMBER -> R.string.ask_thousand
                FoodProblem.NOT_ABOVE_ZERO -> R.string.ask_above_zero
                FoodProblem.TOO_LARGE -> R.string.ask_too_large
                FoodProblem.NO_MEASURE -> R.string.ask_measure
                FoodProblem.LARGER_THAN_PACK -> R.string.ask_larger_than_pack
                FoodProblem.MORE_THAN_FITS -> R.string.food_more_than_fits
                FoodProblem.NOT_CHECKED -> R.string.ask_not_checked
                FoodProblem.OTHER_PRODUCT -> R.string.ask_which_product
            },
        )
    return if (name == null) question else stringResource(R.string.ask_about, name, question)
}

@Composable
private fun Results(
    portions: List<NutrientPortions>,
    shown: Shown,
    look: Look,
) = Column(Modifier.testTag("results")) {
    for (section in SECTIONS) {
        val mine = section.nutrients.mapNotNull { nutrient -> portions.find { it.nutrient == nutrient } }
        if (mine.isEmpty()) continue
        PageLine(shown.paint, 2.dp)
        Text(
            stringResource(section.name),
            Modifier.padding(vertical = 8.dp).semantics { heading() },
            style = look.row,
        )
        for (portion in mine) {
            if (section.nutrients.size > 1) Text(stringResource(portion.nutrient.label()), style = look.value)
            Amounts(portion, look)
        }
        if (Nutrient.SALT in section.nutrients) SaltPart(mine, look)
        for (line in section.lines) OfficialLineText(line, shown, look)
        if (section.lines.isEmpty()) {
            Text(stringResource(R.string.no_energy_line), Modifier.padding(vertical = 8.dp), style = look.lead)
        }
    }
}

@Composable
private fun Amounts(
    portion: NutrientPortions,
    look: Look,
) = Column(Modifier.padding(bottom = 8.dp).semantics(mergeDescendants = true) {}) {
    val per100 =
        when (portion.per100?.measure) {
            Measure.G -> R.string.per_100_g_name
            Measure.ML -> R.string.per_100_ml_name
            null -> R.string.per_100
        }
    for ((name, amount) in listOf(
        per100 to portion.per100,
        R.string.per_serving_name to portion.perServing,
        R.string.per_pack_name to portion.perPack,
    )) {
        Text(stringResource(R.string.amount_of, stringResource(name), amount.words()), style = look.lead)
    }
}

/** A little is never shown as none. */
@Composable
private fun PortionAmount?.words(): String {
    if (this == null) return stringResource(R.string.not_known)
    val places = if (value.signum() == 0 || value.setScale(2, RoundingMode.HALF_UP).signum() != 0) 2 else 6
    val shown =
        if (isBelow) {
            stringResource(R.string.less_than, number(value.setScale(places, RoundingMode.CEILING).toDouble(), places))
        } else if (value.signum() != 0 && value.setScale(places, RoundingMode.HALF_UP).signum() == 0) {
            stringResource(R.string.less_than, number(0.000001, 6))
        } else {
            number(value.toDouble(), places)
        }
    val amount = stringResource(R.string.amount_of_unit, shown, stringResource(unit.label()))
    return if (calculated) stringResource(R.string.calculated, amount) else amount
}

@Composable
private fun SaltPart(
    portions: List<NutrientPortions>,
    look: Look,
) = Column(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
    val parts =
        listOf<Pair<Int, (NutrientPortions) -> PortionAmount?>>(
            R.string.salt_part_serving to { it.perServing },
            R.string.salt_part_pack to { it.perPack },
        )
    for ((words, size) in parts) {
        val part = saltPartOfDay(portions, size) ?: continue
        val isBelow = isSaltPartBelow(portions, size)
        val percent = number(part.toDouble(), 0)
        val text = stringResource(words, if (isBelow) stringResource(R.string.less_than, percent) else percent)
        val over = stringResource(R.string.over_a_day).takeIf { part > BigDecimal("100") && !isBelow }
        Text(listOfNotNull(text, over).joinToString(" "), style = look.value)
    }
}

/** The ingredients and additives exactly as the photo read them. */
@Composable
private fun Printed(
    shown: Shown,
    look: Look,
) = Column {
    val read = shown.tools.drink.food.read
    if (read.ingredients.isEmpty() && read.additives.isEmpty()) return@Column
    PageLine(shown.paint, 2.dp)
    if (read.ingredients.isNotEmpty()) {
        Text(
            stringResource(R.string.ingredients_printed),
            Modifier.padding(vertical = 8.dp).semantics { heading() },
            style = look.row,
        )
        read.ingredients.forEach { Text(it, style = look.lead) }
        OfficialLineText(Lines.L21, shown, look)
    }
    if (read.additives.isNotEmpty()) {
        Text(
            stringResource(R.string.additives_printed),
            Modifier.padding(vertical = 8.dp).semantics { heading() },
            style = look.row,
        )
        read.additives.forEach { Text(it, style = look.lead) }
    }
    Text(stringResource(R.string.no_additive_text), Modifier.padding(top = 8.dp), style = look.lead)
}

/** The sentence exactly as its source wrote it, with its name and link. */
@Composable
fun OfficialLineText(
    line: OfficialLine,
    shown: Shown,
    look: Look,
) = Column(Modifier.padding(top = 8.dp)) {
    Text(line.words, style = look.body)
    SourceLink(
        stringResource(R.string.open_source, line.source),
        Source(line.source, line.url, LINES_CHECKED_ON),
        shown.actions,
        look,
    )
    Text(stringResource(R.string.advice_checked, date(LINES_CHECKED_ON)), style = look.source)
}
