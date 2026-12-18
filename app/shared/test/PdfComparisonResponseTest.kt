package gy.roach.pdfcompare

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PdfComparisonResponseTest {

    @Test
    fun `given server comparison JSON when parsed then page diffs and aggregate values are preserved`() {
        val response = """
            {
              "beforePageCount": 1,
              "afterPageCount": 1,
              "textEqual": false,
              "visualEqual": false,
              "pages": [{
                "pageNumber": 1,
                "textChanged": true,
                "beforePageNumber": 1,
                "afterPageNumber": 1,
                "beforeText": "old text",
                "afterText": "new text",
                "changes": ["Version: 1.0 → 2.0"],
                "visualChanged": true,
                "beforeWidth": 612,
                "beforeHeight": 792,
                "afterWidth": 612,
                "afterHeight": 792,
                "changedPixels": 12,
                "totalPixels": 100,
                "differencePercent": 12.0,
                "differencePngBase64": "cG5n",
                "beforePngBase64": "YmVmb3Jl",
                "afterPngBase64": "YWZ0ZXI=",
                "beforeTextHighlights": [{"x": 0.1, "y": 0.2, "width": 0.3, "height": 0.04}],
                "afterTextHighlights": [{"x": 0.5, "y": 0.6, "width": 0.2, "height": 0.05}],
                "changeHighlights": [{"change": "Version: 1.0 → 2.0", "before": [{"x": 0.1, "y": 0.2, "width": 0.3, "height": 0.04}], "after": [{"x": 0.5, "y": 0.6, "width": 0.2, "height": 0.05}]}]
              }]
            }
        """.trimIndent()

        val comparison = parsePdfComparisonResponse(response)
        val page = comparison.pages.single()

        assertEquals(1, comparison.beforePageCount)
        assertEquals(1, comparison.afterPageCount)
        assertFalse(comparison.textEqual)
        assertFalse(comparison.visualEqual)
        assertEquals("old text", page.beforeText)
        assertEquals("new text", page.afterText)
        assertEquals(1, page.beforePageNumber)
        assertEquals(1, page.afterPageNumber)
        assertEquals(listOf("Version: 1.0 → 2.0"), page.changes)
        val pageWithNoSummaries = parsePdfComparisonResponse(
            response.replace("\"changes\": [\"Version: 1.0 → 2.0\"]", "\"changes\": []"),
        ).pages.single()
        assertEquals(emptyList(), pageWithNoSummaries.changes)
        assertEquals(12L, page.changedPixels)
        assertEquals(12.0, page.differencePercent)
        assertEquals("cG5n", page.differencePngBase64)
        assertEquals("YmVmb3Jl", page.beforePngBase64)
        assertEquals("YWZ0ZXI=", page.afterPngBase64)
        assertEquals(listOf(PdfTextHighlight(0.1, 0.2, 0.3, 0.04)), page.beforeTextHighlights)
        assertEquals(listOf(PdfTextHighlight(0.5, 0.6, 0.2, 0.05)), page.afterTextHighlights)
        assertEquals(
            listOf(
                PdfChangeTextHighlight(
                    "Version: 1.0 → 2.0",
                    listOf(PdfTextHighlight(0.1, 0.2, 0.3, 0.04)),
                    listOf(PdfTextHighlight(0.5, 0.6, 0.2, 0.05)),
                ),
            ),
            page.changeHighlights,
        )
    }

    @Test
    fun `given parsed page changes when filtered then navigation uses individual text and visual items`() {
        val response = """
            {
              "beforePageCount": 1,
              "afterPageCount": 1,
              "textEqual": false,
              "visualEqual": false,
              "pages": [{
                "pageNumber": 1,
                "textChanged": true,
                "beforeText": "Baseline 1.0",
                "afterText": "Revised 2.0",
                "changes": ["Version: 1.0 → 2.0", "Added: New clause"],
                "visualChanged": true,
                "changedPixels": 10,
                "totalPixels": 100,
                "differencePercent": 10.0,
                "beforeTextHighlights": [],
                "afterTextHighlights": []
              }]
            }
        """.trimIndent()
        val pages = parsePdfComparisonResponse(response).pages

        assertEquals(3, getPdfChangeItems(pages).size)
        assertEquals(2, getPdfChangeItems(pages, PdfChangeFilter.TEXT).size)
        assertEquals(1, getPdfChangeItems(pages, PdfChangeFilter.VISUAL).size)
        assertEquals(listOf("Version: 1.0 → 2.0"), getPdfChangeItems(pages, PdfChangeFilter.NUMBERS).map { it.change })
        assertEquals(2, getPdfChangeItems(pages, ignoreFormatting = true).size)
    }

    @Test
    fun `given added page JSON when parsed then absent before text remains null`() {
        val response = """
            {
              "beforePageCount": 1,
              "afterPageCount": 2,
              "textEqual": false,
              "visualEqual": false,
              "pages": [{
                "pageNumber": 2,
                "textChanged": true,
                "beforePageNumber": null,
                "afterPageNumber": 2,
                "beforeText": null,
                "afterText": "added",
                "visualChanged": true,
                "beforeWidth": null,
                "beforeHeight": null,
                "afterWidth": 612,
                "afterHeight": 792,
                "changedPixels": 1,
                "totalPixels": 1,
                "differencePercent": 100.0,
                "differencePngBase64": "cG5n",
                "beforePngBase64": null,
                "afterPngBase64": "YWZ0ZXI=",
                "beforeTextHighlights": [],
                "afterTextHighlights": [{"x": 0.25, "y": 0.3, "width": 0.1, "height": 0.02}]
              }]
            }
        """.trimIndent()

        val page = parsePdfComparisonResponse(response).pages.single()

        assertNull(page.beforeText)
        assertNull(page.beforePageNumber)
        assertEquals(2, page.afterPageNumber)
        assertEquals("added", page.afterText)
        assertEquals(listOf("Text changed"), page.changes)
        assertNull(page.beforePngBase64)
        assertEquals("YWZ0ZXI=", page.afterPngBase64)
        assertEquals(emptyList(), page.beforeTextHighlights)
        assertEquals(listOf(PdfTextHighlight(0.25, 0.3, 0.1, 0.02)), page.afterTextHighlights)
    }

    @Test
    fun `given page count footer summary when classified then significance is low`() {
        val presentation = classifyPdfChange("Page count footer: 3 → 4")

        assertFalse(presentation.highSignificance)
    }

    @Test
    fun `given high resolution page JSON when parsed then image data and DPI are preserved`() {
        val response = """
            {
              "pageNumber": 3,
              "dpi": 144.0,
              "beforeWidth": 1224,
              "beforeHeight": 1584,
              "afterWidth": null,
              "afterHeight": null,
              "beforePngBase64": "YmVmb3Jl",
              "afterPngBase64": null
            }
        """.trimIndent()

        val page = parseHighResolutionPageResponse(response)

        assertEquals(3, page.pageNumber)
        assertEquals(144.0, page.dpi)
        assertEquals("YmVmb3Jl", page.beforePngBase64)
        assertNull(page.afterPngBase64)
    }
}