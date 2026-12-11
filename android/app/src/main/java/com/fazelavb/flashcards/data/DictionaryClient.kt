package com.fazelavb.flashcards.data

import com.fazelavb.flashcards.core.Dictionary
import com.fazelavb.flashcards.core.LanguagePair
import com.fazelavb.flashcards.core.Suggestion
import com.fazelavb.flashcards.core.UserException
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/*
 * The one network call of the app: fetch a word's entries from kaikki.org (see
 * core/Dictionary.kt). Only the looked-up word is sent; nothing about the workbook.
 * Plain HttpURLConnection: one GET per lookup does not need an HTTP library.
 * Call from a background thread.
 */
class DictionaryClient(private val fetch: (String) -> String? = ::httpGet) {
    /**
     * Suggestions for [typed], best first; empty if the dictionary has no such word.
     * [allowed] is the user's consent to online lookup (Prefs.onlineLookup). It is checked
     * here, at the app's only network call, so no other caller can send a word without it.
     */
    fun lookup(typed: String, pair: LanguagePair, allowed: Boolean): List<Suggestion> {
        if (!allowed) return emptyList()
        val word = Dictionary.headword(typed, pair.term)
        val pages = Dictionary.urls(word, pair.term).mapNotNull(fetch)
        return Dictionary.parse(pages, word, pair)
    }
}

/** The page's text, or null when the word has no page (HTTP 404). */
private fun httpGet(url: String): String? {
    val conn = URL(url).openConnection() as HttpURLConnection
    // Ten seconds: a slow phone network still gets an answer, a dead one gives up visibly.
    conn.connectTimeout = 10_000
    conn.readTimeout = 10_000
    conn.setRequestProperty("User-Agent", "Flashcards-Android")
    return try {
        when (val code = conn.responseCode) {
            200 -> conn.inputStream.use { it.readBytes().decodeToString() }
            404 -> null
            else -> throw UserException("The dictionary answered with an error ($code). Try again later, or fill in the fields yourself.")
        }
    } catch (e: FileNotFoundException) {
        null
    } catch (e: IOException) {
        throw UserException("No connection to the dictionary. Fill in the fields yourself, or try again when online.")
    } finally {
        conn.disconnect()
    }
}
