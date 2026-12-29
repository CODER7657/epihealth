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
""",
    page.ADVICE: ADVICE,
    page.BACKEND + "city.py": """City(name="Town", heat_plan="Town plan",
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
    "README.md": "[CPCB calculator](https://example.org/aqi)\n",
}
PLACED = {
    "hazards": {"heat": "A heat warning."},
    "lines": {"L01": ["Food page", "After a salt number."]},
    "android": {"warn": ["Home", "Heat danger."], "water": ["Notification", "Under an alert."]},
    "not_health_android": ["ok"],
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


def test_lines_with_and_without_a_source(tmp_path, capsys):
    code, html = run(tmp_path)
    assert code == 0
    assert "4 lines (1 without a source)" in capsys.readouterr().out
    warning, rest = html.split("lines with a source</h2>")
    assert "1. Heat danger" in warning and "No source</p>" not in rest
    assert "Eat less salt each day." in rest and 'href="https://example.org/salt"' in rest
    assert html.count("needs a change</label>") == 4 + html.split("limits the app uses</h2>")[1].count("<article")
    assert "No health or nutrition expert has reviewed" in html and "about\n" in html


def test_same_words_are_reviewed_once_and_keep_both_places(tmp_path):
    html = run(tmp_path)[1]
    assert html.count(". Drink water often.</h3>") == 1
    assert "Notification" in html and "Website → warning card" in html


def test_thresholds_show_their_sources(tmp_path):
    html = run(tmp_path)[1]
    for words in (
        "above 45 °C",
        "Air index 0–50: Good",
        "UV index 3 and above: high",
        "Salt for adults: 5 g",
        "Sodium for adults: 2000 mg",
        "101–200",
    ):
        assert words in html
    assert "https://example.org/aqi" in html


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
    advice = ADVICE.replace("https://example.org/heat", "javascript:alert(1)")
    code, html = run(tmp_path, {page.STRINGS: xml, page.ADVICE: advice})
    assert code == 0
    assert "<script" not in html and "&lt;script&gt;" in html
    assert 'href="javascript' not in html
    assert "3 lines without a source" in html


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
    assert not set(real["android"]) & set(real["not_health_android"])
    assert not set(real["code"]) & set(real["not_health_code"])
