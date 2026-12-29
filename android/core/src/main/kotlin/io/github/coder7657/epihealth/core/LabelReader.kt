package io.github.coder7657.epihealth.core

import kotlin.math.pow

enum class Nutrient {
    ENERGY,
    PROTEIN,
    CARBOHYDRATE,
    TOTAL_SUGAR,
    ADDED_SUGAR,
    TOTAL_FAT,
    SATURATED_FAT,
    TRANS_FAT,
    SODIUM,
    SALT,
}

enum class LabelUnit { KCAL, G, MG }

enum class Confidence { SURE, CHECK }

data class LabelValue(
    val nutrient: Nutrient,
    val value: Double,
    val unit: LabelUnit,
    /** Null when the amount is readable but the basis needs to be chosen. */
    val per: Per?,
    val confidence: Confidence,
    /** Per has no pack option. A whole pack uses SERVING with this flag and always needs checking. */
    val perPack: Boolean = false,
    /** Zero based, counting even empty cells and percentages. */
    val position: Int = 0,
    /** The label prints "<" or "less than" before it, so [value] is only a limit. */
    val isBelow: Boolean = false,
)

data class LabelSize(
    val value: Double,
    val measure: Measure,
    val confidence: Confidence,
)

data class ReadLabel(
    val values: List<LabelValue> = emptyList(),
    val serving: LabelSize? = null,
    val pack: LabelSize? = null,
    val ingredients: List<String> = emptyList(),
    val additives: List<String> = emptyList(),
)

/** Read amounts first. Attach a basis only when the row fits the heading. */
object LabelReader {
    private const val MAX_TEXT = 64_000
    private const val MAX_ROW = 512
    private val spaces = Regex("""\s+""")
    private val heading = Regex("""ingredients?\b\s*:?\s*""", RegexOption.IGNORE_CASE)
    private val end = Regex("""^(?:nutrition|allergen|contains\b|storage|manufactured|best before|directions)""")
    private val size = Regex("""(serv(?:ing|e)\s*size|pack\s*size|net\s*(?:wt\.?|weight|quantity|qty\.?|volume))""")
    private const val DIGITS = """[0-9olsb.,]+"""
    private const val SERVE = """per\s*(?:serv(?:ing|e)|portion|pack|can|bottle|pouch)\b"""
    private const val HUNDRED = """(?:per\s*)?100\s*(?:ml|gm?s?)\b"""
    private const val SIZED = """(?:per\s*)?[0-9]{1,6}(?:[.,][0-9]{1,6})?\s*(?:g|ml)\s*(?:serv(?:e|ing)|pack)\b"""
    private val amount = Regex("""($DIGITS)\s*(ml|g)""")
    private val counts = Regex("""[,; ]+serv(?:ings?|es)\s+per\s+pack\b.*""")
    private val bareSize = Regex("""($SERVE)\s+(?!100\s*(?:ml|g)\b)([0-9.,]+)\s*(ml|g)\b""")
    private val portion = Regex("""($SERVE)\s*\(\s*($DIGITS)\s*(ml|g)\s*\)""")
    private val listNumber = Regex("""^[0-9]{1,2}\.\s+(?=[a-z])""")
    private val grams = Regex("""(?<![a-z])gms?\b""")
    private val container = Regex("""\s*\(1 (?:can|bottle|pouch)\)$""")
    private val packMark = Regex("""(?:pack|can|bottle|pouch)$""")
    private val servingMark = Regex(SERVE)
    private val sized = Regex(SIZED)
    private val column =
        Regex("""%\s*rda\b(?:\s*$SERVE)?|(?<![a-z0-9])(?<![0-9][.,])(?:$SERVE|$SIZED|$HUNDRED)""")
    private val preparation = Regex("""^(?:as|with) [a-z][a-z -]*:?$""")
    private val intro =
        Regex(
            """\b(?:nutrition(?:al)? information|nutrition facts|amount|nutrients?|units?)\b|""" +
                """\(?approx(?:imate(?:ly)?)?\.?\)?(?: values)?""",
        )
    private val prefix = Regex("""^[-* ]*(?:of which\s*:?\s*)?""")
    private val bullet = Regex("""^[•–—* -]+(?=[a-zA-Z(])""")
    private val foreign = Regex("""[^\x00-\x7f]""")
    private val names =
        listOf(
            Regex("^(?:energy(?: value)?|calories)") to Nutrient.ENERGY,
            Regex("^proteins?") to Nutrient.PROTEIN,
            Regex("""^(?:total\s*)?carbohydrates?(?:,? by difference)?""") to Nutrient.CARBOHYDRATE,
            Regex("""^(?:total\s*)?sugars?""") to Nutrient.TOTAL_SUGAR,
            Regex("""^added\s*sugars?""") to Nutrient.ADDED_SUGAR,
            Regex("""^(?:total\s*)?fats?""") to Nutrient.TOTAL_FAT,
            Regex("""^saturate(?:s|d\s*fat(?:ty acids)?)""") to Nutrient.SATURATED_FAT,
            Regex("""^trans\s*fat(?:ty acids)?""") to Nutrient.TRANS_FAT,
            Regex("""^(?:dietary )?sodium""") to Nutrient.SODIUM,
            Regex("^salt") to Nutrient.SALT,
        )
    private val lessThan = Regex("""\bless\s*than\s*(?=[0-9olsb.,])""")
    private val markErrors =
        Regex(
            """\b(?:per\s*)?[il1][o0][o0]\s*(?:m[il1]|gm?s?)\b|""" +
                """\bper\s*(?:[s5]erv[il1]ng|[s5]erve|p[o0]rt[il1][o0]n)\b""",
        )
    private val kcal = Regex("""kca[i1]""")
    private val separators = Regex("""[,;:]""")
    private val number = Regex("""[0-9]{1,6}(?:[.,]([0-9]{1,6}))?""")
    private val commaUnit = Regex("""^,\s*(?=kcal|mg|g)""")
    private val before = Regex("""^(?:\(\s*(kcal|mg|g)\s*\)|(kcal|mg|g))""")
    private val cell = Regex("""(-|nil|(?:<\s*)?$DIGITS)(?:\s*(kcal|mg|g|%))?""")
    private val leaders = Regex("""^\.{3,} """)
    private val continuation = Regex("""^(?:[0-9.,<>+|(-]|%[0-9]|(?:nil|kcal|kj|mg|ml|g)\b)""")
    private val wrappedNumber = Regex("""^(?:[olsb][0-9.,olsb]*)(?:\s*(?:g|mg|kcal))?$""")
    private val longNumber = Regex("""^[0-9]{7}""")
    private val joules = Regex("""$DIGITS\s*kj\s*/?\s*""")
    private val spaced = Regex("""^([0-9]) ([0-9])(?=\s*(?:g|mg|kcal)?$)""")
    private val daily = Regex("""\s+[0-9.]+%$""")
    private val includes = Regex("""includes ($DIGITS\s*g) added sugars?""")

