package gy.roach.pdfcompare.mcp.comparison

import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException

@Service
class PdfComparisonAdapter(
    private val restClient: RestClient,
    private val responseProjector: ComparisonResponseProjector,
) {
    private val pdfBase64Decoder = PdfBase64Decoder()

    fun comparePdfs(beforePdfBase64: String, afterPdfBase64: String): CompactComparisonReport {
        if (beforePdfBase64.length.toLong() + afterPdfBase64.length > MAX_COMBINED_BASE64_CHARS) {
            throw ComparisonToolException("The two PDF inputs together exceed the supported 20 MiB decoded limit.")
        }
        val before = pdfBase64Decoder.decode(beforePdfBase64, "beforePdfBase64")
        val after = pdfBase64Decoder.decode(afterPdfBase64, "afterPdfBase64")

        return try {
            val response = restClient.post()
                .uri("/compare?api-version=1")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipart(before, after))
                .retrieve()
                .body(String::class.java)
                ?: throw ComparisonToolException("The comparison API returned an empty result; retry the comparison.")

            responseProjector.project(response)
        } catch (exception: RestClientResponseException) {
            throw mapApiError(exception)
        } catch (exception: RestClientException) {
            throw ComparisonToolException("Could not reach the private comparison API; verify service connectivity and retry.")
        }
    }

    private fun multipart(before: ByteArray, after: ByteArray): LinkedMultiValueMap<String, Any> =
        LinkedMultiValueMap<String, Any>().apply {
            add("before", pdfPart(before, "before.pdf"))
            add("after", pdfPart(after, "after.pdf"))
        }

    private fun pdfPart(bytes: ByteArray, filename: String): HttpEntity<PdfPartResource> {
        val headers = HttpHeaders().apply {
            contentType = MediaType.APPLICATION_PDF
        }
        return HttpEntity(PdfPartResource(bytes, filename), headers)
    }

    private fun mapApiError(exception: RestClientResponseException): ComparisonToolException {
        val detail = extractError(exception.responseBodyAsString)
        return when {
            exception.statusCode == HttpStatus.PAYLOAD_TOO_LARGE ->
                ComparisonToolException("Each PDF must be 10 MiB or smaller.")
            exception.statusCode == HttpStatus.BAD_REQUEST && detail.contains("30") ->
                ComparisonToolException("The comparison API accepts up to 30 pages per PDF. Check the input PDFs and retry.")
            exception.statusCode == HttpStatus.BAD_REQUEST ->
                ComparisonToolException("The comparison API rejected the PDFs: $detail")
            exception.statusCode == HttpStatus.TOO_MANY_REQUESTS ->
                ComparisonToolException("The comparison API is busy; retry the comparison shortly.")
            exception.statusCode.is5xxServerError ->
                ComparisonToolException("The comparison API is temporarily unavailable; retry the comparison shortly.")
            else -> ComparisonToolException("The comparison API returned HTTP ${exception.statusCode.value()}: $detail")
        }
    }

    private fun extractError(responseBody: String): String {
        val message = try {
            responseProjector.errorMessage(responseBody)
        } catch (_: Exception) {
            null
        }
        return message
            ?.replace(Regex("[\\r\\n\\t]+"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(MAX_UPSTREAM_ERROR_LENGTH)
            ?.takeIf(String::isNotBlank)
            ?: "Check that both inputs are valid PDFs and within the supported limits."
    }

    private class PdfPartResource(
        bytes: ByteArray,
        private val originalFilename: String,
    ) : ByteArrayResource(bytes) {
        override fun getFilename(): String = originalFilename
    }

    private companion object {
        const val MAX_COMBINED_BASE64_CHARS = PdfBase64Decoder.MAX_BASE64_CHARS.toLong() * 2
        const val MAX_UPSTREAM_ERROR_LENGTH = 200
    }
}