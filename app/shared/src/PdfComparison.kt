package gy.roach.pdfcompare

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.files.File

internal data class PdfUpload(val name: String, val file: File)

internal data class PdfComparison(
    val beforePageCount: Int,
    val afterPageCount: Int,
    val textEqual: Boolean,
    val visualEqual: Boolean,
    val pages: List<PdfPageComparison>,
)

internal data class PdfPageComparison(
    val pageNumber: Int,
    val textChanged: Boolean,
    val beforeText: String?,
    val afterText: String?,
    val visualChanged: Boolean,
    val changedPixels: Long,
    val totalPixels: Long,
    val differencePercent: Double,
    val differencePngBase64: String?,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
    val beforeTextHighlights: List<PdfTextHighlight>,
    val afterTextHighlights: List<PdfTextHighlight>,
    val changes: List<String> = emptyList(),
    val changeHighlights: List<PdfChangeTextHighlight> = emptyList(),
    val beforePageNumber: Int? = null,
    val afterPageNumber: Int? = null,
)

internal fun getPdfChangeDensity(page: PdfPageComparison): Int {
    val changeCount = if (page.changes.isNotEmpty()) page.changes.size else if (page.textChanged || page.visualChanged) 1 else 0
    val visualLevel = if (!page.visualChanged) 0 else when (page.differencePercent.coerceIn(0.0, 100.0)) {
        in 75.0..100.0 -> 4
        in 50.0..<75.0 -> 3
        in 25.0..<50.0 -> 2
        else -> 1
    }
    return maxOf(changeCount.coerceAtMost(4), visualLevel)
}

internal data class PdfChangeTextHighlight(
    val change: String,
    val before: List<PdfTextHighlight>,
    val after: List<PdfTextHighlight>,
)

internal enum class PdfChangeFilter(val label: String) {
    ALL("All"),
    TEXT("Text"),
    VISUAL("Visual"),
    NUMBERS("Numbers only"),
}

internal data class PdfChangeItem(
    val pageIndex: Int,
    val changeIndex: Int,
    val pageNumber: Int,
    val change: String,
    val visual: Boolean,
) {
    val key: String get() = "$pageIndex:$changeIndex"
}

internal fun getPdfChangeItems(
    pages: List<PdfPageComparison>,
    filter: PdfChangeFilter = PdfChangeFilter.ALL,
    ignoreFormatting: Boolean = false,
): List<PdfChangeItem> = pages.flatMapIndexed { pageIndex, page ->
    val hasVisualSummary = page.changes.any { it.equals("Layout changed", ignoreCase = true) }
    val summaries = page.changes.mapIndexed { changeIndex, change ->
        PdfChangeItem(
            pageIndex = pageIndex,
            changeIndex = changeIndex,
            pageNumber = page.pageNumber,
            change = change,
            visual = change.equals("Layout changed", ignoreCase = true),
        )
    }.toMutableList()
    if (page.visualChanged && !hasVisualSummary) {
        summaries += PdfChangeItem(
            pageIndex = pageIndex,
            changeIndex = page.changes.size,
            pageNumber = page.pageNumber,
            change = "Visual difference · ${page.differencePercent}% pixels differ",
            visual = true,
        )
    }
    summaries.filter { item ->
        val numeric = item.change.any { it.isDigit() || it == '$' || it in "€£¥%" }
        val onlyWhitespace = page.textChanged && page.beforeText != null && page.afterText != null &&
            page.beforeText.replace(Regex("\\s+"), " ").trim() == page.afterText.replace(Regex("\\s+"), " ").trim()
        when (filter) {
            PdfChangeFilter.ALL -> true
            PdfChangeFilter.TEXT -> !item.visual
            PdfChangeFilter.VISUAL -> item.visual
            PdfChangeFilter.NUMBERS -> !item.visual && numeric
        } && !(ignoreFormatting && (item.visual || onlyWhitespace))
    }
}

