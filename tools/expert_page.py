"""Make one printable page of every health line in the project, for experts to check.

    python tools/expert_page.py PROJECT_FOLDER --output expert-review.html

The texts are read from the project's files. Where and when each one is seen is in
expert_placements.json. A new text that is in neither its health list nor its "not health"
list stops the script, and so does a changed wording of a "not health" text, so that
nothing is left out without a decision. A health text goes into Part 2 (the app's own
sentences) unless it is official advice (Part 1) or listed as "optional" (Part 3).
"""

import argparse
import ast
import json
import re
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from html import escape
from pathlib import Path
from urllib.parse import urlsplit

PLACEMENTS = Path(__file__).with_name("expert_placements.json")
APP = "android/app/src/main/kotlin/io/github/coder7657/epihealth/"
CORE = "android/core/src/main/kotlin/io/github/coder7657/epihealth/core/"
BACKEND = "backend/epihealth/"
STRINGS = "android/app/src/main/res/values/strings.xml"
OFFICIAL = APP + "OfficialLines.kt"
ADVICE = BACKEND + "advice.py"
REQUIRED = (
    STRINGS,
    OFFICIAL,
    ADVICE,
    BACKEND + "city.py",
    BACKEND + "aqi.py",
    BACKEND + "conditions.py",
    CORE + "Readings.kt",
    CORE + "Answers.kt",
    CORE + "Food.kt",
    CORE + "Sugar.kt",
    "README.md",
)
WATCHED = (
    "android/app/src/main/**/*.kt",
    "android/core/src/main/**/*.kt",
    "android/app/src/main/res/values*/*.xml",
    BACKEND + "**/*.py",
    "web/*.html",
    "web/src/**/*.ts",
    "web/src/**/*.tsx",
)
SECONDS_PER_LINE = 30
SECONDS_PER_PLAIN_LINE = 5
TOPICS = {"heat": "Heat", "air": "Air", "uv": "Sun", "mosquito": "Mosquito"}
TEMPLATE_NOTE = "Signs such as %1$s or {…} stand for a value the app fills in (a time, a name, a number)."


class ReviewError(ValueError):
    pass


@dataclass
class Source:
    name: str
    url: str = ""
    date: str = ""

    @property
    def link(self):
        if not self.name.strip() or re.search(r"[\s\x00-\x1f\x7f\\<>\"']", self.url):
            return ""
        try:
            parts = urlsplit(self.url)
            return self.url if parts.scheme == "https" and parts.hostname and parts.username is None else ""
        except ValueError:
            return ""


@dataclass
class Row:
    words: str
    where: str
    when: str
    location: str
    source: Source | None = None
    topic: str = ""  # set for official advice only
    optional: bool = False

    @property
    def sourced(self):
        return bool(self.source and self.source.link)


def read(root):
    missing = [path for path in REQUIRED if not (root / path).is_file()]
    if missing:
        raise ReviewError("These project files are missing:\n  " + "\n  ".join(missing))
    paths = {root / "README.md"}
    for pattern in WATCHED:
        paths.update(root.glob(pattern))
    files = {}
    for path in sorted(paths):
        name = path.relative_to(root).as_posix()
        if not path.is_file() or re.search(r"\.test\.|/fixtures\.ts$", name):
            continue
        try:
            files[name] = path.read_text(encoding="utf-8-sig")
        except UnicodeDecodeError as error:
            raise ReviewError(f"{name} is not readable text") from error
    return files


def line_of(path, text, offset):
    return f"{path}:{text.count(chr(10), 0, offset) + 1}"


def unescape(text):
    def one(match):
        if match[1]:
            return chr(int(match[1], 16))
        return {"n": " ", "t": " "}.get(match[2], match[2])

    return " ".join(re.sub(r"\\u([0-9a-fA-F]{4})|\\(.)", one, text).split())


# Comments and strings are matched together, so that "image/*" is not read as the start of a comment.
TOKENS = re.compile(
    r'(?P<skip>//[^\n]*|/\*.*?\*/)|"""(?P<raw>.*?)"""|"(?P<double>(?:\\.|[^"\\\n])*)"'
    r"|'(?P<single>(?:\\.|[^'\\\n])*)'|`(?P<tick>(?:\\.|[^`\\])*)`",
    re.DOTALL,
)


