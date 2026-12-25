package com.example.zoomies

import com.example.zoomies.data.fuel.receipts.RawShellReceipt
import com.example.zoomies.data.fuel.receipts.ShellFeedException
import com.example.zoomies.data.fuel.receipts.ShellParseResult
import com.example.zoomies.data.fuel.receipts.ShellReceiptParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Parsing of the sanitized feed and receipt slices. The fixtures use fictional addresses and
 * phone digits, but the exact layouts the script actually returns.
 */
class ShellReceiptParserTest {

    private fun raw(
        text: String?,
        times: List<String> = emptyList(),
        emailMs: Long = 1_700_000_000_000L,
        id: String = "msg-1"
    ) = RawShellReceipt(id, emailMs, text, times)

    private fun parsed(text: String?, times: List<String>, emailMs: Long) =
        (ShellReceiptParser.parse(raw(text, times, emailMs)) as ShellParseResult.Parsed).receipt

    // ---------------------------------------------------------------------------------------
    // The fixture table from the spec.
    // ---------------------------------------------------------------------------------------

    @Test
    fun littleFortReceiptParksThePumpTimeInPacificTime() {
        val receipt = parsed(
            "WELCOME Shell Canada 100 HWY 5 V0E 1A1 Little Fort BC (250) 555 - 0101 Bronze " +
                "PUMP No. 04 LITRES 30.150 PRICE/L $1.779 TOTAL FUEL $53.64",
            listOf("09/01/2026 12:31:59", "9/1/2026 12:34:35"),
            1788291581000
        )

        assertEquals(1788291119000L, receipt.pumpTimeMs)
        assertEquals("Bronze", receipt.gradeText)
        assertEquals(30.150, receipt.litres, 1e-9)
        assertEquals(1.779, receipt.pricePerLitre!!, 1e-9)
        assertEquals(53.64, receipt.totalFuel!!, 1e-9)
        assertEquals("100 HWY 5 V0E 1A1 Little Fort BC", receipt.station)
        assertEquals(1788291581000L, receipt.emailMs)
        assertEquals("msg-1", receipt.messageId)
    }