internal enum class PdfChangeType(val label: String) {
    MODIFIED("Modified"),
    ADDED("Added"),
    REMOVED("Removed"),
    MOVED("Moved"),
}

internal data class PdfChangePresentation(val type: PdfChangeType, val highSignificance: Boolean)

internal fun classifyPdfChange(change: String): PdfChangePresentation {
    val type = when {
        Regex("^(?:moved|page moved|table moved)\\b", RegexOption.IGNORE_CASE).containsMatchIn(change) -> PdfChangeType.MOVED
        Regex("^(?:added:|page added\\b|table added\\b)", RegexOption.IGNORE_CASE).containsMatchIn(change) -> PdfChangeType.ADDED
        Regex("^(?:removed:|page removed\\b|table removed\\b)", RegexOption.IGNORE_CASE).containsMatchIn(change) -> PdfChangeType.REMOVED
        else -> PdfChangeType.MODIFIED
    }
    val structuralChange = Regex("\\b(?:page|table) (?:added|removed|moved)\\b", RegexOption.IGNORE_CASE)
        .containsMatchIn(change)
    val containsValue = change.any { it.isDigit() || it == '$' || it in "€£¥%" }
    val pageCountFooter = change.startsWith("Page count footer:", ignoreCase = true)
    return PdfChangePresentation(type, structuralChange || (containsValue && !pageCountFooter))
}

internal fun PdfPageComparison.changeSummaries(): List<String> = changes

internal data class PdfHighResolutionPage(
    val pageNumber: Int,
    val dpi: Double,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
)

internal data class PdfTextHighlight(val x: Double, val y: Double, val width: Double, val height: Double)

internal data class PdfComparisonProgress(
    val uploadedBytes: Long? = null,
    val totalBytes: Long? = null,
    val serverProcessing: Boolean = false,
) {
    val percent: Int?
        get() = if (serverProcessing || uploadedBytes == null || totalBytes == null || totalBytes <= 0) {
            null
        } else {
            (uploadedBytes.toDouble() / totalBytes * 100).toInt().coerceIn(0, 100)
        }
}

internal interface PdfComparisonRepository {
    suspend fun compare(
        before: PdfUpload,
        after: PdfUpload,
        serverUrl: String,
        onProgress: (PdfComparisonProgress) -> Unit = {},
    ): PdfComparison
    suspend fun renderPage(
        before: PdfUpload,
        after: PdfUpload,
        pageNumber: Int,
        serverUrl: String,
    ): PdfHighResolutionPage
}

internal class ComparePdfsUseCase(private val repository: PdfComparisonRepository) {
    suspend operator fun invoke(
        before: PdfUpload,
        after: PdfUpload,
        serverUrl: String,
        onProgress: (PdfComparisonProgress) -> Unit = {},
    ): PdfComparison = repository.compare(before, after, serverUrl, onProgress)
}

internal class RenderPdfPageUseCase(private val repository: PdfComparisonRepository) {
    suspend operator fun invoke(
        before: PdfUpload,
        after: PdfUpload,
        pageNumber: Int,
        serverUrl: String,
    ): PdfHighResolutionPage = repository.renderPage(before, after, pageNumber, serverUrl)
}

internal fun parsePdfComparisonResponse(responseBody: String): PdfComparison {
    val root = Json.parseToJsonElement(responseBody).jsonObject
    val pages = root.requiredArray("pages").map { element -> element.jsonObject.toPdfPageComparison() }
    return PdfComparison(
        beforePageCount = root.requiredInt("beforePageCount"),
        afterPageCount = root.requiredInt("afterPageCount"),
        textEqual = root.requiredBoolean("textEqual"),
        visualEqual = root.requiredBoolean("visualEqual"),
        pages = pages,
    )
}

internal fun parseHighResolutionPageResponse(responseBody: String): PdfHighResolutionPage {
    val root = Json.parseToJsonElement(responseBody).jsonObject
    return PdfHighResolutionPage(
        pageNumber = root.requiredInt("pageNumber"),
        dpi = root.requiredDouble("dpi"),
        beforePngBase64 = root["beforePngBase64"].nullableString(),
        afterPngBase64 = root["afterPngBase64"].nullableString(),
    )
}

