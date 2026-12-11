"""Flashcards: review an Excel vocabulary workbook with spaced repetition (FSRS).

Works for any language pair: each topic sheet names its own languages in cells
A1/B1 (see `models.LanguagePair`). The code lives in this package; your
settings and backups live in ~/.flashcards (see paths.py); your workbook stays
wherever you keep it.

Package layout:
  models    -- Card dataclass, LanguagePair, positional column contract
  workbook  -- read topic sheets -> Cards (read-only)
  srs       -- FSRS schedule: grades -> due dates, stored in columns M..R
  session   -- deck building and the review session, pure
  writeback -- surgical cell writes into the .xlsx (zip/XML, backed up)
  config    -- persistent reference path + review preferences
  paths     -- where settings, backups and the review log live
  service   -- what each button does (used by web/, unit-tested)
  web/      -- the local Flask server and the page
  cli       -- the `flashcards` command
"""



def __getattr__(name: str):
    # Lazy: importlib.metadata costs ~45 ms to import and only the --version flag and
    # /api/ping need the version. Do not turn this back into a top-level assignment.
    if name == "__version__":
        from importlib.metadata import PackageNotFoundError, version

        try:
            value = version("language-flashcards")
        except PackageNotFoundError:  # running from a clone without `pip install -e .`
            value = "0+unknown"
        globals()["__version__"] = value  # cached: later lookups skip __getattr__
        return value
    raise AttributeError(name)
