package io.github.coder7657.epihealth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.answer
import io.github.coder7657.epihealth.core.fillOf

/** Longer texts are no number, and would only push the page apart. */
private const val LONGEST = 12

/** What became of the photo of a label. */
sealed interface PhotoStep {
    data object None : PhotoStep

    data object Reading : PhotoStep

    data class Done(
        val result: PhotoResult,
    ) : PhotoStep
}

/** The label that the person is typing or took a photo of. It is gone when the app ends. */
class DrinkLabel {
    /** Every number of the label, for the food page. */
    val food = FoodNumbers()

    var label by mutableStateOf(Label())
        private set

    var photo by mutableStateOf<PhotoStep>(PhotoStep.None)
        private set

    /** The fields that still hold what the photo said. */
    var fromPhoto by mutableStateOf(emptySet<LabelField>())
        private set

    /** Of these, the ones that the person must agree to one by one. */
    var unsure by mutableStateOf(emptySet<LabelField>())
        private set

    /** Every number of the last photo that could be read, also the ones without a box on this page. */
    val read get() = food.read

    /** Null until the person says that the numbers are right, and again after every change. */
    var answer by mutableStateOf<LabelAnswer?>(null)
        private set

    /** The label before its sugar was typed over. */
    private var old = Label()

    fun change(label: Label) {
        val changed = this.label.changesTo(label)
        if (LabelField.SUGAR in changed && this.label.sugar.isNotBlank()) {
            val isAsked = food.doubt != null
            food.onNewSugar(LabelField.SUGAR in fromPhoto)
            if (food.doubt != null && !isAsked) old = this.label
        }
        // The number was read from one column, and the person says that it is another one.
        val isMoved = LabelField.PER in changed && fromPhoto.containsAll(setOf(LabelField.PER, LabelField.SUGAR))
        fromPhoto = fromPhoto - changed
        unsure = unsure - changed
        if (isMoved && LabelField.SUGAR in fromPhoto) unsure = unsure + LabelField.SUGAR
        // Who types wants the typed numbers, also when the photo is ready a moment later.
        if (photo == PhotoStep.Reading) photo = PhotoStep.None
        this.label = label
        answer = null
        if (LabelField.KIND in changed && LabelField.SUGAR !in changed) takeOwnNumber()
    }

    /** 8 g in total are not 8 g added: the other kind has its own number on the photo, or none. */
    private fun takeOwnNumber() {
        val kind = label.kind ?: return
        if (food.doubt != null || (LabelField.SUGAR !in fromPhoto && label.sugar.isNotBlank())) return
        val own = food.read.fillOf(kind, label.per)
        label = label.copy(sugar = own?.label?.sugar.orEmpty())
        val sugar = setOf(LabelField.SUGAR)
        fromPhoto = if (own == null) fromPhoto - sugar else fromPhoto + sugar
        unsure = if (own == null || LabelField.SUGAR !in own.unsure) unsure - sugar else unsure + sugar
    }

    /** The last photo couldn't be read, and there are numbers of the one before. */
    val hasOldNumbers: Boolean
        get() {
            val isFailed = (photo as? PhotoStep.Done)?.result is PhotoResult.Failed
            return isFailed && (fromPhoto.isNotEmpty() || food.read != ReadLabel())
        }

    fun startReading() {
        photo = PhotoStep.Reading
    }

    fun stopReading() {
        if (photo == PhotoStep.Reading) photo = PhotoStep.None
    }

    /**
     * Takes the place of all fields, because two labels must never be mixed. A failed photo takes nothing away, but
     * the numbers of the photo before are asked about again.
     */
    fun onRead(result: PhotoResult) {
        if (photo != PhotoStep.Reading) return
        photo = PhotoStep.Done(result)
        if (result !is PhotoResult.Found) {
            unsure = unsure + fromPhoto
            food.askAgain()
            answer = null
            return
        }
        food.fill(result.read)
        label = result.filled.label
        fromPhoto = result.filled.found
        unsure = result.filled.unsure
        answer = null
    }

    fun agree(fields: Set<LabelField>) {
        unsure = unsure - fields
        answer = null
    }

    fun confirm() {
        // The size of a serving is on the page only when the sugar is counted for one.
        val open = unsure.filter { it != LabelField.SERVING || label.per == Per.SERVING }
        answer = open.minOrNull()?.let { LabelAnswer.Ask(it, LabelProblem.NOT_CHECKED) } ?: label.answer()
        if (answer is LabelAnswer.Sugar) food.use()
    }