private fun JsonObject.toPdfPageComparison(): PdfPageComparison {
    val textChanged = requiredBoolean("textChanged")
    val visualChanged = requiredBoolean("visualChanged")
    val parsedChanges = get("changes")?.takeUnless { it is JsonNull }?.jsonArray?.map { it.jsonPrimitive.content }
    val changes = parsedChanges ?: when {
        textChanged -> listOf("Text changed")
        visualChanged -> listOf("Layout changed")
        else -> emptyList()
    }
    return PdfPageComparison(
        pageNumber = requiredInt("pageNumber"),
        textChanged = textChanged,
        beforeText = get("beforeText").nullableString(),
        afterText = get("afterText").nullableString(),
        visualChanged = visualChanged,
        changedPixels = requiredLong("changedPixels"),
        totalPixels = requiredLong("totalPixels"),
        differencePercent = requiredDouble("differencePercent"),
        differencePngBase64 = get("differencePngBase64").nullableString(),
        beforePngBase64 = get("beforePngBase64").nullableString(),
        afterPngBase64 = get("afterPngBase64").nullableString(),
        beforeTextHighlights = requiredArray("beforeTextHighlights").map { it.jsonObject.toPdfTextHighlight() },
        afterTextHighlights = requiredArray("afterTextHighlights").map { it.jsonObject.toPdfTextHighlight() },
        changes = changes,
        changeHighlights = get("changeHighlights")?.takeUnless { it is JsonNull }?.jsonArray
            ?.map { it.jsonObject.toPdfChangeTextHighlight() }.orEmpty(),
        beforePageNumber = get("beforePageNumber").nullableInt(),
        afterPageNumber = get("afterPageNumber").nullableInt(),
    )
}

private fun JsonObject.toPdfTextHighlight() = PdfTextHighlight(
    x = requiredDouble("x"),
    y = requiredDouble("y"),
    width = requiredDouble("width"),
    height = requiredDouble("height"),
)

private fun JsonObject.toPdfChangeTextHighlight() = PdfChangeTextHighlight(
    change = get("change")?.jsonPrimitive?.content.orEmpty(),
    before = get("before")?.jsonArray?.map { it.jsonObject.toPdfTextHighlight() }.orEmpty(),
    after = get("after")?.jsonArray?.map { it.jsonObject.toPdfTextHighlight() }.orEmpty(),
)

private fun JsonObject.requiredArray(name: String): JsonArray =
    get(name)?.jsonArray ?: throw IllegalArgumentException("Missing '$name' in comparison response")

private fun JsonObject.requiredInt(name: String): Int =
    get(name)?.jsonPrimitive?.content?.toIntOrNull()
        ?: throw IllegalArgumentException("Missing or invalid '$name' in comparison response")

private fun JsonObject.requiredLong(name: String): Long =
    get(name)?.jsonPrimitive?.content?.toLongOrNull()
        ?: throw IllegalArgumentException("Missing or invalid '$name' in comparison response")

private fun JsonObject.requiredDouble(name: String): Double =
    get(name)?.jsonPrimitive?.content?.toDoubleOrNull()
        ?: throw IllegalArgumentException("Missing or invalid '$name' in comparison response")

private fun JsonObject.requiredBoolean(name: String): Boolean =
    get(name)?.jsonPrimitive?.content?.toBooleanStrictOrNull()
        ?: throw IllegalArgumentException("Missing or invalid '$name' in comparison response")

private fun JsonElement?.nullableString(): String? = when (this) {
    null, JsonNull -> null
    else -> jsonPrimitive.content
}

private fun JsonElement?.nullableInt(): Int? = when (this) {
    null, JsonNull -> null
    else -> jsonPrimitive.content.toIntOrNull()
}