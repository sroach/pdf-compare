package gy.roach.pdfcompare.mcp.web

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class RequestBodyLimitFilter : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: jakarta.servlet.FilterChain,
    ) {
        if (request.contentLengthLong > MAX_REQUEST_BODY_BYTES) {
            respondTooLarge(response)
            return
        }

        val body = request.inputStream.readNBytes(MAX_REQUEST_BODY_BYTES + 1)
        if (body.size > MAX_REQUEST_BODY_BYTES) {
            respondTooLarge(response)
            return
        }

        filterChain.doFilter(CachedBodyRequest(request, body), response)
    }

    private fun respondTooLarge(response: HttpServletResponse) {
        response.status = HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE
        response.contentType = "application/json"
        response.characterEncoding = StandardCharsets.UTF_8.name()
        response.writer.write("{\"error\":\"MCP request body exceeds the 28 MiB limit.\"}")
    }

    private class CachedBodyRequest(
        request: HttpServletRequest,
        private val body: ByteArray,
    ) : HttpServletRequestWrapper(request) {

        override fun getInputStream(): ServletInputStream {
            val input = ByteArrayInputStream(body)
            return object : ServletInputStream() {
                override fun read(): Int = input.read()

                override fun isFinished(): Boolean = input.available() == 0

                override fun isReady(): Boolean = true

                override fun setReadListener(readListener: ReadListener) {
                    if (isFinished) {
                        readListener.onAllDataRead()
                    } else {
                        readListener.onDataAvailable()
                    }
                }
            }
        }

        override fun getReader(): BufferedReader = BufferedReader(
            InputStreamReader(inputStream, characterEncoding ?: StandardCharsets.UTF_8.name()),
        )
    }

    companion object {
        const val MAX_REQUEST_BODY_BYTES = 28 * 1024 * 1024
    }
}