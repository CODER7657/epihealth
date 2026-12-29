package io.github.coder7657.epihealth.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Whole label texts with what is really printed on them: recognised texts of made-up photos, and others written by
 * hand. The counts are exact, so that neither a loss nor a gain passes unnoticed.
 */
class LabelTextsTest {
    private class Sample(
        val kind: String,
        val name: String,
        val serving: Double?,
        val pack: Double?,
        val printed: Map<Per, Map<Nutrient, Double>>,
        val text: String,
    )

    private class Count(
        var found: Int = 0,
        var asked: Int = 0,
        var lost: Int = 0,
        var wrong: Int = 0,
    ) {
        override fun toString() = "found $found, asked $asked, lost $lost, wrong $wrong"
    }

    private fun samples(file: String): List<Sample> =
        javaClass
            .getResource("/$file")!!
            .readText()
            .replace("\r", "")
            .split(Regex("(?m)^## "))
            .filter { it.isNotBlank() }
            .map { block ->
                val lines = block.lines()
                val head = lines.first().split(' ')
                val sizes = head.drop(2).associate { it.substringBefore('=') to it.substringAfter('=').toDouble() }
                val truth = lines.drop(1).takeWhile { it.startsWith("= ") }
                val printed =
                    truth.associate { line ->
                        val cells = line.split(' ').drop(1)
                        Per.valueOf(cells.first()) to
                            cells.drop(1).associate {
                                Nutrient.valueOf(it.substringBefore(':')) to it.substringAfter(':').toDouble()
                            }
                    }
                val text = lines.drop(1 + truth.size).joinToString("\n")
                Sample(head[0], head[1], sizes["serving"], sizes["pack"], printed, text)
            }

    private fun same(
        a: Double?,
        b: Double?,
    ) = a != null && b != null && abs(a - b) < 0.006

    /** Every amount that is marked sure has to be the printed one, not only the ones the page shows. */
    private fun wronglySure(sample: Sample): List<String> {
        val read = LabelReader.read(sample.text)
        val values =
            read.values
                .filter { it.confidence == Confidence.SURE }
                .filterNot { same(it.value, sample.printed[it.per]?.get(it.nutrient)) }
                .map { "${sample.name}: ${it.nutrient} ${it.value} ${it.per}" }
        val sizes =
            listOf("serving" to (read.serving to sample.serving), "pack" to (read.pack to sample.pack))
                .filter { (_, size) -> size.first?.confidence == Confidence.SURE }
                .filterNot { (_, size) -> same(size.first?.value, size.second) }
                .map { (name, size) -> "${sample.name}: $name ${size.first?.value}" }
        return values + sizes
    }

    private fun score(
        sample: Sample,
        count: Count,
    ) {
        val filled = LabelReader.read(sample.text).fill()
        val label = filled.label
        val nutrient = if (label.kind == SugarKind.ADDED) Nutrient.ADDED_SUGAR else Nutrient.TOTAL_SUGAR
        val per = if (label.per == Per.PACK) Per.SERVING else label.per
        val columns = if (per == null) sample.printed.values.toList() else listOfNotNull(sample.printed[per])
        val expectsSugar =
            sample.printed.values.any { Nutrient.TOTAL_SUGAR in it || Nutrient.ADDED_SUGAR in it }

        fun field(
            field: LabelField,
            got: String,
            expected: Boolean,
            right: (Double) -> Boolean,
        ) {
            when {
                got.isEmpty() -> if (expected) count.lost++
                !right(got.toDouble()) -> count.wrong++
                field in filled.unsure || (field == LabelField.SUGAR && label.per == null) -> count.asked++
                else -> count.found++
            }
        }
        field(LabelField.SUGAR, label.sugar, expectsSugar) { got -> columns.any { same(got, it[nutrient]) } }
        field(LabelField.PACK, label.pack, sample.pack != null) { same(it, sample.pack) }
        field(LabelField.SERVING, label.serving, sample.serving != null) { same(it, sample.serving) }
    }

    private fun check(
        file: String,
        expected: String,
    ) {
        val all = samples(file)
        assertEquals("marked sure but not printed", "", all.flatMap(::wronglySure).joinToString("\n"))
        val counts = sortedMapOf<String, Count>()
        val total = Count()
        for (sample in all) {
            score(sample, counts.getOrPut(sample.kind) { Count() })
            score(sample, total)
        }
        val table = counts.entries.joinToString("\n") { "${it.key}: ${it.value}" } + "\ntotal: $total"
        assertEquals(expected.trimIndent(), table)
    }

    @Test
    fun `recognised texts of the made-up photos`() =
        check(
            "label-photo-texts.txt",
            """
            blurred: found 0, asked 5, lost 8, wrong 0
            curved: found 0, asked 8, lost 4, wrong 1
            dark: found 0, asked 8, lost 5, wrong 0
            flat: found 2, asked 10, lost 1, wrong 0
            light-on-dark: found 2, asked 11, lost 0, wrong 0
            shadow: found 2, asked 10, lost 1, wrong 0
            sideways: found 2, asked 11, lost 0, wrong 0
            slanted: found 2, asked 5, lost 6, wrong 0
            tilted: found 2, asked 11, lost 0, wrong 0
            total: found 12, asked 79, lost 25, wrong 1
            """,
        )

    @Test
    fun `texts written by hand`() =
        check(
            "label-own-texts.txt",
            """
            marks: found 0, asked 3, lost 7, wrong 0
            names: found 0, asked 3, lost 0, wrong 0
            numbers: found 0, asked 2, lost 0, wrong 1
            other: found 0, asked 0, lost 0, wrong 1
            safety: found 0, asked 10, lost 0, wrong 3
            wording: found 0, asked 8, lost 0, wrong 0
            total: found 0, asked 26, lost 7, wrong 5
            """,
        )

    /** One digit or point goes missing in one number of a label with two columns. */
    @Test
    fun `a digit lost in one of two columns is never sure`() {
        val printed = Regex("""(?<![0-9.])[0-9]+\.[0-9](?![0-9])""")
        var tried = 0
        for (sample in (samples("label-own-texts.txt") + samples("label-photo-texts.txt"))) {
            // The texts of "safety" are damaged already.
            if (sample.printed.size < 2 || sample.kind == "safety") continue
            for (number in printed.findAll(sample.text)) {
                val at = number.range.first
                val value = number.value.toDouble()
                // A label with one column, or a row that lost its other number, has nothing to compare.
                val rows =
                    sample.printed.values
                        .flatMap { it.entries }
                        .filter { same(it.value, value) }
                if (value < 10 || rows.isEmpty()) continue
                tried++
                val text = sample.text.removeRange(at, at + 1)
                val damaged = Sample(sample.kind, sample.name, sample.serving, sample.pack, sample.printed, text)
                assertEquals("${number.value} lost a digit", emptyList<String>(), wronglySure(damaged))
            }
        }
        assertTrue("$tried", tried > 20)
    }
}
