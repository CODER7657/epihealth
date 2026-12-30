"""Small made-up project folders: nothing here reads the real project."""

import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import expert_page as page

XML = "<resources>{}</resources>"
ADVICE = """CHECKED_ON = "2026-01-01"
ADVICE = {
    "heat": {
        "intro": "Drink water often.",
        "items": ["Stay in shade today."],
        "source": {"name": "Ministry", "url": "https://example.org/heat", "checked_on": CHECKED_ON},
    },
    "uv": {
        "items": ["Seek shade."],
        "source": {"name": "WHO", "url": "https://example.org/uv", "checked_on": CHECKED_ON},
    },
}
"""
PROJECT = {
    page.STRINGS: XML.format(
        '<string name="warn">Heat danger</string><string name="water">Drink water often.</string>'
        '<string name="ok">Open settings</string>'
    ),
    page.OFFICIAL: """const val LINES_CHECKED_ON = "2026-01-02"
val L01 = OfficialLine("L01", "Eat less " +
    "salt each day.", "ICMR", "https://example.org/salt", "2024")
val L04 = OfficialLine("L04", "Salt at most 5 g.", "ICMR", "https://example.org/salt", "2024")
val L05 = OfficialLine("L05", "Sodium under 2000 mg.", "WHO", "https://example.org/sodium", "2024")
""",
    page.ADVICE: ADVICE,
    page.BACKEND + "city.py": """City(name="Ahmedabad", heat_plan="Town plan",
     heat_levels=(HeatLevel(45.0, "danger", "Red heat alert"),))
""",
    page.BACKEND + "aqi.py": 'INDEX_BANDS = ((0, 50),)\nCATEGORIES = ("Good",)\n',
    page.BACKEND + "conditions.py": "AIR_CAUTION_FROM = 101\nAIR_DANGER_FROM = 301\nUV_ADVICE_FROM = 3\n",
    page.CORE + "Readings.kt": """fun sunLevel(index: Int) = when { index <= 2 -> SunLevel.LOW
    else -> SunLevel.HIGH }
fun airLevel(index: Int) = when { index <= 50 -> AirLevel.GOOD
    else -> AirLevel.POOR }
val SunLevel.isStrong get() = this >= SunLevel.HIGH
""",
    page.CORE + "Answers.kt": "val MODERATE_AIR = 101..200\n",
    page.CORE + "Food.kt": 'val SALT_A_DAY_G = BigDecimal("5")\nval SODIUM_A_DAY_MG = BigDecimal("2000")\n',
    page.CORE + "Sugar.kt": "const val GRAMS_IN_CUBE = 4.0\n",
    "README.md": "[CPCB calculator](https://example.org/aqi)\n"
    "[Ahmedabad Heat Action Plan, 2019 update](https://example.org/plan)\n",
}
PLACED = {
    "hazards": {"heat": "A heat warning.", "uv": "A sun warning."},
    "lines": {key: ["Food page", "After a salt number."] for key in ("L01", "L04", "L05")},
    "android": {"warn": ["Home", "Heat danger."], "water": ["Notification", "Under an alert."]},
    "not_health_android": {"ok": "Open settings"},
    "optional": [],
    "code": {},
    "not_health_code": ["Red heat alert", "Town plan"],
}


def make(tmp_path, changes=(), placed=None):
    root = tmp_path / "project"
    for name, text in {**PROJECT, **dict(changes)}.items():
        if text is None:
            continue
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
    placements = tmp_path / "placements.json"
    placements.write_text(json.dumps({**PLACED, **(placed or {})}), encoding="utf-8")
    return root, placements


def run(tmp_path, changes=(), placed=None):
    root, placements = make(tmp_path, changes, placed)
    output = tmp_path / "page.html"
    code = page.main([str(root), "--output", str(output), "--placements", str(placements)])
    return code, output.read_text(encoding="utf-8") if output.exists() else ""


def parts(html):
    """(limits without a source, the rest of Part 1, Part 2, Part 3)"""
    first, rest = html.split("<h2>Part 2")
    second, third = rest.split("<h2>Part 3")
    table, advice = first.split("<h3>Limits taken from a source</h3>")
    return table, advice, second, third


