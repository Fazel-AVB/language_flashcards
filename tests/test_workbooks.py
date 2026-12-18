"""Several workbooks (one per language) and switching between them.

The guarantees under test:
  - every workbook chosen is remembered, labelled by its A1/B1 language pair;
  - deck settings that name one workbook's content (topics, mode, exercise,
    direction: config.WORKBOOK_PREF_KEYS) stay with that workbook, the rest
    are shared;
  - a config.json from the single-workbook version upgrades without losing
    the workbook or its settings;
  - removing a workbook from the list never touches the file.
"""

from __future__ import annotations

import json
import os
from datetime import datetime, timezone

import pytest

from flashcards import config
from flashcards.service import Service, UserError


@pytest.fixture
def svc():
    return Service(now=lambda: datetime(2026, 9, 10, 9, tzinfo=timezone.utc), local_tz=timezone.utc, fuzz=False)


def labels(overview):
    return [(w["label"], w["active"]) for w in overview["workbooks"]]


def test_both_workbooks_listed_and_switchable(svc, workbook_path, en_fa_workbook_path):
    svc.set_reference(str(workbook_path))
    o = svc.set_reference(str(en_fa_workbook_path))
    assert labels(o) == [("German → English", False), ("English → Persian", True)]
    assert o["languages"] == {"term": "English", "native": "Persian"}

    o = svc.set_reference(str(workbook_path))  # switching back does not add a second entry
    assert labels(o) == [("German → English", True), ("English → Persian", False)]
    assert o["languages"]["term"] == "German"


def test_topics_and_mode_stay_with_their_workbook(svc, workbook_path, en_fa_workbook_path):
    svc.set_reference(str(workbook_path))
    svc.start({"mode": "topic", "topics": ["School & Office"], "exercise": "article", "size": 7})
    svc.discard()

    o = svc.set_reference(str(en_fa_workbook_path))
    assert o["prefs"]["topics"] == [] and o["prefs"]["mode"] == "due"
    assert o["prefs"]["exercise"] == "flashcard"
    assert o["prefs"]["session_size"] == 7  # how you study is shared

    svc.start({"mode": "mix", "size": 9})
    svc.discard()
    o = svc.set_reference(str(workbook_path))
    assert o["prefs"]["topics"] == ["School & Office"] and o["prefs"]["mode"] == "topic"
    assert o["prefs"]["exercise"] == "article"
    assert o["prefs"]["session_size"] == 9


def test_no_switch_while_a_session_holds_grades(svc, workbook_path, en_fa_workbook_path):
    svc.set_reference(str(en_fa_workbook_path))
    svc.set_reference(str(workbook_path))
    svc.start({"mode": "due", "size": 3})
    with pytest.raises(UserError, match="Finish or discard"):
        svc.set_reference(str(en_fa_workbook_path))
    with pytest.raises(UserError, match="Finish or discard"):
        svc.forget_workbook(str(workbook_path))
    # The other workbook holds no grades of this session: removing it is fine.
    o = svc.forget_workbook(str(en_fa_workbook_path))
    assert labels(o) == [("German → English", True)]


def test_forget_active_falls_back_and_keeps_the_file(svc, workbook_path, en_fa_workbook_path):
    svc.set_reference(str(workbook_path))
    svc.set_reference(str(en_fa_workbook_path))
    before = en_fa_workbook_path.read_bytes()
    o = svc.forget_workbook(str(en_fa_workbook_path))
    assert o["reference"] == str(workbook_path)
    assert labels(o) == [("German → English", True)]
    assert en_fa_workbook_path.read_bytes() == before

    o = svc.forget_workbook(str(workbook_path))
    assert o["reference"] is None and o["workbooks"] == []


def test_missing_workbook_is_flagged_not_dropped(svc, workbook_path, en_fa_workbook_path):
    svc.set_reference(str(workbook_path))
    svc.set_reference(str(en_fa_workbook_path))
    os.remove(workbook_path)
    o = svc.overview()
    gone = next(w for w in o["workbooks"] if w["path"] == str(workbook_path))
    assert gone["missing"] and not gone["active"]
    with pytest.raises(UserError, match="Not a file"):
        svc.set_reference(str(workbook_path))


def test_single_workbook_config_is_upgraded(fc_home, svc, workbook_path):
    """config.json as written before several workbooks existed."""
    fc_home.mkdir(parents=True, exist_ok=True)
    (fc_home / "config.json").write_text(json.dumps({
        "reference_path": str(workbook_path),
        "prefs": {"mode": "topic", "topics": ["Verbs"], "direction": "de_en", "session_size": 12},
    }))
    o = svc.overview()
    assert o["reference"] == str(workbook_path)
    # The label is filled in from A1/B1 the first time the workbook is opened.
    assert labels(o) == [("German → English", True)]
    assert o["prefs"]["topics"] == ["Verbs"] and o["prefs"]["direction"] == "term_to_native"
    assert o["prefs"]["session_size"] == 12

    stored = json.loads((fc_home / "config.json").read_text(encoding="utf-8"))
    assert "topics" not in stored["prefs"]
    assert stored["workbook_prefs"][config.workbook_key(str(workbook_path))]["topics"] == ["Verbs"]


def test_new_workbook_does_not_inherit_old_topics_after_upgrade(fc_home, svc, workbook_path, en_fa_workbook_path):
    fc_home.mkdir(parents=True, exist_ok=True)
    (fc_home / "config.json").write_text(json.dumps({
        "reference_path": str(workbook_path), "prefs": {"mode": "topic", "topics": ["Verbs"]},
    }))
    o = svc.set_reference(str(en_fa_workbook_path))
    assert o["prefs"]["topics"] == [] and o["prefs"]["mode"] == "due"


def test_same_pair_twice_kept_apart_with_file_names(svc, workbook_path, tmp_path):
    copy = tmp_path / "German_copy.xlsx"
    copy.write_bytes(workbook_path.read_bytes())
    svc.set_reference(str(workbook_path))
    o = svc.set_reference(str(copy))
    assert [w["name"] for w in o["workbooks"]] == [workbook_path.name, "German_copy.xlsx"]
    assert {w["label"] for w in o["workbooks"]} == {"German → English"}
