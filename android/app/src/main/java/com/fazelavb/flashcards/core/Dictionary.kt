package com.fazelavb.flashcards.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/*
 * Word lookup for the Add-word form, one word at a time from kaikki.org (English
 * Wiktionary, machine-readable; text under CC BY-SA 4.0). The desktop app downloads
 * the whole German part once (flashcards/dictionary.py); the phone asks for the one
 * word instead, so nothing big is stored. The data/ layer does the network call;
 * this file only builds the address and turns the answer into form fields.
 *
 * German entries are read exactly as dictionary.py:suggestion() reads them, so a
 * word added on the phone has the same article and forms text as one added on the
 * laptop; Exercises.kt (makeForms, articleOf) reads those formats. Other term
 * languages (English for the English->Persian workbook) follow the shapes already in
 * that workbook: "apples", "admonish – admonished – admonished", "/ˈæp.əl/".
 *
 * The meaning comes from the glosses when the native language is English (Wiktionary
 * writes them in English), otherwise from the entry's translations into the native
 * language (an English entry lists e.g. Persian "سیب" for apple).
 */

data class Suggestion(
    val term: String,
    val wordType: String,
    val article: String,
    val forms: String,
    val pronunciation: String,
    val meanings: List<String>,
    val example: String,
    val exampleNative: String,
    val synonyms: String,
    /** Every sense is "form of" another word (e.g. "Häuser"): listed after real entries. */
    val inflected: Boolean,
)

object Dictionary {
    // Same keys and labels as dictionary.py TYPES.
    private val TYPES = mapOf(
        "noun" to "Noun", "verb" to "Verb", "adj" to "Adjective", "adv" to "Adverb", "phrase" to "Phrase",
        "prep_phrase" to "Phrase", "proverb" to "Phrase", "intj" to "Interjection", "conj" to "Conjunction",
        "prep" to "Preposition", "pron" to "Pronoun", "num" to "Numeral", "det" to "Determiner",
        "particle" to "Particle", "article" to "Article",
    )
    private val ARTICLES = mapOf("m" to "der", "f" to "die", "n" to "das", "pl" to "die")
    private val json = Json { ignoreUnknownKeys = true }

    /** The word as the dictionary lists it: no leading article, "sich" or English "to". */
    fun headword(typed: String, termLanguage: String): String {
        val word = typed.trim().split(Regex("\\s+")).joinToString(" ")
        return when (languageCode(termLanguage)) {
            "de" -> word.replace(Regex("^(der|die|das|sich)\\s+", RegexOption.IGNORE_CASE), "")
            "en" -> word.replace(Regex("^to\\s+", RegexOption.IGNORE_CASE), "")
            else -> word
        }
    }