    // Fold only the name. A digit in the amount must never be consumed to fix a word.
    private fun fold(text: String): String =
        text
            .replace('l', 'i')
            .replace('1', 'i')
            .replace('0', 'o')
            .replace('5', 's')

    private val spellings =
        listOf(
            "energy",
            "energy value",
            "calories",
            "protein",
            "proteins",
            "carbohydrate",
            "carbohydrates",
            "total carbohydrate",
            "total carbohydrates",
            "sugar",
            "sugars",
            "total sugar",
            "total sugars",
            "added sugar",
            "added sugars",
            "fat",
            "fats",
            "total fat",
            "total fats",
            "saturates",
            "saturated fat",
            "saturated fatty acids",
            "trans fat",
            "trans fatty acids",
            "sodium",
            "dietary sodium",
            "salt",
        ).associateWith { name -> names.first { (pattern, _) -> pattern.matches(name) }.second }

    private fun repairName(text: String): String {
        if (isFood(text)) return text
        val prefixLength = prefix.find(text)?.value?.length ?: 0
        val body = text.drop(prefixLength)
        var best: Nutrient? = null
        var replacement = text
        for ((name, nutrient) in spellings) {
            if (body.length < name.length) continue
            val printed = body.take(name.length)
            if (printed.any { !it.isLetter() && it !in " 015" }) continue
            if (printed.indices.any { (printed[it] == ' ') != (name[it] == ' ') }) continue
            val letters = fold(printed)
            val wanted = fold(name)
            val differences = wanted.indices.count { letters[it] != wanted[it] }
            if (differences > 1 || (differences == 1 && name.count { it.isLetter() } < 6)) continue
            if (printed.last().isWhitespace() || (differences != 0 && printed.last().isDigit())) continue
            if (body.getOrNull(name.length)?.isLetter() == true) continue
            if (best != null && best != nutrient) return text
            best = nutrient
            replacement = text.take(prefixLength) + name + body.drop(name.length)
        }
        return replacement
    }

