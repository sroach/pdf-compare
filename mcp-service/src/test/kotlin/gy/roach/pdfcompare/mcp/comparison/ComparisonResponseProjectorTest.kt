package gy.roach.pdfcompare.mcp.comparison

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class ComparisonResponseProjectorTest {

    private val objectMapper = JsonMapper.builder().build()
    private val projector = ComparisonResponseProjector(objectMapper)

    @Test
    fun `given a full API result when projected then text and images are excluded`() {
        val report = projector.project(
            """{"beforePageCount":1,"afterPageCount":1,"textEqual":false,"visualEqual":false,"pages":[{"pageNumber":1,"textChanged":true,"beforeText":"private before text","afterText":"private after text","changes":["Added: a concise clause"],"visualChanged":true,"differencePercent":1.25,"beforePngBase64":"before-image-secret","afterPngBase64":"after-image-secret","differencePngBase64":"diff-image-secret"}]}""",
        )
        val compactJson = objectMapper.writeValueAsString(report)

        assertEquals(1, report.beforePageCount)
        assertEquals(1, report.afterPageCount)
        assertFalse(report.textEqual)
        assertFalse(report.visualEqual)
        assertEquals(1, report.pages.single().pageNumber)
        assertEquals(listOf("Added: a concise clause"), report.pages.single().changes)
        assertEquals(1.25, report.pages.single().differencePercent)
        assertFalse(compactJson.contains("private before text"))
        assertFalse(compactJson.contains("private after text"))
        assertFalse(compactJson.contains("image-secret"))
        assertFalse(compactJson.contains("Base64"))
    }

    @Test
    fun `given long change text when projected then summaries are bounded`() {
        val apiResult = """{"beforePageCount":1,"afterPageCount":1,"textEqual":false,"visualEqual":true,"pages":[{"pageNumber":1,"textChanged":true,"visualChanged":false,"changes":["${"x".repeat(400)}"]}]}"""

        val page = projector.project(apiResult).pages.single()

        assertEquals(180, page.changes.single().length)
        assertTrue(page.changes.single().endsWith("…"))
        assertNull(page.differencePercent)
    }

    @Test
    fun `given a page without change descriptions when projected then a concise fallback is returned`() {
        val apiResult = """{"beforePageCount":1,"afterPageCount":1,"textEqual":true,"visualEqual":false,"pages":[{"pageNumber":1,"textChanged":false,"visualChanged":true}]}"""

        val page = projector.project(apiResult).pages.single()

        assertEquals(listOf("Visual differences detected"), page.changes)
        assertTrue(page.visualChanged)
    }
}