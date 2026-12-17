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
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import javax.imageio.ImageIO
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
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
    fun `given one changed character when compared then only its bounds are highlighted`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(textPdf("UNCHANGED 1"), textPdf("UNCHANGED 2")))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        val beforeWidths = highlightWidths(body, "beforeTextHighlights")
        val afterWidths = highlightWidths(body, "afterTextHighlights")
        assertTrue(beforeWidths.isNotEmpty())
        assertTrue(afterWidths.isNotEmpty())
        assertTrue(beforeWidths.max() < 0.04, "before highlight should not span the unchanged text")
        assertTrue(afterWidths.max() < 0.04, "after highlight should not span the unchanged text")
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
        val afterImage = decodedPng(body, "afterPngBase64")
        assertNotNull(afterImage)
        assertTrue(
            (0 until differenceImage.height).any { y ->
                (0 until differenceImage.width).any { x ->
                    val diffPixel = Color(differenceImage.getRGB(x, y))
                    val pagePixel = Color(afterImage.getRGB(x, y))
                    diffPixel.red > diffPixel.green && diffPixel.red < 255 &&
                        pagePixel.red < 200 && pagePixel.green < 200 && pagePixel.blue < 200
                }
            },
            "changed text should remain visible beneath a translucent diff highlight",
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
    fun `given a selected page when rendered on demand then high resolution PNGs are returned`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")
        val comparisonResponse = client.post("/compare") {
            setBody(multipart(pdf, pdf))
        }
        val preview = decodedPng(comparisonResponse.bodyAsText(), "beforePngBase64")
        assertNotNull(preview)

        val response = client.post("/render-page") {
            setBody(multipart(pdf, pdf, pageNumber = 1))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        val renderedBefore = decodedPng(body, "beforePngBase64")
        val renderedAfter = decodedPng(body, "afterPngBase64")
        assertNotNull(renderedBefore)
        assertNotNull(renderedAfter)
        assertTrue(renderedBefore.width > preview.width)
        assertTrue(renderedBefore.height > preview.height)
        assertTrue(body.contains("\"pageNumber\":1"))
        assertTrue(body.contains("\"dpi\":"))
    }

    @Test
    fun `given a page missing from the before PDF when rendered then only the after image is returned`() = testApplication {
        application { module() }

        val response = client.post("/render-page") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("extra-page.pdf"), pageNumber = 2))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"beforePngBase64\":null"))
        assertNotNull(decodedPng(body, "afterPngBase64"))
    }

    @Test
    fun `given an out of range page number when rendered then bad request is returned`() = testApplication {
        application { module() }

        val response = client.post("/render-page") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("reference.pdf"), pageNumber = 2))
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `given invalid PDF upload when compared then bad request is returned`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart("not a PDF".encodeToByteArray(), samplePdf("reference.pdf")))
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    private fun multipart(before: ByteArray, after: ByteArray, pageNumber: Int? = null) = MultiPartFormDataContent(
        formData {
            pageNumber?.let { append("pageNumber", it.toString()) }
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

    private fun textPdf(text: String): ByteArray {
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document, page).use { content ->
                content.beginText()
                content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 18f)
                content.newLineAtOffset(50f, 700f)
                content.showText(text)
                content.endText()
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    private fun highlightWidths(responseBody: String, fieldName: String): List<Double> {
        val highlights = Regex("\\\"$fieldName\\\":\\[(.*?)]")
            .find(responseBody)
            ?.groupValues
            ?.get(1)
            ?: return emptyList()
        return Regex("\\\"width\\\":([0-9.eE+-]+)")
            .findAll(highlights)
            .map { it.groupValues[1].toDouble() }
            .toList()
    }

    private fun decodedPng(responseBody: String, fieldName: String) =
        Regex("\\\"$fieldName\\\":\\\"([^\\\"]+)\\\"")
            .find(responseBody)
            ?.groupValues
            ?.get(1)
            ?.let { Base64.getDecoder().decode(it) }
            ?.let { ImageIO.read(ByteArrayInputStream(it)) }
}