    private fun repairMarks(text: String): String =
        markErrors.replace(text) {
            val mark = it.value
            if (mark.contains("erv") || mark.contains("rt")) {
                fold(mark)
            } else {
                mark
                    .replace('i', '1')
                    .replace('l', '1')
                    .replace('o', '0')
                    .replace("m1", "ml")
            }
        }

    fun read(text: String): ReadLabel {
        if (text.length > MAX_TEXT) return ReadLabel()
        val table = Table()
        val items = StringBuilder()
        val extra = mutableListOf<String>()
        var inList = false
        var pending = ""
        var damaged = false

        fun flush() {
            if (pending.isNotEmpty()) table.row(pending, damaged)
            pending = ""
            damaged = false
        }

        for (raw in text.lineSequence()) {
            val line = bullet.replaceFirst(raw.trim(), "").trimStart()
            if (line.isEmpty()) continue
            if (line.length > MAX_ROW) {
                flush()
                table.clear()
                inList = false
                continue
            }
            val start = heading.matchAt(line, 0)
            if (start != null) {
                flush()
                table.clear()
                inList = true
                if (items.isNotEmpty()) items.append(", ")
                items.append(line.substring(start.value.length))
                continue
            }
            val plain =
                line
                    .lowercase()
                    .replace('é', 'e')
                    .replace('≤', '<')
                    .replace('\u00a0', ' ')
                    .replace(lessThan, "<")
            val clean =
                spaces
                    .replace(foreign.replace(plain, " "), " ")
                    .trim()
                    .trimEnd('*')
                    .trimEnd()
            val unnumbered = listNumber.replaceFirst(clean, "")
            val lower = repairMarks(unnumbered)
            if (lower.isEmpty()) continue
            if (lower.startsWith("contains permitted")) extra.addAll(codes(line))
            if (inList && (end.containsMatchIn(lower) || size.matchesAt(lower, 0) || column.containsMatchIn(lower))) {
                inList = false
            }
            if (inList) {
                items.append(' ').append(line)
            } else if (lower == "(approx.)" || lower == "approximate values") {
                continue
            } else if (pending.endsWith("rda") && lower in listOf("per serve", "per serving")) {
                pending = "$pending $lower"
            } else if (pending in listOf("total", "added", "saturated", "trans", "per", "amount per")) {
                pending = "$pending $lower"
            } else if (size.matches(pending.trimEnd(' ', ':')) && amount.matches(lower)) {
                pending = "$pending $lower"
            } else if (lower.startsWith("100") && column.matches(lower) && !sized.matches(lower) && isFood(pending)) {
                // A wrapped amount could also be the next heading. Don't carry either column forward.
                pending = ""
                table.clear()
            } else if (pending.isNotEmpty() && wraps(lower)) {
                pending = if (pending.length + lower.length < MAX_ROW) "$pending $lower" else ""
            } else {
                flush()
                pending = lower
            }
            if ((foreign.containsMatchIn(plain) || lower != unnumbered) && pending.isNotEmpty()) damaged = true
        }
        flush()
        return table.result(items.toString(), extra)
    }

    private fun isFood(line: String): Boolean = names.any { it.first.containsMatchIn(prefix.replaceFirst(line, "")) }

    private fun wraps(line: String): Boolean =
        (continuation.containsMatchIn(line) || wrappedNumber.matches(line)) &&
            !column.containsMatchIn(line) && !longNumber.containsMatchIn(line) && !line.startsWith("(approx") &&
            !isFood(repairName(line))

    /** A null basis occupies a place in the row for the RDA percentage. */
    private data class Column(
        val per: Per?,
        val pack: Boolean = false,
    )

    /** The real amounts that can stand behind a printed number, in milligrams or kilocalories. */
    private class Span(
        val low: Double,
        val high: Double,
    )

