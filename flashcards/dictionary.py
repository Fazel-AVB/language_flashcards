"""Dictionary for the "Add a word" form: offline German, or one word at a time online.

`flashcards dictionary` downloads the German part of English Wiktionary
(kaikki.org, about 1.1 GB, streamed and not kept) once and keeps only the
fields of the form in a small SQLite file in the data folder; lookups in it
never use the network. Workbooks it doesn't cover (other languages, or German
before the download) use lookup_online: one kaikki.org request per word, only
after the user allowed it (service.lookup). Wiktionary text is CC BY-SA 4.0.

Column formats (article, forms) must match what exercises.make_forms and
exercises.article_of read, or the new word is left out of those drills.
"""

from __future__ import annotations

import json
import os
import re
import sqlite3
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Iterable
from pathlib import Path

from .models import language_code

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


def suggestion(entry: dict, term_lang: str = "German", native_lang: str = "English") -> dict | None:
    """One Wiktionary entry as the fields of the form; None for kinds we skip.

    German entries keep the formats of the German workbook (article, "die Häuser",
    "geht – ging – ist gegangen"). Other term languages follow the English->Persian
    workbook: "apples", "admonish – admonished – admonished", IPA as Wiktionary
    writes it. The meaning comes from the English glosses when the native language
    is English, otherwise from the entry's translations into it (apple -> سیب).
    Same rules as the Android port, android/.../core/Dictionary.kt.
    """
    pos, word = entry.get("pos"), entry.get("word")
    senses = [s for s in entry.get("senses", []) if s.get("glosses")]
    if pos not in TYPES or not word or not senses:
        return None
    current = [s for s in senses if not {"archaic", "obsolete"} & set(s.get("tags", []))] or senses
    head = " ".join(h.get("expansion", "") for h in entry.get("head_templates", []))
    german = language_code(term_lang) == "de"
    out = {"term": word, "word_type": TYPES[pos], "article": "—" if german else "", "forms": "—" if german else ""}

    if pos == "noun" and german:
        gender = re.match(rf"{re.escape(word)} (m|f|n|pl)\b", head)
        out["article"] = ARTICLES[gender.group(1)] if gender else ""
        plural = _form(entry, "plural")
        out["forms"] = f"die {plural}" if plural else "— (no plural)" if "no plural" in head else ""
    elif pos == "noun":
        plural = _form(entry, "plural")
        out["forms"] = plural or ("— (uncountable)" if "uncountable" in head and "countable and" not in head else "")
    elif pos == "verb" and german:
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
    elif pos == "verb":
        past, participle = _form(entry, "past"), _form(entry, "participle", "past")
        out["forms"] = f"{word} – {past} – {participle}" if past and participle else ""
    elif pos == "adj":
        comparative, superlative = _form(entry, "comparative"), _form(entry, "superlative")
        out["forms"] = f"{comparative} – {superlative}" if comparative and superlative else ""

    ipa = next((s["ipa"] for s in entry.get("sounds", []) if s.get("ipa")), "")
    out["pronunciation"] = (f"[{ipa.strip('/[]')}]" if german else ipa) if ipa else ""

    english_native = language_code(native_lang) == "en"
    if english_native:
        meanings = [s["glosses"][-1] for s in current]
    else:
        code = language_code(native_lang)
        meanings = [t["word"] for t in entry.get("translations", []) if t.get("word")
                    and ((t.get("lang") or "").lower() == native_lang.lower() or (code and t.get("code") == code))]
    out["meanings"] = list(dict.fromkeys(meanings))[:8]

    examples = []
    for s in current:
        for x in s.get("examples", []):
            text, translation = x.get("text"), x.get("english") or x.get("translation")
            if not text:
                continue
            if english_native and translation:
                examples.append((text, translation))
            elif not english_native and len(text) <= 150:  # long ones are literary quotations
                examples.append((text, ""))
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


def headword(word: str, term_lang: str = "German") -> str:
    """The word as the dictionary lists it: no leading article, "sich" or English "to"."""
    word = " ".join(word.split())
    pattern = {"de": r"^(der|die|das|sich)\s+", "en": r"^to\s+"}.get(language_code(term_lang))
    return re.sub(pattern, "", word, flags=re.IGNORECASE) if pattern else word


def lookup(word: str, db_path: Path) -> list[dict]:
    """Entries for `word` (a leading article or "sich" is ignored), best match first."""
    word = headword(word)
    db = sqlite3.connect(db_path)
    try:
        rows = db.execute("SELECT data FROM entries WHERE key = ?", (word.casefold(),)).fetchall()
    finally:
        db.close()
    found = [json.loads(data) for (data,) in rows]
    # Dictionary forms before inflected ones, then the typed capitalisation.
    return sorted(found, key=lambda s: (s["inflected"], s["term"] != word))


# --- online, one word at a time -------------------------------------------
# For workbooks the offline file doesn't cover (it is German only): kaikki.org
# serves each word as its own small file. Only the typed word is sent. The
# caller asks the user first (service.lookup, prefs "online_lookup").

def urls(word: str, term_lang: str) -> list[str]:
    """kaikki.org addresses for a word, e.g. German/meaning/H/Ha/Haus.jsonl.

    The path is case-sensitive, so the other capitalisation of the first letter is
    tried too: "haus" must also find the noun "Haus", as the offline casefolded key does.
    """
    if not word:
        return []
    flipped = (word[0].upper() if word[0].islower() else word[0].lower()) + word[1:]
    lang = term_lang.strip().capitalize()
    q = lambda s: urllib.parse.quote(s, safe="")  # noqa: E731
    return [f"https://kaikki.org/dictionary/{q(lang)}/meaning/{q(w[0])}/{q(w[:2])}/{q(w)}.jsonl"
            for w in dict.fromkeys([word, flipped])]


def _http_get(url: str) -> str | None:
    """The page's text, or None when the word has no page (HTTP 404)."""
    req = urllib.request.Request(url, headers={"User-Agent": "Flashcards"})
    try:
        # Ten seconds: a slow network still answers, a dead one fails visibly.
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            return None
        raise OSError(f"The dictionary answered with an error ({exc.code}). Try again later.") from exc
    except (urllib.error.URLError, TimeoutError) as exc:
        raise OSError("No connection to the dictionary. Fill in the fields yourself, or try again when online.") from exc


def lookup_online(word: str, term_lang: str, native_lang: str, fetch=None) -> list[dict]:
    """Entries for `word` from kaikki.org, best match first. Raises OSError when offline."""
    fetch = fetch or _http_get  # looked up at call time, so tests can replace _http_get
    word = headword(word, term_lang)
    found = []
    for url in urls(word, term_lang):
        for line in (fetch(url) or "").splitlines():
            try:
                s = suggestion(json.loads(line), term_lang, native_lang)
            except ValueError:  # not JSON: an error page, skip it
                continue
            if s and s not in found:
                found.append(s)
    return sorted(found, key=lambda s: (s["inflected"], s["term"] != word))
