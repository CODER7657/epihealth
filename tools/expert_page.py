"""Generate the offline expert review sheet. Run with --output PATH to choose a file."""
import argparse
import ast
from dataclasses import dataclass
from hashlib import sha256
from html import escape
import json
from pathlib import Path
import re
import sys
from urllib.parse import urlsplit
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
DATA = Path(__file__).resolve().parent
BACKEND = "backend/epihealth/"
ANDROID = "android/app/src/main/"
APP = ANDROID + "kotlin/io/github/coder7657/epihealth/"
CORE = "android/core/src/main/kotlin/io/github/coder7657/epihealth/core/"
STRINGS = ANDROID + "res/values/strings.xml"


class ReviewError(ValueError):
    pass


@dataclass(frozen=True)
class Source:
    name: str
    url: str = ""
    checked: str = ""


@dataclass(frozen=True)
class Row:
    words: str
    where: str
    when: str
    location: str
    source: Source | None = None


def scan(root):
    """Watch production files even where wording is built from code or markup."""
    groups = (
        ("android", ("*/src/main/**/*.kt", "*/src/main/**/values*/*.xml", "*/src/main/AndroidManifest.xml")),
        ("backend", ("epihealth/**/*.py", "epihealth/**/*.json")),
        ("web", ("*.html", "src/**/*", "public/**/*.html")),
    )
    paths = {
        path for folder, patterns in groups for pattern in patterns
        for path in (root / folder).glob(pattern)
        if path.is_file() and path.suffix in {".xml", ".kt", ".py", ".json", ".html", ".tsx", ".ts", ".js", ".jsx", ".css"}
        and not path.name.endswith((".test.ts", ".test.tsx", ".spec.ts", ".spec.tsx"))
        and path.name not in {"fixtures.ts", "area-cases.json", "zone-check-cases.json"}
    }
    paths.add(root / "README.md")
    return {path.relative_to(root).as_posix(): path.read_text(encoding="utf-8") for path in sorted(paths)}


def fingerprints(files):
    return {path: sha256(text.encode("utf-8")).hexdigest() for path, text in files.items()}


def capture(text, pattern, path):
    matches = list(re.finditer(pattern, text, re.MULTILINE))
    if len(matches) != 1:
        raise ReviewError(f"Cannot find a unique entry in {path} for {pattern!r}")
    match = matches[0]
    return match.group(1), f"{path}:{text.count(chr(10), 0, match.start(1)) + 1}"


def assignment(tree, name):
    for node in tree.body:
        if isinstance(node, ast.AnnAssign) and node.target.id == name:
            return node.value
        if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == name for t in node.targets):
            return node.value
    raise ReviewError(f"Missing Python setting {name}")


def members(node):
    if not isinstance(node, ast.Dict) or any(key is None for key in node.keys):
        raise ReviewError("Expected a literal dictionary")
    result = {ast.literal_eval(key): value for key, value in zip(node.keys, node.values)}
    if len(result) != len(node.keys):
        raise ReviewError("Duplicate dictionary key")
    return result


def source_url(source):
    if source is None or not source.name.strip() or re.search(r'[\s\x00-\x1f\x7f\\<>"\x27]', source.url):
        return ""
    try:
        url = urlsplit(source.url)
        return source.url if url.scheme == "https" and url.hostname and url.username is None else ""
    except ValueError:
        return ""


