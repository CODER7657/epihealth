package io.github.coder7657.epihealth.core

import io.github.coder7657.epihealth.core.Confidence.CHECK
import io.github.coder7657.epihealth.core.Confidence.SURE
import io.github.coder7657.epihealth.core.LabelUnit.G
import io.github.coder7657.epihealth.core.LabelUnit.KCAL
import io.github.coder7657.epihealth.core.LabelUnit.MG
import io.github.coder7657.epihealth.core.Nutrient.ADDED_SUGAR
import io.github.coder7657.epihealth.core.Nutrient.CARBOHYDRATE
import io.github.coder7657.epihealth.core.Nutrient.ENERGY
import io.github.coder7657.epihealth.core.Nutrient.PROTEIN
import io.github.coder7657.epihealth.core.Nutrient.SALT
import io.github.coder7657.epihealth.core.Nutrient.SATURATED_FAT
import io.github.coder7657.epihealth.core.Nutrient.SODIUM
import io.github.coder7657.epihealth.core.Nutrient.TOTAL_FAT
import io.github.coder7657.epihealth.core.Nutrient.TOTAL_SUGAR
import io.github.coder7657.epihealth.core.Nutrient.TRANS_FAT
import io.github.coder7657.epihealth.core.Per.HUNDRED_G
import io.github.coder7657.epihealth.core.Per.HUNDRED_ML
import io.github.coder7657.epihealth.core.Per.SERVING
import org.junit.Assert.assertEquals
import org.junit.Test

/** Made-up numbers in the layouts that packs use. Compare the entire label, including any extra rows. */
class LabelLayoutsTest {
    private fun check(
        text: String,
        vararg values: LabelValue,
        serving: LabelSize? = null,
        pack: LabelSize? = null,
        ingredients: List<String> = emptyList(),
        additives: List<String> = emptyList(),
    ) {
        val expected = ReadLabel(values.toList(), serving, pack, ingredients, additives)
        assertEquals(expected, LabelReader.read(text.trimIndent()))
    }

    @Test
    fun `cola`() {
        check(
            """
            NUTRITIONAL INFORMATION (Approx.) Per 100 ml
            Energy 44 kcal
            Carbohydrate 10.9 g
            Total Sugars 10.9 g
            Added Sugars 10.6 g
            Protein 0 g
            Total Fat 0 g
            Sodium 8.5 mg
            """,
            LabelValue(ENERGY, 44.0, KCAL, HUNDRED_ML, CHECK),
            LabelValue(CARBOHYDRATE, 10.9, G, HUNDRED_ML, SURE),
            LabelValue(TOTAL_SUGAR, 10.9, G, HUNDRED_ML, CHECK),
            LabelValue(ADDED_SUGAR, 10.6, G, HUNDRED_ML, CHECK),
            LabelValue(PROTEIN, 0.0, G, HUNDRED_ML, SURE),
            LabelValue(TOTAL_FAT, 0.0, G, HUNDRED_ML, SURE),
            LabelValue(SODIUM, 8.5, MG, HUNDRED_ML, SURE),
        )
    }

    @Test
    fun `units in brackets two columns`() {
        check(
            """
            Nutrients | Per 100 g | Per Serving
            Energy (kcal) | 536.5 | 160.9
            Protein (g) | 6.9 | 2.1
            Carbohydrate (g) | 53.4 | 16.0
            of which Total Sugars (g) | 2.4 | 0.7
            Total Fat (g) | 32.8 | 9.8
            Saturated Fat (g) | 14.2 | 4.3
            Trans Fat (g) | 0.1 | 0.0
            Sodium (mg) | 632.5 | 189.8
            """,
            LabelValue(ENERGY, 536.5, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 6.9, G, HUNDRED_G, SURE),
            LabelValue(CARBOHYDRATE, 53.4, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 2.4, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_FAT, 32.8, G, HUNDRED_G, SURE),
            LabelValue(SATURATED_FAT, 14.2, G, HUNDRED_G, SURE),
            LabelValue(TRANS_FAT, 0.1, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 632.5, MG, HUNDRED_G, SURE),
            LabelValue(ENERGY, 160.9, KCAL, SERVING, SURE, position = 1),
            LabelValue(PROTEIN, 2.1, G, SERVING, SURE, position = 1),
            LabelValue(CARBOHYDRATE, 16.0, G, SERVING, SURE, position = 1),
            LabelValue(TOTAL_SUGAR, 0.7, G, SERVING, SURE, position = 1),
            LabelValue(TOTAL_FAT, 9.8, G, SERVING, SURE, position = 1),
            LabelValue(SATURATED_FAT, 4.3, G, SERVING, SURE, position = 1),
            LabelValue(TRANS_FAT, 0.0, G, SERVING, SURE, position = 1),
            LabelValue(SODIUM, 189.8, MG, SERVING, SURE, position = 1),
        )
    }