def test_each_text_is_in_its_part(tmp_path, capsys):
    code, html = run(tmp_path)
    assert code == 0
    assert "5 limits without a source, 6 limit tables and 6 official lines" in capsys.readouterr().out
    _, advice, own, plain = parts(html)
    assert "Eat less salt each day." in advice and "Stay in shade today." in advice
    assert "Official advice: Heat" in advice and "Official advice: Food label" in advice
    assert 'href="https://example.org/salt"' in advice
    assert "Heat danger</h4>" in own and "<b>Rule:</b> Heat danger." in own
    assert "<li>Open settings</li>" in plain and "checkbox" not in plain
    assert "<details>" in plain and "<details open" not in plain
    assert "No health or nutrition expert has reviewed" in html


def test_limits_without_a_source_come_first_with_what_they_do(tmp_path):
    table, advice, _, _ = parts(run(tmp_path)[1])
    for words in ("from index 101", "from index 301", "101–200", "level “high”", "for 4 g of sugar"):
        assert words in table
    assert table.count("needs a change</label>") == table.count("<tr><td>") == 5
    for words in ("Above 45 °C", "0–50: Good", "3 and above: high", "5 g a day", "2000 mg a day"):
        assert words in advice
    assert "https://example.org/aqi" in advice


def test_a_table_without_a_link_becomes_a_question(tmp_path):
    table, advice, _, _ = parts(run(tmp_path, {"README.md": "no links"})[1])
    assert "Air index bands: 0–50: Good" in table and "Air index bands" not in advice


def test_android_air_bands_that_differ_from_the_servers_are_shown(tmp_path):
    advice = parts(run(tmp_path)[1])[1]
    assert "In the Android app only: from 51: poor" in advice


def test_an_optional_line_goes_to_part_three(tmp_path):
    _, _, own, plain = parts(run(tmp_path, placed={"optional": ["warn"]})[1])
    assert "Heat danger" not in own and "<li>Heat danger</li>" in plain


def test_rules_show_the_projects_own_numbers(tmp_path):
    placed = {"android": {**PLACED["android"], "warn": ["Home", "Above {HEAT_DANGER} °C or {AIR_DANGER}."]}}
    assert "Above 45 °C or 301." in run(tmp_path, placed=placed)[1]


def test_same_words_are_reviewed_once_and_keep_both_places(tmp_path):
    html = run(tmp_path)[1]
    assert html.count(". Drink water often.</h4>") == 1
    assert "Notification" in html and "Website → warning card" in html


def test_changed_wording_of_a_not_health_string_is_flagged_until_noted(tmp_path, capsys):
    changes = {page.STRINGS: PROJECT[page.STRINGS].replace("Open settings", "Stay indoors")}
    assert run(tmp_path, changes)[0] == 1
    error = capsys.readouterr().err
    assert "'Open settings'" in error and "now says: Stay indoors" in error
    assert run(tmp_path, changes, {"not_health_android": {"ok": "Stay indoors"}})[0] == 0


@pytest.mark.parametrize(
    "name,text,expected",
    [
        (page.STRINGS, XML.format('<string name="fresh">Boil your water</string>'), "Boil your water"),
        (
            "android/app/src/main/res/values/more.xml",
            XML.format('<string name="more">Wear a mask</string>'),
            "Wear a mask",
        ),
        (
            page.APP + "New.kt",
            'val a = "image/*"\nval b = "Sleep under " +\n "a net."\n/* end */\n',
            "Sleep under a net.",
        ),
        (page.BACKEND + "new.py", 'x = f"Air is {1}, stay in"\n', "Air is {…}, stay in"),
        ("web/src/New.tsx", "export const A = () => <p>Don't go outside.</p>;\n", "Don't go outside."),
        (page.OFFICIAL, PROJECT[page.OFFICIAL] + 'val L99 = OfficialLine("L99", "New words.", "A", "u", "d")\n', "L99"),
        (page.ADVICE, ADVICE.replace('"heat"', '"flood"'), "flood"),
    ],
)
def test_a_new_line_that_is_not_placed_stops_the_script(tmp_path, capsys, name, text, expected):
    code, html = run(tmp_path, {name: text})
    error = capsys.readouterr().err
    assert code == 1 and not html
    assert "not placed" in error and expected in error


