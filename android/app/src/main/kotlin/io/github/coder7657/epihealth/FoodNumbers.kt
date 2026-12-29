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
import io.github.coder7657.epihealth.core.foodFill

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

    private var fromPhoto = emptySet<Nutrient>()

    /** A new photo takes the place of everything, because two labels must never be mixed. */
    fun fill(label: ReadLabel) {
        val filled = label.foodFill()
        read = label
        entry = filled.entry
        unsure = filled.unsure
        unsureSizes = filled.unsureSizes
        fromPhoto = filled.entry.amounts.keys
        answer = null
    }

    /** What the person typed or agreed to on the page of the drink counts here too. */
    fun take(
        label: Label,
        open: Set<LabelField>,
    ) {
        var next = entry
        val nutrient =
            when (label.kind) {
                SugarKind.TOTAL -> Nutrient.TOTAL_SUGAR
                SugarKind.ADDED -> Nutrient.ADDED_SUGAR
                null -> null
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
        if (next != entry) change(next)
    }

    fun change(next: FoodEntry) {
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
                open != null -> FoodAnswer.Ask(FoodProblem.NOT_CHECKED, open)
                size != null -> FoodAnswer.Ask(FoodProblem.NOT_CHECKED, size = size)
                else -> entry.answer()
            }
    }

    fun clear() {
        fill(ReadLabel())
    }
}
