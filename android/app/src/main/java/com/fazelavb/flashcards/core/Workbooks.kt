package com.fazelavb.flashcards.core

import kotlinx.serialization.Serializable

/*
 * Several workbooks, one per language, and switching between them: the phone's
 * counterpart of config.py's "workbooks" list (flashcards/config.py).
 *
 * Pure Kotlin so the rules are unit-tested; data/Prefs.kt only stores the
 * results. Progress needs nothing here: each word's confidence and FSRS
 * schedule live in its own workbook (columns L-R), so switching loses nothing.
 */

/** A workbook the user has opened. `uri` is the content URI as a string (Prefs stores text). */
@Serializable
data class SavedWorkbook(
    val uri: String,
    /** File name, for telling apart two workbooks with the same pair. */
    val name: String? = null,
    /** "German → English" from A1/B1; null until the workbook has been opened by this version. */
    val label: String? = null,
)

/** One entry of the workbook menu. */
data class WorkbookEntry(val uri: String, val title: String, val active: Boolean)

/**
 * Deck settings that name one workbook's content, kept per workbook: topics are
 * its sheet names, and the exercises (der/die/das, Forms) and the useful
 * direction differ by language. Same split as config.WORKBOOK_PREF_KEYS.
 * Session size, order, threshold, repeat and new words describe how you like to
 * study, so they stay shared.
 */
data class OwnDeck(
    val mode: Mode = Mode.DUE,
    val exercise: ExerciseChoice = ExerciseChoice.FLASHCARD,
    val topics: List<String> = emptyList(),
    val direction: Direction = Direction.MIXED,
)

fun DeckOptions.own() = OwnDeck(mode, exercise, topics, direction)

fun DeckOptions.withOwn(own: OwnDeck) = copy(mode = own.mode, exercise = own.exercise, topics = own.topics, direction = own.direction)

object Workbooks {
    fun label(languages: LanguagePair) = "${languages.term} → ${languages.native}"

    /** Add `uri`, or refresh its name and label if it is already in the list (order kept). */
    fun remember(list: List<SavedWorkbook>, uri: String, name: String?, label: String?): List<SavedWorkbook> =
        if (list.any { it.uri == uri }) list.map { if (it.uri == uri) SavedWorkbook(uri, name ?: it.name, label ?: it.label) else it }
        else list + SavedWorkbook(uri, name, label)

    fun remove(list: List<SavedWorkbook>, uri: String) = list.filterNot { it.uri == uri }

    /**
     * The workbook to show after `removed` is taken off the list: the same one
     * if another was removed, else the first that is left (null: none left).
     */
    fun activeAfterRemove(left: List<SavedWorkbook>, active: String?, removed: String): String? =
        if (active != null && active != removed) active else left.firstOrNull()?.uri

    /** Menu entries: named by language pair, and also by file name when two share a pair. */
    fun entries(list: List<SavedWorkbook>, active: String?): List<WorkbookEntry> {
        val titles = list.map { it.label ?: it.name ?: "Workbook" }
        return list.mapIndexed { i, w ->
            val twin = titles.count { it == titles[i] } > 1 && w.label != null && w.name != null
            WorkbookEntry(w.uri, if (twin) "${titles[i]} · ${w.name}" else titles[i], w.uri == active)
        }
    }
}
