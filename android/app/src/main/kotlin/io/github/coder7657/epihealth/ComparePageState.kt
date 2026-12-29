package io.github.coder7657.epihealth

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.CompareIssue
import io.github.coder7657.epihealth.core.CompareProblem
import io.github.coder7657.epihealth.core.CompareResult
import io.github.coder7657.epihealth.core.Confidence
import io.github.coder7657.epihealth.core.ConfirmedAmount
import io.github.coder7657.epihealth.core.ConfirmedLabel
import io.github.coder7657.epihealth.core.ConfirmedSize
import io.github.coder7657.epihealth.core.LabelUnit
import io.github.coder7657.epihealth.core.LabelValue
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.NutrientComparison
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ProductSide
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.calculatePortions
import io.github.coder7657.epihealth.core.compareProducts
import io.github.coder7657.epihealth.core.fill
import io.github.coder7657.epihealth.core.fillOf
import io.github.coder7657.epihealth.core.foodFill
import io.github.coder7657.epihealth.core.isBelow
import io.github.coder7657.epihealth.core.numberText
import io.github.coder7657.epihealth.core.withoutBelow
import java.math.BigDecimal

data class CompareProduct(
    val label: ConfirmedLabel? = null,
    val name: String = "",
)

/** The two confirmed products, only in memory. */
data class ComparePageState(
    val first: CompareProduct = CompareProduct(),
    val second: CompareProduct = CompareProduct(),
) {
    fun product(side: ProductSide): CompareProduct = if (side == ProductSide.A) first else second

    fun withLabel(
        side: ProductSide,
        label: ConfirmedLabel,
        name: String = product(side).name,
    ): ComparePageState =
        withProduct(side, CompareProduct(label.copy(amounts = label.amounts.toMap()), cleanProductName(name)))

    fun withName(
        side: ProductSide,
        name: String,
    ): ComparePageState = withProduct(side, product(side).copy(name = cleanProductName(name)))

    private fun withProduct(
        side: ProductSide,
        product: CompareProduct,
    ): ComparePageState = if (side == ProductSide.A) copy(first = product) else copy(second = product)

    fun results(): CompareResult<List<NutrientComparison>>? {
        val a = first.label ?: return null
        val b = second.label ?: return null
        return compareProducts(a, b, includeSalt = true).let { result ->
            when (result) {
                is CompareResult.Invalid -> {
                    result
                }

                is CompareResult.Valid -> {
                    CompareResult.Valid(
                        result.value.sortedBy { compareNutrients.indexOf(it.nutrient) },
                    )
                }
            }
        }
    }
}

/** The boxes of one product as they stand, typed or read from a photo. A null in the sets is the size. */
data class ProductDraft(
    val per: Per? = null,
    val measure: Measure? = null,
    val size: String = "",
    val entries: Map<Nutrient, String> = emptyMap(),
    val fromPhoto: Set<Nutrient?> = emptySet(),
    val unsure: Set<Nutrient?> = emptySet(),
    /** It is another product than the one confirmed before, so that one's name must not stay. */
    val isNew: Boolean = false,
    /** A photo's number was typed over, so the person has to say if the others still belong to it. */
    val isAsking: Boolean = false,
    /** The person said that they do. */
    val isSettled: Boolean = false,
) {
    val isEmpty get() = per == null && size.isBlank() && entries.values.all { it.isBlank() }

    /** 25 g and 25 ml are two products. */
    fun hasNumbersOf(other: ProductDraft) =
        per == other.per && measure == other.measure && size == other.size && entries == other.entries

    /** After a photo that couldn't be read, nobody knows if the numbers of the one before are still meant. */
    fun askedAgain() = copy(unsure = unsure + fromPhoto)

    /** A number that was typed over is the person's own. Another column asks for the photo's numbers again. */
    fun changedTo(wanted: ProductDraft): ProductDraft {
        // A serving size must never be taken for the size of the pack.
        val next = if (per != wanted.per && size == wanted.size) wanted.copy(size = "", measure = null) else wanted
        val changed: Set<Nutrient?> =
            Nutrient.entries.filter { entries[it] != next.entries[it] }.toSet() +
                (if (size != next.size || measure != next.measure) setOf(null) else emptySet())
        val from = next.fromPhoto - changed
        val open = next.unsure - changed
        val isOver = !isSettled && from.isNotEmpty() && (changed - null).any { it in fromPhoto }
        return next.copy(
            fromPhoto = from,
            unsure = if (per != next.per) open + from else open,
            isAsking = next.isAsking || isOver,
        )
    }
}

