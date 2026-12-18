"""Persistent app configuration (remembered workbooks + review preferences).

Workbooks are set once and reused on every launch: config.json in the data
folder (paths.config_path, ~/.flashcards by default) holds

  reference_path   the workbook being reviewed now (the "active" one)
  workbooks        every workbook used so far, [{"path", "label"}], so the page
                   can switch between them (one per language) in one click
  prefs            settings shared by all workbooks (session size, order, ...)
  workbook_prefs   {path key: {...}} settings that only make sense for one
                   workbook (WORKBOOK_PREF_KEYS): its topics, deck mode,
                   exercise and direction

Switching is just pointing reference_path at another file -- no upload, no
copy. Progress needs no per-workbook storage here: each word's confidence and
FSRS schedule live in its own workbook (columns L-R).

load_config() hands callers one merged `prefs` dict (shared + the active
workbook's own), and update_prefs() splits changes back, so service.py does
not need to know which setting is stored where.
"""

from __future__ import annotations

import json
import os

from . import paths
from .workbook import WorkbookError, load_cards

# Defaults chosen so a first run is immediately usable:
#   mode "due"                       -> what FSRS says needs review, then new words
#   direction "mixed"                -> random term<->native per card (switchable)
#   difficult_threshold 2            -> "needs work" band in the workbook's own 1-2/3-4/5 scheme
#   order "weighted"                 -> weakest words likeliest, but not fixed
#   session_size 20                  -> ~6 min for the first pass at 18 s/card, up
#                                       to ~24 min if every word climbs to 5 (a
#                                       word at 1 needs 4 passes under averaging);
#                                       also Anki's long-standing new-cards/day
#   new_per_session 5                -> slots kept for new words in "due" mode: a
#                                       quarter of a 20-word session, so reviews
#                                       still dominate, and a backlog of ~60 new
#                                       words is scheduled in about two weeks of
#                                       daily sessions
DEFAULT_PREFS = {
    "mode": "due",  # | "topic" | "mix" | "difficult"
    "exercise": "flashcard",  # | "choice" | "blank" | "mixed"  (session.EXERCISES)
    "topics": [],
    "direction": "mixed",  # "term_to_native" | "native_to_term" | "mixed"
    "difficult_threshold": 2,
    "order": "weighted",  # | "lowest_confidence_first" | "random" | "oldest_first"
    "repeat_until_mastered": False,
    "session_size": 20,
    "new_per_session": 5,
    # Consent to send a typed word to kaikki.org in the Add-word form: None = not asked
    # yet, so the page asks before the first online lookup (service.lookup).
    "online_lookup": None,
}

# Kept per workbook, not shared: topics are sheet names of one workbook, and the
# exercises (der/die/das, Forms) and the useful direction differ by language.
# A German topic list applied to a Persian workbook would select nothing.
# session_size, order, threshold etc. describe how you like to study, so they
# stay shared.
WORKBOOK_PREF_KEYS = ("mode", "exercise", "topics", "direction")

# Pre-multilingual config.json files store language-coded directions. Migrated on
# read so an existing install does not hit an unknown-direction error on the first
# launch after the upgrade. The mapping is by role: German was the term language
# in the only workbook that existed when those values were written.
_LEGACY_DIRECTIONS = {"de_en": "term_to_native", "en_de": "native_to_term"}


def workbook_key(path: str) -> str:
    """The key a workbook's own settings are stored under.

    normcase: on Windows the same file can arrive as C:\\Users\\... and
    c:\\users\\... (typed vs. picked); both must find the same entry.
    """
    return os.path.normcase(os.path.abspath(path))


def _read_raw() -> dict:
    path = paths.config_path()
    if path.is_file():
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except (json.JSONDecodeError, OSError):
            # A corrupt config must not brick the app; fall back to defaults and
            # leave the bad file in place for the user to inspect.
            pass
    return {}


def _normalized(data: dict) -> dict:
    """The stored config in its current shape, migrating older files.

    Before multiple workbooks, config.json held one reference_path and every
    pref at top level. That file becomes a one-entry list, and its
    WORKBOOK_PREF_KEYS move under that workbook, so an upgrade keeps the
    topics and mode you had.
    """
    ref = data.get("reference_path")
    shared = {k: v for k, v in (data.get("prefs") or {}).items()}
    if "direction" in shared:
        shared["direction"] = _LEGACY_DIRECTIONS.get(shared["direction"], shared["direction"])

    workbooks = []
    seen = set()
    for entry in data.get("workbooks") or ([{"path": ref, "label": None}] if ref else []):
        if not isinstance(entry, dict) or not entry.get("path"):
            continue
        key = workbook_key(entry["path"])
        if key not in seen:
            seen.add(key)
            workbooks.append({"path": entry["path"], "label": entry.get("label")})

    per_wb = data.get("workbook_prefs")
    if not isinstance(per_wb, dict):
        per_wb = {}
        moved = {k: shared[k] for k in WORKBOOK_PREF_KEYS if k in shared}
        if ref and moved:
            per_wb[workbook_key(ref)] = moved
            for k in moved:
                shared.pop(k, None)
        # Without a reference_path there is no workbook to move them to: they stay
        # as the starting values for the first workbook chosen (save_config drops
        # them from the shared prefs on the next write).
    for own in per_wb.values():
        if "direction" in own:
            own["direction"] = _LEGACY_DIRECTIONS.get(own["direction"], own["direction"])
    return {"reference_path": ref, "workbooks": workbooks, "prefs": shared, "workbook_prefs": per_wb}