    /** A number was corrected, and the others still belong to it. */
    fun sameProduct() {
        val isMine = food.doubt == NewProduct.ON_LABEL
        food.same()
        if (isMine) food.take(label, unsure)
    }

    /** Only what was typed since then stays. */
    fun anotherProduct() {
        if (food.doubt == NewProduct.ON_LABEL) {
            label = label.without(LabelField.entries.toSet() - old.changesTo(label))
            food.clear()
        } else {
            label = Label()
            food.keepTyped()
        }
        fromPhoto = emptySet()
        unsure = emptySet()
        photo = PhotoStep.None
        answer = null
    }

    fun openFood() {
        food.take(label, unsure)
        if (label.sugar.isNotBlank()) food.use()
    }

    fun clear() {
        change(Label())
        food.clear()
        photo = PhotoStep.None
    }
}

private fun Label.without(fields: Set<LabelField>) =
    Label(
        kind.takeUnless { LabelField.KIND in fields },
        if (LabelField.SUGAR in fields) "" else sugar,
        per.takeUnless { LabelField.PER in fields },
        if (LabelField.SERVING in fields) "" else serving,
        servingIn.takeUnless { LabelField.SERVING in fields },
        if (LabelField.PACK in fields) "" else pack,
        packIn.takeUnless { LabelField.PACK in fields },
    )

private fun Label.changesTo(next: Label) =
    buildSet {
        if (kind != next.kind) add(LabelField.KIND)
        if (sugar != next.sugar) add(LabelField.SUGAR)
        if (per != next.per) add(LabelField.PER)
        if (serving != next.serving || servingIn != next.servingIn) add(LabelField.SERVING)
        if (pack != next.pack || packIn != next.packIn) add(LabelField.PACK)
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
    PhotoPart(drink.photo, paint, look, shown.actions.takePhoto, shown.actions.choosePhoto, drink.hasOldNumbers)
    if (drink.food.doubt == null) PhotoNumbersWithoutSugar(shown, look)
    Part(R.string.label_sugar, R.string.label_sugar_note, paint, look, drink, LabelField.KIND, LabelField.SUGAR) {
        val kinds = listOf(SugarKind.ADDED to R.string.added_sugar, SugarKind.TOTAL to R.string.total_sugar)
        Pick(kinds, label.kind, paint, look) { drink.change(label.copy(kind = it)) }
        NumberField(R.string.label_sugar, label.sugar, paint, look) { drink.change(label.copy(sugar = it)) }
        Text(stringResource(R.string.grams), style = look.value)
    }
    if (drink.food.doubt != null) WhichProduct(paint, look, drink::sameProduct, drink::anotherProduct)
    Part(R.string.label_per, R.string.label_per_note, paint, look, drink, LabelField.PER) {
        val pers =
            listOf(
                Per.HUNDRED_ML to R.string.per_100_ml,
                Per.HUNDRED_G to R.string.per_100_g,
                Per.SERVING to R.string.per_serving,
                Per.PACK to R.string.per_pack,
            )
        Pick(pers, label.per, paint, look) { drink.change(label.copy(per = it)) }
    }
    if (label.per == Per.SERVING) {
        Part(R.string.label_serving, R.string.label_serving_note, paint, look, drink, LabelField.SERVING) {
            NumberField(R.string.label_serving, label.serving, paint, look) { drink.change(label.copy(serving = it)) }
            Pick(MEASURES, label.servingIn, paint, look) { drink.change(label.copy(servingIn = it)) }
        }
    }
    Part(R.string.label_pack, R.string.label_pack_note, paint, look, drink, LabelField.PACK) {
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
    Column(Modifier.padding(top = 12.dp)) {
        BigButton(R.string.food_open, look, paint, {
            drink.openFood()
            shown.tools.open(Page.FOOD)
        }, isSecond = true)
        if (label != Label() || !drink.food.isEmpty) {
            Spacer(Modifier.height(12.dp))
            BigButton(R.string.compare_empty, look, paint, drink::clear, isSecond = true)
        }
    }
}

/** Whoever types over a number corrects it, or has the next product in the hand. Only the person knows. */
@Composable
internal fun WhichProduct(
    paint: Paint,
    look: Look,
    onSame: () -> Unit,
    onOther: () -> Unit,
) = Column(
    Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
    Arrangement.spacedBy(12.dp),
) {
    Text(stringResource(R.string.which_product), style = look.lead)
    BigButton(R.string.same_product, look, paint, onSame, isSecond = true)
    BigButton(R.string.another_product, look, paint, onOther, isSecond = true)
}

private val MEASURES = listOf(Measure.ML to R.string.millilitres, Measure.G to R.string.grams)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Part(
    name: Int,
    note: Int,
    paint: Paint,
    look: Look,
    drink: DrinkLabel,
    vararg fields: LabelField,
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
        val mine = fields.toSet()
        if (mine.any(drink.unsure::contains)) {
            Agree(stringResource(name), paint, look) { drink.agree(mine) }
        } else if (mine.any(drink.fromPhoto::contains)) {
            Text(stringResource(R.string.from_photo), Modifier.padding(top = 8.dp), style = look.note)
        }
    }
}