def test_a_source_written_over_two_lines_is_found():
    text = 'Source(\n  "Ministry",\n  "https://example.org/" +\n      "a%20b.pdf",\n  "2026-01-01",\n)'
    found = page.extra_sources({"README.md": "", page.APP + "SugarPage.kt": text})
    assert found["drinks"] == page.Source("Ministry", "https://example.org/a%20b.pdf", "2026-01-01")


def test_a_cited_source_that_is_not_found_is_a_problem():
    problems = []
    words = "Avoid sweet drinks in the heat."
    placements = {"not_health_code": [], "code": {words: ["Label", "In heat", "drinks"]}, "optional": []}
    rows, _ = page.code_rows({"a.kt": f'val x = "{words}"'}, placements, {}, problems)
    assert rows == []
    assert "'drinks'" in problems[0] and words in problems[0]


def test_every_unplaced_line_is_listed_at_once(tmp_path, capsys):
    run(tmp_path, {page.APP + "New.kt": 'val a = "First new line"\nval b = "Second new line"\n'})
    error = capsys.readouterr().err
    assert "First new line" in error and "New.kt:2" in error


def test_edits_that_add_no_text_do_not_stop_the_script(tmp_path):
    changes = {
        page.ADVICE: "# a comment with new words\n" + ADVICE,
        page.APP + "New.kt": '// say "do not fail here"\nval key = "snake_key"\n',
        "web/src/a.test.ts": 'const t = "words only in tests"\n',
    }
    assert run(tmp_path, changes)[0] == 0


def test_hostile_text_is_shown_as_text(tmp_path):
    words = '&lt;script&gt;alert(1)&lt;/script&gt; &amp;amp; \\"quoted\\"'
    xml = PROJECT[page.STRINGS].replace("Heat danger", words)
    xml = xml.replace("Open settings", "&lt;b&gt;")
    advice = ADVICE.replace("https://example.org/heat", "javascript:alert(1)")
    code, html = run(tmp_path, {page.STRINGS: xml, page.ADVICE: advice}, {"not_health_android": {"ok": "<b>"}})
    assert code == 0
    assert "<script" not in html and "&lt;script&gt;" in html
    assert "<li>&lt;b&gt;</li>" in html
    assert 'href="javascript' not in html
    assert "javascript:alert(1)" not in html


@pytest.mark.parametrize("url", ["", "http://a.org", "https://user@a.org", 'https://a.org/"x', "https://[", "data:x"])
def test_unsafe_or_missing_links_count_as_no_source(url):
    assert page.Source("Name", url).link == ""


@pytest.mark.parametrize("name", page.REQUIRED)
def test_missing_file_is_named(tmp_path, capsys, name):
    code, html = run(tmp_path, {name: None})
    assert code == 1 and not html
    assert name in capsys.readouterr().err


@pytest.mark.parametrize(
    "name,text",
    [
        (page.STRINGS, "<resources><string"),
        (page.ADVICE, "ADVICE = {"),
        (page.OFFICIAL, "val L01 = OfficialLine(id, words)\n"),
        (page.CORE + "Food.kt", "\n"),
        (page.BACKEND + "city.py", "\n"),
    ],
)
def test_broken_file_gives_a_message_and_no_page(tmp_path, capsys, name, text):
    code, html = run(tmp_path, {name: text})
    assert code == 1 and not html
    assert "Could not make the expert page" in capsys.readouterr().err


def test_real_placements_are_well_formed():
    real = json.loads(page.PLACEMENTS.read_text(encoding="utf-8"))
    assert set(real) == set(PLACED)
    assert set(real["optional"]) <= set(real["android"]) | set(real["code"])
    assert not set(real["android"]) & set(real["not_health_android"])
    assert not set(real["code"]) & set(real["not_health_code"])