    @Test
    fun `of which`() {
        check(
            """
            Per 100 g
            Energy 480 kcal
            Carbohydrates 68.2 g
            - of which sugars 25.5 g
            Fat 19.5 g
            of which saturates 9.1 g
            """,
            LabelValue(ENERGY, 480.0, KCAL, HUNDRED_G, CHECK),
            LabelValue(CARBOHYDRATE, 68.2, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 25.5, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 19.5, G, HUNDRED_G, SURE),
            LabelValue(SATURATED_FAT, 9.1, G, HUNDRED_G, SURE),
        )
    }

    @Test
    fun `comma names`() {
        check(
            """
            Nutrition Facts Per 100 g
            Energy, kcal 389.5
            Protein, g 9.4
            Total Sugars, g 22.5
            Sodium, mg 301.5
            """,
            LabelValue(ENERGY, 389.5, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 9.4, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 22.5, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 301.5, MG, HUNDRED_G, SURE),
        )
    }

    @Test
    fun `accent and bullet`() {
        check(
            """
            Nestlé
            Per 100 g
            Energy (kcal) 402.5
            • Protein (g) 8.2
            – Sodium (mg) 98.5
            Total Sugars (g) 56.4
            """,
            LabelValue(ENERGY, 402.5, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 8.2, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 98.5, MG, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 56.4, G, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `percent rda`() {
        check(
            """
            Per 100g  Per Serve  %RDA per serve
            Energy (kcal) 445.5 133.7 6.7%
            Total Fat (g) 14.8 4.4 6.6%
            Sodium (mg) 410.5 123.2 6.2%
            """,
            LabelValue(ENERGY, 445.5, KCAL, HUNDRED_G, SURE),
            LabelValue(TOTAL_FAT, 14.8, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 410.5, MG, HUNDRED_G, SURE),
            LabelValue(ENERGY, 133.7, KCAL, SERVING, SURE, position = 1),
            LabelValue(TOTAL_FAT, 4.4, G, SERVING, SURE, position = 1),
            LabelValue(SODIUM, 123.2, MG, SERVING, SURE, position = 1),
        )
    }

    @Test
    fun `star and slash`() {
        check(
            """
            Nutritional Information*
            Serving Size: 30 g
            Amount per 100g
            Energy 1841.5 kJ / 440.1 kcal
            Protein 7.5g
            Total Sugars 20.5g
            """,
            LabelValue(ENERGY, 440.1, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 7.5, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 20.5, G, HUNDRED_G, CHECK),
            serving = LabelSize(30.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `less than`() {
        check(
            """
            Per 100 ml
            Protein <0.5 g
            Total Sugars 11.2 g
            Trans Fat Nil
            Saturated Fat 0 g
            """,
            LabelValue(PROTEIN, 0.5, G, HUNDRED_ML, CHECK, isBelow = true),
            LabelValue(TOTAL_SUGAR, 11.2, G, HUNDRED_ML, CHECK),
            LabelValue(TRANS_FAT, 0.0, G, HUNDRED_ML, CHECK),
            LabelValue(SATURATED_FAT, 0.0, G, HUNDRED_ML, SURE),
        )
    }

    @Test
    fun `approx row`() {
        check(
            """
            NUTRITIONAL INFORMATION
            Approximate values per 100 g
            Energy : 520.5 Kcal
            Protein : 6.5 g
            Sugar : 1.5 g
            Sodium : 0.8 g
            """,
            LabelValue(ENERGY, 520.5, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 6.5, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 1.5, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 0.8, G, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `ocr letters`() {
        check(
            """
            Per 100 ml
            Total Sugars 1O.6 g
            Sodium l2 mg
            Protein O g
            Energy 4 4 kcal
            """,
            LabelValue(TOTAL_SUGAR, 10.6, G, HUNDRED_ML, CHECK),
            LabelValue(SODIUM, 12.0, MG, HUNDRED_ML, CHECK),
            LabelValue(PROTEIN, 0.0, G, HUNDRED_ML, CHECK),
            LabelValue(ENERGY, 44.0, KCAL, HUNDRED_ML, CHECK),
        )
    }

    @Test
    fun `names only then numbers`() {
        check(
            """
            Energy
            Protein
            Total Sugars
            Per 100 g
            420.5 kcal
            6.5 g
            22.5 g
            """,
        )
    }

    @Test
    fun `ingredients`() {
        check(
            """
            INGREDIENTS: Carbonated Water, Sugar, Acidity Regulator (338), Caffeine.
            CONTAINS PERMITTED NATURAL COLOUR (150d) AND ADDED FLAVOURS
            NET QTY. 250 ml
            """,
            pack = LabelSize(250.0, Measure.ML, CHECK),
            ingredients = listOf("Carbonated Water", "Sugar", "Acidity Regulator (338)", "Caffeine."),
            additives = listOf("338", "150d"),
        )
    }

    @Test
    fun `ingredients 2`() {
        check(
            "Ingredients: Refined wheat flour (Maida) (62.5%), Edible vegetable oil (Palm), Sugar, " +
                "Raising agents [INS 500(ii), INS 503(ii)], Emulsifier (E 322 (i)), Dough conditioner (INS 223)" +
                "\nAllergen: wheat",
            ingredients =
                listOf(
                    "Refined wheat flour (Maida) (62.5%)",
                    "Edible vegetable oil (Palm)",
                    "Sugar",
                    "Raising agents [INS 500(ii), INS 503(ii)]",
                    "Emulsifier (E 322 (i))",
                    "Dough conditioner (INS 223)",
                ),
            additives = listOf("INS 500(ii)", "INS 503(ii)", "E 322 (i)", "INS 223"),
        )
    }

    @Test
    fun `biscuits with a unit column`() {
        check(
            """
            Nutritional Information (Approx.)
            Nutrient | Unit | Per 100 g | Per Serving (30 g)
            Energy | kcal | 462 | 138.6
            Total Fat | g | 18.5 | 5.55
            Sugar | g | 20 | 6
            """,
            LabelValue(ENERGY, 462.0, KCAL, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 18.5, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 20.0, G, HUNDRED_G, CHECK),
            LabelValue(ENERGY, 138.6, KCAL, SERVING, SURE, position = 1),
            LabelValue(TOTAL_FAT, 5.55, G, SERVING, SURE, position = 1),
            LabelValue(TOTAL_SUGAR, 6.0, G, SERVING, CHECK, position = 1),
            serving = LabelSize(30.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `noodles with fatty acids`() {
        check(
            """
            Nutritional Information
            (Approx.)
            Amount per 100g*
            Carbohydrate, by difference, g 60.1
            * Saturated fatty acids, g 6.5
            Trans fatty acids, g < 0.1
            Dietary sodium, mg 820
            """,
            LabelValue(CARBOHYDRATE, 60.1, G, HUNDRED_G, SURE),
            LabelValue(SATURATED_FAT, 6.5, G, HUNDRED_G, SURE),
            LabelValue(TRANS_FAT, 0.1, G, HUNDRED_G, CHECK, isBelow = true),
            LabelValue(SODIUM, 820.0, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `chips with a daily allowance`() {
        check(
            """
            Per Serve % RDA Per Serve
            Energy (kcal) 151 7.5%
            Total Fat (g) 9.1 14%
            Sodium (mg) 135 6.7%
            """,
            LabelValue(ENERGY, 151.0, KCAL, SERVING, CHECK),
            LabelValue(TOTAL_FAT, 9.1, G, SERVING, SURE),
            LabelValue(SODIUM, 135.0, MG, SERVING, CHECK),
        )
    }

    @Test
    fun `juice with a serving in ml`() {
        check(
            """
            Approximate values
            Per serving (200 ml)
            Energy 360 kJ / 86 kcal
            Sugars 18.5g
            Added Sugar Nil
            """,
            LabelValue(ENERGY, 86.0, KCAL, SERVING, CHECK),
            LabelValue(TOTAL_SUGAR, 18.5, G, SERVING, CHECK),
            LabelValue(ADDED_SUGAR, 0.0, G, SERVING, CHECK),
            serving = LabelSize(200.0, Measure.ML, CHECK),
        )
    }

    @Test
    fun `milk with a brand between rows`() {
        check(
            """
            Amount per 100 ml
            Protein: 3.2g
            Nestlé
            • Total Fat: 3.5g
            – Saturates 2.1 g
            * Total Sugars 4.8 g
            """,
            LabelValue(PROTEIN, 3.2, G, HUNDRED_ML, SURE),
            LabelValue(TOTAL_FAT, 3.5, G, HUNDRED_ML, SURE),
            LabelValue(SATURATED_FAT, 2.1, G, HUNDRED_ML, SURE),
            LabelValue(TOTAL_SUGAR, 4.8, G, HUNDRED_ML, CHECK),
        )
    }

    @Test
    fun `chocolate with US nutrition facts`() {
        check(
            """
            Nutrition Facts
            Serving size 28g
            Amount per serving
            Calories 160
            Total Fat 9g 12%
            Saturated Fat 5g 25%
            Sodium 15mg 1%
            Total Carbohydrate 17g 6%
            Total Sugars 14g
            Includes 12g Added Sugars 24%
            Protein 2g
            """,
            LabelValue(ENERGY, 160.0, KCAL, SERVING, CHECK),
            LabelValue(TOTAL_FAT, 9.0, G, SERVING, SURE),
            LabelValue(SATURATED_FAT, 5.0, G, SERVING, SURE),
            LabelValue(SODIUM, 15.0, MG, SERVING, CHECK),
            LabelValue(CARBOHYDRATE, 17.0, G, SERVING, CHECK),
            LabelValue(TOTAL_SUGAR, 14.0, G, SERVING, CHECK),
            LabelValue(ADDED_SUGAR, 12.0, G, SERVING, CHECK),
            LabelValue(PROTEIN, 2.0, G, SERVING, SURE),
            serving = LabelSize(28.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `curd with damaged digits`() {
        check(
            """
            Per 100 g
            Energy 6B kcal
            Protein 3.S g
            Total fat l.5g
            Sodium 4O mg
            """,
            LabelValue(ENERGY, 68.0, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 3.5, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 1.5, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 40.0, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `soup with salt and sodium`() {
        check(
            """
            Nutrition Information* Per Serve
            Salt 1.2g
            Dietary Sodium 0.48g
            Protein 2.1g
            """,
            LabelValue(SALT, 1.2, G, SERVING, SURE),
            LabelValue(SODIUM, 0.48, G, SERVING, CHECK),
            LabelValue(PROTEIN, 2.1, G, SERVING, SURE),
        )
    }

    @Test
    fun `cereal with the serving first`() {
        check(
            """
            Per Serving | Per 100g
            Protein (g) | 2.5 | 5
            Total Sugars (g) | <0.5 | 0.9
            Trans fat (g) | Nil | Nil
            """,
            LabelValue(PROTEIN, 2.5, G, SERVING, SURE),
            LabelValue(TOTAL_SUGAR, 0.5, G, SERVING, CHECK, isBelow = true),
            LabelValue(TRANS_FAT, 0.0, G, SERVING, CHECK),
            LabelValue(PROTEIN, 5.0, G, HUNDRED_G, SURE, position = 1),
            LabelValue(TOTAL_SUGAR, 0.9, G, HUNDRED_G, SURE, position = 1),
            LabelValue(TRANS_FAT, 0.0, G, HUNDRED_G, CHECK, position = 1),
        )
    }

    @Test
    fun `buttermilk with two headings on separate lines`() {
        check(
            """
            Nutritional Information
            Per 100 ml
            Per Serve
            Energy, kcal 28 56
            Sodium, mg 80.5 161
            """,
            LabelValue(ENERGY, 28.0, KCAL, HUNDRED_ML, CHECK),
            LabelValue(SODIUM, 80.5, MG, HUNDRED_ML, SURE),
            LabelValue(ENERGY, 56.0, KCAL, SERVING, CHECK, position = 1),
            LabelValue(SODIUM, 161.0, MG, SERVING, CHECK, position = 1),
        )
    }

    @Test
    fun `bread with indented sugars`() {
        check(
            """
            Per 100g
            Carbohydrate 48.5g
            - of which Total Sugars 4.2g
            - of which Added Sugars 2.1g
            Salt 0,9g
            """,
            LabelValue(CARBOHYDRATE, 48.5, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 4.2, G, HUNDRED_G, CHECK),
            LabelValue(ADDED_SUGAR, 2.1, G, HUNDRED_G, CHECK),
            LabelValue(SALT, 0.9, G, HUNDRED_G, SURE),
        )
    }

    @Test
    fun `peanut butter with wrapped values`() {
        check(
            """
            Net wt. 350g
            Amount per
            100 g
            Protein (g)
            25.5
            Total Fat (g)
            49.1
            Saturated Fat 8g
            """,
            LabelValue(PROTEIN, 25.5, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_FAT, 49.1, G, HUNDRED_G, SURE),
            LabelValue(SATURATED_FAT, 8.0, G, HUNDRED_G, SURE),
            pack = LabelSize(350.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `typical values on a drink`() {
        check(
            """
            Nutrition Information Typical Values Per 100ml
            Energy: 58.4kcal
            Carbohydrate: 14.3g
            of which Total Sugars: 13.7g
            Added Sugar: 11.2g
            Fat: 0g
            Sodium: 14.5mg
            """,
            LabelValue(ENERGY, 58.4, KCAL, HUNDRED_ML, CHECK),
            LabelValue(CARBOHYDRATE, 14.3, G, HUNDRED_ML, CHECK),
            LabelValue(TOTAL_SUGAR, 13.7, G, HUNDRED_ML, CHECK),
            LabelValue(ADDED_SUGAR, 11.2, G, HUNDRED_ML, CHECK),
            LabelValue(TOTAL_FAT, 0.0, G, HUNDRED_ML, CHECK),
            LabelValue(SODIUM, 14.5, MG, HUNDRED_ML, CHECK),
        )
    }

    @Test
    fun `the serving weight comes before serve`() {
        check(
            """
            Nutritional Facts | 100g | 30g serve
            Energy | 556 kcal | 167 kcal
            Protein | 12.3 g | 3.7 g
            Saturated Fat | 11.9 g | 3.6 g
            Sodium | 812 mg | 244 mg
            """,
            LabelValue(ENERGY, 556.0, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 12.3, G, HUNDRED_G, CHECK),
            LabelValue(SATURATED_FAT, 11.9, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 812.0, MG, HUNDRED_G, CHECK),
            LabelValue(ENERGY, 167.0, KCAL, SERVING, CHECK, position = 1),
            LabelValue(PROTEIN, 3.7, G, SERVING, CHECK, position = 1),
            LabelValue(SATURATED_FAT, 3.6, G, SERVING, CHECK, position = 1),
            LabelValue(SODIUM, 244.0, MG, SERVING, CHECK, position = 1),
            serving = LabelSize(30.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `a batch number shares a line with the heading`() {
        check(
            """
            MRP Rs 20.00 incl. of all taxes
            Batch No. 1234 Per 100 g
            Energy 301.5 kcal
            fssai Lic. No. 10012345678901
            Protein 5.5 g
            """,
            LabelValue(ENERGY, 301.5, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 5.5, G, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `only protein lacks a percentage`() {
        check(
            """
            Per 100 g   Per Serve (25 g)   % RDA*
            PROTEIN (g)  7.1  1.8
            ADDED SUGARS (g)  20.4  5.1  10.2
            """,
            LabelValue(PROTEIN, 7.1, G, HUNDRED_G, CHECK),
            LabelValue(ADDED_SUGAR, 20.4, G, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 1.8, G, SERVING, CHECK, position = 1),
            LabelValue(ADDED_SUGAR, 5.1, G, SERVING, SURE, position = 1),
            serving = LabelSize(25.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `average values for a hundred grams`() {
        check(
            """
            NUTRITION FACTS* (Average) for 100 g product
            Energy 389 kcal
            Protein 9.8 g
            Carbohydrates 77.4 g
            Sugars 8.1 g
            Fat 3.9 g
            Sodium 512.5 mg
            """,
            LabelValue(ENERGY, 389.0, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 9.8, G, HUNDRED_G, CHECK),
            LabelValue(CARBOHYDRATE, 77.4, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_SUGAR, 8.1, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 3.9, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 512.5, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `each hundred millilitres`() {
        check(
            """
            Each 100 ml contains approximately
            Energy ... 42.6 kcal
            Total Carbohydrate ... 10.6 g
            Added Sugars ... 10.6 g
            Sodium ... 4.2 mg
            """,
            LabelValue(ENERGY, 42.6, KCAL, HUNDRED_ML, CHECK),
            LabelValue(CARBOHYDRATE, 10.6, G, HUNDRED_ML, CHECK),
            LabelValue(ADDED_SUGAR, 10.6, G, HUNDRED_ML, CHECK),
            LabelValue(SODIUM, 4.2, MG, HUNDRED_ML, CHECK),
        )
    }

    @Test
    fun `unit column and an unbracketed serve weight`() {
        check(
            """
            Nutrients Unit Per 100 g Per Serve 40 g
            Energy kcal 378.5 151.4
            Protein g 11.6 4.6
            Total Fat g 6.4 2.6
            Sodium mg 5.5 2.2
            """,
            LabelValue(ENERGY, 378.5, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 11.6, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_FAT, 6.4, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 5.5, MG, HUNDRED_G, SURE),
            LabelValue(ENERGY, 151.4, KCAL, SERVING, SURE, position = 1),
            LabelValue(PROTEIN, 4.6, G, SERVING, SURE, position = 1),
            LabelValue(TOTAL_FAT, 2.6, G, SERVING, SURE, position = 1),
            LabelValue(SODIUM, 2.2, MG, SERVING, SURE, position = 1),
            serving = LabelSize(40.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `servings per pack before the heading`() {
        check(
            """
            Serving size 20 g, Servings per pack 5
            Amount per serving
            Calories 104.5
            Total Fat 5.6 g
            Saturated Fat 2.7 g
            Total Sugars 7.4 g
            Includes 6.9 g Added Sugars
            """,
            LabelValue(ENERGY, 104.5, KCAL, SERVING, CHECK),
            LabelValue(TOTAL_FAT, 5.6, G, SERVING, SURE),
            LabelValue(SATURATED_FAT, 2.7, G, SERVING, SURE),
            LabelValue(TOTAL_SUGAR, 7.4, G, SERVING, CHECK),
            LabelValue(ADDED_SUGAR, 6.9, G, SERVING, CHECK),
            serving = LabelSize(20.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `plural fats per hundred gram serving`() {
        check(
            """
            Nutritional Value (per 100g serving)
            Calories (kcal) 512.5
            Total Fats (g) 28.7
            -Saturated Fatty Acids (g) 13.1
            -Trans Fatty Acids (g) 0
            Cholesterol (mg) 0
            Sodium (mg) 745.2
            """,
            LabelValue(ENERGY, 512.5, KCAL, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 28.7, G, HUNDRED_G, CHECK),
            LabelValue(SATURATED_FAT, 13.1, G, HUNDRED_G, CHECK),
            LabelValue(TRANS_FAT, 0.0, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 745.2, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `a whole pack beside a hundred grams`() {
        check(
            """
            PER 100G | PER 70G PACK
            ENERGY(KCAL) 455.2 | 318.6
            TOTAL FAT(G) 18.4 | 12.9
            SODIUM(MG) 1180.5 | 826.4
            """,
            LabelValue(ENERGY, 455.2, KCAL, HUNDRED_G, SURE),
            LabelValue(TOTAL_FAT, 18.4, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 1180.5, MG, HUNDRED_G, SURE),
            LabelValue(ENERGY, 318.6, KCAL, SERVING, CHECK, perPack = true, position = 1),
            LabelValue(TOTAL_FAT, 12.9, G, SERVING, CHECK, perPack = true, position = 1),
            LabelValue(SODIUM, 826.4, MG, SERVING, CHECK, perPack = true, position = 1),
            pack = LabelSize(70.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `energy value in two units`() {
        check(
            """
            Typical nutritional composition /100 ml:
            Energy value 268.3 kJ (64.1 kcal)
            Fat 3.5 g
            of which saturates 2.3 g
            Carbohydrate 4.7 g
            of which sugars 4.7 g
            Protein 3.3 g
            Salt 0.11 g
            """,
            LabelValue(ENERGY, 64.1, KCAL, HUNDRED_ML, CHECK),
            LabelValue(TOTAL_FAT, 3.5, G, HUNDRED_ML, CHECK),
            LabelValue(SATURATED_FAT, 2.3, G, HUNDRED_ML, CHECK),
            LabelValue(CARBOHYDRATE, 4.7, G, HUNDRED_ML, CHECK),
            LabelValue(TOTAL_SUGAR, 4.7, G, HUNDRED_ML, CHECK),
            LabelValue(PROTEIN, 3.3, G, HUNDRED_ML, CHECK),
            LabelValue(SALT, 0.11, G, HUNDRED_ML, CHECK),
        )
    }

    @Test
    fun `misread names and heading`() {
        check(
            """
            Nutritional lnformation Per lOO g
            Energy (kcaI) 498.6
            Proteln (g) 6.2
            Total Sugars (g) 35.4
            TotaI Fat (g) 23.8
            """,
            LabelValue(ENERGY, 498.6, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 6.2, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_SUGAR, 35.4, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 23.8, G, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `a table in a single sentence`() {
        check(
            """
            Best before 6 months. Store in a cool dry place.
            Per 100 g approx.: Energy 402.4 kcal, Protein 8.1 g, Total Sugars 1.6 g, Total Fat 2.2 g, Sodium 690.5 mg
            """,
            LabelValue(ENERGY, 402.4, KCAL, HUNDRED_G, SURE),
            LabelValue(PROTEIN, 8.1, G, HUNDRED_G, SURE),
            LabelValue(TOTAL_SUGAR, 1.6, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 2.2, G, HUNDRED_G, SURE),
            LabelValue(SODIUM, 690.5, MG, HUNDRED_G, SURE),
        )
    }

    @Test
    fun `each amount on the next line`() {
        check(
            """
            Nutrition per 100 g
            Energy
            366.7 kcal
            Total Sugars
            2.8 g
            Added Sugars
            0 g
            Sodium
            1.9 mg
            """,
            LabelValue(ENERGY, 366.7, KCAL, HUNDRED_G, CHECK),
            LabelValue(TOTAL_SUGAR, 2.8, G, HUNDRED_G, CHECK),
            LabelValue(ADDED_SUGAR, 0.0, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 1.9, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `grams in a parenthesized heading`() {
        check(
            """
            Nutritional Information (Per 100 g)
            Energy (kcal) : 344.2
            Protein (g) : 22.4
            Carbohydrate (g) : 59.8
              Total Sugars (g) : 2.7
              Added Sugars (g) : 0.0
            Dietary Fibre (g) : 11.4
            Total Fat (g) : 1.6
            Sodium (mg) : 16.3
            """,
            LabelValue(ENERGY, 344.2, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 22.4, G, HUNDRED_G, CHECK),
            LabelValue(CARBOHYDRATE, 59.8, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_SUGAR, 2.7, G, HUNDRED_G, CHECK),
            LabelValue(ADDED_SUGAR, 0.0, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 1.6, G, HUNDRED_G, CHECK),
            LabelValue(SODIUM, 16.3, MG, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `a dash between the serve and the hundred millilitres`() {
        check(
            """
            NUTRIENT INFORMATION
            Serves per pack: 4 | Serve size: 62.5 ml
            Per serve %RDA per serve Per 100 ml
            Energy (kcal) 128.4 6.4 205.4
            Total Sugars (g) 13.2 - 21.1
            Total Fat (g) 7.1 10.6 11.4
            Saturated Fat (g) 4.6 20.9 7.4
            """,
            LabelValue(ENERGY, 128.4, KCAL, SERVING, SURE),
            LabelValue(TOTAL_SUGAR, 13.2, G, SERVING, SURE),
            LabelValue(TOTAL_FAT, 7.1, G, SERVING, SURE),
            LabelValue(SATURATED_FAT, 4.6, G, SERVING, SURE),
            LabelValue(ENERGY, 205.4, KCAL, HUNDRED_ML, SURE, position = 2),
            LabelValue(TOTAL_SUGAR, 21.1, G, HUNDRED_ML, SURE, position = 2),
            LabelValue(TOTAL_FAT, 11.4, G, HUNDRED_ML, SURE, position = 2),
            LabelValue(SATURATED_FAT, 7.4, G, HUNDRED_ML, SURE, position = 2),
            serving = LabelSize(62.5, Measure.ML, SURE),
        )
    }

    @Test
    fun `numbered amounts in grams`() {
        check(
            """
            Per 100 g of product contains:
            1. Energy - 531.8 Kcal
            2. Protein - 7.3 gm
            3. Carbohydrate - 52.9 gm
            4. Sugar - 3.4 gm
            5. Fat - 32.2 gms
            """,
            LabelValue(ENERGY, 531.8, KCAL, HUNDRED_G, CHECK),
            LabelValue(PROTEIN, 7.3, G, HUNDRED_G, CHECK),
            LabelValue(CARBOHYDRATE, 52.9, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_SUGAR, 3.4, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 32.2, G, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `one can next to a hundred millilitres`() {
        check(
            """
            Nutritional Info.
            Serving Size 330 ml (1 can)
            Per 100ml Per can
            Energy 41.3 kcal 136.3 kcal
            Carbohydrate 10.3 g 34.0 g
            Total Sugars 10.3 g 34.0 g
            Sodium 11.2 mg 37.0 mg
            """,
            LabelValue(ENERGY, 41.3, KCAL, HUNDRED_ML, SURE),
            LabelValue(CARBOHYDRATE, 10.3, G, HUNDRED_ML, SURE),
            LabelValue(TOTAL_SUGAR, 10.3, G, HUNDRED_ML, SURE),
            LabelValue(SODIUM, 11.2, MG, HUNDRED_ML, SURE),
            LabelValue(ENERGY, 136.3, KCAL, SERVING, CHECK, perPack = true, position = 1),
            LabelValue(CARBOHYDRATE, 34.0, G, SERVING, CHECK, perPack = true, position = 1),
            LabelValue(TOTAL_SUGAR, 34.0, G, SERVING, CHECK, perPack = true, position = 1),
            LabelValue(SODIUM, 37.0, MG, SERVING, CHECK, perPack = true, position = 1),
            serving = LabelSize(330.0, Measure.ML, CHECK),
        )
    }

    @Test
    fun `daily values with a serving size`() {
        check(
            """
            NUTRITION FACTS
            Serving Size 28 g
            % Daily Value*
            Calories 158.5
            Total Fat 9.8 g 13%
            Saturated Fat 1.4 g 7%
            Trans Fat 0 g
            Sodium 167.5 mg 7%
            Total Carbohydrate 15.2 g 6%
            Protein 2.1 g
            """,
            LabelValue(ENERGY, 158.5, KCAL, SERVING, CHECK),
            LabelValue(TOTAL_FAT, 9.8, G, SERVING, CHECK),
            LabelValue(SATURATED_FAT, 1.4, G, SERVING, CHECK),
            LabelValue(TRANS_FAT, 0.0, G, SERVING, CHECK),
            LabelValue(SODIUM, 167.5, MG, SERVING, CHECK),
            LabelValue(CARBOHYDRATE, 15.2, G, SERVING, CHECK),
            LabelValue(PROTEIN, 2.1, G, SERVING, CHECK),
            serving = LabelSize(28.0, Measure.G, CHECK),
        )
    }

    @Test
    fun `fatty acids on one line`() {
        check(
            """
            Composition per 100 gm (approx)
            Moisture 4.1 g
            Total Ash 2.9 g
            Protein 14.6 g
            Total Fat 26.7 g
            of which: Saturated Fatty Acids 8.8 g; Trans Fatty Acids 0.1 g
            Energy 498.7 Kcal / 2086.6 KJ
            """,
            LabelValue(PROTEIN, 14.6, G, HUNDRED_G, CHECK),
            LabelValue(TOTAL_FAT, 26.7, G, HUNDRED_G, CHECK),
            LabelValue(SATURATED_FAT, 8.8, G, HUNDRED_G, CHECK),
            LabelValue(TRANS_FAT, 0.1, G, HUNDRED_G, CHECK),
            LabelValue(ENERGY, 498.7, KCAL, HUNDRED_G, CHECK),
        )
    }

    @Test
    fun `horizontal names without paired amounts`() {
        check(
            """
            per 100 g
            Energy (kcal)|Protein (g)|Fat (g)
            401.2|10.4|5.3
            """,
        )
    }

    @Test
    fun `damaged heading and nutrient names`() {
        check(
            """
            Nutritional lnfo Per 1OO ml
            Energy (kcal) 5B.2
            Total Sugors (g) 13.9
            Sodlum (mg) 9.7
            Carbohydrale (g) 14.1
            """,
            LabelValue(ENERGY, 58.2, KCAL, HUNDRED_ML, CHECK),
            LabelValue(TOTAL_SUGAR, 13.9, G, HUNDRED_ML, CHECK),
            LabelValue(SODIUM, 9.7, MG, HUNDRED_ML, CHECK),
            LabelValue(CARBOHYDRATE, 14.1, G, HUNDRED_ML, CHECK),
        )
    }
}
