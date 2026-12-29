"""Make one printable page of every health line in the project, for experts to check.

    python tools/expert_page.py PROJECT_FOLDER --output expert-review.html

The texts are read from the project's files. Where and when each one is seen is in
expert_placements.json. A new text that is in neither its health list nor its
"not health" list stops the script, so that nothing is left out without a decision.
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
        rows.append(Row(words, where, when, line_of(OFFICIAL, text, match.start(2)), sources[key]))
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
        "heatplan": readme_source(files, "Ahmedabad Heat Action Plan 2018"),
    }
    drinks = re.search(r'Source\(\s*"([^"]*)",\s*"([^"]*)",\s*"([^"]*)"', files.get(APP + "SugarPage.kt", ""))
    if drinks:
        found["drinks"] = Source(*drinks.groups())
    return found


def resource_words(element):
    text = "".join(element.itertext()).strip()
    if len(text) > 1 and text[0] == text[-1] == '"':
        text = text[1:-1]
    return unescape(text).replace("%%", "%")


def resource_rows(files, placements, sources, problems):
    rows = []
    for path, text in files.items():
        if not path.endswith(".xml"):
            continue
        for element in ET.fromstring(text.encode("utf-8")):
            if element.tag not in ("string", "plurals", "string-array"):
                continue
            key = element.get("name", "")
            if key in placements["not_health_android"]:
                continue
            at = re.search(rf'name="{re.escape(key)}"', text)
            location = line_of(path, text, at.start()) if at else path
            parts = [element] if element.tag == "string" else list(element)
            for part in parts:
                if key not in placements["android"]:
                    problems.append(f"{location}  string {key!r}: {resource_words(part)}")
                    continue
                where, when, *cite = placements["android"][key]
                if cite and cite[0] not in sources:
                    raise ReviewError(f"String {key!r} names the source {cite[0]!r}, which the project lacks")
                rows.append(Row(resource_words(part), where, when, location, sources[cite[0]] if cite else None))
    return rows


def code_rows(code, placements, sources, problems):
    rows = []
    for path, text in code.items():
        for offset, words in literals(path, text):
            if not is_prose(words) or words in placements["not_health_code"]:
                continue
            location = line_of(path, text, offset)
            if words not in placements["code"]:
                problems.append(f"{location}  text in code: {words}")
                continue
            where, when, *cite = placements["code"][words]
            rows.append(Row(words, where, when, location, sources.get(cite[0]) if cite else None))
    return rows


def thresholds(files, sources):
    rows = []

    def add(words, where, when, location, source=None):
        rows.append(Row(words, where, when, location, source))

    path = BACKEND + "city.py"
    cities = [
        node
        for node in ast.walk(ast.parse(files[path]))
        if isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id == "City"
    ]
    if not cities:
        raise ReviewError(f"Cannot find a city in {path}")
    for city in cities:
        settings = {item.arg: item.value for item in city.keywords}
        region, plan = (ast.literal_eval(settings[key]) for key in ("name", "heat_plan"))
        source = (
            readme_source(files, "Ahmedabad Heat Action Plan 2018", plan) if region == "Ahmedabad" else Source(plan)
        )
        for level in settings["heat_levels"].elts:
            cutoff, severity, label = map(ast.literal_eval, level.args)
            add(
                f"Heat, {region}: above {cutoff:g} °C is “{label}” ({severity})",
                "Android and website",
                "The day’s highest temperature, forecast or measured.",
                f"{path}:{level.lineno}",
                source,
            )

    cpcb = sources["aqi"]
    path = BACKEND + "aqi.py"
    tree = ast.parse(files[path])
    bands = assigned(tree, path, "INDEX_BANDS")
    names = ast.literal_eval(assigned(tree, path, "CATEGORIES"))
    values = ast.literal_eval(bands)
    if len(values) != len(names):
        raise ReviewError(f"Air bands and names in {path} do not match")
    for (low, high), name in zip(values, names):
        add(
            f"Air index {low}–{high}: {name}",
            "Android and website",
            "A pollutant or overall index in this band.",
            f"{path}:{bands.lineno}",
            cpcb,
        )

    for setting, label, source in (
        ("AIR_CAUTION_FROM", "Air warning “Take care” from index", None),
        ("AIR_DANGER_FROM", "Air warning “Danger” from index", None),
        ("UV_ADVICE_FROM", "Sun advice from UV index", sources.get("uv")),
    ):
        match, location = number(files, BACKEND + "conditions.py", rf"(?m)^{setting}\s*=\s*(\d+)")
        add(f"{label} {match[1]}", "Android and website warnings", "With a fresh reading.", location, source)

    path = CORE + "Readings.kt"
    for function, enum, title, source in (
        ("sunLevel", "SunLevel", "UV index", sources.get("uv")),
        ("airLevel", "AirLevel", "Air index", cpcb),
    ):
        match, location = number(files, path, rf"fun {function}\(index: Int\)\s*=\s*when\s*\{{([^}}]+)\}}")
        lower = 0
        band = rf"(?:index\s*<=\s*(\d+)|else)\s*->\s*{enum}\.(\w+)"
        for upper, name in re.findall(band, match[1]):
            span = f"{lower}–{upper}" if upper else f"{lower} and above"
            add(
                f"{title} {span}: {name.replace('_', ' ').lower()}",
                "Android → readings",
                "The word shown beside the reading.",
                location,
                source,
            )
            lower = int(upper or 0) + 1
        if not lower:
            raise ReviewError(f"Cannot read the bands of {function} in {path}")

    match, location = number(files, path, r"SunLevel\.isStrong get\(\)\s*=\s*this >= SunLevel\.(\w+)")
    add(
        f"“The sun is very strong now” from the level {match[1].replace('_', ' ').lower()}",
        "Android → home",
        "When there is no heat warning.",
        location,
    )
    match, location = number(files, CORE + "Answers.kt", r"val MODERATE_AIR\s*=\s*(\d+\.\.\d+)")
    add(
        f"Air index {match[1].replace('..', '–')} is shown as “Take care with the air”",
        "Android → home",
        "Unless the air warning is already a danger.",
        location,
    )

    salt, location = number(files, CORE + "Food.kt", r'val SALT_A_DAY_G\s*=\s*BigDecimal\("([\d.]+)"\)')
    sodium, _ = number(files, CORE + "Food.kt", r'val SODIUM_A_DAY_MG\s*=\s*BigDecimal\("([\d.]+)"\)')
    for words, source_id in (
        (f"Salt for adults: {salt[1]} g a day", "L04"),
        (f"Sodium for adults: {sodium[1]} mg a day", "L05"),
    ):
        add(
            words,
            "Android → Food label",
            "Used to work out the part of a day’s limit in a serving or pack.",
            location,
            sources.get(source_id),
        )
    for source_id, words in (
        ("L01", "Sugar for adults: less than 5% of the day’s energy"),
        ("L03", "Free sugars: less than 10% of the day’s energy"),
    ):
        if source_id in sources:
            add(
                words,
                "Android → Food label",
                "Shown as an official line. The app works out no daily amount from it.",
                OFFICIAL,
                sources[source_id],
            )
    match, location = number(files, CORE + "Sugar.kt", r"const val GRAMS_IN_CUBE\s*=\s*([\d.]+)")
    add(
        f"One sugar cube in the picture stands for {float(match[1]):g} g of sugar",
        "Android → Food label",
        "The picture of sugar cubes.",
        location,
    )
    return rows


def collect(root, placements):
    files = read(root)
    problems = []
    rows, sources, advice_left = advice_rows(files, placements, problems)
    official, official_left = official_rows(files, placements, sources, problems)
    rows += official
    sources.update(extra_sources(files))
    rows += resource_rows(files, placements, sources, problems)
    code = {path: text for path, text in files.items() if not path.endswith((".xml", ".md"))}
    code[ADVICE], code[OFFICIAL] = advice_left, official_left
    rows += code_rows(code, placements, sources, problems)
    if problems:
        raise ReviewError(
            f"{len(problems)} texts are not placed. For each one, say in {PLACEMENTS.name} where and when it is "
            "seen, or list it as not about health:\n  " + "\n  ".join(problems)
        )
    return merge(rows), thresholds(files, sources)


def merge(rows):
    """The same words are reviewed once; every place they are seen is kept. A source of one covers all."""
    merged = {}
    for row in rows:
        kept = merged.setdefault(row.words, row)
        if kept is row:
            continue
        if not kept.sourced and row.sourced:
            kept.source = row.source
        for part in ("where", "when", "location"):
            if getattr(row, part) not in getattr(kept, part):
                setattr(kept, part, f"{getattr(kept, part)} · {getattr(row, part)}")
    return list(merged.values())


STYLE = """
body { color: #000; background: #fff; max-width: 46rem; margin: auto; padding: 1rem;
       font: 1rem/1.45 system-ui, sans-serif; overflow-wrap: anywhere; }
