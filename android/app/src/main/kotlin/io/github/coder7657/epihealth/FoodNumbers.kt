package io.github.coder7657.epihealth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.coder7657.epihealth.core.CompareField
import io.github.coder7657.epihealth.core.FoodAnswer
import io.github.coder7657.epihealth.core.FoodEntry
import io.github.coder7657.epihealth.core.FoodProblem
import io.github.coder7657.epihealth.core.Label
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.ReadLabel
import io.github.coder7657.epihealth.core.SugarKind
import io.github.coder7657.epihealth.core.answer
import io.github.coder7657.epihealth.core.fill
import io.github.coder7657.epihealth.core.fillOf
import io.github.coder7657.epihealth.core.foodFill

/** Where a number was typed over, so that the rest may be of another product. */
enum class NewProduct { ON_LABEL, ON_FOOD }

private val SUGARS = setOf(Nutrient.TOTAL_SUGAR, Nutrient.ADDED_SUGAR)

private val Label.nutrient
    get() =
        when (kind) {
            SugarKind.TOTAL -> Nutrient.TOTAL_SUGAR
            SugarKind.ADDED -> Nutrient.ADDED_SUGAR
            null -> null
        }

/** All numbers of one food label. Like the drink's label it is gone when the app ends. */
class FoodNumbers {
    var entry by mutableStateOf(FoodEntry())
        private set

    /** What the photo read: its ingredients and additives are listed as printed. */
    var read by mutableStateOf(ReadLabel())
        private set

    var unsure by mutableStateOf(emptySet<Nutrient>())
        private set

    var unsureSizes by mutableStateOf(emptySet<CompareField>())
        private set

    /** Null until the person says that the numbers are right, and again after every change. */
    var answer by mutableStateOf<FoodAnswer?>(null)
        private set

    /** The numbers that still are what the photo said. */
    var fromPhoto = emptySet<Nutrient>()
        private set

    /** Not null until the person says if it is still the same product. Nothing of the rest counts before. */
    var doubt by mutableStateOf<NewProduct?>(null)
        private set

    /** The person said that it is the same product. */
    private var isSettled = false

    /** The numbers were confirmed or looked at, so the next sugar can be that of another product. */
    private var isUsed = false

    /** What came from the page of the drink. */
    private var taken: Pair<Label, Set<LabelField>>? = null

    val isEmpty get() = entry == FoodEntry() && read == ReadLabel()

    /** A new photo takes the place of everything, because two labels must never be mixed. */
    fun fill(label: ReadLabel) {
        val filled = label.foodFill()
        read = label
        entry = filled.entry
        unsure = filled.unsure
        unsureSizes = filled.unsureSizes
        fromPhoto = filled.entry.amounts.keys
        answer = null
        doubt = null
        isSettled = false
        isUsed = false
        taken = null
    }

    fun use() {
        isUsed = true
        isSettled = false
    }

    /** After a photo that couldn't be read, nobody knows if the numbers of the one before are still meant. */
    fun askAgain() {
        val photo = read.foodFill().entry
        unsure = unsure + fromPhoto
        unsureSizes = unsureSizes +
            buildSet {
                if (photo.serving.isNotBlank() && entry.serving == photo.serving) add(CompareField.SERVING)
                if (photo.pack.isNotBlank() && entry.pack == photo.pack) add(CompareField.PACK)
            }
        answer = null
    }

    /** The sugar on the drink's page was typed over. */
    fun onNewSugar(wasFromPhoto: Boolean) {
        val nutrients = read.values.map { it.nutrient } + entry.amounts.filterValues { it.isNotBlank() }.keys
        val isMore =
            nutrients.any { it !in SUGARS } || nutrients.distinct().size > 1 ||
                read.ingredients.isNotEmpty() || read.additives.isNotEmpty()
        if (isMore && !isSettled && (wasFromPhoto || isUsed) && doubt == null) doubt = NewProduct.ON_LABEL
    }

    fun same() {
        doubt = null
        isSettled = true
        isUsed = false
        answer = null
    }

    /** Another product was typed on this page: only what differs from the photo and the drink's page stays. */
    fun keepTyped() {
        val photo = read.foodFill().entry
        val drink = taken?.first
        val typed =
            entry.amounts.filter { (nutrient, text) ->
                nutrient !in fromPhoto && text.isNotBlank() && !(nutrient == drink?.nutrient && text == drink.sugar)
            }
        val old = entry
        fill(ReadLabel())
        entry =
            FoodEntry(
                typed,
                old.per.takeUnless { it == photo.per || it == drink?.per },
                old.serving.takeUnless { it == photo.serving || it == drink?.serving }.orEmpty(),
                old.servingIn.takeUnless { old.serving == photo.serving || old.serving == drink?.serving },
                old.pack.takeUnless { it == photo.pack || it == drink?.pack }.orEmpty(),
                old.packIn.takeUnless { old.pack == photo.pack || old.pack == drink?.pack },
            )
    }

