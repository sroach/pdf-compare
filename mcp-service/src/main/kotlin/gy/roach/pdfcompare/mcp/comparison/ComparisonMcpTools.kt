package gy.roach.pdfcompare.mcp.comparison

import org.springframework.ai.mcp.annotation.McpTool
import org.springframework.ai.mcp.annotation.McpToolParam
import org.springframework.stereotype.Component

@Component
class ComparisonMcpTools(
    private val comparisonAdapter: PdfComparisonAdapter,
) {

    @McpTool(
        name = "compare_pdfs",
        description = "Compare two PDFs and return a compact page-indexed summary of text and visual changes. Provide each PDF as raw standard Base64 without a data-URL prefix. Each PDF is limited to 10 MiB and 30 pages.",
        generateOutputSchema = true,
    )
    fun comparePdfs(
        @McpToolParam(
            description = "Raw standard Base64-encoded bytes of the original PDF; maximum decoded size is 10 MiB and maximum page count is 30.",
            required = true,
        )
        beforePdfBase64: String,
        @McpToolParam(
            description = "Raw standard Base64-encoded bytes of the revised PDF; maximum decoded size is 10 MiB and maximum page count is 30.",
            required = true,
        )
        afterPdfBase64: String,
    ): CompactComparisonReport = comparisonAdapter.comparePdfs(beforePdfBase64, afterPdfBase64)
}