import pytest
from fastapi.testclient import TestClient

from epihealth.advice import ADVICE
from epihealth.app import create_app
from epihealth.auth import parse_officials, token_hash
from epihealth.city import AHMEDABAD


def test_officials_are_read_from_settings():
    first, second = token_hash("a"), token_hash("b")
    assert parse_officials(f"Dr A:{first}, Dr B:{second}") == {"Dr A": first, "Dr B": second}
    assert parse_officials("") == {}


@pytest.mark.parametrize(
    "text", ["Dr A", "Dr A:token", ":" + "a" * 64, f"A:{'a' * 64},A:{'b' * 64}",
             f"A:{'a' * 64},B:{'a' * 64}", f"A:{'A' * 64}"]
)  # fmt: skip
def test_wrong_settings_stop_the_server(text):
    with pytest.raises(ValueError):
        parse_officials(text)


def test_nobody_gets_in_when_no_officials_are_set(tmp_path):
    with TestClient(create_app({}, web=tmp_path / "none")) as client:
        for token in ("", "x", token_hash("")):
            headers = {"Authorization": f"Bearer {token}"}
            assert client.get("/api/me", headers=headers).status_code == 401


def test_city_center_is_inside_its_box(client):
    city = client.get("/api/city").json()
    assert AHMEDABAD.contains(city["center"]["lat"], city["center"]["lon"])


def test_every_hazard_has_advice_with_an_official_link():
    for advice in ADVICE.values():
        assert advice["items"] and advice["source"]["checked_on"]
        host = advice["source"]["url"].split("/")[2]
        assert host in ("ncdc.mohfw.gov.in", "app.cpcbccr.com", "www.who.int")


def test_the_built_page_is_served_but_nothing_else(tmp_path):
    (tmp_path / "web").mkdir()
    (tmp_path / "web" / "index.html").write_text("page")
    (tmp_path / "secret.txt").write_text("secret")
    with TestClient(create_app({}, web=tmp_path / "web")) as client:
        assert client.get("/").text == "page"
        assert client.get("/api/city").json()["id"] == "ahmedabad"
        for path in ("/../secret.txt", "/%2e%2e/secret.txt", "/..%5csecret.txt"):
            assert "secret" not in client.get(path).text