    @Test
    fun twoWordTownReceipt() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 EXAMPLE AVE V0X 0A1 SAMPLE TOWN BC (604) 555-0102 " +
                "REGULAR PUMP No. 05 LITRES 78.487 PRICE/L $1.679 TOTAL FUEL $131.78",
            listOf("05/10/2025 16:57:54", "5/10/2025 17:04:26"),
            1746921990000
        )

        assertEquals(1746921474000L, receipt.pumpTimeMs)
        assertEquals("REGULAR", receipt.gradeText)
        assertEquals(78.487, receipt.litres, 1e-9)
        assertEquals("1 EXAMPLE AVE V0X 0A1 SAMPLE TOWN BC", receipt.station)
    }

    @Test
    fun canmoreReceiptUsesMountainTimeAndTwoWordGrade() {
        val receipt = parsed(
            "WELCOME SHELL CANADA 1 EXAMPLE TRAI CANMORE AB T1W 0A1 (403) 555-0103 " +
                "REGULAR FS PUMP No. 04 LITRES 42.537 PRICE/L $1.329 TOTAL FUEL $56.53",
            listOf("04/23/2025 06:54:30", "4/23/2025 6:57:01 AM"),
            1745413324000
        )

        assertEquals(1745412870000L, receipt.pumpTimeMs)
        assertEquals("REGULAR FS", receipt.gradeText)
        assertEquals(42.537, receipt.litres, 1e-9)
        assertEquals("1 EXAMPLE TRAI CANMORE AB T1W 0A1", receipt.station)
    }

    @Test
    fun zeroLitreAuthorisationIsNotFuel() {
        val result = ShellReceiptParser.parse(
            raw(
                "WELCOME Shell Canada 1 Example Rd. T0L 0A1 Lake Louise AB 403-555-0104 " +
                    "VPOWER93 PUMP No. 05 LITRES 0.000 PRICE/L $1.729 TOTAL FUEL $0.00",
                listOf("04/23/2025 06:07:18"),
                1745410430000
            )
        )

        assertEquals(ShellParseResult.NotFuel, result)
    }

    @Test
    fun vp93ReceiptIsPremium93() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 EXAMPLE AVENUE V0X 0A1 SAMPLETOWN BC (604) 555-0105 " +
                "VP93 PUMP No. 03 LITRES 4.385 PRICE/L $2.389 TOTAL FUEL $10.48",
            listOf("08/30/2026 15:56:15", "8/30/2026 16:04:04"),
            1788130952000
        )

        assertEquals(1788130575000L, receipt.pumpTimeMs)
        assertEquals("VP93", receipt.gradeText)
        assertEquals(4.385, receipt.litres, 1e-9)
    }

    @Test
    fun lateEveningReceiptRollsToTheNextUtcDay() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 EXAMPLE STREET V0X 0A1 SAMPLETOWN BC (604)555-0106 " +
                "VP93 PUMP No. 01 LITRES 40.835 PRICE/L $2.349 TOTAL FUEL $95.92",
            listOf("08/30/2026 19:56:07", "8/30/2026 19:55:46"),
            1788145410000
        )

        assertEquals(1788144967000L, receipt.pumpTimeMs)
        assertEquals("1 EXAMPLE STREET V0X 0A1 SAMPLETOWN BC", receipt.station)
    }

    @Test
    fun goldenReceiptUsesMountainNotPacificTime() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 TRANSCANADA HWY V0A 0A1 GOLDEN BC 250-555-0107 " +
                "REGULAR PUMP No. 03 LITRES 27.007 PRICE/L $1.469 TOTAL FUEL $39.67",
            listOf("04/23/2025 13:14:58", "4/23/2025 13:18:58"),
            1745436088000
        )

        assertEquals(1745435698000L, receipt.pumpTimeMs)
    }

    @Test
    fun merrittReceipt() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 DEWOLF WAY V1K 0A1 MERRITT BC (250) 555-0108 Bronze " +
                "PUMP No. 02 LITRES 22.112 PRICE/L $1.379 TOTAL FUEL $30.49",
            listOf("04/22/2025 17:44:55", "4/22/2025 17:46:41"),
            1745369488000
        )

        assertEquals(1745369095000L, receipt.pumpTimeMs)
    }

    // ---------------------------------------------------------------------------------------
    // Degenerate slices and value derivation.
    // ---------------------------------------------------------------------------------------

    @Test
    fun nullTextIsUnreadable() {
        assertTrue(ShellReceiptParser.parse(raw(null)) is ShellParseResult.Unreadable)
    }

    @Test
    fun textWithoutLitresIsUnreadable() {
        val result = ShellReceiptParser.parse(
            raw("WELCOME Shell Canada 1 MAIN ST Bronze PUMP No. 01 TOTAL FUEL $20.00")
        )
        assertTrue(result is ShellParseResult.Unreadable)
    }

    @Test
    fun textWithoutPumpNumberIsUnreadable() {
        val result = ShellReceiptParser.parse(
            raw("WELCOME Shell Canada 1 MAIN ST Bronze LITRES 20.000 PRICE/L $1.500 TOTAL FUEL $30.00")
        )
        assertTrue(result is ShellParseResult.Unreadable)
    }

    @Test
    fun commaDecimalsAreAccepted() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 MAIN ST Bronze PUMP No. 01 LITRES 30,150 " +
                "PRICE/L $1,779 TOTAL FUEL $53,64",
            emptyList(),
            1_000L
        )

        assertEquals(30.150, receipt.litres, 1e-9)
        assertEquals(1.779, receipt.pricePerLitre!!, 1e-9)
        assertEquals(53.64, receipt.totalFuel!!, 1e-9)
    }

    @Test
    fun missingPriceIsDerivedFromTotal() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 MAIN ST Bronze PUMP No. 01 LITRES 30.000 TOTAL FUEL $53.64",
            emptyList(),
            1_000L
        )

        assertEquals(1.788, receipt.pricePerLitre!!, 1e-9)
    }

    @Test
    fun unparsableTimeFallsBackToTheEmailTime() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 MAIN ST Bronze PUMP No. 01 LITRES 30.000 PRICE/L $1.779",
            listOf("not a time"),
            123_456L
        )
        assertEquals(123_456L, receipt.pumpTimeMs)
    }

    @Test
    fun missingPriceAndTotalStayNull() {
        val receipt = parsed(
            "WELCOME Shell Canada 1 MAIN ST Bronze PUMP No. 01 LITRES 30.000",
            emptyList(),
            1_000L
        )
        assertNull(receipt.pricePerLitre)
        assertNull(receipt.totalFuel)
    }

    // ---------------------------------------------------------------------------------------
    // Feed envelopes.
    // ---------------------------------------------------------------------------------------

    @Test
    fun feedReadsReceiptsAndTruncation() {
        val feed = ShellReceiptParser.parseFeed(
            """{"ok":true,"version":1,"generatedAtMs":5,"truncated":true,"receipts":[
               {"id":"abc","emailMs":7,"text":null,"times":["09/01/2026 12:31:59"]}]}"""
        )

        assertEquals(true, feed.truncated)
        assertEquals(1, feed.receipts.size)
        assertEquals("abc", feed.receipts[0].id)
        assertEquals(7L, feed.receipts[0].emailMs)
        assertNull(feed.receipts[0].text)
        assertEquals(listOf("09/01/2026 12:31:59"), feed.receipts[0].times)
    }

    @Test
    fun unauthorizedKeyHasItsOwnMessage() {
        val error = assertFeedError("""{"ok":false,"error":"unauthorized"}""")
        assertTrue(error.contains("key was rejected"))
    }

    @Test
    fun htmlLoginPageIsNotAFeed() {
        val error = assertFeedError("<html><body>Sign in to continue</body></html>")
        assertTrue(error.contains("didn't return receipts"))
    }

    @Test
    fun otherErrorTextIsPassedThrough() {
        val error = assertFeedError("""{"ok":false,"error":"quota exceeded"}""")
        assertEquals("quota exceeded", error)
    }

    @Test
    fun newerScriptVersionIsRejected() {
        val error = assertFeedError("""{"ok":true,"version":2,"receipts":[]}""")
        assertTrue(error.contains("different version"))
    }

    private fun assertFeedError(json: String): String {
        return try {
            ShellReceiptParser.parseFeed(json)
            fail("expected ShellFeedException")
            ""
        } catch (e: ShellFeedException) {
            e.message.orEmpty()
        }
    }
}