def literals(path, text):
    """(offset, words) for every text written into a source file."""
    if path.endswith(".py"):
        tree = ast.parse(text, filename=path)
        docs = {
            id(node.body[0].value)
            for node in ast.walk(tree)
            if isinstance(node, (ast.Module, ast.FunctionDef, ast.ClassDef, ast.AsyncFunctionDef))
            and node.body
            and isinstance(node.body[0], ast.Expr)
        }
        lines = text.split("\n")
        starts = [0]
        for line in lines:
            starts.append(starts[-1] + len(line) + 1)
        # An f-string is one sentence: its values are shown as {…}.
        pieces = {id(part) for node in ast.walk(tree) if isinstance(node, ast.JoinedStr) for part in node.values}
        found = []
        for node in ast.walk(tree):
            if isinstance(node, ast.JoinedStr):
                words = "".join(part.value if isinstance(part, ast.Constant) else "{…}" for part in node.values)
            elif (
                isinstance(node, ast.Constant)
                and isinstance(node.value, str)
                and id(node) not in docs
                and id(node) not in pieces
            ):
                words = node.value
            else:
                continue
            found.append((starts[node.lineno - 1], " ".join(words.split())))
        return sorted(found)
    found, end = [], None
    code = list(text)
    for match in TOKENS.finditer(text):
        kind = match.lastgroup
        code[match.start() : match.end()] = re.sub(r"[^\n]", " ", match[0])
        if kind == "skip" or (kind == "single" and path.endswith(".kt")):
            continue
        words = match[kind]
        # "one " + "two" is one sentence.
        if end is not None and re.fullmatch(r"\s*\+\s*", text[end : match.start()]):
            found[-1] = (found[-1][0], found[-1][1] + words)
        else:
            found.append((match.start(), words))
        end = match.end()
    found = [(offset, unescape(words)) for offset, words in found]
    if path.endswith((".tsx", ".html")):
        bare = "".join(code)
        for match in re.finditer(r"(?<=[>}])[^<>{}=;]+(?=[<{])", bare):
            words = " ".join(match[0].split())
            if not re.search(r"\b(const|return|else|function|export|import|new)\b|&&|\|\||\?\s*\(|^\)", words):
                found.append((match.start(), words))
    return found


def is_prose(words):
    """Two words side by side: single words are names of things far more often than advice."""
    return bool(re.search(r"[^\W\d_]{2,}[,.:!?]? [^\W\d_]{2,}", words)) and not re.match(
        r"\s*(SELECT|INSERT|UPDATE|DELETE|CREATE|ALTER|GRANT|REVOKE|DROP|FROM|\(\?)\b", words
    )


def blank(text, start, end):
    return text[:start] + re.sub(r"[^\n]", " ", text[start:end]) + text[end:]


def number(files, path, pattern):
    match = re.search(pattern, files[path])
    if not match:
        raise ReviewError(f"Cannot find the limit {pattern!r} in {path}")
    return match, line_of(path, files[path], match.start(1))


def assigned(tree, path, name):
    for node in tree.body:
        targets = [node.target] if isinstance(node, ast.AnnAssign) else getattr(node, "targets", [])
        if any(isinstance(target, ast.Name) and target.id == name for target in targets):
            return node.value
    raise ReviewError(f"Cannot find {name} in {path}")


def pairs(node, path):
    if not isinstance(node, ast.Dict) or any(key is None for key in node.keys):
        raise ReviewError(f"Advice in {path} must be written out in full")
    return {ast.literal_eval(key): value for key, value in zip(node.keys, node.values)}


