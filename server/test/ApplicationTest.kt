package gy.roach.pdfcompare.server

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApplicationTest {

    @Test
    fun testRoot() = testApplication {
        application {
            module()
        }
        val response = client.get("/")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("Hello, Ktor!", response.bodyAsText())
    }

    @Test
    fun `given health endpoints when checked then liveness and readiness are up`() = testApplication {
        application { module() }

        val liveness = client.get("/health/live")
        val readiness = client.get("/health/ready")

        assertEquals(HttpStatusCode.OK, liveness.status)
        assertEquals("{\"status\":\"UP\"}", liveness.bodyAsText())
        assertEquals(HttpStatusCode.OK, readiness.status)
        assertEquals("{\"status\":\"UP\"}", readiness.bodyAsText())
    }

    @Test
    fun `given browser preflight when comparison endpoint is requested then cors allows trace headers`() = testApplication {
        application { module() }

        val response = client.options("/compare") {
            header(HttpHeaders.Origin, "http://localhost:8081")
            header(HttpHeaders.AccessControlRequestMethod, "POST")
            header(HttpHeaders.AccessControlRequestHeaders, "content-type,x-request-id,x-correlation-id")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        kotlin.test.assertNotNull(response.headers[HttpHeaders.AccessControlAllowOrigin])
        val allowedHeaders = response.headers[HttpHeaders.AccessControlAllowHeaders].orEmpty().lowercase()
        assertTrue(allowedHeaders.contains("x-request-id"))
        assertTrue(allowedHeaders.contains("x-correlation-id"))

        val apiResponse = client.post("/compare") {
            header(HttpHeaders.Origin, "http://localhost:8081")
        }
        assertEquals(HttpStatusCode.BadRequest, apiResponse.status)
        val exposedHeaders = apiResponse.headers[HttpHeaders.AccessControlExposeHeaders].orEmpty().lowercase()
        assertTrue(exposedHeaders.contains("x-request-id"))
        assertTrue(exposedHeaders.contains("x-correlation-id"))
    }
}