    private data class Basis(
        val per: Per,
        val pack: Boolean,
    )

    private class Table {
        private val values = mutableListOf<LabelValue>()

        /** One for each of the [values]. */
        private val spans = mutableListOf<Span>()
        private val servings = mutableListOf<LabelSize>()
        private val packs = mutableListOf<LabelSize>()
        private var columns = emptyList<Column>()
        private var header = false
        private var uncertain = false
        private var qualifiedRda = false
        private var divided = emptyList<Int>()
        private var width = 0
        private var finished = false
        private var facts = false
        private var dailyTable = false

        fun clear() {
            columns = emptyList()
            header = false
            uncertain = false
            qualifiedRda = false
            divided = emptyList()
        }

        private fun addSize(
            digits: String,
            unit: String,
            serving: Boolean,
            damaged: Boolean,
        ) {
            val value = decimal(digits) ?: return
            if (value == 0.0) return
            val sizes = if (serving) servings else packs
            val trust = if (damaged) Confidence.CHECK else confidence(digits)
            sizes.add(LabelSize(value, if (unit == "g") Measure.G else Measure.ML, trust))
        }

        fun row(
            line: String,
            damaged: Boolean,
        ) {
            var start = 0
            for (separator in separators.findAll(line)) {
                val after = separator.range.last + 1
                val tail = line.substring(after, minOf(after + 48, line.length)).trimStart()
                if (tail.isEmpty() || (tail.first().isDigit() && tail.first() != '5')) continue
                if (!isFood(repairName(tail)) && !tail.startsWith("includes ")) continue
                readPart(line.substring(start, separator.range.first).trim(), damaged)
                start = after
            }
            readPart(line.substring(start).trim(), damaged)
        }

        private fun readPart(
            original: String,
            changed: Boolean,
        ) {
            val normalized = grams.replace(original, "g")
            val line = repairName(kcal.replace(normalized, "kcal"))
            val damaged = changed || normalized != line
            if (counts.matches(" $line")) {
                val more = line.substringAfter('|', "").trim()
                if (size.matchesAt(more, 0)) readPart(more, damaged)
                return
            }
            val title = size.matchAt(line, 0)
            if (title != null) {
                val rest = line.drop(title.value.length).trimStart(' ', ':')
                val match = amount.matchEntire(container.replace(counts.replace(rest, "").trim(), ""))
                if (match != null) {
                    val (digits, unit) = match.destructured
                    if (!finished || !line.startsWith("serv")) {
                        addSize(digits, unit, line.startsWith("serv"), damaged)
                    }
                    return
                }
            }
            if (finished) return
            if (line.startsWith("% daily value")) {
                dailyTable = true
                if (!column.containsMatchIn(line)) return
            }
            // Keep just the first table. A preparation caption can start another even without new columns.
            if (values.isNotEmpty() && preparation.matches(line)) {
                finished = true
                return
            }
            if (line.startsWith("nutrition")) facts = line.startsWith("nutrition facts")
            // A nutrient amount can itself be 100 g. An explicit "per" still starts a heading.
            if (column.containsMatchIn(line) && (!isFood(line) || "per" in line || "rda" in line)) {
                if (values.isNotEmpty()) {
                    finished = true
                } else {
                    readHeading(line, damaged)
                }
                return
            }
            val trimmed = prefix.replaceFirst(line, "")
            val single = columns.isEmpty() || columns.singleOrNull()?.per != null
            val dailyValues = (dailyTable && single) || (facts && columns.singleOrNull() == Column(Per.SERVING))
            val body = if (dailyValues) daily.replace(trimmed, "") else trimmed
            val food = includes.matchEntire(body)?.let { "added sugars " + it.groupValues[1] } ?: body
            for ((pattern, nutrient) in names) {
                val field = pattern.find(food) ?: continue
                header = false
                // Several names and a separate line of figures cannot be paired reliably.
                if (food.split('|').drop(1).any { isFood(it.trim()) }) return
                readCells(nutrient, field.value, food.drop(field.value.length), damaged)
                return
            }
        }

