package com.fazelavb.flashcards.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fazelavb.flashcards.core.Answer
import com.fazelavb.flashcards.core.CardView
import com.fazelavb.flashcards.core.DeckOptions
import com.fazelavb.flashcards.core.Engine
import com.fazelavb.flashcards.core.MemoryBreakdown
import com.fazelavb.flashcards.core.Progress
import com.fazelavb.flashcards.core.ProgressSummary
import com.fazelavb.flashcards.core.SessionRecord
import com.fazelavb.flashcards.core.Overview
import com.fazelavb.flashcards.core.ReviewSession
import com.fazelavb.flashcards.core.Scope
import com.fazelavb.flashcards.core.Summary
import com.fazelavb.flashcards.core.UserException
import com.fazelavb.flashcards.core.WorkbookException
import com.fazelavb.flashcards.core.WritebackException
import com.fazelavb.flashcards.core.AddWord
import com.fazelavb.flashcards.core.Dictionary
import com.fazelavb.flashcards.core.Suggestion
import com.fazelavb.flashcards.core.WordFields
import com.fazelavb.flashcards.core.WorkbookEntry
import com.fazelavb.flashcards.core.Workbooks
import com.fazelavb.flashcards.data.DictionaryClient
import com.fazelavb.flashcards.data.LoadedWorkbook
import com.fazelavb.flashcards.data.Prefs
import com.fazelavb.flashcards.data.ProgressStore
import com.fazelavb.flashcards.data.SessionStore
import com.fazelavb.flashcards.data.ThemeChoice
import com.fazelavb.flashcards.data.WorkbookRepository
import com.fazelavb.flashcards.speech.Speaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/*
 * The app's state and what each button does: the phone's counterpart of the
 * web app's server (service.py). The rules are in core/; this wires them to
 * the workbook file, the settings and the speech engine.
 *
 * Stages, as in the web app: setup -> review -> summary -> saved.
 */

enum class Stage { LOADING, SETUP, REVIEW, SUMMARY, SAVED, PROGRESS, ADD }

/** What the Progress screen shows; built on the phone from the workbook and the app's history. */
data class ProgressView(
    val breakdown: MemoryBreakdown?,
    val history: List<SessionRecord>,
    val daily: List<Pair<LocalDate, Double>>,
    val summary: ProgressSummary,
)

/** The Add-word form. Kept here, not in the screen, so it survives rotation and reloads. */
data class AddState(
    val query: String = "",
    val looking: Boolean = false,
    /** A lookup has run: the form fields are shown. */
    val looked: Boolean = false,
    val suggestions: List<Suggestion> = emptyList(),
    val picked: Int = 0,
    val fields: WordFields = WordFields(),
    val topic: String? = null,
    val note: String? = null,
    val existsIn: List<String> = emptyList(),
    val saving: Boolean = false,
    /** The user's answer to "look words up online?"; null = not asked yet. */
    val online: Boolean? = null,
    /** The consent dialog is open (shown on the first Look up). */
    val askOnline: Boolean = false,
)

data class SavedInfo(val words: Int, val cells: Int, val sheets: List<String>, val backup: String, val warning: String?)

