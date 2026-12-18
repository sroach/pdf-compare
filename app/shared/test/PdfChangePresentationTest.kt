package gy.roach.pdfcompare

import kotlin.test.Test
import kotlin.test.assertEquals

class PdfChangePresentationTest {

    @Test
    fun `given summary text when classified then type and significance reflect its meaning`() {
        assertEquals(
            PdfChangePresentation(PdfChangeType.MODIFIED, highSignificance = true),
            classifyPdfChange("Uptime 99.90% → 99.99%"),
        )
        assertEquals(
            PdfChangePresentation(PdfChangeType.ADDED, highSignificance = false),
            classifyPdfChange("Added: New security clause"),
        )
        assertEquals(
            PdfChangePresentation(PdfChangeType.REMOVED, highSignificance = true),
            classifyPdfChange("Table removed"),
        )
        assertEquals(
            PdfChangePresentation(PdfChangeType.MOVED, highSignificance = true),
            classifyPdfChange("Table moved from page 1 to page 2"),
        )
    }

    @Test
    fun `given page summaries and visual difference when measuring density then it returns a bounded heat level`() {
        assertEquals(0, getPdfChangeDensity(page(changes = emptyList())))
        assertEquals(1, getPdfChangeDensity(page(changes = emptyList(), textChanged = true)))
        assertEquals(1, getPdfChangeDensity(page(changes = listOf("Version changed"), textChanged = true)))
        assertEquals(2, getPdfChangeDensity(page(changes = listOf("One", "Two"), visualChanged = true, differencePercent = 12.0)))
        assertEquals(4, getPdfChangeDensity(page(changes = listOf("Page added"), visualChanged = true, differencePercent = 100.0)))
        assertEquals(4, getPdfChangeDensity(page(changes = listOf("1", "2", "3", "4", "5"))))
    }

    private fun page(
        changes: List<String>,
        textChanged: Boolean = false,
        visualChanged: Boolean = false,
        differencePercent: Double = 0.0,
    ) = PdfPageComparison(
        pageNumber = 1,
        textChanged = textChanged,
        beforeText = null,
        afterText = null,
        visualChanged = visualChanged,
        changedPixels = 0,
        totalPixels = 0,
        differencePercent = differencePercent,
        differencePngBase64 = null,
        beforePngBase64 = null,
        afterPngBase64 = null,
        beforeTextHighlights = emptyList(),
        afterTextHighlights = emptyList(),
        changes = changes,
    )
}