        private fun readHeading(
            line: String,
            damaged: Boolean,
        ) {
            if (!header) clear()
            val sizedLine =
                bareSize.replace(line.replace('*', ' ')) {
                    val (mark, digits, unit) = it.destructured
                    addSize(digits, unit, !packMark.containsMatchIn(mark), damaged)
                    mark
                }
            val titles =
                portion.replace(sizedLine) {
                    val (mark, digits, unit) = it.destructured
                    addSize(digits, unit, !packMark.containsMatchIn(mark), damaged)
                    mark
                }
            val parts = titles.split('|')
            width = parts.size
            divided =
                if (columns.isEmpty() && width > 1) {
                    parts.indices.filter { column.containsMatchIn(parts[it]) }
                } else {
                    emptyList()
                }
            val next = columns.toMutableList()
            for (match in column.findAll(titles)) {
                val mark = match.value
                if (mark.startsWith('%') && "per" in mark) qualifiedRda = true
                next.add(
                    when {
                        mark.startsWith('%') -> {
                            Column(null)
                        }

                        servingMark.matches(mark) -> {
                            Column(Per.SERVING, packMark.containsMatchIn(mark))
                        }

                        sized.matches(mark) -> {
                            val pack = mark.endsWith("pack")
                            val quantity = mark.removePrefix("per").substringBefore("pack").substringBefore("serv")
                            val (digits, unit) = amount.matchEntire(quantity.trim())?.destructured ?: return clear()
                            if (!pack && mark.startsWith("per") && digits == "100") {
                                Column(if (unit == "ml") Per.HUNDRED_ML else Per.HUNDRED_G)
                            } else {
                                addSize(digits, unit, !pack, damaged)
                                Column(Per.SERVING, pack)
                            }
                        }

                        mark.endsWith("ml") -> {
                            Column(Per.HUNDRED_ML)
                        }

                        else -> {
                            Column(Per.HUNDRED_G)
                        }
                    },
                )
            }
            // Only trust the heading if the marks and familiar title account for all its text.
            val rest = intro.replace(column.replace(titles, " "), " ")
            uncertain = uncertain || damaged || rest.any { it !in " :|" }
            columns = next
            header = true
            if (columns.size > 4) clear()
        }

        // Pipes preserve an empty place. With spaces alone every cell has to be accounted for.
        private fun cellsOf(text: String): List<MatchResult?> {
            if ('|' in text) return text.split('|').map { cell.matchEntire(it.trim()) }
            val matches = cell.findAll(text).toList()
            var offset = 0
            for ((index, match) in matches.withIndex()) {
                val gap = text.substring(offset, match.range.first)
                if (gap != (if (index == 0) "" else " ")) return emptyList()
                offset = match.range.last + 1
            }
            return if (offset == text.length) matches else emptyList()
        }

