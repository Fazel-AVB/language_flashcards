package com.fazelavb.flashcards.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/*
 * kaikki_sample.jsonl: real kaikki.org entries (English Wiktionary, CC BY-SA 4.0) for
 * Haus, gehen, schnell, apple, admonish and clemency, cut down to the fields the parser
 * reads. tests/test_add_word.py (desktop) asserts the same values on the same file,
 * so the two ports can't drift apart: change an expectation here, change it there.
 */
class DictionaryTest {
    private val de = LanguagePair("German", "English")
    private val enFa = LanguagePair("English", "Persian")
    private val lines = resource("kaikki_sample.jsonl").decodeToString().lines()
    private fun entries(word: String) = lines.filter { "\"word\": \"$word\"" in it || "\"word\":\"$word\"" in it }

    @Test fun germanNounMatchesDesktop() {
        val s = Dictionary.parse(entries("Haus"), "Haus", de).first()
        assertEquals(
            Suggestion("Haus", "Noun", "das", "die Häuser", "[haʊ̯s]",
                listOf("house, building", "home (in various phrases)", "theatre"),
                "Dann gingen wir nach Hause", "Then we went home.", "Zuhause, Heimat", false),
            s,
        )
    }

    @Test fun germanVerbAndAdjective() {
        val gehen = Dictionary.parse(entries("gehen"), "gehen", de).first()
        assertEquals("Verb (strong)", gehen.wordType)
        assertEquals("sein", gehen.article)
        assertEquals("geht – ging – ist gegangen", gehen.forms)
        assertEquals("to go, to walk", gehen.meanings.first())

        val schnell = Dictionary.parse(entries("schnell"), "schnell", de)
        assertEquals(listOf("Adjective", "Adverb"), schnell.map { it.wordType })
        assertEquals("schneller – am schnellsten", schnell[0].forms)
        assertEquals("—", schnell[1].forms)
    }

    @Test fun englishToPersianTakesTranslations() {
        val apple = Dictionary.parse(entries("apple"), "apple", enFa)
        val noun = apple.first { it.wordType == "Noun" }
        assertEquals("apples", noun.forms)
        assertEquals("", noun.article)
        assertEquals(listOf("سیب"), noun.meanings)
        assertEquals("/ˈæpəl/", noun.pronunciation)

        val admonish = Dictionary.parse(entries("admonish"), "admonish", enFa).first()
        assertEquals("admonish – admonished – admonished", admonish.forms)
        assertTrue(admonish.meanings.isEmpty())  // no Persian translation listed: typed by hand

        assertEquals("clemencies", Dictionary.parse(entries("clemency"), "clemency", enFa).first().forms)
    }

    @Test fun headwordAndUrls() {
        assertEquals("Hund", Dictionary.headword("  der   Hund ", "German"))
        assertEquals("freuen", Dictionary.headword("sich freuen", "German"))
        assertEquals("go", Dictionary.headword("to go", "English"))
        assertEquals(
            listOf("https://kaikki.org/dictionary/German/meaning/h/ha/haus.jsonl",
                "https://kaikki.org/dictionary/German/meaning/H/Ha/Haus.jsonl"),
            Dictionary.urls("haus", "German"),
        )
        assertEquals("https://kaikki.org/dictionary/German/meaning/%C3%84/%C3%84r/%C3%84rger.jsonl",
            Dictionary.urls("Ärger", "German").first())
        assertEquals("https://kaikki.org/dictionary/English/meaning/a/a/a.jsonl", Dictionary.urls("a", "English").first())
        assertEquals("https://kaikki.org/dictionary/English/meaning/i/ic/ice%20cream.jsonl",
            Dictionary.urls("ice cream", "english").first())
    }

    @Test fun badLinesAreSkipped() {
        assertTrue(Dictionary.parse(listOf("<html>not json</html>", ""), "x", de).isEmpty())
    }
}
