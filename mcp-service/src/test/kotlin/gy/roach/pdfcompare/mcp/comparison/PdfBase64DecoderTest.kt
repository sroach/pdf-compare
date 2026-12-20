package gy.roach.pdfcompare.mcp.comparison

import java.util.Base64
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class PdfBase64DecoderTest {

    private val decoder = PdfBase64Decoder()

    @Test
    fun `given a valid PDF at the size limit when decoded then bytes are preserved`() {
        val pdf = ByteArray(PdfBase64Decoder.MAX_PDF_SIZE_BYTES).apply {
            "%PDF-".encodeToByteArray().copyInto(this)
            this[this.lastIndex] = 42
        }

        assertArrayEquals(pdf, decoder.decode(Base64.getEncoder().encodeToString(pdf), "beforePdfBase64"))
    }

    @Test
    fun `given malformed Base64 when decoded then an actionable validation error is raised`() {
        val exception = assertThrows(ComparisonToolException::class.java) {
            decoder.decode("not base64!", "beforePdfBase64")
        }

        assertEquals("beforePdfBase64 is not valid padded Base64.", exception.message)
    }

    @Test
    fun `given a non-PDF payload when decoded then the signature is rejected`() {
        val encoded = Base64.getEncoder().encodeToString("hello".encodeToByteArray())

        val exception = assertThrows(ComparisonToolException::class.java) {
            decoder.decode(encoded, "afterPdfBase64")
        }

        assertEquals(
            "afterPdfBase64 does not have a PDF signature; provide the raw Base64 of a PDF file.",
            exception.message,
        )
    }

    @Test
    fun `given a PDF larger than the limit when decoded then it is rejected before decoding`() {
        val oversized = "A".repeat(PdfBase64Decoder.MAX_BASE64_CHARS + 4)

        val exception = assertThrows(ComparisonToolException::class.java) {
            decoder.decode(oversized, "afterPdfBase64")
        }

        assertEquals("afterPdfBase64 exceeds the 10 MiB decoded PDF limit.", exception.message)
    }

    @Test
    fun `given unpadded Base64 when decoded then it is rejected`() {
        val unpadded = Base64.getEncoder().withoutPadding().encodeToString("%PDF-1.7".encodeToByteArray())

        val exception = assertThrows(ComparisonToolException::class.java) {
            decoder.decode(unpadded, "beforePdfBase64")
        }

        assertEquals("beforePdfBase64 is not valid padded Base64.", exception.message)
    }
}