package gy.roach.pdfcompare.mcp

import gy.roach.pdfcompare.mcp.comparison.CompactComparisonReport
import gy.roach.pdfcompare.mcp.comparison.CompactPageChange
import gy.roach.pdfcompare.mcp.comparison.ComparisonToolException
import gy.roach.pdfcompare.mcp.comparison.PdfComparisonAdapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.mockito.Mockito.`when`

@SpringBootTest
@AutoConfigureMockMvc
class ComparisonMcpProtocolTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var comparisonAdapter: PdfComparisonAdapter

    @Test
    fun `given an initialized client when listing tools then compare PDFs is discoverable`() {
        val sessionId = initializeClient()

        val result = postMcp(
            """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
            sessionId,
        )
        val response = result.response.contentAsString

        assertEquals(200, result.response.status)
        assertTrue(response.contains("compare_pdfs"))
        assertTrue(response.contains("beforePdfBase64"))
        assertTrue(response.contains("afterPdfBase64"))
        assertTrue(response.contains("maximum decoded size is 10 MiB"))
    }

    @Test
    fun `given an initialized client when invoking compare PDFs then a compact tool result is returned`() {
        val sessionId = initializeClient()
        `when`(comparisonAdapter.comparePdfs(BEFORE_PDF, AFTER_PDF)).thenReturn(
            CompactComparisonReport(
                beforePageCount = 1,
                afterPageCount = 1,
                textEqual = false,
                visualEqual = false,
                pages = listOf(CompactPageChange(1, listOf("Added: revised clause"), true, true, 0.7)),
            ),
        )

        val result = postMcp(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"compare_pdfs","arguments":{"beforePdfBase64":"$BEFORE_PDF","afterPdfBase64":"$AFTER_PDF"}}}""",
            sessionId,
        )
        val response = result.response.contentAsString

        assertEquals(200, result.response.status)
        assertTrue(response.contains("beforePageCount"))
        assertTrue(response.contains("revised clause"))
        assertTrue(response.contains("differencePercent"))
        assertFalse(response.contains("beforePngBase64"))
        assertFalse(response.contains("afterPdfBase64"))
    }

    @Test
    fun `given a failed comparison when invoked then an actionable MCP tool error is returned`() {
        val sessionId = initializeClient()
        `when`(comparisonAdapter.comparePdfs(BEFORE_PDF, AFTER_PDF))
            .thenThrow(ComparisonToolException("The comparison API is temporarily unavailable; retry shortly."))

        val result = postMcp(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"compare_pdfs","arguments":{"beforePdfBase64":"$BEFORE_PDF","afterPdfBase64":"$AFTER_PDF"}}}""",
            sessionId,
        )
        val response = result.response.contentAsString

        assertEquals(200, result.response.status)
        assertTrue(response.contains("The comparison API is temporarily unavailable"))
        assertTrue(response.contains("isError"))
    }

    private fun initializeClient(): String? {
        val result = postMcp(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"mcp-service-test","version":"1.0"}}}""",
        )

        assertTrue(result.response.status in 200..299)
        assertTrue(result.response.contentAsString.contains("protocolVersion"))
        val sessionId = result.response.getHeader("Mcp-Session-Id")
        val initialized = postMcp(
            """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
            sessionId,
        )
        assertTrue(initialized.response.status in 200..299)
        return sessionId
    }

    private fun postMcp(payload: String, sessionId: String? = null): MvcResult {
        val request = post("/mcp")
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
            .content(payload)
        sessionId?.let { request.header("Mcp-Session-Id", it) }
        return mockMvc.perform(request).andReturn()
    }

    private companion object {
        const val BEFORE_PDF = "JVBERi0xLjcgYmVmb3Jl"
        const val AFTER_PDF = "JVBERi0xLjcgYWZ0ZXI="
    }
}