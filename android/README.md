# Flashcards for Android

The phone version of the desktop app: the same workbook, the same spaced repetition (FSRS), the
same deck rules and exercises, offline (only *Look up* on the Add-word screen goes online). A Kotlin port of the Python package in `../flashcards`,
written so the two schedule a word identically. The unit tests check this against numbers from
the Python `fsrs` package.

## Install

There is no Play Store listing; you install the APK file directly ("sideloading").

1. On the phone, signed in to GitHub, open
   https://github.com/Fazel-AVB/language_flashcards/releases/latest/download/Flashcards.apk
   (or the repository's **Releases** page → newest *Flashcards for Android* → **Flashcards.apk**).
2. Open the downloaded file. Android asks once to allow installing apps from that source (your
   browser or file manager): allow it.
3. To update, install a newer APK the same way, over the installed app. Your settings and an
   unsaved session are kept. (Builds before 0.1.6 were each signed with a different key and
   cannot be updated over: uninstall such a one once.)

Android 8.0 or newer. One permission, internet, used only by *Look up* when adding a word.
Android grants it at install without a prompt, so the app asks you itself before the first
lookup, and nothing goes online unless you allow it.

## Your workbook

On first start, **Choose workbook** opens Android's file picker. Pick the same `.xlsx` the desktop
app uses: a copy on the phone (Downloads, Documents), or the file itself in Google Drive or
OneDrive through their apps. Picking it gives the app access to that one file; nothing else on the
phone is readable.

**Save** writes the grades into that file exactly as the desktop app does (columns L–R only,
with dynamic-array dashboards left untouched), after keeping a backup copy inside the app (the
newest 50 are kept). If the file changed since the session started, for example because you
reviewed on the laptop through OneDrive, Save refuses rather than overwrite it, and your grades
stay on screen.

If a storage app doesn't allow writing (some cloud apps open files read-only), copy the workbook
to the phone and choose the copy.

An unfinished session survives the app being closed or stopped by Android in the background:
it continues where you left it, as long as the workbook hasn't changed.

### Several languages

Keep one workbook per language and add each once: **Workbook → Add workbook…**, or tap the title
at the top (*German Flashcards ▾*) and choose **Add another workbook…**. The title then switches
between them in one tap, as the desktop app's top-bar menu does. Each workbook keeps its own
progress (in the file) and its own topics, mode, exercise and direction; session size and the
other settings are shared. Switching is only offered on the start screen, because a session's
grades belong to its workbook until Save or Discard. **Remove** in the Workbook panel takes a
workbook off the list without touching the file.

## Progress

The chart button on the start screen opens **Your progress**. It is all worked out on the phone:

- **Where your words are**, from each word's FSRS schedule: *New* (never studied), *Learning*
  (in the first minutes-long steps, or relearned after a lapse), *Short-term* (stability under
  21 days) and *Long-term* (21 days or more: Anki's line for a "mature" card). Overall and per
  topic, with the estimated chance of recalling a studied word right now.
- **Practice sessions**: average grade and minutes per session over the last 10, 30 or all
  sessions. Tap a point or bar for its details; *Show numbers* lists them.
- **Time in the app**: per session, per day used, and the last 14 days.

Session history (`history.json`) and time on screen (`usage.json`) are kept in the app's
private storage and are never sent anywhere. History
starts with the version that added this screen. Discarded sessions count as practice time and are
marked as not saved.

## Pronunciation

The web app uses the browser's speech engine. On the phone that is Android's **text-to-speech**
engine (usually *Speech Services by Google*), which speaks offline with the voices installed on
the phone. Nothing needs to be set up for languages the phone already has.

- **Start screen → Pronunciation** shows which voice is used for each language of the workbook.
- A missing language: **Install voices** opens the engine's voice list; download the language,
  then come back. The app notices the new voice.
- *Also use online voices* allows voices that need the internet (better quality for some
  languages). The text is then sent to the voice's provider, so it is off by default.
- **Listening** needs a voice for the word's language, as in the web app.

## Add words

The **+** button on the start screen opens *Add a word*. Type a word and press **Look up**: the
app fetches that one word from [kaikki.org](https://kaikki.org) (English Wiktionary, CC BY-SA)
and fills in the fields. Pick the right entry and meaning, check the rest, choose a topic and
press **Add to workbook**. A backup is made first, and the word goes into the first free row of
that sheet. Only the word and its meaning are required; a word with gaps gets `to complete` in
its Notes column, as on the desktop.

- German entries are filled exactly as the desktop's offline dictionary fills them (article,
  plural, verb forms), so the new word joins the der/die/das and forms exercises.
- For an English→Persian workbook the meaning comes from Wiktionary's Persian translations,
  where it has one; otherwise type it in.
- The first **Look up** asks whether the app may go online. Only the typed word is sent, nothing
  from your workbook. Say no, or go offline, and you fill in the fields yourself; the switch on
  the screen changes the answer later.
- **Open in dictionary app** shows the word in a dictionary installed on the phone (any app
  that offers itself for selected text, e.g. GoldenDict or Google Translate), to read there.
  Android doesn't let one app read another app's dictionary, so copy what you need by hand.
- Adding is refused while a review session is unsaved: the session's own Save would then see
  a changed file and refuse.

## What's the same, what differs

Same: deck modes (Due now, Topics, All topics, Difficult), new-word slots, weighted draw,
repeats, all exercises (flashcards, multiple choice, fill in the blank, type the word, listening,
sentence scramble, der/die/das, forms, mixed), suggested grades, the 1–5 buttons with their
previews, the summary, Light / Dark / Sepia / System themes.

Differs:

- Keyboard shortcuts are replaced by taps. The keyboard's **Done** key checks a typed answer.
- A flashcard turns over to show its answer.
- Backups and the review log (`reviews.csv`) are kept inside the app, not in `~/.flashcards`.
- The workbook's dates in column K are read as Excel date numbers. A date typed as text is
  ignored, as in the desktop app.

## Build it yourself

With [Android Studio](https://developer.android.com/studio): *Open* this `android` folder,
then *Run*. Or on the command line, with the Android SDK installed:

```
./gradlew testDebugUnitTest      # the unit tests (no phone needed)
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

CI signs the release APK with the key in the repository secrets `SIGNING_KEYSTORE_BASE64` (the
keystore file, base64) and `SIGNING_PASSWORD`, so every build installs over the previous one.
Without them it falls back to a throwaway debug key, and each build must be installed fresh.

## Layout

```
app/src/main/java/com/fazelavb/flashcards/
  core/        pure Kotlin, unit-tested on the JVM; one file per Python module
    Models.kt      Card, language pair, confidence averaging       (models.py)
    Fsrs.kt        the FSRS-6 scheduler                             (the fsrs package)
    Srs.kt         schedule <-> columns M..R, due status            (srs.py)
    Xlsx.kt        a small read-only .xlsx reader                   (openpyxl's part)
    Workbook.kt    topic sheets -> cards                            (workbook.py)
    Workbooks.kt   the list of workbooks, per-workbook deck settings (config.py)
    Writeback.kt   surgical cell edits in the .xlsx                 (writeback.py)
    Exercises.kt   the exercises and answer checking               (exercises.py)
    Session.kt     deck building, the review session               (session.py)
    Engine.kt      what each button does, as data for the screens  (service.py)
    Dictionary.kt  kaikki.org entries -> Add-word fields            (dictionary.py)
    AddWord.kt     checks and cells of a new word's row             (service.py add_word)
  data/        the workbook file (Storage Access Framework), settings, the saved session,
               the dictionary download
  speech/      text-to-speech
  ui/          Jetpack Compose screens: start, review, summary, progress, add a word
app/src/test/  unit tests; resources/make_fixtures.py makes the test workbooks
```
