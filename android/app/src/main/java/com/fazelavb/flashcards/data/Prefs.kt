package com.fazelavb.flashcards.data

import android.content.Context
import android.net.Uri
import com.fazelavb.flashcards.core.DeckOptions
import com.fazelavb.flashcards.core.Direction
import com.fazelavb.flashcards.core.ExerciseChoice
import com.fazelavb.flashcards.core.Mode
import com.fazelavb.flashcards.core.Order
import com.fazelavb.flashcards.core.OwnDeck
import com.fazelavb.flashcards.core.ReviewSession
import com.fazelavb.flashcards.core.SavedWorkbook
import com.fazelavb.flashcards.core.SessionState
import com.fazelavb.flashcards.core.own
import com.fazelavb.flashcards.core.withOwn
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

enum class ThemeChoice(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), SEPIA("Sepia") }

/** Settings kept on the phone: the workbooks, the deck settings, theme and pronunciation. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("flashcards", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(SavedWorkbook.serializer())

    init {
        migrateToSeveralWorkbooks()
    }

    /** The workbook in use. Kept under its old key, so an upgrade opens the same file. */
    var workbookUri: Uri?
        get() = sp.getString("workbook", null)?.let(Uri::parse)
        set(v) = sp.edit().putString("workbook", v?.toString()).apply()

    /** Every workbook opened so far, in the order added (core/Workbooks.kt). */
    var workbooks: List<SavedWorkbook>
        get() = sp.getString("workbooks", null)
            ?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }
            ?: emptyList()
        set(v) = sp.edit().putString("workbooks", json.encodeToString(listSerializer, v)).apply()

    var theme: ThemeChoice
        get() = enumOr(sp.getString("theme", null), ThemeChoice.SYSTEM)
        set(v) = sp.edit().putString("theme", v.name).apply()

    /** Say the word when it appears (on the answer side if the card doesn't show it). */
    var autoSpeak: Boolean
        get() = sp.getBoolean("autoSpeak", true)
        set(v) = sp.edit().putBoolean("autoSpeak", v).apply()

    /** Also use voices that need the internet (better quality; the text goes to the voice's provider). */
    var onlineVoices: Boolean
        get() = sp.getBoolean("onlineVoices", false)
        set(v) = sp.edit().putBoolean("onlineVoices", v).apply()

    /**
     * Consent to online lookup on the Add-word screen: null = not asked yet, so the app
     * asks before the first lookup sends anything. Android grants the INTERNET permission
     * at install without asking the user; this is the app's own, explicit opt-in.
     */
    var onlineLookup: Boolean?
        get() = if (sp.contains("onlineLookup")) sp.getBoolean("onlineLookup", false) else null
        set(v) = sp.edit().apply { if (v == null) remove("onlineLookup") else putBoolean("onlineLookup", v) }.apply()

    /** The deck settings for `workbook`: the shared ones plus that workbook's own (OwnDeck). */
    fun deck(workbook: Uri?): DeckOptions {
        val shared = DeckOptions(
            threshold = sp.getInt("threshold", 2),
            order = enumOr(sp.getString("order", null), Order.WEIGHTED),
            repeat = sp.getBoolean("repeat", false),
            size = sp.getInt("size", 20),
            newPerSession = sp.getInt("newPerSession", 5),
        )
        // A workbook opened for the first time starts from the defaults: another
        // workbook's topics would select nothing in it.
        return shared.withOwn(workbook?.let { readOwn(ownPrefix(it)) } ?: OwnDeck())
    }

    fun saveDeck(workbook: Uri?, d: DeckOptions) {
        val e = sp.edit()
            .putInt("threshold", d.threshold).putString("order", d.order.name)
            .putBoolean("repeat", d.repeat).putInt("size", d.size).putInt("newPerSession", d.newPerSession)
        if (workbook != null) writeOwn(e, ownPrefix(workbook), d.own())
        e.apply()
    }

    /** Drop a removed workbook's own deck settings. */
    fun forgetDeck(workbook: Uri) {
        val p = ownPrefix(workbook)
        sp.edit().apply { OWN_KEYS.forEach { remove(p + it) } }.apply()
    }

    private fun ownPrefix(workbook: Uri) = "own:$workbook:"

    private fun readOwn(p: String) = OwnDeck(
        mode = enumOr(sp.getString(p + "mode", null), Mode.DUE),
        exercise = enumOr(sp.getString(p + "exercise", null), ExerciseChoice.FLASHCARD),
        topics = sp.getStringSet(p + "topics", emptySet())!!.sorted(),
        direction = enumOr(sp.getString(p + "direction", null), Direction.MIXED),
    )

    private fun writeOwn(e: android.content.SharedPreferences.Editor, p: String, own: OwnDeck) {
        e.putString(p + "mode", own.mode.name).putString(p + "exercise", own.exercise.name)
            .putStringSet(p + "topics", own.topics.toSet()).putString(p + "direction", own.direction.name)
    }

    /**
     * Before several workbooks (0.1.x): one "workbook" and its mode, exercise,
     * topics and direction at top level. Turn that into a one-entry list and move
     * those four under the workbook they were chosen for, so an upgrade keeps
     * them and a second workbook does not inherit them. Runs once: afterwards
     * "workbooks" exists.
     */
    private fun migrateToSeveralWorkbooks() {
        if (sp.contains("workbooks")) return
        val current = workbookUri
        val e = sp.edit()
        if (current != null) {
            e.putString("workbooks", json.encodeToString(listSerializer, listOf(SavedWorkbook(current.toString()))))
            if (sp.contains("mode")) writeOwn(e, ownPrefix(current), readOwn(""))
        } else {
            e.putString("workbooks", "[]")
        }
        OWN_KEYS.forEach { e.remove(it) }
        // commit, not apply: the getters right after this read the new keys.
        e.commit()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private companion object {
        val OWN_KEYS = listOf("mode", "exercise", "topics", "direction")
    }
}

/**
 * The session in progress, saved after every action: Android may stop the app
 * in the background, and an unsaved session must not be lost with it.
 */
class SessionStore(context: Context) {
    private val file = File(context.filesDir, "session.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun save(session: ReviewSession?) {
        if (session == null) {
            file.delete()
            return
        }
        val tmp = File(file.parentFile, "session.json.tmp")
        tmp.writeText(json.encodeToString(SessionState.serializer(), session.state))
        tmp.renameTo(file)
    }

    fun load(): SessionState? = runCatching {
        if (file.exists()) json.decodeFromString(SessionState.serializer(), file.readText()) else null
    }.getOrNull()
}