a { color: inherit; } p { margin: .35em 0; } h3 { font-size: 1.05em; margin: 0; }
article { border-top: 1px solid; padding: .55em 0; }
label { display: inline-block; margin-right: 1em; padding: .2em 0; }
input[type=checkbox] { appearance: none; width: 1.1em; height: 1.1em; margin: 0 .3em 0 0;
                       vertical-align: -.2em; border: 1px solid; }
input[type=checkbox]:checked { background: #000; box-shadow: inset 0 0 0 2px #fff; }
.comment { display: flex; gap: .5em; margin-right: 0; }
.comment input { flex: 1; min-width: 0; border: 0; border-bottom: 1px solid; font: inherit; }
@page { size: A4; margin: 13mm; }
@media print {
  body { max-width: none; padding: 0; font-size: 10pt; }
  article { break-inside: avoid; } h2, h3 { break-after: avoid; }
  input { print-color-adjust: exact; -webkit-print-color-adjust: exact; }
}
"""


def card(row, number):
    name = escape(row.source.name) if row.source and row.source.name.strip() else "No source"
    link = f'<a href="{escape(row.source.link)}">{escape(row.source.link)}</a>' if row.sourced else "no link"
    date = f" · {escape(row.source.date)}" if row.source and row.source.date else ""
    boxes = " ".join(f'<label><input type="checkbox"> {word}</label>' for word in ("right", "wrong", "needs a change"))
    return f"""<article aria-labelledby="line-{number}">
<h3 id="line-{number}">{number}. {escape(row.words)}</h3>
<p><b>Where:</b> {escape(row.where)}<br><b>When:</b> {escape(row.when)}</p>
<p><b>Source:</b> {name} · {link}{date}<br><small>In the project: {escape(row.location)}</small></p>
<p>{boxes}</p>
<label class="comment">Comment <input type="text" aria-describedby="line-{number}"></label>
</article>"""


def render(rows, limits):
    missing = [row for row in rows if not row.sourced]
    total = len(rows) + len(limits)
    minutes = -(-total * SECONDS_PER_LINE // 60)
    parts = [
        f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>EpiHealth: lines for expert review</title><style>{STYLE}</style></head><body><main>
<h1>EpiHealth: lines for expert review</h1>
<p><b>No health or nutrition expert has reviewed anything here yet.</b></p>
<p>The app and website show lines from official sources, and their own short words about warnings and missing
data. They give no medical advice.</p>
<p>There are {len(rows)} lines and {len(limits)} limits. At about half a minute each, the review takes about
{minutes} minutes. You can do it in parts.</p>
<p>For each one tick “right”, “wrong” or “needs a change”, and write a comment if you like. {TEMPLATE_NOTE}</p>
<p>To send it back: print this page and write on it, or tick and type here and then choose Print, “Save as PDF”
(the page does not save by itself). Send the PDF, or photos of the paper, to the person who gave you this page.</p>"""
    ]
    count = 0
    for heading, note, group in (
        (
            f"Warning: {len(missing)} lines without a source",
            ("These have no official source and link in the project. Please look at them first."),
            missing,
        ),
        (f"{len(rows) - len(missing)} lines with a source", "", [row for row in rows if row.sourced]),
        (
            f"{len(limits)} limits the app uses",
            (
                "Heat, air, sun, salt and sugar. Where it says “No source”, the limit is the project’s own choice "
                "or has no link."
            ),
            limits,
        ),
    ):
        parts.append(f"<section><h2>{heading}</h2><p>{note}</p>")
        if not group:
            parts.append("<p>None.</p>")
        for row in group:
            count += 1
            parts.append(card(row, count))
        parts.append("</section>")
    parts.append("</main></body></html>\n")
    return "\n".join(parts)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("project", type=Path, help="the project folder to read")
    parser.add_argument("--output", type=Path, default=Path("expert-review.html"), help="the page to write")
    parser.add_argument("--placements", type=Path, default=PLACEMENTS)
    args = parser.parse_args(argv)
    try:
        placements = json.loads(args.placements.read_text(encoding="utf-8"))
        rows, limits = collect(args.project, placements)
        args.output.write_text(render(rows, limits), encoding="utf-8", newline="\n")
    except (OSError, ValueError, SyntaxError, KeyError, TypeError, AttributeError, ET.ParseError) as error:
        print(f"Could not make the expert page.\n{error}", file=sys.stderr)
        return 1
    missing = sum(not row.sourced for row in rows)
    print(f"Wrote {args.output}: {len(rows)} lines ({missing} without a source), {len(limits)} limits.")
    return 0


if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(errors="replace")
    sys.exit(main())
