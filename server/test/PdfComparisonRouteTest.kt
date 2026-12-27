package gy.roach.pdfcompare.server

import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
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
    fun `given api version one when comparing and rendering then both endpoints are available`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")

        val comparison = client.post("/compare?api-version=1") {
            setBody(multipart(pdf, pdf))
        }
        val renderedPage = client.post("/render-page?api-version=1") {
            setBody(multipart(pdf, pdf, pageNumber = 1))
        }
        val metrics = client.get("/metrics").bodyAsText()

        assertEquals(HttpStatusCode.OK, comparison.status)
        assertTrue(comparison.bodyAsText().contains("\"visualEqual\":true"))
        assertEquals(HttpStatusCode.OK, renderedPage.status)
        assertTrue(renderedPage.bodyAsText().contains("\"pageNumber\":1"))
        assertTrue(metrics.contains("route=\"/compare\""))
        assertTrue(metrics.contains("route=\"/render-page\""))
    }

    @Test
    fun `given an unsupported api version when comparing then it returns bad request`() = testApplication {
        application { module() }

        val response = client.post("/compare?api-version=2") {
            setBody(multipart(samplePdf("reference.pdf"), samplePdf("reference.pdf")))
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("Unsupported or repeated api-version"))
    }

    @Test
    fun `given a request ID when compared then it is echoed and metrics are recorded`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")

        val response = client.post("/compare") {
            header("X-Request-ID", "trace-test-123")
            setBody(multipart(pdf, pdf))
        }
        val metrics = client.get("/metrics").bodyAsText()

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("trace-test-123", response.headers["X-Request-ID"])
        assertTrue(metrics.contains("pdf_compare_http_requests_total{route=\"/compare\",status=\"200\"}"))
        assertTrue(metrics.contains("pdf_compare_http_request_duration_seconds_count{route=\"/compare\"}"))
        assertTrue(metrics.contains("pdf_compare_uploaded_bytes_total{route=\"/compare\"}"))
    }

    @Test
    fun `given a correlation ID when compared then it is echoed with the request ID`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")

        val response = client.post("/compare") {
            header("X-Request-ID", "request-test-123")
            header("X-Correlation-ID", "workflow-test-456")
            setBody(multipart(pdf, pdf))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("request-test-123", response.headers["X-Request-ID"])
        assertEquals("workflow-test-456", response.headers["X-Correlation-ID"])
    }

    @Test
    fun `given an invalid correlation ID when compared then it is replaced with a generated ID`() = testApplication {
        application { module() }
        val pdf = samplePdf("reference.pdf")

        val response = client.post("/compare") {
            header("X-Correlation-ID", "invalid correlation id")
            setBody(multipart(pdf, pdf))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.headers["X-Correlation-ID"].orEmpty().matches(Regex("[0-9a-f-]{36}")))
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
        assertTrue(body.contains("\"change\":\"1 → 2\",\"before\":[{"))
        assertTrue(beforeWidths.isNotEmpty())
        assertTrue(afterWidths.isNotEmpty())
        assertTrue(beforeWidths.max() < 0.04, "before highlight should not span the unchanged text")
        assertTrue(afterWidths.max() < 0.04, "after highlight should not span the unchanged text")
    }

    @Test
    fun `given revised contract metrics when compared then summaries preserve their labels and values`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(
                multipart(
                    linesPdf(
                        listOf(
                            "Version: 1.0 (Baseline)",
                            "Uptime 99.90%",
                            "Scheduled maintenance notice at least 48 hours",
                        ),
                    ),
                    linesPdf(
                        listOf(
                            "Version: 2.0 (Revised)",
                            "Uptime 99.99%",
                            "Scheduled maintenance notice at least 72 hours",
                        ),
                    ),
                ),
            )
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("Version: 1.0 (Baseline) → 2.0 (Revised)"))
        assertTrue(body.contains("Uptime 99.90% → 99.99%"))
        assertTrue(body.contains("Maintenance notice 48h → 72h"))
    }

    @Test
    fun `given a removed table when compared then it is summarized once without noisy word highlights`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(tablePdf(includeTable = true), tablePdf(includeTable = false)))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"changes\":[\"Table removed\"]"))
        assertTrue(body.contains("\"beforeTextHighlights\":[]"))
        assertTrue(body.contains("\"afterTextHighlights\":[]"))
        assertTrue(body.contains("\"change\":\"Table removed\",\"before\":[{"))
    }

    @Test
    fun `given a pricing table shifted to another page when compared then it is reported as moved`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(tablePagesPdf(tablePageNumber = 1), tablePagesPdf(tablePageNumber = 2)))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(
            body.contains("\"changes\":[\"Table moved from page 1 to page 2\"]"),
            body.replace(Regex("\"(?:before|after|difference)PngBase64\":\"[^\"]*\""), "\"image\":\"…\""),
        )
        assertTrue(body.contains("\"change\":\"Table moved from page 1 to page 2\",\"before\":[{"))
        assertFalse(body.contains("\"Table removed\""))
        assertFalse(body.contains("\"Table added\""))
    }

    @Test
    fun `given a tiny visual artifact when compared then it stays below the visual tolerance`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(textPdf("SAME TEXT"), textPdf("SAME TEXT", addTinyMark = true)))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"textChanged\":false"))
        assertTrue(body.contains("\"visualChanged\":false"))
        assertFalse(body.contains("\"visualEqual\":false"))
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
    fun `given a page inserted in the middle when compared then later pages remain aligned`() = testApplication {
        application { module() }
        val before = multiPagePdf(listOf("ALPHA introduction", "BRAVO shared clauses", "CHARLIE conclusion"))
        val after = multiPagePdf(listOf("ALPHA introduction", "NEW inserted section", "BRAVO shared clauses", "CHARLIE conclusion"))

        val response = client.post("/compare") {
            setBody(multipart(before, after))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"pageNumber\":2,\"textChanged\":true,\"beforeText\":null"))
        assertTrue(body.contains("\"changes\":[\"Page added\"],\"beforePageNumber\":null,\"afterPageNumber\":2"))
        assertTrue(body.contains("\"visualChanged\":false"))
        assertTrue(body.contains("\"beforePngBase64\":null,\"afterPngBase64\":\""))
        assertTrue(body.contains("\"differencePercent\":0.0,\"differencePngBase64\":null"))
        assertTrue(body.contains("\"pageNumber\":3,\"textChanged\":false,\"beforeText\":null,\"afterText\":null,\"changes\":[],\"beforePageNumber\":2,\"afterPageNumber\":3"))
        assertTrue(body.contains("\"pageNumber\":4,\"textChanged\":false,\"beforeText\":null,\"afterText\":null,\"changes\":[],\"beforePageNumber\":3,\"afterPageNumber\":4"))

        val renderedAddedPage = client.post("/render-page") {
            setBody(multipart(before, after, pageNumber = 2))
        }
        assertEquals(HttpStatusCode.OK, renderedAddedPage.status)
        assertTrue(renderedAddedPage.bodyAsText().contains("\"beforePngBase64\":null"))
        assertNotNull(decodedPng(renderedAddedPage.bodyAsText(), "afterPngBase64"))
    }

    @Test
    fun `given a changed page count footer when compared then it is summarized as low impact metadata`() = testApplication {
        application { module() }

        val response = client.post("/compare") {
            setBody(multipart(linesPdf(listOf("Page 1 of 3")), linesPdf(listOf("Page 1 of 4"))))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains("Page count footer: 3 → 4"))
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

    private fun textPdf(text: String, addTinyMark: Boolean = false): ByteArray {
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
                if (addTinyMark) {
                    content.addRect(300f, 400f, 1f, 1f)
                    content.fill()
                }
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    private fun linesPdf(lines: List<String>): ByteArray {
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document, page).use { content ->
                content.beginText()
                content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 18f)
                content.newLineAtOffset(50f, 700f)
                lines.forEachIndexed { index, line ->
                    if (index > 0) content.newLineAtOffset(0f, -24f)
                    content.showText(line)
                }
                content.endText()
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    private fun multiPagePdf(pageTexts: List<String>): ByteArray {
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            pageTexts.forEach { text ->
                val page = PDPage(PDRectangle.LETTER)
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    content.beginText()
                    content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 18f)
                    content.newLineAtOffset(50f, 700f)
                    content.showText(text)
                    content.endText()
                }
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    private fun tablePdf(includeTable: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.LETTER)
            document.addPage(page)
            PDPageContentStream(document, page).use { content ->
                fun write(text: String, x: Float, y: Float) {
                    content.beginText()
                    content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                    content.newLineAtOffset(x, y)
                    content.showText(text)
                    content.endText()
                }

                write("Pricing", 50f, 700f)
                if (includeTable) {
                    listOf(
                        listOf("SKU Code", "Service Component", "Capacity"),
                        listOf("HCS-01", "Compute Nodes", "16 vCPU"),
                        listOf("HCS-02", "Encrypted Storage", "10 TB"),
                        listOf("HCS-03", "VPN Gateway", "1 Gbps"),
                    ).forEachIndexed { rowIndex, row ->
                        val y = 650f - rowIndex * 24f
                        write(row[0], 50f, y)
                        write(row[1], 170f, y)
                        write(row[2], 400f, y)
                    }
                }
            }
            document.save(output)
        }
        return output.toByteArray()
    }

    private fun tablePagesPdf(tablePageNumber: Int): ByteArray {
        val output = ByteArrayOutputStream()
        PDDocument().use { document ->
            (1..2).forEach { pageNumber ->
                val page = PDPage(PDRectangle.LETTER)
                document.addPage(page)
                PDPageContentStream(document, page).use { content ->
                    fun write(text: String, x: Float, y: Float) {
                        content.beginText()
                        content.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
                        content.newLineAtOffset(x, y)
                        content.showText(text)
                        content.endText()
                    }

                    write(if (pageNumber == 1) "Pricing" else "Service Terms", 50f, 700f)
                    if (pageNumber == tablePageNumber) {
                        listOf(
                            listOf("SKU Code", "Service Component", "Capacity"),
                            listOf("HCS-01", "Compute Nodes", "16 vCPU"),
                            listOf("HCS-02", "Encrypted Storage", "10 TB"),
                            listOf("HCS-03", "VPN Gateway", "1 Gbps"),
                        ).forEachIndexed { rowIndex, row ->
                            val y = 650f - rowIndex * 24f
                            write(row[0], 50f, y)
                            write(row[1], 170f, y)
                            write(row[2], 400f, y)
                        }
                    }
                }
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