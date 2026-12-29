package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Confidence.CHECK
import io.github.coder7657.epihealth.core.Confidence.SURE
import io.github.coder7657.epihealth.core.Per.HUNDRED_G
import io.github.coder7657.epihealth.core.Per.HUNDRED_ML
import io.github.coder7657.epihealth.core.Per.SERVING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LabelReaderTest {
    private fun read(text: String): ReadLabel = LabelReader.read(text.trimIndent())

    private fun uncertain(text: String) {
        assertTrue(text, read(text).values.none { it.confidence == SURE })
    }

    @Test
    fun `sugar is sure only when a second column shows that no digit is lost`() {
        fun sugar(text: String) =
            LabelReader
                .read(text)
                .values
                .filter { it.nutrient == Nutrient.TOTAL_SUGAR }
                .map { it.value to it.confidence }
        // 14.6 is printed.
        assertEquals(listOf(4.6 to CHECK), sugar("Per 100 ml\nTotal Sugars 4.6 g\nNet quantity 250.0 ml"))
        val two = "Serving size: 200 ml\nPer 100 ml Per serving\nTotal Sugars"
        assertEquals(listOf(4.6 to SURE, 9.2 to SURE), sugar("$two 4.6 g 9.2 g"))
        assertEquals(listOf(4.6 to CHECK, 29.2 to CHECK), sugar("$two 4.6 g 29.2 g"))
        assertEquals("the other number is gone", listOf(4.6 to CHECK), sugar("$two 4.6 g -"))
        // In 3 g both 4.6 and 14.6 are printed as 0.
        val little = "Serving size: 3 g\nPer 100 g Per serving\nTotal Sugars 4.6 g 0 g"
        assertEquals(4.6 to CHECK, sugar(little).first())
        // Without the size of a serving another row has to grow by the same factor.
        val unsized = "Per 100 g Per serving\nTotal Sugars 4.6 g 9.2 g\nProtein"
        assertEquals(listOf(4.6 to SURE, 9.2 to SURE), sugar("$unsized 3.5 g 7.0 g"))
        assertEquals(listOf(4.6 to CHECK, 9.2 to CHECK), sugar("$unsized 0 g 0 g"))
    }

    @Test
    fun `a drink with the units on either side of the amounts`() {
        val drink =
            read(
                """
                Net quantity: 500 ml
                Serving size: 125ml
                Nutritional Information Per 100 ml
                Energy (kcal): 42
                Protein .... 0.1 g
                Carbohydrates:10.6g
                Total Sugars (g) 10,5
                Added Sugars 9g
                Total Fat: 0g
                Saturated fat(g)0
                TransFat0g
                Sodium(mg)12
                Salt: 0.03 g
                """,
            )
        assertEquals(LabelSize(500.0, Measure.ML, CHECK), drink.pack)
        assertEquals(LabelSize(125.0, Measure.ML, CHECK), drink.serving)
        assertEquals(Nutrient.entries.toList(), drink.values.map { it.nutrient })
        assertEquals(
            listOf(42.0, 0.1, 10.6, 10.5, 9.0, 0.0, 0.0, 0.0, 12.0, 0.03),
            drink.values.map { it.value },
        )
        for (entry in drink.values) {
            assertEquals(HUNDRED_ML, entry.per)
            val unit =
                when (entry.nutrient) {
                    Nutrient.ENERGY -> LabelUnit.KCAL
                    Nutrient.SODIUM -> LabelUnit.MG
                    else -> LabelUnit.G
                }
            assertEquals(unit, entry.unit)
            val isSugar = entry.nutrient == Nutrient.TOTAL_SUGAR || entry.nutrient == Nutrient.ADDED_SUGAR
            assertEquals(if (unit == LabelUnit.G && !isSugar) SURE else CHECK, entry.confidence)
        }
    }

    @Test
    fun `two amounts and a percentage per serving`() {
        val food =
            read(
                """
                Pack size: 80g
                Serving Size
                20 g
                Per100g | PerServing | %RDA per serving
                Protein (g) 6.5 | 1.3 | 2%
                Total fat 8g 1.6g 3
                """,
            )
        assertEquals(LabelSize(20.0, Measure.G, CHECK), food.serving)
        assertEquals(LabelSize(80.0, Measure.G, CHECK), food.pack)
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 6.5, LabelUnit.G, HUNDRED_G, SURE),
                LabelValue(Nutrient.TOTAL_FAT, 8.0, LabelUnit.G, HUNDRED_G, SURE),
                LabelValue(Nutrient.PROTEIN, 1.3, LabelUnit.G, SERVING, SURE, position = 1),
                LabelValue(Nutrient.TOTAL_FAT, 1.6, LabelUnit.G, SERVING, SURE, position = 1),
            ),
            food.values,
        )
    }

    @Test
    fun `wrapped headings and amounts in the other order`() {
        val food =
            read(
                """
                Serving size: 20 g
                Per serving
                Per 100 g
                Added
                Sugars (g)
                1,5
                7.5
                """,
            )
        assertEquals(
            listOf(
                LabelValue(Nutrient.ADDED_SUGAR, 1.5, LabelUnit.G, SERVING, SURE),
                LabelValue(Nutrient.ADDED_SUGAR, 7.5, LabelUnit.G, HUNDRED_G, SURE, position = 1),
            ),
            food.values,
        )
    }

    @Test
    fun `keep the spelling of codes and leave mixtures together`() {
        val food =
            read(
                """
                INGREDIENTS: Milk (60%), Mix [Fruit (apple, pear), sugar 1,5%],
                Colour E150d, Preservative (INS 211), Acidity regulators (330, 331(iii)), Oil (ins-471)
                Contains milk
                Nutrition Facts
                Per serving
                Protein 2g
                """,
            )
        assertEquals(
            listOf(
                "Milk (60%)",
                "Mix [Fruit (apple, pear), sugar 1,5%]",
                "Colour E150d",
                "Preservative (INS 211)",
                "Acidity regulators (330, 331(iii))",
                "Oil (ins-471)",
            ),
            food.ingredients,
        )
        assertEquals(listOf("E150d", "INS 211", "330", "331(iii)", "ins-471"), food.additives)
        assertEquals(Nutrient.PROTEIN, food.values.single().nutrient)
    }

    @Test
    fun `damaged numbers are never silently repaired`() {
        for (bad in listOf("O.5", "l.3", "1.S", "B", "1O", "15", "05", "1 5", "<0.5", ".5", "1,000", "1.000")) {
            uncertain("Per 100 g\nProtein: ${bad}g")
        }
        assertEquals(15.0, read("Per 100g\nProtein 15g").values.single().value, 0.0)
        assertEquals(0.125, read("Per 100g\nProtein 0.125g").values.single().value, 0.0)
    }

    @Test
    fun `the whole row has to agree with its units and headings`() {
        for (row in listOf(
            "Energy 5 kJ",
            "Energy (kJ) 5 kcal",
            "Energy 8kJ 2kcal",
            "Sodium 3g",
            "Protein 2mg",
            "Sodium(mg) 3g",
            "Total fat 2",
            "Protein(g) 3%",
            "Protein 5g 2g",
            "Protein 2g 4%",
        )) {
            uncertain("Per 100 g\n$row")
        }
        uncertain("Protein 5g")
        uncertain("%RDA per serving\nProtein(g) 5")
        uncertain("Per serving %RDA\nProtein(g) 5")
        uncertain("Per serving Per 100g\nProtein 5g")
        uncertain("Per serving Per serving\nProtein 5g 2g")
        uncertain("Per serving\nProtein\n100g\nSalt 1g")
        uncertain("Per 100 g\nProtein 2g\nProtein 3g")
    }

    @Test
    fun `ask about both sides of a contradiction`() {
        for (rows in listOf(
            "Total sugar 4g\nAdded sugar 5g",
            "Total fat 1g\nSaturated fat 2g",
            "Total fat 3g\nSaturated fat 2g\nTrans fat 2g",
            "Protein 20.5g\nCarbohydrate 70.5g\nTotal fat 9.5g",
        )) {
            val values = read("Per 100g\n$rows").values
            assertEquals(rows.lines().size, values.size)
            assertTrue(values.all { it.confidence == CHECK })
        }
        val sizes = read("Serving size: 9g\nNet wt. 5g")
        assertEquals(CHECK, sizes.pack?.confidence)
        assertEquals(CHECK, sizes.serving?.confidence)
    }

    @Test
    fun `skip other scripts and cap the work`() {
        assertEquals(ReadLabel(), read(""))
        uncertain("Per 100g\nProtein २g\nचीनी 3g")
        assertEquals(ReadLabel(), LabelReader.read("Protein 1g\n".repeat(100_000)))
        uncertain("Per serving\nProtein " + "9".repeat(500) + "g")
        LabelReader.read("Ingredients: " + ("(".repeat(490) + "\n").repeat(100))
        val random = Random(123)
        repeat(500) {
            val damage = CharArray(random.nextInt(512)) { random.nextInt(128).toChar() }
            LabelReader.read("Per 100g\nProtein " + damage.concatToString())
        }
    }

    @Test
    fun `only a printed divider can hold a missing place`() {
        val food = read("Per 100 g | Per Serve\nProtein (g) | | 2.1\nTotal Fat (g) | 3.5 |")
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 2.1, LabelUnit.G, SERVING, SURE, position = 1),
                LabelValue(Nutrient.TOTAL_FAT, 3.5, LabelUnit.G, HUNDRED_G, SURE),
            ),
            food.values,
        )
        uncertain("Per 100 g Per Serve\nProtein (g) 2.1")
    }

    @Test
    fun `the words under RDA are still part of the percent heading`() {
        val food = read("Serving size 20 g\nPer 100g Per Serve %RDA\nper serve\nSodium (mg) 42.5 8.5 1%")
        assertEquals(
            listOf(
                LabelValue(Nutrient.SODIUM, 42.5, LabelUnit.MG, HUNDRED_G, SURE),
                LabelValue(Nutrient.SODIUM, 8.5, LabelUnit.MG, SERVING, SURE, position = 1),
            ),
            food.values,
        )
        uncertain("%RDA\nper serve\nProtein (g) 2.5")
    }

    @Test
    fun `a damaged row does not cost the next row its heading`() {
        val food = read("Per Serve\nProtein २3g\nSodium Nil\nTotal Fat 4.5g")
        assertTrue(food.values.none { it.nutrient == Nutrient.PROTEIN && it.confidence == SURE })
        assertTrue(LabelValue(Nutrient.SODIUM, 0.0, LabelUnit.MG, SERVING, CHECK) in food.values)
        assertTrue(LabelValue(Nutrient.TOTAL_FAT, 4.5, LabelUnit.G, SERVING, SURE) in food.values)
    }

    @Test
    fun `damage one cell and compare every sure amount to the original column`() {
        val random = Random(7657)
        var sure = 0
        repeat(5000) {
            val first = random.nextInt(10, 99)
            val second = random.nextInt(1, first)

            fun printed(n: Int): String = "${n / 10}.${n % 10}"

            val cells = mutableListOf(printed(first), printed(second))
            val index = random.nextInt(2)
            val original = cells[index]
            cells[index] =
                when (random.nextInt(9)) {
                    0 -> original.replace(".", "")
                    1 -> original.replace(".", " ")
                    2 -> original.replace(".", ",")
                    3 -> "<$original"
                    4 -> ""
                    5 -> original + "%"
                    6 -> "1,000"
                    7 -> original + "mg"
                    else -> original.replaceRange(2, 3, "OlSB".random(random).toString())
                }
            val size = "%.4f".format(java.util.Locale.ROOT, 100.0 * second / first)
            val text =
                "Serving size $size ml\nPer100ml Per serving %RDA\nTotal sugars(g) ${cells[0]} ${cells[1]} 4%"
            for (entry in read(text).values.filter { it.confidence == SURE }) {
                sure++
                assertEquals(Nutrient.TOTAL_SUGAR, entry.nutrient)
                assertEquals(LabelUnit.G, entry.unit)
                val expected =
                    when (entry.per) {
                        HUNDRED_ML -> first
                        SERVING -> second
                        HUNDRED_G, Per.PACK, null -> error(text)
                    }
                assertEquals(text, expected / 10.0, entry.value, 0.0)
            }
        }
        assertTrue(sure > 500)
    }

    @Test
    fun `a later preparation never supplies rows for the first table`() {
        for (next in listOf("As prepared", "With milk", "After cooking Per 100 ml", "Blended Per Serve")) {
            val food = read("Per 100g\nProtein 4.2g\n$next\nProtein 3.1g\nSodium 2.5mg")
            assertEquals(listOf(LabelValue(Nutrient.PROTEIN, 4.2, LabelUnit.G, HUNDRED_G, SURE)), food.values)
        }
    }

    @Test
    fun `a pack and a portion stay apart`() {
        val food = read("Serving size 25 g\nPack size 100 g\nPer portion | Per pack\nProtein 2.4g | 9.6g")
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 2.4, LabelUnit.G, SERVING, SURE),
                LabelValue(Nutrient.PROTEIN, 9.6, LabelUnit.G, SERVING, CHECK, perPack = true, position = 1),
            ),
            food.values,
        )
    }

    @Test
    fun `never move a percentage or a lone amount into a missing column`() {
        for (row in listOf("Protein (g) 1.8 4%", "Protein (g) 1.8", "Protein (g) 1.8 | 4%")) {
            val amount = LabelValue(Nutrient.PROTEIN, 1.8, LabelUnit.G, null, CHECK)
            assertEquals(row, listOf(amount), read("Per 100g Per serve %RDA\n$row").values)
        }
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 7.1, LabelUnit.G, null, CHECK),
                LabelValue(Nutrient.PROTEIN, 1.8, LabelUnit.G, null, CHECK, position = 1),
            ),
            read("Per 100g %RDA Per serve\nProtein (g) 7.1 1.8").values,
        )
    }

    @Test
    fun `random heading text and unrelated rows leave every amount in place`() {
        val random = Random(2701)
        val noise =
            listOf(
                "Calcium 100 mg",
                "Batch number 10023177",
                "MRP Rs 100.00",
                "Licence 10012345678901",
                "10012345678901",
                "Copper 0.7 mg",
                "Price per kg Rs 450",
            )

        fun word(): String =
            buildString {
                repeat(random.nextInt(5, 12)) { append(('a'..'z').random(random)) }
            }

        repeat(1500) {
            val n = random.nextInt(1, 9)
            val basis = listOf("100g", "Per 100 g", "Per100g").random(random)
            val portion = listOf("Per serving", "Per serve", "Per portion", "50g serve").random(random)
            val marks = listOf(basis, portion).shuffled(random)
            val heading = word() + " " + marks.joinToString(" " + word() + " ") + " " + word()
            val expected = mutableListOf<LabelValue>()
            val protein = mutableListOf<String>()
            val sodium = mutableListOf<String>()
            for ((position, mark) in marks.withIndex()) {
                val per = if (mark == basis) HUNDRED_G else SERVING
                // A serving is half of 100 g in every row, as on a real label.
                val amounts = if (per == HUNDRED_G) listOf(2 * n + 0.4, 2 * n + 1.4) else listOf(n + 0.2, n + 0.7)
                protein.add("${amounts[0]}")
                sodium.add("${amounts[1]}")
                expected.add(LabelValue(Nutrient.PROTEIN, amounts[0], LabelUnit.G, per, CHECK, position = position))
                expected.add(LabelValue(Nutrient.SODIUM, amounts[1], LabelUnit.MG, per, CHECK, position = position))
            }
            val text =
                """
                $heading
                ${noise.random(random)}
                Protein (g) ${protein.joinToString(" ")}
                ${noise.random(random)}
                Sodium (mg) ${sodium.joinToString(" ")}
                """
            assertEquals(text, expected, read(text).values)
            val clean = text.replace(heading, marks.joinToString(" | "))
            assertEquals(clean, expected.map { it.copy(confidence = SURE) }, read(clean).values)

            val first = random.nextInt(2, 9)
            val other = random.nextInt(1, first)
            val extra = noise.random(random)
            val title = word()
            val separator = if (random.nextBoolean()) ", " else "; "
            val amount = first + 0.2
            val serving =
                "Serving size 20 g, Servings per pack $first\n$title Amount per serving\n" +
                    "$extra\nCalories $first.2\nIncludes $other.7 g Added Sugars"
            assertEquals(
                serving,
                listOf(
                    LabelValue(Nutrient.ENERGY, amount, LabelUnit.KCAL, SERVING, CHECK),
                    LabelValue(Nutrient.ADDED_SUGAR, other + 0.7, LabelUnit.G, SERVING, CHECK),
                ),
                read(serving).values,
            )
            val pack = "$title Per 100g | Per 70g pack\n$extra\nTotal Fats (g) $first.2 | $other.7"
            assertEquals(
                pack,
                listOf(
                    LabelValue(Nutrient.TOTAL_FAT, amount, LabelUnit.G, HUNDRED_G, CHECK),
                    LabelValue(
                        Nutrient.TOTAL_FAT,
                        other + 0.7,
                        LabelUnit.G,
                        SERVING,
                        CHECK,
                        perPack = true,
                        position = 1,
                    ),
                ),
                read(pack).values,
            )
            val spelling = listOf("Proteln", "Pr0tein", "Protxin", "Prote1n").random(random)
            val sentence =
                "$title Per lOO g: Energy value 30 kJ ($first.2 kcaI)$separator" +
                    "$spelling $other.7 g${separator}TotaI Fats $first.2 g"
            assertEquals(
                sentence,
                listOf(
                    LabelValue(Nutrient.ENERGY, amount, LabelUnit.KCAL, HUNDRED_G, CHECK),
                    LabelValue(Nutrient.PROTEIN, other + 0.7, LabelUnit.G, HUNDRED_G, CHECK),
                    LabelValue(Nutrient.TOTAL_FAT, amount, LabelUnit.G, HUNDRED_G, CHECK),
                ),
                read(sentence).values,
            )
        }
    }

    @Test
    fun `only the repaired rows need checking under a clean heading`() {
        val text = "Per 100g\nProteln 3.2g\n5odium 8.5mg\nTotaI Fat 2.1g\nEnergy 4.5 kcaI\nSalt 0.1g"
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 3.2, LabelUnit.G, HUNDRED_G, CHECK),
                LabelValue(Nutrient.SODIUM, 8.5, LabelUnit.MG, HUNDRED_G, CHECK),
                LabelValue(Nutrient.TOTAL_FAT, 2.1, LabelUnit.G, HUNDRED_G, CHECK),
                LabelValue(Nutrient.ENERGY, 4.5, LabelUnit.KCAL, HUNDRED_G, CHECK),
                LabelValue(Nutrient.SALT, 0.1, LabelUnit.G, HUNDRED_G, SURE),
            ),
            read(text).values,
        )
    }

    @Test
    fun `an unknown divided column never displaces the hundred grams`() {
        val food = read("Per 100g | mixed portion\nProtein (g) 5.2 | 3.4")
        assertEquals(
            listOf(
                LabelValue(Nutrient.PROTEIN, 5.2, LabelUnit.G, HUNDRED_G, CHECK),
                LabelValue(Nutrient.PROTEIN, 3.4, LabelUnit.G, null, CHECK, position = 1),
            ),
            food.values,
        )
    }

    @Test
    fun `unknown headings keep printed positions and drop only empty cells and percentages`() {
        val random = Random(2702)
        repeat(2500) {
            val heading = List(3) { "basis" + random.nextInt(1000) }.joinToString(" | ")
            val first = random.nextInt(1, 100)
            val last = random.nextInt(1, 100)
            val cells = listOf("$first.2", "$last.7", "-", "96.5%").shuffled(random)
            val separator = if (random.nextBoolean()) " | " else " "
            val text = heading + "\nProtein (gm) " + cells.joinToString(separator)
            val expected =
                cells.mapIndexedNotNull { index, cell ->
                    if (cell == "-" || cell.endsWith('%')) return@mapIndexedNotNull null
                    LabelValue(Nutrient.PROTEIN, cell.toDouble(), LabelUnit.G, null, CHECK, position = index)
                }
            assertEquals(text, expected, read(text).values)
        }
    }

    @Test
    fun `a daily value needs a serving size and yields to an explicit basis`() {
        val row = "% Daily Value*\nProtein 4.3 g 7%"
        assertEquals(LabelValue(Nutrient.PROTEIN, 4.3, LabelUnit.G, null, CHECK), read(row).values.single())
        val food = read("Serving size 30g\nPer 100g\n% Daily Value*\nProtein 4.3g")
        assertEquals(LabelValue(Nutrient.PROTEIN, 4.3, LabelUnit.G, HUNDRED_G, SURE), food.values.single())
    }

    @Test
    fun `other single containers are packs`() {
        for (name in listOf("can", "bottle", "pouch")) {
            val value = read("Per $name\nProtein 2.3 gms").values.single()
            assertEquals(LabelValue(Nutrient.PROTEIN, 2.3, LabelUnit.G, SERVING, CHECK, perPack = true), value)
        }
    }

    @Test
    fun `a contradiction affects only its column`() {
        val food = read("Per 100g Per serve\nTotal Sugars (g) 7.2 2.1\nAdded Sugars (g) 7.2 2.2")
        assertEquals(listOf(SURE, SURE, CHECK, CHECK), food.values.map { it.confidence })
        assertEquals(listOf(0, 0, 1, 1), food.values.map { it.position })
    }

    @Test
    fun `a part with no heading can flag only the total in its position`() {
        val food = read("Serving size 30 g\nPer 100g Per serve\nTotal Sugars (g) 7.2 2.1\nAdded Sugars (g) 8.4")
        assertEquals(
            listOf(
                LabelValue(Nutrient.TOTAL_SUGAR, 7.2, LabelUnit.G, HUNDRED_G, CHECK),
                LabelValue(Nutrient.TOTAL_SUGAR, 2.1, LabelUnit.G, SERVING, SURE, position = 1),
                LabelValue(Nutrient.ADDED_SUGAR, 8.4, LabelUnit.G, null, CHECK),
            ),
            food.values,
        )
    }

    private fun sure(text: String) =
        read(text).values.filter { it.confidence == SURE }.map { "${it.nutrient} ${it.value}" }

    @Test
    fun `two columns that agree stay sure, also with rounding`() {
        assertEquals(
            listOf(
                "PROTEIN 7.2",
                "TOTAL_SUGAR 24.6",
                "TRANS_FAT 0.1",
                "PROTEIN 2.2",
                "TOTAL_SUGAR 7.4",
                "TRANS_FAT 0.0",
            ),
            sure(
                """
                Serving size: 30 g
                Per 100 g   Per serving
                Protein (g) 7.2 2.2
                Total Sugars (g) 24.6 7.4
                Trans fat (g) 0.1 0.0
                """,
            ),
        )
    }

    @Test
    fun `two columns that disagree are asked about`() {
        for (row in listOf("4.6 12.3", "24.6 2.3", "2.6 12.3", "0.0 12.3", "24.6 0.0")) {
            val text = "Serving size: 50 g\nPer 100 g   Per serving\nProtein (g) 7.2 3.6\nTotal Sugars (g) $row"
            assertEquals(row, listOf("PROTEIN 7.2", "PROTEIN 3.6"), sure(text))
        }
    }

    @Test
    fun `without the serving size the rows are compared with each other`() {
        val right = "Per 100 g   Per serving\nProtein (g) 7.2 3.6\nTotal Sugars (g) 24.6 12.3"
        assertEquals(4, sure(right).size)
        assertEquals(emptyList<String>(), sure(right.replace("24.6", "4.6")))
        // One row alone has nothing that it could agree with.
        assertEquals(emptyList<String>(), sure("Per 100 g   Per serving\nTotal Sugars (g) 4.6 12.3"))
    }

    @Test
    fun `a serving size that no column agrees with is not sure`() {
        val text = "Serving size: 2.5 g\nPer 100 g   Per serving\nProtein (g) 7.2 0.9\nTotal Sugars (g) 24.6 3.1"
        assertEquals(emptyList<String>(), sure(text))
        assertEquals(CHECK, read(text).serving?.confidence)
        assertEquals(SURE, read(text.replace("2.5", "12.5")).serving?.confidence)
        assertEquals(4, sure(text.replace("2.5", "12.5")).size)
    }
}