def load_config() -> dict:
    """Return the stored config with `prefs` merged for the active workbook.

    prefs = defaults <- shared settings <- the active workbook's own. A
    workbook used for the first time starts from the defaults for its own keys.
    """
    data = _normalized(_read_raw())
    own = data["workbook_prefs"].get(workbook_key(data["reference_path"]), {}) if data["reference_path"] else {}
    data["prefs"] = {**DEFAULT_PREFS, **data["prefs"], **own}
    return data


def save_config(config: dict) -> None:
    """Write `config` as load_config() returned it (merged prefs are split again)."""
    prefs = {**DEFAULT_PREFS, **(config.get("prefs") or {})}
    per_wb = {k: dict(v) for k, v in (config.get("workbook_prefs") or {}).items()}
    ref = config.get("reference_path")
    if ref:
        per_wb[workbook_key(ref)] = {k: prefs[k] for k in WORKBOOK_PREF_KEYS}
    payload = {
        "reference_path": ref,
        "workbooks": config.get("workbooks") or [],
        "prefs": {k: v for k, v in prefs.items() if k not in WORKBOOK_PREF_KEYS},
        "workbook_prefs": per_wb,
    }
    path = paths.config_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")


def get_reference_path() -> str | None:
    path = load_config().get("reference_path")
    return path if path and os.path.isfile(path) else None


def workbook_label(data) -> str:
    """How a workbook is named in the picker: its language pair (A1/B1)."""
    return f"{data.languages.term} → {data.languages.native}"


def set_reference_path(path: str) -> str:
    """Validate `path` is a usable reference workbook, remember it and make it active.

    Returns the stored absolute path. Raises ValueError with a user-facing
    message on any problem. Choosing a workbook already in the list just
    switches to it (and refreshes its label).
    """
    path = os.path.expanduser(path.strip().strip('"'))
    if not path:
        raise ValueError("No path given.")
    if not os.path.isfile(path):
        raise ValueError(f"Not a file: {path}")
    if not path.lower().endswith((".xlsx", ".xlsm")):
        raise ValueError("Reference file must be an .xlsx / .xlsm workbook.")
    try:
        data = load_cards(path)  # raises WorkbookError if it has no usable topic sheets
    except WorkbookError as exc:
        raise ValueError(str(exc)) from exc

    path = os.path.abspath(path)
    # Read without merging: the merged prefs belong to the workbook being left,
    # and save_config would otherwise copy its topics onto the new one.
    raw = _normalized(_read_raw())
    _remember(raw, path, workbook_label(data))
    raw["reference_path"] = path
    _save_raw(raw)
    return path


def set_label(path: str, label: str) -> None:
    """Update a remembered workbook's label (its A1/B1 headers were edited)."""
    raw = _normalized(_read_raw())
    for entry in raw["workbooks"]:
        if workbook_key(entry["path"]) == workbook_key(path) and entry.get("label") != label:
            entry["label"] = label
            _save_raw(raw)
            return


def forget_workbook(path: str) -> str | None:
    """Drop a workbook from the list (the file itself is not touched).

    If it was the active one, the next remembered workbook that still exists
    becomes active. Returns the new active path (or None).
    """
    raw = _normalized(_read_raw())
    key = workbook_key(path)
    raw["workbooks"] = [e for e in raw["workbooks"] if workbook_key(e["path"]) != key]
    raw["workbook_prefs"].pop(key, None)
    if raw["reference_path"] and workbook_key(raw["reference_path"]) == key:
        raw["reference_path"] = next((e["path"] for e in raw["workbooks"] if os.path.isfile(e["path"])), None)
    _save_raw(raw)
    return raw["reference_path"]


def _remember(raw: dict, path: str, label: str) -> None:
    for entry in raw["workbooks"]:
        if workbook_key(entry["path"]) == workbook_key(path):
            entry["path"], entry["label"] = path, label
            return
    raw["workbooks"].append({"path": path, "label": label})


def _save_raw(raw: dict) -> None:
    """Write a _normalized() dict (prefs already split, nothing merged)."""
    path = paths.config_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(raw, indent=2, ensure_ascii=False), encoding="utf-8")


def update_prefs(**changes) -> dict:
    """Store changed prefs: WORKBOOK_PREF_KEYS under the active workbook, the rest shared."""
    config = load_config()
    config["prefs"].update(changes)
    save_config(config)
    return config["prefs"]
