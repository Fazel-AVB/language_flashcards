"""Add a word: dictionary entry -> form fields -> a new row in the workbook."""

import json
from pathlib import Path

import openpyxl
import pytest

from flashcards import config, dictionary, exercises, paths
from flashcards.service import Service, UserError
from flashcards.workbook import load_cards

STIFT = {"word": "Stift", "pos": "noun", "head_templates": [{"expansion": "Stift m (strong, plural Stifte)"}],
         "forms": [{"form": "Stifte", "tags": ["plural"]}], "sounds": [{"ipa": "/ʃtɪft/"}],
         "senses": [{"glosses": ["pen"]}]}
REDEN = {"word": "reden", "pos": "verb", "head_templates": [{"expansion": "reden (weak, auxiliary haben)"}],
         "forms": [{"form": "redet", "tags": ["present", "singular", "third-person"]},
                   {"form": "redete", "tags": ["past"]}, {"form": "geredet", "tags": ["participle", "past"]},
                   {"form": "haben", "tags": ["auxiliary"]}],
         "senses": [{"glosses": ["to talk"]}]}


def test_dictionary_formats_match_the_sheets(tmp_path):
    db = tmp_path / "d.sqlite"
    assert dictionary.build([json.dumps(STIFT), json.dumps(REDEN)], db) == 2
    noun = dictionary.lookup("der stift", db)[0]
    assert (noun["article"], noun["forms"], noun["pronunciation"]) == ("der", "die Stifte", "[ʃtɪft]")
    assert dictionary.lookup("reden", db)[0]["forms"] == "redet – redete – hat geredet"
    with pytest.raises(ValueError):
        dictionary.build(['{"word": "x"}'], db)
    assert dictionary.lookup("Stift", db)  # a failed rebuild keeps the old file


def test_add_word_appends_a_row_and_keeps_the_rest(workbook_path):
    config.set_reference_path(str(workbook_path))
    service = Service()
    word = {"topic": "Verbs", "term": "reden", "meaning": "to talk", "article": "haben",
            "word_type": "Verb (regular, weak)", "forms": "redet – redete – hat geredet",
            "example": "a <b> & c\x01"}
    assert service.add_word(word)["row"] == 3
    assert service.add_word({**word, "term": "reisen"})["row"] == 4
    card = next(c for c in load_cards(str(workbook_path)).cards if c.term == "reden")
    assert (card.sheet, card.row, card.example_term, card.notes) == ("Verbs", 3, "a <b> & c", "to complete")
    assert card.date_added and card.confidence is None and exercises.make_forms(card)
    assert openpyxl.load_workbook(workbook_path)["Overview"]["A2"].value.startswith("=COUNTA")
    assert list(paths.backup_dir().iterdir())
    with pytest.raises(UserError, match="already"):
        service.add_word(word)
    with pytest.raises(UserError, match="meaning"):
        service.add_word({"topic": "Verbs", "term": "x"})


APPLE = {"word": "apple", "pos": "noun", "head_templates": [{"expansion": "apple (plural apples)"}],
         "forms": [{"form": "apples", "tags": ["plural"]}], "sounds": [{"ipa": "/ˈæp.əl/"}],
         "senses": [{"glosses": ["a fruit"], "examples": [{"text": "She ate an apple."}]}],
         "translations": [{"lang": "Persian", "code": "fa", "word": "سیب"}, {"lang": "German", "code": "de", "word": "Apfel"}]}


def test_english_persian_entry_takes_the_persian_translation():
    s = dictionary.suggestion(APPLE, "English", "Persian")
    assert (s["meanings"], s["forms"], s["article"], s["pronunciation"]) == (["سیب"], "apples", "", "/ˈæp.əl/")
    assert (s["example"], s["example_native"]) == ("She ate an apple.", "")
    assert dictionary.headword("to  admonish", "English") == "admonish"


def test_online_lookup_asks_first_and_never_sends_without_consent(en_fa_workbook_path, monkeypatch):
    config.set_reference_path(str(en_fa_workbook_path))
    sent = []
    monkeypatch.setattr(dictionary, "_http_get", lambda url: sent.append(url) or (json.dumps(APPLE) if "/apple" in url else None))
    service = Service()

    assert service.lookup("apple")["ask_online"] is True   # not asked yet: nothing sent
    service.set_online_lookup(False)
    assert "off" in service.lookup("apple")["note"]
    assert sent == []

    service.set_online_lookup(True)
    r = service.lookup("apple")
    assert r["suggestions"][0]["meanings"] == ["سیب"]
    assert sent == ["https://kaikki.org/dictionary/English/meaning/a/ap/apple.jsonl",
                    "https://kaikki.org/dictionary/English/meaning/A/Ap/Apple.jsonl"]
    with pytest.raises(UserError):
        service.set_online_lookup("yes")


def test_german_with_offline_dictionary_stays_offline(workbook_path, monkeypatch):
    config.set_reference_path(str(workbook_path))
    dictionary.build([json.dumps(STIFT)], paths.dictionary_path())
    monkeypatch.setattr(dictionary, "_http_get", lambda url: pytest.fail("went online"))
    assert Service().lookup("der Stift")["suggestions"][0]["forms"] == "die Stifte"


# The Android tests' sample of real kaikki.org entries (CC BY-SA). The values below are
# the ones android/.../core/DictionaryTest.kt asserts: both ports must fill the form
# the same way, so a rule changed in one app only fails one of the two tests.
SAMPLE = Path(__file__).resolve().parent.parent / "android/app/src/test/resources/kaikki_sample.jsonl"


def _parse(word, term_lang, native_lang):
    pages = [line for line in SAMPLE.read_text(encoding="utf-8").splitlines() if json.loads(line)["word"] == word]
    # Only the typed capitalisation has a page here, as the Kotlin test feeds it.
    return dictionary.lookup_online(word, term_lang, native_lang,
                                    fetch=lambda url: "\n".join(pages) if url.endswith(f"/{word}.jsonl") else None)


def test_same_results_as_the_android_port():
    haus = _parse("Haus", "German", "English")[0]
    assert {k: haus[k] for k in ("term", "word_type", "article", "forms", "pronunciation", "meanings",
                                  "example", "example_native", "synonyms", "inflected")} == {
        "term": "Haus", "word_type": "Noun", "article": "das", "forms": "die Häuser", "pronunciation": "[haʊ̯s]",
        "meanings": ["house, building", "home (in various phrases)", "theatre"],
        "example": "Dann gingen wir nach Hause", "example_native": "Then we went home.",
        "synonyms": "Zuhause, Heimat", "inflected": False}

    gehen = _parse("gehen", "German", "English")[0]
    assert (gehen["word_type"], gehen["article"], gehen["forms"], gehen["meanings"][0]) == \
        ("Verb (strong)", "sein", "geht – ging – ist gegangen", "to go, to walk")
    schnell = _parse("schnell", "German", "English")
    assert [s["word_type"] for s in schnell] == ["Adjective", "Adverb"]
    assert (schnell[0]["forms"], schnell[1]["forms"]) == ("schneller – am schnellsten", "—")

    apple = next(s for s in _parse("apple", "English", "Persian") if s["word_type"] == "Noun")
    assert (apple["forms"], apple["article"], apple["meanings"], apple["pronunciation"]) == \
        ("apples", "", ["سیب"], "/ˈæpəl/")
    admonish = _parse("admonish", "English", "Persian")[0]
    assert (admonish["forms"], admonish["meanings"]) == ("admonish – admonished – admonished", [])
    assert _parse("clemency", "English", "Persian")[0]["forms"] == "clemencies"