data class UiState(
    val stage: Stage = Stage.LOADING,
    val workbookName: String? = null,
    val hasWorkbook: Boolean = false,
    /** Every workbook opened so far (one per language, typically), for the switch menu. */
    val workbooks: List<WorkbookEntry> = emptyList(),
    val loadError: String? = null,
    val overview: Overview? = null,
    val deck: DeckOptions = DeckOptions(),
    val scope: Scope? = null,
    val card: CardView? = null,
    val revealed: Boolean = false,
    val summary: Summary? = null,
    val saved: SavedInfo? = null,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val busy: Boolean = false,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val autoSpeak: Boolean = true,
    val onlineVoices: Boolean = false,
    val backups: Int = 0,
    val progress: ProgressView? = null,
    val add: AddState = AddState(),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val repo = WorkbookRepository(app)
    private val store = SessionStore(app)
    private val progressStore = ProgressStore(app)
    val speaker = Speaker(app).also { it.online = prefs.onlineVoices }
    private val engine = Engine()
    private val dictionary = DictionaryClient()

    private var loaded: LoadedWorkbook? = null
    private var session: ReviewSession? = null

    private val _state = MutableStateFlow(
        UiState(deck = prefs.deck(prefs.workbookUri), theme = prefs.theme, autoSpeak = prefs.autoSpeak, onlineVoices = prefs.onlineVoices),
    )
    val state: StateFlow<UiState> = _state

    init {
        reload(resume = true)
    }

    override fun onCleared() {
        speaker.shutdown()
    }

    // ------------------------------------------------------------------ workbook

    /** Read the workbook again (on start, after Save, when coming back to the app). */
    fun reload(resume: Boolean = false) {
        if (session != null && !resume) return  // never swap the file under a running session
        val uri = prefs.workbookUri
        if (uri == null) {
            _state.update { it.copy(stage = Stage.SETUP, hasWorkbook = false, overview = null, loadError = null, workbookName = null) }
            publishWorkbooks()
            return
        }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repo.load(uri) } }
            // Building the start screen is inside the catch too: a bug there must show a message, not crash the app.
            result.mapCatching { lw ->
                loaded = lw
                if (resume) restoreSession(lw)
                refreshSetup(lw)
            }.onFailure { e ->
                loaded = null
                _state.update {
                    it.copy(stage = if (session == null) Stage.SETUP else it.stage, hasWorkbook = true, overview = null,
                        loadError = describe(e), busy = false, workbookName = repo.displayName(uri))
                }
                // The menu still lists it, so you can switch to another or remove this one.
                publishWorkbooks()
            }
        }
    }

    /**
     * Open a workbook, picked new or chosen from the menu, and make it the one in use.
     * Earlier ones stay remembered (and readable: their permission is kept), so the menu
     * switches back in one tap. Each keeps its own topics, mode, exercise and direction.
     */
    fun chooseWorkbook(uri: Uri) {
        // A session's grades belong to the workbook it started on (they are written there on Save).
        if (session != null) return flash("Finish or discard the current session before changing the workbook.", true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repo.load(uri) } }
            result.mapCatching { lw ->
                repo.remember(uri)
                prefs.workbookUri = uri
                loaded = lw
                _state.update { it.copy(deck = prefs.deck(uri)) }
                refreshSetup(lw)
                flash("Now reviewing ${Workbooks.label(lw.data.languages)}")
            }.onFailure { e -> flash(describe(e), true) }
        }
    }

    /** Take a workbook off the menu. The file and its progress are not touched. */
    fun removeWorkbook(uri: Uri) {
        val active = prefs.workbookUri
        if (session != null && uri == active) return flash("Finish or discard the current session before removing this workbook.", true)
        val left = Workbooks.remove(prefs.workbooks, uri.toString())
        prefs.workbooks = left
        prefs.forgetDeck(uri)
        repo.forget(uri)
        val next = Workbooks.activeAfterRemove(left, active?.toString(), uri.toString())
        if (next == active?.toString()) return publishWorkbooks()
        prefs.workbookUri = next?.let(Uri::parse)
        loaded = null
        _state.update { it.copy(deck = prefs.deck(prefs.workbookUri), overview = null, scope = null) }
        reload()
    }

    private fun publishWorkbooks() =
        _state.update { it.copy(workbooks = Workbooks.entries(prefs.workbooks, prefs.workbookUri?.toString())) }

    private fun refreshSetup(lw: LoadedWorkbook) {
        // Added on first open, label refreshed on every load (A1/B1 may have been edited,
        // and a list carried over from 0.1.x has no labels yet).
        prefs.workbooks = Workbooks.remember(prefs.workbooks, lw.uri.toString(), lw.name, Workbooks.label(lw.data.languages))
        publishWorkbooks()
        val known = lw.data.topics.toSet()
        val deck = _state.value.deck.let { d -> d.copy(topics = d.topics.filter { it in known }) }
        _state.update {
            it.copy(
                hasWorkbook = true, workbookName = lw.name, loadError = null, busy = false,
                overview = engine.overview(lw.data, deck.threshold), deck = deck,
                scope = runCatching { engine.scope(lw.data, deck) }.getOrNull(),
                backups = repo.backupCount(),
                stage = if (session != null || it.stage in setOf(Stage.SAVED, Stage.PROGRESS, Stage.ADD)) it.stage else Stage.SETUP,
            )
        }
    }

    private fun restoreSession(lw: LoadedWorkbook) {
        val saved = store.load() ?: return
        val s = engine.resume(lw.data, saved)
        if (s == null) {
            store.save(null)
            flash("The workbook changed since your last session, so its unsaved grades could not be resumed.", true)
            return
        }
        session = s
        showSession()
    }

    // ------------------------------------------------------------------ deck settings

    fun updateDeck(deck: DeckOptions) {
        prefs.saveDeck(prefs.workbookUri, deck)
        val data = loaded?.data
        _state.update {
            it.copy(
                deck = deck,
                scope = data?.let { d -> runCatching { engine.scope(d, deck) }.getOrNull() },
                overview = if (data != null && it.overview != null && deck.threshold != it.deck.threshold) engine.overview(data, deck.threshold) else it.overview,
            )
        }
    }

    fun start() {
        val lw = loaded ?: return flash("Choose your vocabulary workbook first.", true)
        try {
            session = engine.start(lw.data, _state.value.deck, speaker.languages(), Random.nextLong(1L shl 31))
            showSession()
        } catch (e: UserException) {
            flash(e.message!!, true)
        }
    }

    // ------------------------------------------------------------------ reviewing

    fun reveal() = _state.update { it.copy(revealed = true) }

    fun check(answer: Answer) = act(keepReveal = true) {
        try {
            it.check(answer)
        } catch (e: IllegalArgumentException) {
            flash(e.message ?: "That answer doesn't fit this exercise.", true)
        }
    }

    fun grade(grade: Int) {
        if (_state.value.busy) return
        act { it.grade(grade, java.time.Instant.now()) }
    }

    fun skip() = act { it.skip() }

    fun end() = act { it.end() }

    fun discard() {
        // A discarded session still counts as practice time; it is marked as not saved.
        session?.let { s -> Progress.record(s, Instant.now(), saved = false)?.let { runCatching { progressStore.add(it) } } }
        session = null
        store.save(null)
        _state.update { it.copy(card = null, summary = null, saved = null, stage = Stage.SETUP) }
        reload()
    }

    fun backToStart() {
        _state.update { it.copy(saved = null, stage = Stage.SETUP) }
        reload()
    }

    fun save() {
        val s = session ?: return
        val lw = loaded ?: return flash("The workbook is not loaded.", true)
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { repo.save(lw, engine.updatesToSave(s, lw.data), s) }
            }
            result.onSuccess { r ->
                val info = SavedInfo(s.gradedIds.size, r.write.cellsWritten, r.write.sheetsTouched, r.backup.name, r.logWarning)
                Progress.record(s, Instant.now(), saved = true)?.let { runCatching { progressStore.add(it) } }
                session = null
                store.save(null)
                _state.update { it.copy(busy = false, stage = Stage.SAVED, saved = info, summary = null, card = null) }
                reload()
            }.onFailure { e ->
                _state.update { it.copy(busy = false) }
                flash(describe(e), true)
            }
        }
    }

    private fun act(keepReveal: Boolean = false, block: (ReviewSession) -> Unit) {
        val s = session ?: return
        if (s.finished) return
        block(s)
        store.save(s)
        showSession(keepReveal)
    }

    private fun showSession(keepReveal: Boolean = false) {
        val s = session ?: return
        val lw = loaded ?: return
        if (s.finished) {
            _state.update { it.copy(stage = Stage.SUMMARY, summary = engine.summary(s, lw.data.languages), card = null, revealed = false) }
        } else {
            _state.update {
                it.copy(stage = Stage.REVIEW, card = engine.cardView(s), revealed = keepReveal && it.revealed, summary = null)
            }
        }
    }

    // ------------------------------------------------------------------ adding words

    fun openAdd() {
        // Adding changes the file, and an open session's Save would then be refused as "workbook changed".
        if (session != null) return flash("Save or discard the current session before adding words.", true)
        if (loaded == null) return flash("Choose your vocabulary workbook first.", true)
        _state.update { it.copy(stage = Stage.ADD, add = it.add.copy(online = prefs.onlineLookup)) }
    }

    fun closeAdd() = _state.update { it.copy(stage = Stage.SETUP) }

    fun editAdd(change: (AddState) -> AddState) = _state.update { it.copy(add = change(it.add)) }

    /** Remember the answer to the consent dialog (or the switch); a "yes" from the dialog runs the lookup. */
    fun setOnlineLookup(allowed: Boolean, thenLookUp: Boolean = false) {
        prefs.onlineLookup = allowed
        editAdd { it.copy(online = allowed, askOnline = false) }
        if (thenLookUp) lookupWord()
    }

    fun dismissOnlineQuestion() = editAdd { it.copy(askOnline = false) }

    fun lookupWord() {
        val lw = loaded ?: return
        val add = _state.value.add
        val query = add.query.trim()
        if (query.isEmpty() || add.looking) return
        // Ask once before the first lookup; DictionaryClient refuses to connect without a yes.
        val allowed = add.online ?: return editAdd { it.copy(askOnline = true) }
        val head = Dictionary.headword(query, lw.data.languages.term)
        val existsIn = lw.data.cards.filter { it.term.lowercase() == head.lowercase() }.map { it.topic }.distinct().sorted()
        editAdd { it.copy(looking = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { dictionary.lookup(query, lw.data.languages, allowed) } }
            editAdd { a ->
                val found = result.getOrDefault(emptyList())
                a.copy(
                    looking = false, looked = true, suggestions = found, picked = 0, existsIn = existsIn,
                    fields = found.firstOrNull()?.let(WordFields::from) ?: WordFields(term = head),
                    note = when {
                        !allowed -> "Online lookup is off: fill in the fields yourself, or open the word in a dictionary app."
                        else -> result.exceptionOrNull()?.let(::describe)
                            ?: if (found.isEmpty()) "Not in the dictionary. You can still save it with what you know." else null
                    },
                )
            }
        }
    }

    fun pickSuggestion(i: Int) = editAdd { a ->
        a.suggestions.getOrNull(i)?.let { a.copy(picked = i, fields = WordFields.from(it)) } ?: a
    }

    fun addWord() {
        val lw = loaded ?: return
        if (session != null) return flash("Save or discard the current session before adding words.", true)
        val a = _state.value.add
        if (a.saving) return
        val cells = try {
            AddWord.cells(a.fields, a.topic, lw.data, LocalDate.now())
        } catch (e: UserException) {
            return flash(e.message!!, true)
        }
        editAdd { it.copy(saving = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val row = repo.addWord(lw, a.topic!!, cells)
                    // Re-read here, before the form opens again: a second word added while a
                    // background reload is still running would be checked against the old file
                    // and refused as "workbook changed". A failed re-read must not hide the add.
                    row to runCatching { repo.load(lw.uri) }.getOrNull()
                }
            }
            result.onSuccess { (row, fresh) ->
                if (fresh != null) {
                    loaded = fresh
                    refreshSetup(fresh)
                } else reload()
                // Keep the topic: words are usually added several at a time to one sheet.
                editAdd { AddState(topic = it.topic, online = it.online) }
                flash("Added “${a.fields.term.trim()}” to ${a.topic}, row $row.")
            }.onFailure { e ->
                editAdd { it.copy(saving = false) }
                flash(describe(e), true)
            }
        }
    }

    // ------------------------------------------------------------------ progress

    fun openProgress() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val history = progressStore.history()
        val usage = progressStore.usage()
        val view = ProgressView(
            breakdown = loaded?.data?.let { Progress.breakdown(it.cards, it.topics, Instant.now()) },
            history = history,
            daily = Progress.dailyMinutes(usage, today, 14),
            summary = Progress.summary(history, usage, today, zone),
        )
        _state.update { it.copy(stage = Stage.PROGRESS, progress = view) }
    }

    fun closeProgress() = _state.update { it.copy(stage = Stage.SETUP, progress = null) }

    // Time the app is on screen, per day: started when it comes to the front, added when it leaves.
    private var visibleSince: Long? = null

    fun appVisible() {
        visibleSince = System.currentTimeMillis()
    }

    fun appHidden() {
        val since = visibleSince ?: return
        visibleSince = null
        val seconds = (System.currentTimeMillis() - since) / 1000
        // An hour or more in one stretch is the screen left on, not study: count at most an hour.
        runCatching { progressStore.addUsage(LocalDate.now(), seconds.coerceAtMost(3600)) }
    }

    // ------------------------------------------------------------------ settings

    fun setTheme(t: ThemeChoice) {
        prefs.theme = t
        _state.update { it.copy(theme = t) }
    }

    fun setAutoSpeak(on: Boolean) {
        prefs.autoSpeak = on
        _state.update { it.copy(autoSpeak = on) }
    }

    fun setOnlineVoices(on: Boolean) {
        prefs.onlineVoices = on
        speaker.online = on
        _state.update { it.copy(onlineVoices = on) }
    }

    fun flash(text: String, error: Boolean = false) = _state.update { it.copy(message = text, messageIsError = error) }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun describe(e: Throwable): String = when (e) {
        is UserException, is WorkbookException, is WritebackException -> e.message ?: "Something went wrong."
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }
}