def collect(files):
    rows, thresholds = [], []
    sources = {}
    placements = json.loads((DATA / "expert_placements.json").read_text(encoding="utf-8"))

    def origin(path, node):
        return f"{path}:{node.lineno}"

    def add(path, pattern, where, when, source=None):
        words, location = capture(files[path], pattern, path)
        rows.append(Row(words, where, when, location, sources.get(source)))

    path = BACKEND + "advice.py"
    tree = ast.parse(files[path], filename=path)
    checked = ast.literal_eval(assignment(tree, "CHECKED_ON"))
    advice = members(assignment(tree, "ADVICE"))
    for hazard, node in advice.items():
        if hazard not in placements["hazards"]:
            raise ReviewError(f"Unplaced health advice for {hazard} in {path}")
        fields = members(node)
        if set(fields) - {"intro", "items", "source"}:
            raise ReviewError(f"Unplaced advice field for {hazard} in {path}")
        raw = members(fields["source"]) if "source" in fields else {}
        date = raw.get("checked_on")
        sources[hazard] = Source(
            ast.literal_eval(raw["name"]) if "name" in raw else "",
            ast.literal_eval(raw["url"]) if "url" in raw else "",
            checked if isinstance(date, ast.Name) and date.id == "CHECKED_ON"
            else ast.literal_eval(date) if date else "",
        )
        items = fields["items"].elts
        entries = ([fields["intro"]] if "intro" in fields else []) + items
        if not items:
            raise ReviewError(f"No advice items for {hazard} in {path}")
        for index, item in enumerate(entries):
            where = "Website → public warning card. Android → What to do / More → advice rows."
            if index == 0 or ("intro" in fields and index == 1):
                where += " Android → home, under the main warning, when it wins and the dial is at Now."
            rows.append(Row(ast.literal_eval(item), where, placements["hazards"][hazard],
                            origin(path, item), sources[hazard]))

    readme = files["README.md"]

    def cited(label):
        return capture(readme, r"\[" + re.escape(label) + r"\]\(([^)]+)\)", "README.md")[0]

    path = BACKEND + "city.py"
    city = ast.parse(files[path], filename=path)
    cities = [node for node in ast.walk(city) if isinstance(node, ast.Call)
              and isinstance(node.func, ast.Name) and node.func.id == "City"]
    for entry in cities:
        config = {arg.arg: arg.value for arg in entry.keywords}
        region = ast.literal_eval(config["name"])
        plan = ast.literal_eval(config["heat_plan"])
        heat_source = Source(plan, cited("Ahmedabad Heat Action Plan 2018") if region == "Ahmedabad" else "")
        for level in config["heat_levels"].elts:
            cutoff, severity, label = map(ast.literal_eval, level.args)
            when = "Highest matching level wins. The hottest of the available daily forecast and fresh reading sets the day's warning."
            thresholds.append(Row(f"{region}: > {cutoff:g} °C — {label} ({severity})",
                                  "Heat warnings on Android and the website", when, origin(path, level), heat_source))
            rows.append(Row(label, "Website → heat warning card. Android → Sources and safety.",
                            f"When this heat level wins (above {cutoff:g} °C).",
                            origin(path, level.args[2])))

    sources["aqi"] = Source("CPCB calculator", cited("CPCB calculator"))
    sources["method"] = Source("CPCB method", cited("CPCB method"))
    path = BACKEND + "aqi.py"
    tree = ast.parse(files[path], filename=path)
    bands, names = (assignment(tree, name) for name in ("INDEX_BANDS", "CATEGORIES"))
    for (low, high), label in zip(ast.literal_eval(bands), ast.literal_eval(names), strict=True):
        thresholds.append(Row(f"{low}–{high}: {label}", "Air index on the website and server",
                              "When a pollutant index or overall index falls in this band.",
                              origin(path, bands), sources["aqi"]))

    path = BACKEND + "conditions.py"
    tree = ast.parse(files[path], filename=path)
    for setting, label, src in (
        ("AIR_CAUTION_FROM", "Air caution", Source("Project choice in README.md")),
        ("AIR_DANGER_FROM", "Air danger", Source("Project choice in README.md")),
        ("UV_ADVICE_FROM", "Sun advice", sources["uv"]),
    ):
        node = assignment(tree, setting)
        thresholds.append(Row(f"{label}: ≥ {ast.literal_eval(node)}", "Android and website warnings",
                              "With a fresh reading. Air uses the worst pollutant index.",
                              origin(path, node), src))

    path = CORE + "Readings.kt"
    for function, enum, src in (("sunLevel", "SunLevel", Source("World Health Organization")),
                                 ("airLevel", "AirLevel", sources["aqi"])):
        block, location = capture(files[path], rf"fun {function}\(index: Int\) =\s*when \{{([^}}]+)\}}", path)
        lower = 0
        index_name = "sun" if enum == "SunLevel" else "air"
        for upper, name in re.findall(rf"index <= (\d+) -> {enum}\.(\w+)", block):
            thresholds.append(Row(f"{index_name.capitalize()} {lower}–{upper}: {name.replace('_', ' ').title()}",
                                  f"Android → {index_name} reading", "Sun uses the rounded index. Air uses the integer index.",
                                  location, src))
            lower = int(upper) + 1
        last = re.search(rf"else -> {enum}\.(\w+)", block)[1]
        thresholds.append(Row(f"{index_name.capitalize()} ≥ {lower}: {last.title()}", f"Android → {index_name} reading",
                              "Sun uses the rounded index. Air uses the integer index.", location, src))

    words, location = capture(files[CORE + "Answers.kt"], r"val MODERATE_AIR = (\d+\.\.\d+)", CORE + "Answers.kt")
    thresholds.append(Row(f"Air: {words.replace('..', '–')}", "Android → Take care with the air",
                          "An air warning in this band is classed as Take care unless it is already danger.",
                          location, Source("Project choice in Android code")))
    words, location = capture(files[path], r"val SunLevel.isStrong get\(\) = (this >= SunLevel\.\w+)", path)
    thresholds.append(Row(f"Strong sun: {words.removeprefix('this >= SunLevel.').replace('_', ' ').title()} or higher",
                          "Android → home, under No heat warning", "At Now, using the rounded sun index.",
                          location, Source("World Health Organization bands; app display rule")))

    path = APP + "SugarPage.kt"
    block, _ = capture(files[path], r"private val DRINKS_IN_HEAT =([\s\S]+?)(?=\n/\*\*)", path)
    items = re.search(r"listOf\(([\s\S]*?)\),\s*source", block)[1]
    source = re.search(r"Source\(([\s\S]*?)\)", block)[1]

    def kotlin_text(expression):
        return "".join(json.loads(token) for token in re.findall(r'"(?:[^"\\]|\\.)*"', expression))

    name, url, date = (kotlin_text(part) for part in source.rstrip().rstrip(",").split(","))
    for item in re.finditer(r'("(?:[^"\\]|\\.)*"(?:\s*\+\s*"(?:[^"\\]|\\.)*")*)\s*,', items):
        literal, location = capture(files[path], "(" + re.escape(item[1]) + ")", path)
        rows.append(Row(kotlin_text(literal), "Android → Food label → sugar result",
                        "After a sugar calculation, when there is a heat warning or an affecting heat zone.",
                        location, Source(name, url, date)))

    locators = placements["android"]
    seen = set()
    for item in ET.fromstring(files[STRINGS]):
        key = item.attrib.get("name")
        if item.tag != "string" or not key or key in seen or len(item):
            raise ReviewError(f"Unplaced Android resource {key!r} in {STRINGS}")
        seen.add(key)
        if key in placements["non_health_android"]:
            continue
        if key not in locators:
            raise ReviewError(f"Unplaced health line {key!r} in {STRINGS}")
        where, when, *cite = locators[key]
        _, location = capture(files[STRINGS], rf'(<string name="{re.escape(key)}")', STRINGS)
        rows.append(Row(item.text or "", where, when, location, sources[cite[0]] if cite else None))
    if seen != set(locators) | set(placements["non_health_android"]):
        raise ReviewError("Android entries were removed. Update expert_placements.json.")

    for path, entries in placements["code"].items():
        for pattern, where, when, *cite in entries:
            add(path, pattern, where, when, *cite)
    return rows, thresholds


