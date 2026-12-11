package com.fazelavb.flashcards.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * The rules for adding a word to a topic sheet: a port of service.py `add_word`.
 * Returns the cells of the new row; data/WorkbookRepository writes them with
 * Writeback.appendRow after the usual changed-file check and backup.
 */

/** The form's fields, keyed as in service.py WORD_COLUMNS. */
data class WordFields(
    val term: String = "",
    val meaning: String = "",
    val wordType: String = "",
    val article: String = "",
    val forms: String = "",
    val pronunciation: String = "",
    val example: String = "",
    val exampleNative: String = "",
    val synonyms: String = "",
    val notes: String = "",
) {
    companion object {
        fun from(s: Suggestion, meaning: String = s.meanings.firstOrNull().orEmpty()) = WordFields(
            term = s.term, meaning = meaning, wordType = s.wordType, article = s.article, forms = s.forms,
            pronunciation = s.pronunciation, example = s.example, exampleNative = s.exampleNative, synonyms = s.synonyms,
        )
    }
}

object AddWord {
    // Excel's day 0 for date serial numbers (1900 system, with its leap-year bug folded in).
    private val EXCEL_EPOCH: LocalDate = LocalDate.of(1899, 12, 30)

    // Control characters would make the sheet XML unreadable for Excel.
    private val CONTROL = Regex("[\\u0000-\\u001f\\ufffe\\uffff]+")

    /** Cells A..K of the new row. Throws UserException with a message for the form. */
    fun cells(fields: WordFields, topic: String?, data: WorkbookData, today: LocalDate): Map<String, CellWrite> {
        val v = fields.copy(
            term = clean(fields.term), meaning = clean(fields.meaning), wordType = clean(fields.wordType),
            article = clean(fields.article), forms = clean(fields.forms), pronunciation = clean(fields.pronunciation),
            example = clean(fields.example), exampleNative = clean(fields.exampleNative),
            synonyms = clean(fields.synonyms), notes = clean(fields.notes),
        )
        if (v.term.isEmpty() || v.meaning.isEmpty()) throw UserException("A word needs at least the word and its meaning.")
        if (topic == null || topic !in data.topics) throw UserException("Pick a topic.")
        // Same word with the same article is a duplicate; "der Leiter" and "die Leiter" are two words.
        val key = v.term.lowercase() to v.article.ifEmpty { "—" }
        data.cards.firstOrNull { (it.term.lowercase() to (it.articleAux ?: "—")) == key }?.let {
            throw UserException("“${v.term}” is already in ${it.topic}.")
        }
        // Flag the row for finishing on the laptop, as the desktop form does.
        val notes = if (listOf(v.wordType, v.example, v.exampleNative, v.synonyms).any { it.isEmpty() }) {
            listOf(v.notes, "to complete").filter { it.isNotEmpty() }.joinToString("; ")
        } else v.notes

        val text = linkedMapOf(
            "A" to v.term, "B" to v.meaning, "C" to v.wordType, "D" to v.article, "E" to v.forms,
            "F" to v.pronunciation, "G" to v.example, "H" to v.exampleNative, "I" to v.synonyms, "J" to notes,
        )
        val out = LinkedHashMap<String, CellWrite>()
        for ((col, value) in text) if (value.isNotEmpty()) out[col] = CellWrite.Text(value)
        // K as an Excel date number, like the rows typed in Excel.
        out["K"] = CellWrite.Number(ChronoUnit.DAYS.between(EXCEL_EPOCH, today).toDouble())
        return out
    }

    private fun clean(s: String) = s.replace(CONTROL, " ").trim()
}
