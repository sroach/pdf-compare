package gy.roach.pdfcompare

import kotlin.test.Test
import kotlin.test.assertEquals

class PdfComparisonViewModelTest {

    @Test
    fun `given default UI state when initialized then server URL uses the same-origin route`() {
        assertEquals("/compare", PdfComparisonUiState().serverUrl)
    }
}