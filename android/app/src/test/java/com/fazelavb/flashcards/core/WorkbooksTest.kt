package com.fazelavb.flashcards.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The workbook menu's rules; same guarantees as tests/test_workbooks.py on the desktop. */
class WorkbooksTest {
    private val de = "content://docs/German_learning.xlsx"
    private val fa = "content://docs/English_Vocabulary.xlsx"

    @Test fun rememberAddsOnceAndRefreshesTheLabel() {
        var list = Workbooks.remember(emptyList(), de, "German_learning.xlsx", "German → English")
        list = Workbooks.remember(list, fa, "English_Vocabulary.xlsx", "English → Persian")
        list = Workbooks.remember(list, de, null, "Deutsch → English")  // A1 edited; name kept
        assertEquals(listOf(de, fa), list.map { it.uri })
        assertEquals(SavedWorkbook(de, "German_learning.xlsx", "Deutsch → English"), list[0])
    }

    @Test fun entriesAreNamedByPairAndByFileWhenTwoShareIt() {
        val list = listOf(
            SavedWorkbook(de, "German_learning.xlsx", "German → English"),
            SavedWorkbook("content://docs/copy.xlsx", "copy.xlsx", "German → English"),
            SavedWorkbook(fa, "English_Vocabulary.xlsx", "English → Persian"),
            SavedWorkbook("content://docs/old.xlsx"),  // carried over from 0.1.x, not opened since
        )
        assertEquals(
            listOf("German → English · German_learning.xlsx", "German → English · copy.xlsx", "English → Persian", "Workbook"),
            Workbooks.entries(list, fa).map { it.title },
        )
        assertEquals(listOf(false, false, true, false), Workbooks.entries(list, fa).map { it.active })
    }

    @Test fun removingTheActiveOneFallsBackToTheFirstLeft() {
        val list = listOf(SavedWorkbook(de), SavedWorkbook(fa))
        val left = Workbooks.remove(list, fa)
        assertEquals(de, Workbooks.activeAfterRemove(left, fa, fa))
        assertEquals(fa, Workbooks.activeAfterRemove(Workbooks.remove(list, de), fa, de))  // another removed: unchanged
        assertNull(Workbooks.activeAfterRemove(emptyList(), de, de))
    }

    @Test fun ownDeckSettingsSplitFromShared() {
        val d = DeckOptions(mode = Mode.TOPIC, topics = listOf("Verbs"), exercise = ExerciseChoice.ARTICLE, size = 7)
        val fresh = d.withOwn(OwnDeck())
        assertEquals(DeckOptions(size = 7), fresh)  // a new workbook keeps the shared size, not the topics
        assertEquals(d, fresh.withOwn(d.own()))
    }
}
