"""Add a word: dictionary entry -> form fields -> a new row in the workbook."""

import json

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
