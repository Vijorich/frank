package app.frank.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatPhotoPayloadTest {

    @Test
    fun `no barcodes keeps text untouched`() {
        assertEquals("hello", outgoingText("hello", emptyList()))
    }

    @Test
    fun `blank text with barcode sends the note alone`() {
        assertEquals("[barcode: 4600682000000]", outgoingText("", listOf("4600682000000")))
    }

    @Test
    fun `text and barcode are joined by a blank line`() {
        assertEquals(
            "log this\n\n[barcode: 0748927024234]",
            outgoingText("log this", listOf("0748927024234")),
        )
    }

    @Test
    fun `multiple barcodes get one note per line`() {
        assertEquals(
            "[barcode: 111]\n[barcode: 222]",
            outgoingText("", listOf("111", "222")),
        )
    }
}