def advice_rows(files, placements, problems):
    text = files[ADVICE]
    tree = ast.parse(text, filename=ADVICE)
    checked = ast.literal_eval(assigned(tree, ADVICE, "CHECKED_ON"))
    node = assigned(tree, ADVICE, "ADVICE")
    rows, sources = [], {}
    for hazard, entry in pairs(node, ADVICE).items():
        fields = pairs(entry, ADVICE)
        unknown = set(fields) - {"intro", "items", "source"}
        if hazard not in placements["hazards"] or unknown or "items" not in fields:
            problems.append(f"{ADVICE}:{entry.lineno}  advice for {hazard!r} {sorted(unknown)}")
            continue
        if "source" in fields:
            raw = pairs(fields["source"], ADVICE)
            date = raw.get("checked_on")
            sources[hazard] = Source(
                ast.literal_eval(raw["name"]) if "name" in raw else "",
                ast.literal_eval(raw["url"]) if "url" in raw else "",
                checked if isinstance(date, ast.Name) else ast.literal_eval(date) if date else "",
            )
        items = ([fields["intro"]] if "intro" in fields else []) + fields["items"].elts
        for index, item in enumerate(items):
            where = "Website → warning card. Android → What to do / More."
            if index == 0:
                where += " Android → home, under the main warning, when this is the main warning now."
            rows.append(
                Row(
                    ast.literal_eval(item),
                    where,
                    placements["hazards"][hazard],
                    f"{ADVICE}:{item.lineno}",
                    sources.get(hazard),
                    TOPICS.get(hazard, hazard.title()),
                )
            )
    starts = [0]
    for line in text.split("\n"):
        starts.append(starts[-1] + len(line) + 1)
    done = blank(text, starts[node.lineno - 1], starts[node.end_lineno])
    return rows, sources, done


def official_rows(files, placements, sources, problems):
    text = files[OFFICIAL]
    day = re.search(r'LINES_CHECKED_ON\s*=\s*"([^"]*)"', text)
    rows, blanked, found = [], text, 0
    string = r'(?:"(?:\\.|[^"\\\n])*"(?:\s*\+\s*)?)+'
    pattern = (
        rf"OfficialLine\(\s*({string})\s*,\s*({string})\s*,\s*({string})\s*,\s*({string})\s*,\s*({string})\s*,?\s*\)"
    )
    for match in re.finditer(pattern, text):
        found += 1
        key, words, name, url, date = (
            unescape("".join(re.findall(r'"((?:\\.|[^"\\\n])*)"', part))) for part in match.groups()
        )
        blanked = blank(blanked, *match.span())
        if key not in placements["lines"]:
            problems.append(f"{line_of(OFFICIAL, text, match.start())}  official line {key}: {words}")
            continue
        where, when = placements["lines"][key]
        checked = f"{date}; checked {day[1]}" if day else date
        sources[key] = Source(name, url, checked)
        topic = "Tips for groups" if "Tips" in where else "Food label"
        rows.append(Row(words, where, when, line_of(OFFICIAL, text, match.start(2)), sources[key], topic))
    declared = len(re.findall(r"=\s*OfficialLine\(", text))
    if not found or declared != found:
        raise ReviewError(f"Could not read every line in {OFFICIAL} ({found} read, {declared} written)")
    return rows, blanked


def readme_source(files, label, name=None):
    match = re.search(r"\[" + re.escape(label) + r"\]\((https://[^)\s]+)\)", files["README.md"])
    return Source(name or label, match[1] if match else "")


def extra_sources(files):
    """Sources that are not beside the words they belong to."""
    found = {
        "aqi": readme_source(files, "CPCB calculator"),
        "heatplan": readme_source(files, "Ahmedabad Heat Action Plan, 2019 update"),
    }
    # A long address is written as "..." + "..." over two lines.
    words = r'("[^"]*"(?:\s*\+\s*"[^"]*")*)'
    drinks = re.search(rf"Source\(\s*{words},\s*{words},\s*{words}", files.get(APP + "SugarPage.kt", ""))
    if drinks:
        found["drinks"] = Source(*("".join(re.findall(r'"([^"]*)"', part)) for part in drinks.groups()))
    return found


def resource_words(element):
    text = "".join(element.itertext()).strip()
    if len(text) > 1 and text[0] == text[-1] == '"':
        text = text[1:-1]
    return unescape(text).replace("%%", "%")


