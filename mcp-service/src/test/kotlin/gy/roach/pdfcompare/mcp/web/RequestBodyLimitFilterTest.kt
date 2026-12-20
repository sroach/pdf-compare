package gy.roach.pdfcompare.mcp.web

import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class RequestBodyLimitFilterTest {

    private val filter = RequestBodyLimitFilter()

    @Test
    fun `given a body larger than the configured maximum when filtered then request is rejected`() {
        val request = MockHttpServletRequest("POST", "/mcp")
        request.setContent(ByteArray(RequestBodyLimitFilter.MAX_REQUEST_BODY_BYTES + 1))
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        assertEquals(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE, response.status)
        assertFalse(chain.request is MockHttpServletRequest)
    }

    @Test
    fun `given a bounded body when filtered then its contents remain available to the handler`() {
        val request = MockHttpServletRequest("POST", "/mcp")
        request.setContent("{\"jsonrpc\":\"2.0\"}".toByteArray())
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()

        filter.doFilter(request, response, chain)

        val wrappedRequest = chain.request as jakarta.servlet.http.HttpServletRequest
        assertEquals("{\"jsonrpc\":\"2.0\"}", wrappedRequest.inputStream.readAllBytes().decodeToString())
    }
}