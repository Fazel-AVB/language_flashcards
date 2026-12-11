package com.fazelavb.flashcards.data

import com.fazelavb.flashcards.core.LanguagePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryClientTest {
    private val de = LanguagePair("German", "English")

    // The privacy promise: without consent, not a single request leaves the phone.
    @Test fun sendsNothingWithoutConsent() {
        val client = DictionaryClient(fetch = { url -> throw AssertionError("fetched $url without consent") })
        assertTrue(client.lookup("Haus", de, allowed = false).isEmpty())
    }

    @Test fun asksForBothCapitalisationsWithConsent() {
        val asked = mutableListOf<String>()
        DictionaryClient(fetch = { url -> asked += url; null }).lookup("haus", de, allowed = true)
        assertEquals(listOf("https://kaikki.org/dictionary/German/meaning/h/ha/haus.jsonl",
            "https://kaikki.org/dictionary/German/meaning/H/Ha/Haus.jsonl"), asked)
    }
}