def resource_rows(files, placements, sources, official, problems):
    """(health rows, wording of the other strings)"""
    rows, others = [], []
    for path, text in files.items():
        if not path.endswith(".xml"):
            continue
        for element in ET.fromstring(text.encode("utf-8")):
            if element.tag not in ("string", "plurals", "string-array"):
                continue
            key = element.get("name", "")
            at = re.search(rf'name="{re.escape(key)}"', text)
            location = line_of(path, text, at.start()) if at else path
            parts = [resource_words(part) for part in ([element] if element.tag == "string" else list(element))]
            if key in placements["not_health_android"]:
                reviewed, now = placements["not_health_android"][key], " / ".join(parts)
                if now != reviewed:
                    problems.append(
                        f"{location}  string {key!r} was marked not about health as {reviewed!r} and now says: {now}"
                    )
                others += parts
                continue
            for words in parts:
                if key not in placements["android"]:
                    problems.append(f"{location}  string {key!r}: {words}")
                    continue
                where, when, *cite = placements["android"][key]
                if cite and cite[0] not in sources:
                    raise ReviewError(f"String {key!r} names the source {cite[0]!r}, which the project lacks")
                # A string that repeats official words is official advice too.
                topic = next((row.topic for row in official if row.words in words), "")
                rows.append(
                    Row(
                        words,
                        where,
                        when,
                        location,
                        sources[cite[0]] if cite else None,
                        topic,
                        key in placements["optional"],
                    )
                )
    return rows, others


def code_rows(code, placements, sources, problems):
    """(health rows, the website's other words)"""
    rows, others = [], []
    for path, text in code.items():
        for offset, words in literals(path, text):
            if not is_prose(words):
                continue
            if words in placements["not_health_code"]:
                # Only the website's words are for people; the rest are messages for programmers.
                if path.startswith("web/") and not re.search(r"\$\{|=|^map |noopener", words):
                    others.append(words)
                continue
            location = line_of(path, text, offset)
            if words not in placements["code"]:
                problems.append(f"{location}  text in code: {words}")
                continue
            where, when, *cite = placements["code"][words]
            if cite and cite[0] not in sources:
                problems.append(f"{location}  the source {cite[0]!r} of this text was not found: {words}")
                continue
            source = sources[cite[0]] if cite else None
            topic = "Heat" if cite == ["drinks"] else ""
            rows.append(Row(words, where, when, location, source, topic, words in placements["optional"]))
    return rows, others


@dataclass
class Table:
    title: str
    effect: str
    values: list
    source: Source


