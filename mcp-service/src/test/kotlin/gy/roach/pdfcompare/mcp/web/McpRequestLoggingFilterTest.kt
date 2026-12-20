package gy.roach.pdfcompare.mcp.web

import java.util.UUID
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class McpRequestLoggingFilterTest {

    @Test
    fun `given an unsafe request ID when logged then a generated UUID is returned`() {
        val request = MockHttpServletRequest("POST", "/mcp")
        request.addHeader("X-Request-ID", "confidential-contract.pdf")
        val response = MockHttpServletResponse()

        McpRequestLoggingFilter().doFilter(request, response, MockFilterChain())

        val responseRequestId = response.getHeader("X-Request-ID")
        assertNotEquals("confidential-contract.pdf", responseRequestId)
        assertTrue(runCatching { UUID.fromString(responseRequestId) }.isSuccess)
    }
}