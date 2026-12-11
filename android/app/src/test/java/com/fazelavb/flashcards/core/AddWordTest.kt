package com.fazelavb.flashcards.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class AddWordTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val tisch = WordFields(term = "Tisch", meaning = "table", article = "der")

    private fun rejects(fields: WordFields, topic: String?, message: String) {
        try {
            AddWord.cells(fields, topic, Workbook.load(germanBytes()), today)
            fail("accepted $fields")
        } catch (e: UserException) {
            assertTrue(e.message!!, message in e.message!!)
        }
    }

    @Test fun validates() {
        rejects(tisch.copy(meaning = " "), "Verbs", "at least the word and its meaning")
        rejects(tisch, null, "Pick a topic")
        rejects(tisch, "Overview", "Pick a topic")  // not a topic sheet
        rejects(WordFields(term = "stift", meaning = "pen", article = "der"), "Verbs", "already in School & Office")
    }

    @Test fun buildsTheRow() {
        val cells = AddWord.cells(tisch.copy(notes = "my note", forms = "die\u0007Tische"), "School & Office", Workbook.load(germanBytes()), today)
        assertEquals(CellWrite.Text("Tisch"), cells["A"])
        assertEquals(CellWrite.Text("die Tische"), cells["E"])  // control character removed
        assertEquals(CellWrite.Text("my note; to complete"), cells["J"])
        assertNull(cells["C"])  // empty fields are not written
        assertEquals(CellWrite.Number(46367.0), cells["K"])  // Excel's serial number for 2026-12-11
    }

    @Test fun appendsARowTheReaderSees() {
        val original = germanBytes()
        val before = Workbook.load(original)
        val cells = AddWord.cells(tisch.copy(wordType = "Noun", forms = "die Tische"), "School & Office", before, today)
        val (result, row) = Writeback.appendRow(original, "School & Office", cells)
        val lastRow = before.cards.filter { it.sheet == "School & Office" }.maxOf { it.row }
        assertEquals(lastRow + 1, row)

        val after = Workbook.load(result.bytes)
        val card = after.cards.byTerm("Tisch")
        assertEquals(row, card.row)
        assertEquals("table", card.meaning)
        assertEquals("die Tische", card.forms)
        assertEquals(today, card.dateAdded)
        assertNull(card.confidence)
        assertEquals(before.cards.size + 1, after.cards.size)
        // A second word goes below the first.
        val (_, next) = Writeback.appendRow(result.bytes, "School & Office", mapOf("A" to CellWrite.Text("Stuhl"), "B" to CellWrite.Text("chair")))
        assertEquals(row + 1, next)
    }

    @Test fun ensureRowKeepsRowsInOrder() {
        val xml = """<sheetData><row r="1"><c r="A1"/></row><row r="5"></row></sheetData>"""
        assertEquals("""<sheetData><row r="1"><c r="A1"/></row><row r="3"></row><row r="5"></row></sheetData>""", Writeback.ensureRow(xml, 3))
        assertEquals("""<sheetData><row r="2"></row></sheetData>""", Writeback.ensureRow("<sheetData/>", 2))
        assertEquals("""<sheetData><row r="4" spans="1:2"></row></sheetData>""", Writeback.ensureRow("""<sheetData><row r="4" spans="1:2"/></sheetData>""", 4))
    }
}