def thresholds(files, sources):
    """(limits without a source, tables of limits with one, numbers that the rules mention)"""
    path = BACKEND + "city.py"
    cities = [
        node
        for node in ast.walk(ast.parse(files[path]))
        if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id == "City"
    ]
    if not cities:
        raise ReviewError(f"Cannot find a city in {path}")
    tables, open_limits, numbers = [], [], {}
    for city in cities:
        settings = {item.arg: item.value for item in city.keywords}
        region, plan = (ast.literal_eval(settings[key]) for key in ("name", "heat_plan"))
        source = (
            readme_source(files, "Ahmedabad Heat Action Plan, 2019 update", plan) if region == "Ahmedabad" else Source(plan)
        )
        levels = [tuple(map(ast.literal_eval, level.args)) for level in settings["heat_levels"].elts]
        for severity in ("caution", "danger"):
            cutoffs = [cutoff for cutoff, kind, _ in levels if kind == severity]
            if cutoffs:
                numbers.setdefault(f"HEAT_{severity.upper()}", f"{min(cutoffs):g}")
        tables.append(
            Table(
                f"Heat in {region}",
                "The day’s highest temperature, forecast or measured.",
                [f"Above {cutoff:g} °C: “{label}” ({severity})" for cutoff, severity, label in levels],
                source,
            )
        )

    path = BACKEND + "aqi.py"
    tree = ast.parse(files[path])
    bands = ast.literal_eval(assigned(tree, path, "INDEX_BANDS"))
    names = ast.literal_eval(assigned(tree, path, "CATEGORIES"))
    if len(bands) != len(names):
        raise ReviewError(f"Air bands and names in {path} do not match")
    air = [f"{low}–{high}: {name}" for (low, high), name in zip(bands, names)]
    server = {(low, name.lower()) for (low, _), name in zip(bands, names)}

    readings = CORE + "Readings.kt"

    def android_bands(function, enum):
        match, _ = number(files, readings, rf"fun {function}\(index: Int\)\s*=\s*when\s*\{{([^}}]+)\}}")
        band = rf"(?:index\s*<=\s*(\d+)|else)\s*->\s*{enum}\.(\w+)"
        lower, found = 0, []
        for upper, name in re.findall(band, match[1]):
            found.append((lower, upper, name.replace("_", " ").lower()))
            lower = int(upper or 0) + 1
        if not found:
            raise ReviewError(f"Cannot read the bands of {function} in {readings}")
        return found

    # Where the app's bands differ from the server's, the expert must see both.
    air += [
        f"In the Android app only: from {low}: {name}"
        for low, _, name in android_bands("airLevel", "AirLevel")
        if (low, name) not in server
    ]
    tables.append(Table("Air index bands", "The word shown beside an air number.", air, sources["aqi"]))

    conditions = BACKEND + "conditions.py"
    caution = number(files, conditions, r"(?m)^AIR_CAUTION_FROM\s*=\s*(\d+)")[0][1]
    danger = number(files, conditions, r"(?m)^AIR_DANGER_FROM\s*=\s*(\d+)")[0][1]
    uv = number(files, conditions, r"(?m)^UV_ADVICE_FROM\s*=\s*(\d+)")[0][1]
    moderate = number(files, CORE + "Answers.kt", r"val MODERATE_AIR\s*=\s*(\d+\.\.\d+)")[0][1]
    low, high = moderate.split("..")
    strong = number(files, readings, r"SunLevel\.isStrong get\(\)\s*=\s*this >= SunLevel\.(\w+)")[0][1]
    strong = strong.replace("_", " ").lower()
    cube = f"{float(number(files, CORE + 'Sugar.kt', r'const val GRAMS_IN_CUBE\s*=\s*([\d.]+)')[0][1]):g}"
    sun = android_bands("sunLevel", "SunLevel")
    tables.append(
        Table(
            "Sun (UV index) bands",
            "The word shown beside the sun number.",
            [f"{a}–{b}: {name}" if b else f"{a} and above: {name}" for a, b, name in sun],
            sources.get("uv") or Source(""),
        )
    )
    tables.append(
        Table(
            "Sun advice",
            "The sun advice is shown, without changing the large words.",
            [f"From UV index {uv}"],
            sources.get("uv") or Source(""),
        )
    )
    salt = number(files, CORE + "Food.kt", r'val SALT_A_DAY_G\s*=\s*BigDecimal\("([\d.]+)"\)')[0][1]
    sodium = number(files, CORE + "Food.kt", r'val SODIUM_A_DAY_MG\s*=\s*BigDecimal\("([\d.]+)"\)')[0][1]
    for title, value, key in (
        ("Salt for adults", f"{salt} g a day", "L04"),
        ("Sodium for adults", f"{sodium} mg a day", "L05"),
    ):
        tables.append(
            Table(
                title,
                "A food’s share of the day’s limit is worked out from this.",
                [value],
                sources.get(key) or Source(""),
            )
        )

    open_limits += [
        (f"Air warning from index {caution}", "The server starts an air warning at this number."),
        (f"Air “Danger” from index {danger}", "The warning becomes a danger and the app says “Dangerous air”."),
        (
            f"Air index {low}–{high} is only “Take care with the air”",
            f"Milder words than “Bad air”, which starts at {int(high) + 1}. Good hours outside are still offered.",
        ),
        (
            f"“The sun is very strong now” from the level “{strong}”",
            "With no heat warning, the home page says this. Below the level it does not.",
        ),
        (f"One sugar cube stands for {cube} g of sugar", "The picture of the sugar in a drink counts in these cubes."),
    ]
    # A table whose link is missing is also a question for the expert.
    for table in [table for table in tables if not table.source.link]:
        tables.remove(table)
        open_limits.append((f"{table.title}: {'; '.join(table.values)}", table.effect))
    numbers.update(
        {"AIR_CARE": f"{low} to {high}", "BAD_AIR": str(int(high) + 1), "AIR_DANGER": danger, "STRONG_SUN": strong}
    )
    return open_limits, tables, numbers