        private fun readCells(
            nutrient: Nutrient,
            field: String,
            rest: String,
            damaged: Boolean,
        ) {
            val dash = columns.size <= 1 && rest.startsWith(" - ") && '|' !in rest
            val label = if (dash) rest.drop(3) else rest
            val start =
                label
                    .trimStart(' ', ':')
                    .replaceFirst(commaUnit, "")
                    .removePrefix("|")
                    .trimStart()
            val unit = before.find(start)
            val common = unit?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            val tail = start.drop(unit?.value?.length ?: 0).trimStart(' ', ':')
            val data = leaders.replaceFirst(if (unit == null) tail else tail.removePrefix("|").trimStart(), "")
            val energy = nutrient == Nutrient.ENERGY && "kj" in data
            val body =
                if (energy) {
                    joules
                        .replace(data, "")
                        .trimEnd()
                        .removeSuffix("/")
                        .trimEnd()
                        .removeSurrounding("(", ")")
                        .trim()
                } else {
                    data
                }
            if (energy && "kcal" !in body) return
            val joined = if (columns.size == 1 && common == null) spaced.replace(body, "$1$2") else body
            val unsure = damaged || field.startsWith("sugar") || joined != body || (energy && "/" !in data)
            val all = cellsOf(joined)
            if (all.isEmpty()) return
            val missingRda = columns.lastOrNull()?.per == null && all.size == columns.size - 1
            val emptyRda = columns.lastOrNull()?.per == null && all.lastOrNull() == null
            val aligned =
                '|' in joined && all.size > columns.size && all.size == width && divided.size == columns.size
            val markedPercent = all.lastOrNull()?.value?.endsWith('%') == true
            val ambiguous =
                qualifiedRda && columns.size > 1 && columns.none { it.per == Per.SERVING } && !markedPercent
            // A null entry means an unknown column. Column(null) specifically means RDA.
            val mapped: List<Column?> =
                when {
                    ambiguous || columns.distinct().size != columns.size -> emptyList()
                    aligned -> all.indices.map { columns.getOrNull(divided.indexOf(it)) }
                    missingRda || all.size == columns.size -> columns
                    else -> emptyList()
                }
            val fits =
                mapped.isNotEmpty() &&
                    all.indices.all { i ->
                        val suffix = all[i]?.groupValues?.get(2).orEmpty()
                        val mark = mapped[i]
                        when {
                            mark == null -> true
                            mark.per == null -> suffix.isEmpty() || suffix == "%"
                            else -> suffix != "%"
                        }
                    }
            val implicitServing =
                dailyTable && columns.isEmpty() && servings.isNotEmpty() &&
                    all.count { it != null && !it.value.endsWith('%') } == 1
            val checkRow = !fits || aligned || uncertain || unsure || missingRda || emptyRda
            for ((index, match) in all.withIndex()) {
                if (match == null) continue
                val (digits, suffix) = match.destructured
                if (digits == "-" || suffix == "%") continue
                val mark = if (fits) mapped[index] else null
                if (mark != null && mark.per == null) continue
                val per = if (implicitServing && servings.distinct().size == 1) Per.SERVING else mark?.per
                val perPack = mark?.pack == true
                val value = decimal(digits) ?: continue
                val printed =
                    when {
                        suffix.isNotEmpty() -> suffix
                        common != null -> common
                        field == "calories" -> "kcal"
                        digits == "nil" && nutrient == Nutrient.ENERGY -> "kcal"
                        digits == "nil" && nutrient == Nutrient.SODIUM -> "mg"
                        digits == "nil" -> "g"
                        else -> continue
                    }
                val actual =
                    when {
                        nutrient == Nutrient.ENERGY && printed == "kcal" -> LabelUnit.KCAL
                        nutrient == Nutrient.ENERGY -> continue
                        printed == "mg" -> LabelUnit.MG
                        printed == "g" -> LabelUnit.G
                        else -> continue
                    }
                val unusual =
                    when (nutrient) {
                        Nutrient.SODIUM -> actual != LabelUnit.MG
                        Nutrient.SALT, Nutrient.ENERGY -> false
                        else -> actual != LabelUnit.G
                    }
                val conflict = common != null && common != printed
                val implicit = field == "calories" && common == null && suffix.isEmpty()
                val check = per == null || checkRow || unusual || conflict || perPack || implicit
                val trust = if (check) Confidence.CHECK else confidence(digits)
                values.add(LabelValue(nutrient, value, actual, per, trust, perPack, index, digits.startsWith('<')))
                spans.add(spanOf(digits, value, if (actual == LabelUnit.G) 1000 else 1))
            }
        }