sealed interface DraftProblem {
    data object NoBasis : DraftProblem

    data object NoMeasure : DraftProblem

    data object NoNumber : DraftProblem

    data object NotChecked : DraftProblem

    data object OtherProduct : DraftProblem

    data class Wrong(
        val issue: CompareIssue,
    ) : DraftProblem
}

/** The comparison that the person is making. It outlives a turn of the phone and going back, and ends with the app. */
class Comparing {
    var products by mutableStateOf(ComparePageState())
        private set
    private var drafts by mutableStateOf(emptyMap<ProductSide, ProductDraft>())
    private var confirmed by mutableStateOf(emptyMap<ProductSide, ProductDraft>())
    private var editing by mutableStateOf<ProductSide?>(null)

    var photo by mutableStateOf<PhotoStep>(PhotoStep.None)
        private set
    var problem by mutableStateOf<DraftProblem?>(null)
        private set

    /** A label that would take the place of this comparison, if the person agrees. */
    var offered by mutableStateOf<ProductDraft?>(null)
        private set

    /** The product whose boxes are on the page. Null when the two stand side by side. */
    val side get() = editing ?: ProductSide.entries.firstOrNull { products.product(it).label == null }
    val isReplacing get() = editing != null
    val draft get() = side?.let { drafts[it] } ?: ProductDraft()

    fun change(next: ProductDraft) {
        val side = side ?: return
        // Who types wants the typed numbers, also when the photo is ready a moment later.
        stopReading()
        drafts = drafts + (side to draft.changedTo(next))
        problem = null
    }

    fun agree(box: Nutrient?) {
        val side = side ?: return
        drafts = drafts + (side to draft.copy(unsure = draft.unsure - box))
        problem = null
    }

    fun startReading() {
        if (side != null) photo = PhotoStep.Reading
    }

    fun stopReading() {
        if (photo == PhotoStep.Reading) photo = PhotoStep.None
    }

    /**
     * Takes the place of all boxes, because two labels must never be mixed. A failed photo takes nothing away, but the
     * numbers of the photo before are asked about again.
     */
    fun onRead(result: PhotoResult) {
        val side = side ?: return
        if (photo != PhotoStep.Reading) return
        photo = PhotoStep.Done(result)
        if (result !is PhotoResult.Found) return askAgain(side)
        val read = draftOfPhoto(result.read)
        // A photo without a number must not empty the typed boxes.
        if (read.entries.isEmpty()) {
            val hasSize = result.read.serving != null || result.read.pack != null
            if (!hasSize) photo = PhotoStep.Done(PhotoResult.Failed(PhotoFailure.NOTHING_FOUND))
            return askAgain(side)
        }
        drafts = drafts + (side to read)
        problem = null
    }

    private fun askAgain(side: ProductSide) {
        drafts = drafts + (side to draft.askedAgain())
        problem = null
    }

    /** The photo gave no numbers, and those in the boxes are from the one before. */
    val hasOldNumbers: Boolean
        get() {
            val result = (photo as? PhotoStep.Done)?.result ?: return false
            return draft.fromPhoto.isNotEmpty() && (result !is PhotoResult.Found || result.read.values.isEmpty())
        }

    fun confirm() {
        val side = side ?: return
        val draft = draft
        stopReading()
        val basis = draft.per
        val sized = (basis == Per.SERVING || basis == Per.PACK) && draft.size.isNotBlank()
        problem =
            when {
                draft.isAsking -> DraftProblem.OtherProduct
                basis == null -> DraftProblem.NoBasis
                sized && draft.measure == null -> DraftProblem.NoMeasure
                draft.entries.values.all { it.isBlank() } -> DraftProblem.NoNumber
                draft.unsure.any { it != null || sized } -> DraftProblem.NotChecked
                else -> null
            }
        if (problem != null || basis == null) return
        when (val result = confirmManualLabel(draft.entries, basis, draft.size, draft.measure)) {
            is CompareResult.Invalid -> {
                problem = DraftProblem.Wrong(result.issue)
            }

            is CompareResult.Valid -> {
                val name = if (draft.isNew) "" else products.product(side).name
                products = products.withLabel(side, result.value, name)
                confirmed = confirmed + (side to draft.copy(isNew = false))
                drafts = drafts + (side to draft.copy(isNew = false))
                leave(null)
            }
        }
    }