STYLE = """
body { color: #000; background: #fff; max-width: 46rem; margin: auto; padding: 1rem;
       font: 1rem/1.45 system-ui, sans-serif; overflow-wrap: anywhere; }
a { color: inherit; } p { margin: .35em 0; } h3 { font-size: 1em; margin: 0; }
article { border-top: 1px solid; padding: .55em 0; }
fieldset { padding: 0; margin: .35em 0 0; border: 0; min-width: 0; }
label { display: inline-block; margin-right: .8em; }
.comment { display: flex; gap: .5em; margin: .25em 0 0; }
.comment input { flex: 1; min-width: 0; border: 0; border-bottom: 1px solid; font: inherit; }
input[type=checkbox] { appearance: none; width: 1em; height: 1em; margin: 0 .25em 0 0;
                       vertical-align: -.1em; border: 1px solid; }
input[type=checkbox]:checked { background: #000; box-shadow: inset 0 0 0 2px #fff; }
@page { size: A4; margin: 13mm; }
@media print {
  body { max-width: none; padding: 0; font-size: 10pt; }
  article { break-inside: avoid; } h2 { break-after: avoid; }
  input { print-color-adjust: exact; }
}
"""


def render(rows, thresholds):
    def card(row, number):
        url = source_url(row.source)
        source = escape(row.source.name) if row.source and row.source.name else "No source listed"
        link = f'<a href="{escape(url)}">{escape(url)}</a>' if url else "No source link listed"
        checked = f" · Check date in the project: {escape(row.source.checked)}" if row.source and row.source.checked else ""
        options = " ".join(f'<label><input type="checkbox"> {word}</label>'
                           for word in ("right", "wrong", "needs a change"))
        return f"""<article aria-labelledby="line-{number}">
<h3 id="line-{number}">{escape(row.words)}</h3>
<p><b>Where</b> {escape(row.where)}<br><b>When</b> {escape(row.when)}</p>
<p><b>Source</b> {source} · {link}{checked}<br><b>In the project</b> {escape(row.location)}</p>
<fieldset><legend>Review</legend>{options}
<label class="comment">Comment <input type="text" aria-describedby="line-{number}"></label></fieldset>
</article>"""

    missing = [row for row in rows if not source_url(row.source)]
    sourced = [row for row in rows if source_url(row.source)]
    sections = (
        ("Warning: lines without a source or link", missing),
        ("Lines with a source and link", sourced),
        ("Thresholds the app uses", thresholds),
    )
    parts = [f"""<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>EpiHealth expert review</title><style>{STYLE}</style><main>
<h1>EpiHealth expert review</h1>
<p>Nothing on this sheet has been reviewed by health or nutrition experts yet.
The app shows lines from official sources as general information. It does not give medical advice.</p>
<p>Mark a box and leave a comment for each line you review. You can fill the sheet here or print it.
Placeholders in the wording stand for values filled in by the app or website.</p>
<p>{len(rows)} lines · {len(missing)} without a source or link · {len(thresholds)} threshold entries</p>"""]
    number = 0
    for heading, group in sections:
        parts.append(f"<section><h2>{heading}</h2>")
        if not group:
            parts.append("<p>No entries.</p>")
        for row in group:
            number += 1
            parts.append(card(row, number))
        parts.append("</section>")
    parts.append("</main></html>\n")
    return "\n".join(parts), len(missing)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT, help="EpiHealth checkout to inspect")
    parser.add_argument("--output", type=Path, default=ROOT / "expert-review.html")
    args = parser.parse_args(argv)
    try:
        files = scan(args.root)
        expected = json.loads((DATA / "expert_sources.json").read_text(encoding="utf-8"))
        actual = fingerprints(files)
        changed = sorted(path for path in actual.keys() | expected.keys() if actual.get(path) != expected.get(path))
        if changed:
            raise ReviewError("Unplaced health line or changed input. Check the wording and when it appears, "
                              "then update the review inventory: " + ", ".join(changed))
        rows, thresholds = collect(files)
        page, missing = render(rows, thresholds)
        with args.output.open("x", encoding="utf-8", newline="\n") as output:
            output.write(page)
    except (OSError, ValueError, SyntaxError, KeyError, AttributeError, TypeError, ET.ParseError) as error:
        print(f"Could not make the expert page. {error}. Check the input files and choose a new output path.", file=sys.stderr)
        return 1
    print(f"Wrote {args.output} ({len(rows)} lines, {missing} without a source or link, {len(thresholds)} threshold entries).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