    /**
     * kaikki.org addresses to try for a word, e.g. German/meaning/H/Ha/Haus.jsonl.
     * The path is case-sensitive, so the other capitalisation of the first letter is
     * tried too: "haus" must also find the noun "Haus", as the desktop's casefolded key does.
     */
    fun urls(headword: String, termLanguage: String): List<String> {
        if (headword.isEmpty()) return emptyList()
        val first = headword.substring(0, headword.offsetByCodePoints(0, 1))
        val flipped = if (first == first.lowercase()) first.uppercase() else first.lowercase()
        val variants = listOf(headword, flipped + headword.substring(first.length)).distinct()
        val lang = termLanguage.trim().replaceFirstChar { it.uppercase() }
        return variants.map { w ->
            val one = w.substring(0, w.offsetByCodePoints(0, 1))
            val two = if (w.codePointCount(0, w.length) >= 2) w.substring(0, w.offsetByCodePoints(0, 2)) else w
            "https://kaikki.org/dictionary/${enc(lang)}/meaning/${enc(one)}/${enc(two)}/${enc(w)}.jsonl"
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Suggestions from the downloaded JSON lines, dictionary forms first, then the typed capitalisation. */
    fun parse(jsonLines: List<String>, typed: String, pair: LanguagePair): List<Suggestion> {
        val found = jsonLines.flatMap { it.lineSequence() }.filter { it.isNotBlank() }
            .mapNotNull { line -> runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() }
            .mapNotNull { suggestion(it, pair) }
            .distinct()
        return found.sortedWith(compareBy<Suggestion>({ it.inflected }, { it.term != typed }))
    }

    /** One entry as form fields; null for kinds the form has no use for (names, symbols...). */
    fun suggestion(entry: JsonObject, pair: LanguagePair): Suggestion? {
        val pos = entry.str("pos")
        val word = entry.str("word")
        val senses = entry.list("senses").filter { it.strings("glosses").isNotEmpty() }
        val type = TYPES[pos]
        if (type == null || word.isNullOrEmpty() || senses.isEmpty()) return null
        val current = senses.filter { s -> s.strings("tags").none { it == "archaic" || it == "obsolete" } }.ifEmpty { senses }
        val head = entry.list("head_templates").joinToString(" ") { it.str("expansion").orEmpty() }
        val german = languageCode(pair.term) == "de"

        var wordType = type
        var article = if (german) "—" else ""
        var forms = if (german) "—" else ""
        when (pos) {
            "noun" -> if (german) {
                val gender = Regex("${Regex.escape(word)} (m|f|n|pl)\\b").find(head)
                article = gender?.let { ARTICLES[it.groupValues[1]] } ?: ""
                val plural = form(entry, "plural")
                forms = when {
                    plural != null -> "die $plural"
                    "no plural" in head -> "— (no plural)"
                    else -> ""
                }
            } else {
                val plural = form(entry, "plural")
                forms = plural ?: if ("uncountable" in head && "countable and" !in head) "— (uncountable)" else ""
            }
            "verb" -> if (german) {
                val aux = form(entry, "auxiliary")
                val present = form(entry, "present", "singular", "third-person")
                val past = form(entry, "past")
                val participle = form(entry, "participle", "past")
                article = aux ?: ""
                val helper = mapOf("haben" to "hat", "sein" to "ist")[aux]
                forms = if (present != null && past != null && participle != null && helper != null) {
                    "$present – $past – $helper $participle"
                } else ""
                Regex("\\((?:class \\d+ )?(weak|strong|irregular)\\b").find(head)?.let {
                    wordType = mapOf("weak" to "Verb (regular, weak)", "strong" to "Verb (strong)",
                        "irregular" to "Verb (irregular)").getValue(it.groupValues[1])
                }
            } else {
                val past = form(entry, "past")
                val participle = form(entry, "participle", "past")
                forms = if (past != null && participle != null) "$word – $past – $participle" else ""
            }
            "adj" -> {
                val comparative = form(entry, "comparative")
                val superlative = form(entry, "superlative")
                forms = if (comparative != null && superlative != null) "$comparative – $superlative" else ""
            }
        }

        val ipa = entry.list("sounds").firstNotNullOfOrNull { it.str("ipa")?.takeIf(String::isNotBlank) }.orEmpty()
        // German workbook: "[haʊ̯s]" as dictionary.py writes it; others keep Wiktionary's "/ˈæpəl/".
        val pronunciation = when {
            ipa.isEmpty() -> ""
            german -> "[${ipa.trim('/', '[', ']')}]"
            else -> ipa
        }

        val englishNative = languageCode(pair.native) == "en"
        val meanings = if (englishNative) {
            current.map { it.strings("glosses").last() }
        } else {
            val code = languageCode(pair.native)
            entry.list("translations")
                .filter { t -> t.str("lang").equals(pair.native, ignoreCase = true) || (code != null && t.str("code") == code) }
                .mapNotNull { it.str("word")?.takeIf(String::isNotBlank) }
        }.distinct().take(8)

        // English native: only examples with a translation, as dictionary.py. Otherwise the
        // sentence alone; Wiktionary quotations can be long literary ones, so cap the length.
        val examples = current.flatMap { it.list("examples") }.mapNotNull { x ->
            val text = x.str("text")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val translation = x.str("english") ?: x.str("translation")
            when {
                englishNative && translation.isNullOrBlank() -> null
                englishNative -> text to translation!!
                text.length <= 150 -> text to ""
                else -> null
            }
        }
        // Shortest first: long ones are mostly literary quotations.
        val (example, exampleNative) = examples.minByOrNull { it.first.length } ?: ("" to "")

        val synonyms = (listOf(entry) + current).flatMap { src -> src.list("synonyms").mapNotNull { it.str("word") } }
            .distinct().take(5).joinToString(", ")
        val inflected = senses.all { s -> s.strings("tags").any { it == "form-of" || it == "alt-of" } }
        return Suggestion(word, wordType, article, forms, pronunciation, meanings, example, exampleNative, synonyms, inflected)
    }

    /** The first form carrying exactly these tags (dictionary.py `_form`). */
    private fun form(entry: JsonObject, vararg tags: String): String? =
        entry.list("forms").firstOrNull { it.strings("tags").toSet() == tags.toSet() }?.str("form")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonElement)?.let {
        runCatching { it.jsonPrimitive.contentOrNull }.getOrNull()
    }

    private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
}