def collect(root, placements):
    files = read(root)
    problems = []
    rows, sources, advice_left = advice_rows(files, placements, problems)
    lines, official_left = official_rows(files, placements, sources, problems)
    rows += lines
    sources.update(extra_sources(files))
    found, others = resource_rows(files, placements, sources, list(rows), problems)
    rows += found
    code = {path: text for path, text in files.items() if not path.endswith((".xml", ".md"))}
    code[ADVICE], code[OFFICIAL] = advice_left, official_left
    found, web = code_rows(code, placements, sources, problems)
    rows += found
    if problems:
        raise ReviewError(
            f"{len(problems)} texts are not placed. For each one, say in {PLACEMENTS.name} where and when it is "
            "seen, or list it as not about health with its wording:\n  " + "\n  ".join(problems)
        )
    open_limits, tables, numbers = thresholds(files, sources)
    rows = merge(rows)
    for row in rows:
        for name, value in numbers.items():
            row.when = row.when.replace("{" + name + "}", value)
    seen = {row.words for row in rows}
    plain = [row.words for row in rows if row.optional and not row.topic]
    plain += [words for words in dict.fromkeys(others + web) if words not in seen]
    return {
        "official": [row for row in rows if row.topic],
        "own": [row for row in rows if not row.topic and not row.optional],
        "plain": plain,
        "open_limits": open_limits,
        "tables": tables,
    }


def merge(rows):
    """The same words are reviewed once; every place they are seen is kept."""
    merged = {}
    for row in rows:
        kept = merged.setdefault(row.words, row)
        if kept is row:
            continue
        if not kept.sourced and row.sourced:
            kept.source = row.source
        kept.topic = kept.topic or row.topic
        kept.optional = kept.optional and row.optional
        for part in ("where", "when", "location"):
            if getattr(row, part) not in getattr(kept, part):
                setattr(kept, part, f"{getattr(kept, part)} · {getattr(row, part)}")
    return list(merged.values())


STYLE = """
body { color: #000; background: #fff; max-width: 46rem; margin: auto; padding: 1rem;
       font: 1rem/1.45 system-ui, sans-serif; overflow-wrap: anywhere; }
a { color: inherit; } p { margin: .35em 0; } h2 { margin-top: 1.4em; } h3 { margin: 1em 0 .3em; }
h4 { font-size: 1.05em; margin: 0; } li { margin: .15em 0; } summary { font-weight: bold; }
article { border-top: 1px solid; padding: .55em 0; }
table { width: 100%; border-collapse: collapse; }
th, td { border: 1px solid; padding: .4em; text-align: left; vertical-align: top; }
td:last-child { width: 40%; }
label { display: inline-block; margin-right: 1em; padding: .2em 0; }
input[type=checkbox] { appearance: none; width: 1.1em; height: 1.1em; margin: 0 .3em 0 0;
                       vertical-align: -.2em; border: 1px solid; }
input[type=checkbox]:checked { background: #000; box-shadow: inset 0 0 0 2px #fff; }
.comment { display: flex; gap: .5em; margin-right: 0; }
td .comment { display: block; }
.comment input { flex: 1; min-width: 0; width: 100%; border: 0; border-bottom: 1px solid; font: inherit; }
@page { size: A4; margin: 13mm; }
@media print {
  body { max-width: none; padding: 0; font-size: 10pt; }
  article, tr { break-inside: avoid; } h2, h3, h4 { break-after: avoid; }
  input { print-color-adjust: exact; -webkit-print-color-adjust: exact; }
}
"""


def answer(number):
    boxes = " ".join(f'<label><input type="checkbox"> {word}</label>' for word in ("right", "wrong", "needs a change"))
    return (
        f'<p>{boxes}</p><label class="comment">Comment '
        f'<input type="text" aria-label="Comment on number {number}"></label>'
    )


def source_line(source):
    if not source or not source.name.strip():
        return "No source"
    link = f'<a href="{escape(source.link)}">{escape(source.link)}</a>' if source.link else "no link"
    date = f" · {escape(source.date)}" if source.date else ""
    return f"{escape(source.name)} · {link}{date}"


def card(row, number, is_own):
    source = f"<p><b>Source:</b> {source_line(row.source)}</p>" if row.source or not is_own else ""
    return f"""<article>
<h4>{number}. {escape(row.words)}</h4>
<p><b>Where:</b> {escape(row.where)}<br><b>{"Rule" if is_own else "When"}:</b> {escape(row.when)}</p>
{source}<p><small>In the project: {escape(row.location)}</small></p>
{answer(number)}
</article>"""


