"""Offline German dictionary for the "Add a word" form.

`flashcards dictionary` downloads the German part of English Wiktionary
(kaikki.org, about 1.1 GB, streamed and not kept) once and keeps only the
fields of the form in a small SQLite file in the data folder. Lookups never
use the network. Wiktionary text is CC BY-SA 4.0.

Column formats (article, forms) must match what exercises.make_forms and
exercises.article_of read, or the new word is left out of those drills.
"""

from __future__ import annotations

import json
import os
import re
import sqlite3
import urllib.request
from collections.abc import Iterable
from pathlib import Path

URL = "https://kaikki.org/dictionary/German/kaikki.org-dictionary-German.jsonl"

TYPES = {"noun": "Noun", "verb": "Verb", "adj": "Adjective", "adv": "Adverb", "phrase": "Phrase",
         "prep_phrase": "Phrase", "proverb": "Phrase", "intj": "Interjection", "conj": "Conjunction",
         "prep": "Preposition", "pron": "Pronoun", "num": "Numeral", "det": "Determiner",
         "particle": "Particle", "article": "Article"}
ARTICLES = {"m": "der", "f": "die", "n": "das", "pl": "die"}


def _form(entry: dict, *tags: str) -> str | None:
    """The first current (not archaic or rare) form carrying exactly these tags."""
    for f in entry.get("forms", []):
        if set(f.get("tags", [])) == set(tags):
            return f.get("form")
    return None


def suggestion(entry: dict) -> dict | None:
    """One Wiktionary entry as the fields of the form; None for kinds we skip."""
    pos, word = entry.get("pos"), entry.get("word")
    senses = [s for s in entry.get("senses", []) if s.get("glosses")]
    if pos not in TYPES or not word or not senses:
        return None
    current = [s for s in senses if not {"archaic", "obsolete"} & set(s.get("tags", []))] or senses
    head = " ".join(h.get("expansion", "") for h in entry.get("head_templates", []))
    out = {"term": word, "word_type": TYPES[pos], "article": "—", "forms": "—"}

    if pos == "noun":
        gender = re.match(rf"{re.escape(word)} (m|f|n|pl)\b", head)
        out["article"] = ARTICLES[gender.group(1)] if gender else ""
        plural = _form(entry, "plural")
        out["forms"] = f"die {plural}" if plural else "— (no plural)" if "no plural" in head else ""
    elif pos == "verb":
        aux = _form(entry, "auxiliary")
        present = _form(entry, "present", "singular", "third-person")
        past, participle = _form(entry, "past"), _form(entry, "participle", "past")
        out["article"] = aux or ""
        helper = {"haben": "hat", "sein": "ist"}.get(aux)
        out["forms"] = f"{present} – {past} – {helper} {participle}" if all((present, past, participle, helper)) else ""
        kind = re.search(r"\((?:class \d+ )?(weak|strong|irregular)\b", head)
        if kind:
            out["word_type"] = {"weak": "Verb (regular, weak)", "strong": "Verb (strong)",
                                "irregular": "Verb (irregular)"}[kind.group(1)]
    elif pos == "adj":
        comparative, superlative = _form(entry, "comparative"), _form(entry, "superlative")
        out["forms"] = f"{comparative} – {superlative}" if comparative and superlative else ""

    ipa = next((s["ipa"] for s in entry.get("sounds", []) if s.get("ipa")), "")
    out["pronunciation"] = f"[{ipa.strip('/[]')}]" if ipa else ""
    out["meanings"] = list(dict.fromkeys(s["glosses"][-1] for s in current))[:8]
    examples = [(x["text"], x.get("english") or x.get("translation")) for s in current
                for x in s.get("examples", []) if x.get("text") and (x.get("english") or x.get("translation"))]
    # Shortest first: long ones are mostly literary quotations.
    out["example"], out["example_native"] = min(examples, key=lambda x: len(x[0]), default=("", ""))
    synonyms = [s["word"] for src in [entry, *current] for s in src.get("synonyms", []) if s.get("word")]
    out["synonyms"] = ", ".join(list(dict.fromkeys(synonyms))[:5])
    out["inflected"] = all({"form-of", "alt-of"} & set(s.get("tags", [])) for s in senses)
    return out


def build(lines: Iterable[str | bytes], db_path: Path, progress=None) -> int:
    """Write the SQLite file from JSON lines; an existing one is replaced only on success."""
    db_path.parent.mkdir(parents=True, exist_ok=True)
    tmp = db_path.with_suffix(".part")
    tmp.unlink(missing_ok=True)
    db = sqlite3.connect(tmp)
    count = 0
    try:
        db.execute("CREATE TABLE entries (key TEXT, data TEXT)")
        for n, line in enumerate(lines, 1):
            s = suggestion(json.loads(line))
            if s:
                db.execute("INSERT INTO entries VALUES (?, ?)",
                           (s["term"].casefold(), json.dumps(s, ensure_ascii=False)))
                count += 1
            if progress:
                progress(n)
        if not count:
            raise ValueError("No dictionary entries found; the file is not a kaikki.org download.")
        db.execute("CREATE INDEX by_key ON entries (key)")
        db.commit()
        db.close()
        os.replace(tmp, db_path)
    finally:
        db.close()
        tmp.unlink(missing_ok=True)
    return count


def download(db_path: Path, source: str | None = None) -> int:
    """Build from `source` (an already downloaded .jsonl) or from kaikki.org."""
    if source:
        with open(source, "rb") as f:
            return build(f, db_path)
    with urllib.request.urlopen(URL, timeout=60) as resp:
        total = int(resp.headers.get("Content-Length") or 0)
        read = 0

        def lines():
            nonlocal read
            for line in resp:
                read += len(line)
                yield line
            # A dropped connection ends the loop quietly; don't keep half a dictionary.
            if total and read < total:
                raise OSError("The download was cut off. Run the command again.")

        def progress(n):
            if n % 20_000 == 0:
                print(f"  {read / 1e6:.0f} of {total / 1e6:.0f} MB", flush=True)

        return build(lines(), db_path, progress)


def lookup(word: str, db_path: Path) -> list[dict]:
    """Entries for `word` (a leading article or "sich" is ignored), best match first."""
    word = re.sub(r"^(der|die|das|sich)\s+", "", " ".join(word.split()), flags=re.IGNORECASE)
    db = sqlite3.connect(db_path)
    try:
        rows = db.execute("SELECT data FROM entries WHERE key = ?", (word.casefold(),)).fetchall()
    finally:
        db.close()
    found = [json.loads(data) for (data,) in rows]
    # Dictionary forms before inflected ones, then the typed capitalisation.
    return sorted(found, key=lambda s: (s["inflected"], s["term"] != word))
