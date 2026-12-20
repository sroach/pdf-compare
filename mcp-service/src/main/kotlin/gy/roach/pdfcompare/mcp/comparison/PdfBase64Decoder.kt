package gy.roach.pdfcompare.mcp.comparison

import java.util.Base64

internal class PdfBase64Decoder {

    fun decode(encoded: String, inputName: String): ByteArray {
        if (encoded.isEmpty()) {
            throw ComparisonToolException("$inputName must contain a Base64-encoded PDF.")
        }
        if (encoded.length > MAX_BASE64_CHARS) {
            throw ComparisonToolException("$inputName exceeds the 10 MiB decoded PDF limit.")
        }
        if (encoded.length % 4 != 0) {
            throw ComparisonToolException("$inputName is not valid padded Base64.")
        }

        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw ComparisonToolException("$inputName is not valid standard Base64.")
        }
        if (bytes.size > MAX_PDF_SIZE_BYTES) {
            throw ComparisonToolException("$inputName exceeds the 10 MiB decoded PDF limit.")
        }
        if (Base64.getEncoder().encodeToString(bytes) != encoded) {
            throw ComparisonToolException("$inputName is not canonical padded Base64.")
        }
        if (bytes.size < PDF_SIGNATURE.size || !bytes.copyOfRange(0, PDF_SIGNATURE.size).contentEquals(PDF_SIGNATURE)) {
            throw ComparisonToolException("$inputName does not have a PDF signature; provide the raw Base64 of a PDF file.")
        }
        return bytes
    }

    companion object {
        const val MAX_PDF_SIZE_BYTES = 10 * 1024 * 1024
        const val MAX_BASE64_CHARS = ((MAX_PDF_SIZE_BYTES + 2) / 3) * 4
        private val PDF_SIGNATURE = "%PDF-".encodeToByteArray()
    }
}