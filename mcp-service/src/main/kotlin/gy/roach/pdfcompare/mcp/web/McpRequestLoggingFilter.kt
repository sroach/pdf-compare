package gy.roach.pdfcompare.mcp.web

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class McpRequestLoggingFilter : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, filterChain: FilterChain) {
        val requestId = request.getHeader(REQUEST_ID_HEADER)
            ?.takeIf(VALID_REQUEST_ID::matches)
            ?: UUID.randomUUID().toString()
        val startedAt = System.nanoTime()
        response.setHeader(REQUEST_ID_HEADER, requestId)

        try {
            filterChain.doFilter(request, response)
        } finally {
            val durationMs = (System.nanoTime() - startedAt) / NANOS_PER_MILLISECOND
            LOG.info(
                "mcp_http_request request_id={} method={} status={} duration_ms={}",
                requestId,
                request.method,
                response.status,
                durationMs,
            )
        }
    }

    private companion object {
        val LOG = LoggerFactory.getLogger(McpRequestLoggingFilter::class.java)
        val VALID_REQUEST_ID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        const val REQUEST_ID_HEADER = "X-Request-ID"
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}