        /**
         * A digit that is lost in one column shows in the other one. Which of the two is wrong can't be known, so both
         * are asked about. Sugar without such a comparison is asked about too: "4.6" can be a 14.6 that lost its first
         * digit. False if a size may be the wrong number.
         */
        private fun compareColumns(
            serving: LabelSize?,
            pack: LabelSize?,
        ): Pair<List<LabelValue>, Boolean> {
            val unsure = mutableSetOf<Int>()
            val confirmed = mutableSetOf<Int>()
            var isSizeRight = true

            fun sizeOf(basis: Basis) =
                when {
                    basis.pack -> pack
                    basis.per.hundredOf != null -> LabelSize(100.0, checkNotNull(basis.per.hundredOf), Confidence.SURE)
                    else -> serving
                }
            val columns =
                values.indices
                    .filter { values[it].per != null }
                    .groupBy { Basis(checkNotNull(values[it].per), values[it].perPack) }
                    .toList()
            for ((at, first) in columns.withIndex()) {
                for (second in columns.drop(at + 1)) {
                    val rows =
                        first.second.flatMap { a ->
                            second.second.filter { values[it].nutrient == values[a].nutrient }.map { a to it }
                        }
                    val from = sizeOf(first.first)
                    val to = sizeOf(second.first)
                    if (from != null && to != null && from.measure == to.measure) {
                        for ((a, b) in rows) {
                            if (!meet(longer(a) * to.value, spans[b] * from.value)) confirmed += a
                            if (!meet(spans[a] * to.value, longer(b) * from.value)) confirmed += b
                        }
                        val wrong = rows.filterNot { (a, b) -> meet(spans[a] * to.value, spans[b] * from.value) }
                        wrong.forEach { unsure += it.toList() }
                        if (wrong.isNotEmpty()) isSizeRight = false
                    } else {
                        // Every row has to grow by the same factor, whatever the size of a serving is.
                        for (row in rows) {
                            val others = rows.filter { values[it.first].nutrient != values[row.first].nutrient }
                            if (others.isEmpty() ||
                                others.any { !haveOneFactor(row.spans(), it.spans()) }
                            ) {
                                unsure += row.toList()
                            }
                            val (a, b) = row.toList().map(spans::get)
                            if (others.any { !haveOneFactor(longer(row.first) to b, it.spans()) }) {
                                confirmed +=
                                    row.first
                            }
                            if (others.any { !haveOneFactor(a to longer(row.second), it.spans()) }) {
                                confirmed +=
                                    row.second
                            }
                        }
                    }
                }
            }
            return values.mapIndexed { i, value ->
                val isSugar = value.nutrient == Nutrient.TOTAL_SUGAR || value.nutrient == Nutrient.ADDED_SUGAR
                if (i in unsure || (isSugar && i !in confirmed)) value.copy(confidence = Confidence.CHECK) else value
            } to isSizeRight
        }

        /**
         * The least that can be printed if one digit before the point was lost. When that fits the other column too,
         * for example because both are 0 in a small serving, the comparison shows nothing.
         */
        private fun longer(index: Int): Span {
            val value = values[index]
            var step = if (value.unit == LabelUnit.G) 9_000.0 else 9.0
            repeat(
                value.value
                    .toLong()
                    .toString()
                    .length - 1,
            ) { step *= 10 }
            return Span(spans[index].low + step, spans[index].high + step)
        }

        private fun Pair<Int, Int>.spans() = spans[first] to spans[second]

        private fun haveOneFactor(
            row: Pair<Span, Span>,
            other: Pair<Span, Span>,
        ): Boolean {
            val (a, b) = row
            val (c, d) = other
            // b / a and d / c have to overlap. Written without a division, because a number can be zero.
            return b.low * c.low <= d.high * a.high * ROUNDING && d.low * a.low <= b.high * c.high * ROUNDING
        }

        fun result(
            items: String,
            extra: List<String>,
        ): ReadLabel {
            val serving = servings.distinct().singleOrNull()
            val pack = packs.distinct().singleOrNull()
            val clash = serving != null && pack != null && serving.measure == pack.measure && serving.value > pack.value
            val (values, isSizeRight) = compareColumns(serving, pack)
            val unplaced = values.filter { it.per == null }.groupBy { it.position }
            val checked =
                values.groupBy { it.per to it.perPack }.flatMap { (basis, entries) ->
                    if (basis.first == null) return@flatMap entries
                    // An unplaced part can call its total into question only in the same printed position.
                    val positions = entries.map { it.position }.distinct()
                    val related = positions.flatMap { unplaced[it].orEmpty() }
                    val limit =
                        when {
                            basis.second -> pack?.value
                            basis.first == Per.SERVING -> serving?.value
                            else -> 100.0
                        }
                    checkValues(entries + related, limit).take(entries.size)
                }
            return ReadLabel(
                checked,
                if (clash || !isSizeRight) serving?.copy(confidence = Confidence.CHECK) else serving,
                if (clash || !isSizeRight) pack?.copy(confidence = Confidence.CHECK) else pack,
                split(items),
                codes(items) + extra,
            )
        }
    }

    /** Only for the error of the calculation itself. */
    private const val ROUNDING = 1 + 1e-9

    private operator fun Span.times(factor: Double) = Span(low * factor, high * factor)

    private fun meet(
        a: Span,
        b: Span,
    ) = a.low <= b.high * ROUNDING && b.low <= a.high * ROUNDING

