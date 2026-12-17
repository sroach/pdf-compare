package gy.roach.pdfcompare.server

import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.awt.Color
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfComparisonRouteTest {

    @Test
    fun `given identical PDFs when compared then text and visuals match`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")

        val response = client.post("/compare") {
            setBody(multipart(pdf, pdf))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"textEqual\":true"))
        assertTrue(body.contains("\"visualEqual\":true"))
        assertTrue(body.contains("\"differencePngBase64\":\""))
        assertTrue(body.contains("\"beforeTextHighlights\":[]"))
        assertTrue(body.contains("\"afterTextHighlights\":[]"))
        assertNotNull(decodedPng(body, "beforePngBase64"))
        assertNotNull(decodedPng(body, "afterPngBase64"))
    }

    @Test
    fun `given changed text when compared then text and visual differences are reported`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("text-changed.pdf")))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"textEqual\":false"))
        assertTrue(body.contains("\"textChanged\":true"))
        assertTrue(body.contains("\"beforeTextHighlights\":[{"))
        assertTrue(body.contains("\"afterTextHighlights\":[{"))
        assertFalse(body.contains("\"visualEqual\":true"))
    }

    @Test
    fun `given unchanged text with changed layout when compared then visual difference is reported`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("layout-changed.pdf")))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"textEqual\":true"))
        assertTrue(body.contains("\"visualEqual\":false"))
        assertTrue(body.contains("\"visualChanged\":true"))
        val encodedDifference = Regex("\\\"differencePngBase64\\\":\\\"([^\\\"]+)\\\"")
            .find(body)
            ?.groupValues
            ?.get(1)
        assertNotNull(encodedDifference)
        val differenceImage = ImageIO.read(ByteArrayInputStream(Base64.getDecoder().decode(encodedDifference)))
        assertNotNull(differenceImage)
        assertTrue(
            (0 until differenceImage.height).any { y ->
                (0 until differenceImage.width).any { x -> differenceImage.getRGB(x, y) == Color.RED.rgb }
            },
        )
    }

    @Test
    fun `given a PDF with an extra page when compared then added page is reported`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("extra-page.pdf")))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"beforePageCount\":1"))
        assertTrue(body.contains("\"afterPageCount\":2"))
        assertTrue(body.contains("\"pageNumber\":2,\"textChanged\":true"))
        assertTrue(body.contains("\"pageNumber\":2,\"textChanged\":true,\"beforeText\":null"))
        assertTrue(body.contains("\"beforePngBase64\":null,\"afterPngBase64\":\""))
    }

    @Test
    fun `given invalid PDF upload when compared then bad request is returned`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart("not a PDF".encodeToByteArray(), samplePdf("reference.pdf")))
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    private fun multipart(before: ByteArray, after: ByteArray) = MultiPartFormDataContent(
        formData {
            append(
                "before",
                before,
                Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"before.pdf\"")
                    append(HttpHeaders.ContentType, ContentType.parse("application/pdf").toString())
                },
            )
            append(
                "after",
                after,
                Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"after.pdf\"")
                    append(HttpHeaders.ContentType, ContentType.parse("application/pdf").toString())
                },
            )
        },
    )

    private fun samplePdf(name: String): ByteArray {
        val projectRoot = generateSequence(Path.of(System.getProperty("user.dir")).toAbsolutePath()) { it.parent }
            .first { Files.exists(it.resolve("project.yaml")) }
        return Files.readAllBytes(projectRoot.resolve("server/test/resources/sample-pdfs/$name"))
    }

    private fun decodedPng(responseBody: String, fieldName: String) =
        Regex("\\\"$fieldName\\\":\\\"([^\\\"]+)\\\"")
            .find(responseBody)
            ?.groupValues
            ?.get(1)
            ?.let { Base64.getDecoder().decode(it) }
            ?.let { ImageIO.read(ByteArrayInputStream(it)) }
}