    fun rename(
        which: ProductSide,
        name: String,
    ) {
        products = products.withName(which, name)
    }

    fun replace(which: ProductSide) = leave(which)

    /** Gives up the changes and keeps the product as it was confirmed. */
    fun keep() {
        val side = editing ?: return
        confirmed[side]?.let { drafts = drafts + (side to it) }
        leave(null)
    }

    fun empty() {
        change(ProductDraft(isNew = true))
        photo = PhotoStep.None
    }

    fun sameProduct() {
        val side = side ?: return
        drafts = drafts + (side to draft.copy(isAsking = false, isSettled = true))
        problem = null
    }

    /** Only the typed numbers stay. */
    fun anotherProduct() {
        val typed = draft.entries.filter { (nutrient, text) -> nutrient !in draft.fromPhoto && text.isNotBlank() }
        empty()
        change(ProductDraft(entries = typed, isNew = true))
    }

    /** Starts from the label that was just confirmed. It never removes what is here without asking. */
    fun start(first: ProductDraft) {
        val old = drafts[ProductSide.A]
        offered = null
        when {
            drafts.values.all { it.isEmpty } -> takeFirst(first)
            old == null || !old.hasNumbersOf(first) -> offered = first
        }
    }

    fun startAgain() {
        offered?.let(::takeFirst)
    }

    fun keepOld() {
        offered = null
    }

    /** For Android's saved state, so the comparison outlives an app that is ended behind the camera. */
    fun save() =
        Bundle().also { out ->
            out.putString("editing", editing?.name)
            offered?.let { out.putBundle("offered", it.save()) }
            for (side in ProductSide.entries) {
                drafts[side]?.let { out.putBundle("draft$side", it.save()) }
                confirmed[side]?.let { out.putBundle("confirmed$side", it.save()) }
                out.putString("name$side", products.product(side).name)
            }
        }

    fun restore(from: Bundle) {
        for (side in ProductSide.entries) {
            from.getBundle("draft$side")?.let { drafts = drafts + (side to draftFrom(it)) }
            val kept = from.getBundle("confirmed$side")?.let(::draftFrom) ?: continue
            val basis = kept.per ?: continue
            val label = confirmManualLabel(kept.entries, basis, kept.size, kept.measure) as? CompareResult.Valid
            if (label == null) continue
            confirmed = confirmed + (side to kept)
            products = products.withLabel(side, label.value, from.getString("name$side").orEmpty())
        }
        offered = from.getBundle("offered")?.let(::draftFrom)
        editing = ProductSide.entries.firstOrNull { it.name == from.getString("editing") }
    }

    private fun takeFirst(first: ProductDraft) {
        products = ComparePageState()
        drafts = mapOf(ProductSide.A to first)
        confirmed = emptyMap()
        offered = null
        leave(null)
    }

    private fun leave(next: ProductSide?) {
        editing = next
        photo = PhotoStep.None
        problem = null
    }
}

/** The size has no nutrient, and is saved as an empty name. */
private fun ProductDraft.save() =
    Bundle().also { out ->
        out.putString("per", per?.name)
        out.putString("measure", measure?.name)
        out.putString("size", size)
        for ((nutrient, text) in entries) out.putString("entry${nutrient.name}", text)
        out.putStringArray("fromPhoto", fromPhoto.map { it?.name.orEmpty() }.toTypedArray())
        out.putStringArray("unsure", unsure.map { it?.name.orEmpty() }.toTypedArray())
        out.putBoolean("isNew", isNew)
        out.putBoolean("isAsking", isAsking)
        out.putBoolean("isSettled", isSettled)
    }

private fun draftFrom(from: Bundle): ProductDraft {
    fun boxes(key: String): Set<Nutrient?> =
        from
            .getStringArray(key)
            .orEmpty()
            .map { name -> Nutrient.entries.firstOrNull { it.name == name } }
            .toSet()
    return ProductDraft(
        Per.entries.firstOrNull { it.name == from.getString("per") },
        Measure.entries.firstOrNull { it.name == from.getString("measure") },
        from.getString("size").orEmpty(),
        Nutrient.entries.mapNotNull { n -> from.getString("entry${n.name}")?.let { n to it } }.toMap(),
        boxes("fromPhoto"),
        boxes("unsure"),
        from.getBoolean("isNew"),
        from.getBoolean("isAsking"),
        from.getBoolean("isSettled"),
    )
}