def minutes(lines, seconds=SECONDS_PER_LINE):
    return -(-lines * seconds // 60)


def render(review):
    official, own, plain = review["official"], review["own"], review["plain"]
    open_limits, tables = review["open_limits"], review["tables"]
    first = len(open_limits) + len(tables) + len(official)
    parts = [
        f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>EpiHealth: please check</title><style>{STYLE}</style></head><body><main>
<h1>EpiHealth: please check</h1>
<p><b>No health or nutrition expert has reviewed anything here yet.</b></p>
<p>The app and website repeat official advice and add short sentences of their own about warnings. They give no
medical advice.</p>
<ul>
<li><b>Part 1, please check:</b> limits and official advice, {first} items, about {minutes(first)} minutes.</li>
<li><b>Part 2:</b> the app’s own sentences about health, {len(own)} lines, about {minutes(len(own))} minutes.</li>
<li><b>Part 3, optional:</b> all other words, {len(plain)} lines, about
{minutes(len(plain), SECONDS_PER_PLAIN_LINE)} minutes to read.</li>
</ul>
<p>If you have little time, do Part 1 only. Tick “right”, “wrong” or “needs a change” and comment if you like.
{TEMPLATE_NOTE}</p>
<p>To send it back: print the page and write on it, or tick and type here and then choose Print, “Save as PDF”
(the page does not save by itself). Send the PDF, or photos of the paper, to the person who gave you this page.</p>
<h2>Part 1: please check</h2>
<h3>Limits we have no source for</h3>
<p>These are our real questions. Is each limit right?</p>
<table><tr><th>Limit and what it does</th><th>Your answer</th></tr>"""
    ]
    count = 0
    for limit, effect in open_limits:
        count += 1
        parts.append(f"<tr><td><b>{count}. {escape(limit)}</b><br>{escape(effect)}</td><td>{answer(count)}</td></tr>")
    parts.append("</table>\n<h3>Limits taken from a source</h3>")
    for table in tables:
        count += 1
        values = "".join(f"<li>{escape(value)}</li>" for value in table.values)
        parts.append(
            f"<article><h4>{count}. {escape(table.title)}</h4><p>{escape(table.effect)}</p>"
            f"<ul>{values}</ul><p><b>Source:</b> {source_line(table.source)}</p>{answer(count)}</article>"
        )
    order = [*TOPICS.values(), "Food label", "Tips for groups"]
    for topic in dict.fromkeys(order + [row.topic for row in official]):
        group = [row for row in official if row.topic == topic]
        if group:
            parts.append(f"<h3>Official advice: {escape(topic)}</h3>")
        for row in group:
            count += 1
            parts.append(card(row, count, False))
    parts.append(
        "<h2>Part 2: the app’s own sentences about health</h2>\n<p>These words are ours. "
        "Could any of them mislead, given the rule under it?</p>"
    )
    for row in own:
        count += 1
        parts.append(card(row, count, True))
    items = "".join(f"<li>{escape(words)}</li>" for words in plain)
    parts.append(
        f"<h2>Part 3: all other words (optional)</h2>\n<details><summary>Show {len(plain)} lines"
        f"</summary><ul>{items}</ul></details>\n</main></body></html>\n"
    )
    return "\n".join(parts)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("project", type=Path, help="the project folder to read")
    parser.add_argument("--output", type=Path, default=Path("expert-review.html"), help="the page to write")
    parser.add_argument("--placements", type=Path, default=PLACEMENTS)
    args = parser.parse_args(argv)
    try:
        placements = json.loads(args.placements.read_text(encoding="utf-8"))
        review = collect(args.project, placements)
        args.output.write_text(render(review), encoding="utf-8", newline="\n")
    except (OSError, ValueError, SyntaxError, KeyError, TypeError, AttributeError, ET.ParseError) as error:
        print(f"Could not make the expert page.\n{error}", file=sys.stderr)
        return 1
    print(
        f"Wrote {args.output}: Part 1 has {len(review['open_limits'])} limits without a source, "
        f"{len(review['tables'])} limit tables and {len(review['official'])} official lines; "
        f"Part 2 has {len(review['own'])} lines; Part 3 has {len(review['plain'])}."
    )
    return 0


if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(errors="replace")
    sys.exit(main())