/** A number that could be read wrongly. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Agree(
    name: String,
    paint: Paint,
    look: Look,
    onAgree: () -> Unit,
) = FlowRow(
    Modifier.padding(top = 10.dp),
    Arrangement.spacedBy(10.dp),
    Arrangement.spacedBy(10.dp),
    Alignment.CenterVertically,
) {
    Text(stringResource(R.string.photo_unsure), style = look.lead)
    val description = stringResource(R.string.ask_about, name, stringResource(R.string.yes_right))
    Box(
        Modifier
            .clip(CircleShape)
            .background(paint.text)
            .clickable(role = Role.Button, onClick = onAgree)
            .semantics { contentDescription = description }
            .heightIn(min = 48.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        Alignment.Center,
    ) { Text(stringResource(R.string.yes_right), color = paint.onText, style = look.value) }
}

/** The photo comes first, because it is less work than typing. */
@Composable
internal fun PhotoPart(
    step: PhotoStep,
    paint: Paint,
    look: Look,
    onTake: () -> Unit,
    onChoose: () -> Unit,
    hasOldNumbers: Boolean = false,
) = Column(Modifier.padding(bottom = 20.dp), Arrangement.spacedBy(12.dp)) {
    val isReading = step == PhotoStep.Reading
    Box(Modifier.testTag("photo").semantics { liveRegion = LiveRegionMode.Polite }) {
        val words = listOfNotNull(step.words(), R.string.photo_before.takeIf { hasOldNumbers })
        if (words.isNotEmpty()) Text(words.map { stringResource(it) }.joinToString(" "), style = look.lead)
    }
    BigButton(
        if (isReading) R.string.reading_photo else R.string.take_photo,
        look,
        paint,
        onTake,
        isEnabled = !isReading,
    )
    if (!isReading) BigButton(R.string.choose_photo, look, paint, onChoose, isSecond = true)
    Text(stringResource(R.string.photo_note), style = look.note)
}

private fun PhotoStep.words() =
    when (this) {
        PhotoStep.None -> null
        PhotoStep.Reading -> R.string.photo_reading
        is PhotoStep.Done -> result.words()
    }

private fun PhotoResult.words() =
    when (this) {
        is PhotoResult.Found -> {
            when {
                read.values.isEmpty() && (read.serving != null || read.pack != null) -> R.string.photo_only_size
                filled.found.isEmpty() -> R.string.compare_photo_no_sugar
                else -> R.string.photo_found
            }
        }

        is PhotoResult.Failed -> {
            when (why) {
                PhotoFailure.NOT_OPENED -> R.string.photo_not_opened
                PhotoFailure.TOO_SMALL -> R.string.photo_too_small
                PhotoFailure.TOO_DARK -> R.string.photo_too_dark
                PhotoFailure.TOO_BRIGHT -> R.string.photo_too_bright
                PhotoFailure.BLURRED -> R.string.photo_blurred
                PhotoFailure.NOTHING_FOUND -> R.string.photo_nothing_found
                PhotoFailure.NO_READER -> R.string.photo_no_reader
            }
        }
    }

/** Nothing is chosen at the start, because a guess could be wrong. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Pick(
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
fun NumberField(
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

            LabelProblem.NOT_CHECKED -> {
                R.string.ask_not_checked
            }
        }
    return stringResource(R.string.ask_about, name, stringResource(question))
}