/** The numbers of one column of the photo. Without [wanted] it is the column with the most numbers. */
internal fun draftOfPhoto(
    read: ReadLabel,
    wanted: Per? = null,
): ProductDraft {
    fun column(value: LabelValue) = if (value.perPack) Per.PACK else value.per
    val basis =
        wanted ?: listOf(Per.HUNDRED_G, Per.HUNDRED_ML, Per.SERVING, Per.PACK)
            .filter { per -> read.values.any { column(it) == per } }
            .maxByOrNull { per -> read.values.count { column(it) == per } }
    val picked =
        read.values
            .filter { column(it) == basis || (wanted == null && column(it) == null) }
            .sortedWith(compareBy({ column(it) == null }, { it.position }))
            .distinctBy { it.nutrient }
    val entries = picked.mapNotNull { value -> value.typed()?.let { value to it } }
    val size =
        when (basis) {
            Per.SERVING -> read.serving
            Per.PACK -> read.pack
            else -> null
        }
    val unsure: Set<Nutrient?> =
        entries
            .filter { it.first.confidence == Confidence.CHECK || column(it.first) == null }
            .map { it.first.nutrient }
            .toSet() +
            (if (size?.confidence == Confidence.CHECK) setOf(null) else emptySet())
    return ProductDraft(
        basis,
        size?.measure,
        size?.let { plain(it.value) }.orEmpty(),
        entries.associate { it.first.nutrient to it.second },
        entries.map { it.first.nutrient }.toSet<Nutrient?>() + (if (size != null) setOf(null) else emptySet()),
        unsure,
        isNew = true,
    )
}

/** The confirmed sugar of the label page, with the other numbers that its photo showed in the same column. */
internal fun draftOfLabel(drink: DrinkLabel): ProductDraft {
    val label = drink.label
    val sugar = if (label.kind == SugarKind.ADDED) Nutrient.ADDED_SUGAR else Nutrient.TOTAL_SUGAR
    val (size, measure) =
        when (label.per) {
            Per.SERVING -> label.serving to label.servingIn
            Per.PACK -> label.pack to label.packIn
            else -> "" to null
        }
    // After another sugar was typed, the person first has to say that it is the same product.
    val read = if (drink.food.doubt == null) draftOfPhoto(drink.read, label.per).corrected(drink.food) else null
    // The number was read as the other kind of sugar. It must not stand there a second time.
    val kindRead =
        drink.read
            .fill()
            .label.kind
    val isOtherKind =
        kindRead != null && kindRead != label.kind &&
            label.kind?.let { drink.read.fillOf(it, label.per) == null } == true
    val sugars = if (isOtherKind) setOf(Nutrient.TOTAL_SUGAR, Nutrient.ADDED_SUGAR) else setOf(sugar)
    val others = read?.entries.orEmpty() - sugars
    return ProductDraft(
        label.per,
        measure,
        size,
        others + (sugar to label.sugar),
        read
            ?.fromPhoto
            .orEmpty()
            .filter { it in others }
            .toSet(),
        read
            ?.unsure
            .orEmpty()
            .filterNotNull()
            .filter { it in others }
            .toSet(),
        isNew = true,
    )
}

/** What the photo showed without sugar. */
internal fun draftOfRead(drink: DrinkLabel) = draftOfPhoto(drink.read).corrected(drink.food)

/** What the person typed or corrected on the page of all numbers takes the place of what the photo said. */
private fun ProductDraft.corrected(food: FoodNumbers): ProductDraft {
    if (per == null || food.entry.per != per) return this
    val typed = food.entry.amounts.filterValues { it.isNotBlank() }
    val asked =
        food.read
            .foodFill()
            .entry.amounts.keys
    val kept = entries.filterKeys { it !in asked && it !in typed }
    return copy(
        entries = kept + typed,
        fromPhoto = fromPhoto.filter { it == null || it in kept }.toSet() + food.fromPhoto.filter { it in typed },
        unsure = unsure.filter { it == null || it in kept }.toSet() + food.unsure.filter { it in typed },
    )
}