    /** Half a step of the last printed place up and down. "Nil" also stands for a little. */
    private fun spanOf(
        digits: String,
        value: Double,
        factor: Int,
    ): Span {
        if (digits == "nil") return Span(0.0, 0.5 * factor)
        if (digits.startsWith('<')) return Span(0.0, value * factor)
        val places =
            digits.length - 1 - digits.indexOfAny(charArrayOf('.', ',')).let { if (it < 0) digits.length - 1 else it }
        val half = 0.5 / 10.0.pow(places)
        return Span(maxOf(0.0, value - half) * factor, (value + half) * factor)
    }

    private fun decimal(text: String): Double? {
        if (text == "nil") return 0.0
        val plain =
            text
                .removePrefix("<")
                .trimStart()
                .replace('o', '0')
                .replace('l', '1')
                .replace('s', '5')
                .replace('b', '8')
                .replace(',', '.')
        val digits = if (plain.startsWith('.')) "0$plain" else plain
        if (!number.matches(digits)) return null
        return digits.toDouble()
    }

    // Even a plausible 15 could be 1.5 with the point rubbed out.
    private fun confidence(text: String): Confidence {
        val match = number.matchEntire(text) ?: return Confidence.CHECK
        if (match.groupValues[1].length == 3 && !text.startsWith('0')) return Confidence.CHECK
        if (text.length > 1 && '.' !in text && ',' !in text) return Confidence.CHECK
        return Confidence.SURE
    }

    private fun checkValues(
        entries: List<LabelValue>,
        limit: Double?,
    ): List<LabelValue> {
        val groups = entries.groupBy { it.nutrient }
        val unsure = groups.filterValues { it.size > 1 }.keys.toMutableSet()

        fun parts(
            total: Nutrient,
            vararg parts: Nutrient,
        ) {
            val whole = groups[total]?.minOf { it.value } ?: return
            if (parts.sumOf { part -> groups[part]?.maxOf { it.value } ?: 0.0 } > whole) {
                unsure.add(total)
                unsure.addAll(parts.toList())
            }
        }

        parts(Nutrient.CARBOHYDRATE, Nutrient.TOTAL_SUGAR)
        parts(Nutrient.CARBOHYDRATE, Nutrient.ADDED_SUGAR)
        parts(Nutrient.TOTAL_SUGAR, Nutrient.ADDED_SUGAR)
        parts(Nutrient.TOTAL_FAT, Nutrient.SATURATED_FAT, Nutrient.TRANS_FAT)
        val macros = listOf(Nutrient.PROTEIN, Nutrient.CARBOHYDRATE, Nutrient.TOTAL_FAT)
        if (limit != null && macros.sumOf { key -> groups[key]?.maxOf { it.value } ?: 0.0 } > limit) {
            unsure.addAll(macros)
        }
        return entries.map {
            val tooMuch = limit != null && it.unit == LabelUnit.G && it.value > limit
            if (tooMuch || it.nutrient in unsure) it.copy(confidence = Confidence.CHECK) else it
        }
    }

    private fun split(text: String): List<String> {
        val result = mutableListOf<String>()
        var depth = 0
        var start = 0
        for ((index, ch) in text.withIndex()) {
            when (ch) {
                '(', '[', '{' -> {
                    depth++
                }

                ')', ']', '}' -> {
                    if (depth > 0) depth--
                }

                ',', ';' -> {
                    val decimal =
                        ch == ',' && text.getOrNull(index - 1)?.isDigit() == true &&
                            text.getOrNull(index + 1)?.isDigit() == true
                    if (depth == 0 && !decimal) {
                        result.add(text.substring(start, index).trim())
                        start = index + 1
                    }
                }
            }
        }
        result.add(text.substring(start).trim())
        return result.filter { it.isNotEmpty() }
    }

    private const val CODE = """[1-9][0-9]{2,3}[a-z]?(?:\s*\([ivx]{1,6}\))?"""
    private val additive =
        Regex(
            """\b(?:ins(?:\s*[-:])?|e)\s*$CODE(?![a-z0-9(])|\(($CODE(?:\s*,\s*$CODE){0,30})\)""",
            RegexOption.IGNORE_CASE,
        )

    private fun codes(text: String): List<String> =
        additive
            .findAll(text)
            .flatMap { match ->
                val group = match.groupValues[1]
                if (group.isEmpty()) listOf(match.value) else group.split(',').map { it.trim() }
            }.toList()
}
