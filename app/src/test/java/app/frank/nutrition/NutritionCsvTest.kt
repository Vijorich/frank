package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionCsvTest {

    @Test
    fun `parses quoted fields containing delimiters, quotes and newlines`() {
        val csv = "Date,Food,Note\n" +
            "2026-01-15,\"Rice, cooked\",\"line one\nline two\"\n" +
            "2026-01-16,\"He said \"\"hi\"\"\",plain"
        val rows = parseCsvWithDelimiter(csv).first
        assertEquals(listOf("Date", "Food", "Note"), rows[0])
        assertEquals(listOf("2026-01-15", "Rice, cooked", "line one\nline two"), rows[1])
        assertEquals(listOf("2026-01-16", "He said \"hi\"", "plain"), rows[2])
    }

    @Test
    fun `handles CRLF without leaving carriage returns`() {
        val rows = parseCsvWithDelimiter("Date,Meal,Calories\r\n2026-01-15,snack,120\r\n").first
        assertEquals(listOf("2026-01-15", "snack", "120"), rows[1])
        assertEquals(120.0, parseNumber(rows[1][2])!!, 0.0)
    }

    @Test
    fun `handles a final row with no trailing newline`() {
        assertEquals(
            listOf(listOf("A", "B"), listOf("1", "2")),
            parseCsvWithDelimiter("A,B\n1,2").first
        )
    }

    @Test
    fun `detects semicolon delimiter even with commas in text`() {
        assertEquals(';', detectDelimiter("Datum;Mahlzeit;Kalorien"))
        val rows =
            parseCsvWithDelimiter("Datum;Mahlzeit;Kalorien\n2026-01-15;Reis, gekocht;120").first
        assertEquals(listOf("2026-01-15", "Reis, gekocht", "120"), rows[1])
    }

    @Test
    fun `sniffs comma decimal separator and parses it`() {
        assertEquals(',', sniffDecimal(listOf("62,5", "120,25", "58,0")))
        assertEquals(62.5, parseNumber("62,5", ',')!!, 0.0)
        assertEquals(120.25, parseNumber("120,25", ',')!!, 0.0)
        assertEquals('.', sniffDecimal(listOf("1.5", "2.5")))
    }

    @Test
    fun `parseNumber distinguishes absent from zero and strips units`() {
        assertNull(parseNumber(""))
        assertNull(parseNumber(null))
        assertNull(parseNumber("n/a"))
        assertNull(parseNumber("N/A"))
        assertNull(parseNumber("-"))
        assertNull(parseNumber("null"))
        assertNull(parseNumber("abc"))
        assertNull(parseNumber("NaN"))
        assertEquals(0.0, parseNumber("0")!!, 0.0)
        assertEquals(120.0, parseNumber("120 kcal")!!, 0.0)
        assertEquals(1234.0, parseNumber("1,234")!!, 0.0)
        assertEquals(1234.5, parseNumber("1,234.5")!!, 0.0)
        assertEquals(2.5, parseNumber("2.5g")!!, 0.0)
        assertEquals(1234.5, parseNumber("1.234,5", ',')!!, 0.0)
    }

    @Test
    fun `normalizes headers and folds accents`() {
        assertEquals("fat_g", normalizeHeader("Fat (g)"))
        assertEquals("fat_g", normalizeHeader("fat_g"))
        assertEquals("energy_kcal", normalizeHeader("Energy (kcal)"))
        assertEquals("eiweiss", normalizeHeader("Eiweiß"))
        assertEquals("proteines", normalizeHeader("Protéines"))
        assertEquals("b12_ug", normalizeHeader("B12 (µg)"))
        assertEquals("b12_ug", normalizeHeader("B12 (μg)"))
    }

    @Test
    fun `parses dates in iso dmy mdy and two digit years`() {
        assertEquals("2026-07-18", parseDateToken("2026-07-18", "iso"))
        assertEquals("2026-07-18", parseDateToken("2026/07/18", "iso"))
        assertEquals("2026-07-18", parseDateToken("18/07/2026", "dmy"))
        assertEquals("2026-01-15", parseDateToken("01/15/2026", "mdy"))
        assertEquals("2026-06-05", parseDateToken("5/6/2026", "dmy"))
        assertNull(parseDateToken("18/07/2026", "iso"))
        assertEquals("2026-07-18", parseDateToken("18/07/26", "dmy"))
        assertEquals("1999-12-31", parseDateToken("31/12/99", "dmy"))
        assertNull(parseDateToken("31/02/2026", "dmy"))
    }

    @Test
    fun `parseDateColumn sniffs the format across a column`() {
        assertEquals("dmy", parseDateColumn(listOf("05/06/2026", "18/07/2026", "01/01/2026")))
        assertEquals("mdy", parseDateColumn(listOf("01/15/2026", "01/16/2026")))
        assertEquals("iso", parseDateColumn(listOf("2026-01-15", "2026-07-18")))
        assertNull(parseDateColumn(listOf("n/a", "-", "Breakfast")))
    }

    @Test
    fun `parses 12h and 24h times with am pm`() {
        assertEquals(Pair(9, 15), parseTimeToken("9:15 AM"))
        assertEquals(Pair(13, 0), parseTimeToken("1:00 PM"))
        assertEquals(Pair(0, 30), parseTimeToken("12:30 AM"))
        assertEquals(Pair(12, 30), parseTimeToken("12:30 PM"))
        assertEquals(Pair(8, 30), parseTimeToken("08:30"))
        assertEquals(Pair(23, 59), parseTimeToken("23:59"))
        assertNull(parseTimeToken("24:00"))
        assertNull(parseTimeToken("13:00 PM"))
    }

    @Test
    fun `converts kj to kcal by header and median hint`() {
        assertEquals(1195, toKcal(5000.0, "Energy (kJ)"))
        assertEquals(500, toKcal(500.0, "Calories"))
        assertTrue(medianKcalHint(listOf(3000.0, 3200.0, 2800.0)))
        assertFalse(medianKcalHint(listOf(300.0, 400.0)))
    }
}