    /** What the person typed or agreed to on the page of the drink counts here too. */
    fun take(
        label: Label,
        open: Set<LabelField>,
    ) {
        // Taken once, so that a number that was corrected here stays corrected.
        if (doubt != null || taken == label to open) return
        val before = taken?.first
        taken = label to open
        val nutrient = label.nutrient
        // The photo can have shown both kinds. Then each keeps its own number.
        val hasOwn = label.kind?.let { read.fillOf(it, label.per) } != null
        var next = if (hasOwn) entry else entry.withoutOldKind(nutrient, before)
        if (before != null && label.serving.isBlank() && next.serving == before.serving) {
            next = next.copy(serving = "", servingIn = null)
        }
        if (before != null && label.pack.isBlank() && next.pack == before.pack) {
            next = next.copy(pack = "", packIn = null)
        }
        val sameColumn = next.per == null || next.per == label.per
        val isAgreed = setOf(LabelField.KIND, LabelField.SUGAR, LabelField.PER).none(open::contains)
        if (nutrient != null && label.per != null && label.sugar.isNotBlank() && sameColumn && isAgreed) {
            next = next.copy(per = label.per, amounts = next.amounts + (nutrient to label.sugar))
        }
        if (label.serving.isNotBlank() && LabelField.SERVING !in open) {
            next = next.copy(serving = label.serving, servingIn = label.servingIn)
        }
        if (label.pack.isNotBlank() && LabelField.PACK !in open) {
            next = next.copy(pack = label.pack, packIn = label.packIn)
        }
        if (next != entry) put(next)
        // What was agreed to there isn't asked about here a second time.
        if (nutrient != null && isAgreed && next.per == label.per &&
            next.amounts[nutrient] == label.sugar
        ) {
            unsure = unsure - nutrient
        }
        if (LabelField.SERVING !in open && label.serving.isNotBlank()) unsureSizes = unsureSizes - CompareField.SERVING
        if (LabelField.PACK !in open && label.pack.isNotBlank()) unsureSizes = unsureSizes - CompareField.PACK
    }

    /** The person says that the number is of the other kind of sugar, so it must not stand there twice. */
    private fun FoodEntry.withoutOldKind(
        kind: Nutrient?,
        before: Label?,
    ): FoodEntry {
        if (kind == null) return this
        val old =
            buildSet {
                read
                    .fill()
                    .label.nutrient
                    ?.takeIf { it in fromPhoto }
                    ?.let(::add)
                before?.nutrient?.takeIf { amounts[it] == before.sugar }?.let(::add)
            }
        return copy(amounts = amounts - (old - kind))
    }

    fun change(next: FoodEntry) {
        val changed = fromPhoto.filter { entry.amounts[it] != next.amounts[it] }.toSet()
        val isMore =
            (fromPhoto - changed).isNotEmpty() || read.ingredients.isNotEmpty() || read.additives.isNotEmpty() ||
                read.serving != null || read.pack != null
        if (changed.isNotEmpty() && isMore && !isSettled && doubt == null) doubt = NewProduct.ON_FOOD
        put(next)
    }

    private fun put(next: FoodEntry) {
        val changed = (entry.amounts.keys + next.amounts.keys).filter { entry.amounts[it] != next.amounts[it] }
        unsure = unsure - changed.toSet()
        fromPhoto = fromPhoto - changed.toSet()
        if (entry.serving != next.serving || entry.servingIn != next.servingIn) {
            unsureSizes = unsureSizes - CompareField.SERVING
        }
        if (entry.pack != next.pack || entry.packIn != next.packIn) unsureSizes = unsureSizes - CompareField.PACK
        // The numbers were read from one column, and the person says that it is another one.
        if (entry.per != null && entry.per != next.per) unsure = unsure + fromPhoto
        entry = next
        answer = null
    }

    fun agree(nutrient: Nutrient) {
        unsure = unsure - nutrient
        answer = null
    }

    fun agree(size: CompareField) {
        unsureSizes = unsureSizes - size
        answer = null
    }

    fun confirm() {
        val open = unsure.minOrNull()
        val size = unsureSizes.minOrNull()
        answer =
            when {
                doubt != null && entry.amounts.values.any { it.isNotBlank() } -> {
                    FoodAnswer.Ask(
                        FoodProblem.OTHER_PRODUCT,
                    )
                }

                open != null -> {
                    FoodAnswer.Ask(FoodProblem.NOT_CHECKED, open)
                }

                size != null -> {
                    FoodAnswer.Ask(FoodProblem.NOT_CHECKED, size = size)
                }

                else -> {
                    entry.answer()
                }
            }
        if (answer is FoodAnswer.Known) use()
    }

    fun clear() {
        fill(ReadLabel())
    }
}
