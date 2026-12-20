package gy.roach.pdfcompare.mcp.comparison

import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

class PdfComparisonAdapterTest {

    private val validPdf = Base64.getEncoder().encodeToString("%PDF-1.7 sample".encodeToByteArray())

    @Test
    fun `given valid PDFs when compared then multipart API v1 result is projected`() {
        val builder = RestClient.builder().baseUrl("http://comparison.test")
        val upstream = MockRestServiceServer.bindTo(builder).build()
        val adapter = adapter(builder.build())
        upstream.expect(requestTo("http://comparison.test/compare?api-version=1"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
            .andRespond(
                withSuccess(
                    """{"beforePageCount":1,"afterPageCount":1,"textEqual":true,"visualEqual":true,"pages":[{"pageNumber":1,"textChanged":false,"visualChanged":false,"changes":[],"differencePercent":0.0,"beforeText":"do not return","beforePngBase64":"do not return"}]}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        val report = adapter.comparePdfs(validPdf, validPdf)

        assertEquals(1, report.beforePageCount)
        assertEquals(1, report.afterPageCount)
        assertEquals(listOf("No changes detected"), report.pages.single().changes)
        upstream.verify()
    }

    @Test
    fun `given a 30 page API rejection when compared then a limit-specific tool error is returned`() {
        val builder = RestClient.builder().baseUrl("http://comparison.test")
        val upstream = MockRestServiceServer.bindTo(builder).build()
        val adapter = adapter(builder.build())
        upstream.expect(requestTo("http://comparison.test/compare?api-version=1"))
            .andRespond(
                withStatus(HttpStatus.BAD_REQUEST)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"error":"PDFs cannot contain more than 30 pages"}"""),
            )

        val exception = assertThrows(ComparisonToolException::class.java) {
            adapter.comparePdfs(validPdf, validPdf)
        }

        assertEquals(
            "The comparison API accepts up to 30 pages per PDF. Check the input PDFs and retry.",
            exception.message,
        )
        upstream.verify()
    }

    @Test
    fun `given an unavailable API when compared then the failure suggests retrying`() {
        val builder = RestClient.builder().baseUrl("http://comparison.test")
        val upstream = MockRestServiceServer.bindTo(builder).build()
        val adapter = adapter(builder.build())
        upstream.expect(requestTo("http://comparison.test/compare?api-version=1"))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE))

        val exception = assertThrows(ComparisonToolException::class.java) {
            adapter.comparePdfs(validPdf, validPdf)
        }

        assertEquals("The comparison API is temporarily unavailable; retry the comparison shortly.", exception.message)
        upstream.verify()
    }

    @Test
    fun `given invalid input when compared then the upstream API is not called`() {
        val builder = RestClient.builder().baseUrl("http://comparison.test")
        val upstream = MockRestServiceServer.bindTo(builder).build()
        val adapter = adapter(builder.build())

        assertThrows(ComparisonToolException::class.java) {
            adapter.comparePdfs("not-base64", validPdf)
        }

        upstream.verify()
    }

    private fun adapter(restClient: RestClient) = PdfComparisonAdapter(
        restClient = restClient,
        responseProjector = ComparisonResponseProjector(JsonMapper.builder().build()),
    )
}