private fun LabelValue.typed(): String? {
    val target = nutrient.entryUnit()
    val number = BigDecimal.valueOf(value)
    return when {
        unit == target -> plain(number, isBelow)
        unit == LabelUnit.G && target == LabelUnit.MG -> plain(number.movePointRight(3), isBelow)
        unit == LabelUnit.MG && target == LabelUnit.G -> plain(number.movePointLeft(3), isBelow)
        else -> null
    }
}

private fun plain(value: Double) = plain(BigDecimal.valueOf(value))

/** Three places after a point would look like a thousand, except below one. */
private fun plain(
    value: BigDecimal,
    isBelow: Boolean = false,
): String = numberText(value, if (value < BigDecimal.ONE) 5 else 2, isBelow)

internal val compareNutrients =
    listOf(
        Nutrient.TOTAL_SUGAR,
        Nutrient.ADDED_SUGAR,
        Nutrient.SATURATED_FAT,
        Nutrient.TRANS_FAT,
        Nutrient.SODIUM,
        Nutrient.TOTAL_FAT,
        Nutrient.ENERGY,
        Nutrient.PROTEIN,
        Nutrient.CARBOHYDRATE,
        Nutrient.SALT,
    )

private val bidiControls =
    setOf(
        '\u061c',
        '\u200e',
        '\u200f',
        '\u202a',
        '\u202b',
        '\u202c',
        '\u202d',
        '\u202e',
        '\u2066',
        '\u2067',
        '\u2068',
        '\u2069',
    )

internal fun cleanProductName(value: String): String =
    value
        .take(80)
        .map { if (it.isISOControl() || it in bidiControls || it == '\u2028' || it == '\u2029') ' ' else it }
        .joinToString("")

internal const val COMPARE_NUMBER_LIMIT = 40

internal fun Nutrient.entryUnit(): LabelUnit =
    when (this) {
        Nutrient.ENERGY -> LabelUnit.KCAL
        Nutrient.SODIUM -> LabelUnit.MG
        else -> LabelUnit.G
    }

private val typedDecimal = Regex("""-?[0-9]+(?:[.,]([0-9]+))?""")

private fun plainDigits(text: String) = text.trim().map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("")

/** The number with plain digits, or null. An unclear one is none. */
private fun typedNumber(text: String): String? =
    plainDigits(text)
        .takeIf { it.length <= COMPARE_NUMBER_LIMIT && typedDecimal.matches(it) && !isUnclear(it) }
        ?.replace(',', '.')

/** "1,000" could be one or a thousand, so it is neither. */
private fun isUnclear(text: String): Boolean {
    val digits = plainDigits(text)
    val match = typedDecimal.matchEntire(digits) ?: return false
    return match.groupValues[1].length == 3 && !digits.removePrefix("-").startsWith("0")
}

internal fun confirmManualLabel(
    entries: Map<Nutrient, String>,
    per: Per,
    size: String = "",
    measure: Measure? = null,
): CompareResult<ConfirmedLabel> {
    fun wrong(
        field: CompareField,
        text: String,
        nutrient: Nutrient? = null,
    ): CompareResult.Invalid {
        val problem = if (isUnclear(text)) CompareProblem.UNCLEAR_NUMBER else CompareProblem.NOT_A_NUMBER
        return CompareResult.Invalid(CompareIssue(field, problem, nutrient))
    }
    val isSized = (per == Per.SERVING || per == Per.PACK) && size.isNotBlank()
    val given =
        if (isSized) {
            val field = if (per == Per.PACK) CompareField.PACK else CompareField.SERVING
            val value = typedNumber(size)?.toDoubleOrNull()
            if (value == null || measure == null) return wrong(field, size)
            ConfirmedSize(value, measure)
        } else {
            null
        }
    val amounts =
        buildMap {
            for ((nutrient, text) in entries) {
                if (text.isBlank()) continue
                val plain = withoutBelow(text)
                val number = typedNumber(plain) ?: return wrong(CompareField.AMOUNT, plain, nutrient)
                put(nutrient, ConfirmedAmount(number, nutrient.entryUnit(), per, isBelow(text)))
            }
        }
    val label = ConfirmedLabel(amounts, given.takeIf { per == Per.SERVING }, given.takeIf { per == Per.PACK })
    return when (val check = calculatePortions(label)) {
        is CompareResult.Invalid -> check
        is CompareResult.Valid -> CompareResult.Valid(label)
    }
}
