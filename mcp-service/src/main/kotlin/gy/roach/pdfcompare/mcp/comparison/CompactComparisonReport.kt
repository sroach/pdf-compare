package gy.roach.pdfcompare.mcp.comparison

data class CompactComparisonReport(
    val beforePageCount: Int,
    val afterPageCount: Int,
    val textEqual: Boolean,
    val visualEqual: Boolean,
    val pages: List<CompactPageChange>,
)

data class CompactPageChange(
    val pageNumber: Int,
    val changes: List<String>,
    val textChanged: Boolean,
    val visualChanged: Boolean,
    val differencePercent: Double?,
)