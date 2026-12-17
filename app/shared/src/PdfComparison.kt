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
)

internal data class PdfHighResolutionPage(
    val pageNumber: Int,
    val dpi: Double,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
)

internal data class PdfTextHighlight(val x: Double, val y: Double, val width: Double, val height: Double)

internal interface PdfComparisonRepository {
    suspend fun compare(before: PdfUpload, after: PdfUpload, serverUrl: String): PdfComparison
    suspend fun renderPage(
        before: PdfUpload,
        after: PdfUpload,
        pageNumber: Int,
        serverUrl: String,
    ): PdfHighResolutionPage
}

internal class ComparePdfsUseCase(private val repository: PdfComparisonRepository) {
    suspend operator fun invoke(before: PdfUpload, after: PdfUpload, serverUrl: String): PdfComparison =
        repository.compare(before, after, serverUrl)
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

private fun JsonObject.toPdfPageComparison() = PdfPageComparison(
    pageNumber = requiredInt("pageNumber"),
    textChanged = requiredBoolean("textChanged"),
    beforeText = get("beforeText").nullableString(),
    afterText = get("afterText").nullableString(),
    visualChanged = requiredBoolean("visualChanged"),
    changedPixels = requiredLong("changedPixels"),
    totalPixels = requiredLong("totalPixels"),
    differencePercent = requiredDouble("differencePercent"),
    differencePngBase64 = get("differencePngBase64").nullableString(),
    beforePngBase64 = get("beforePngBase64").nullableString(),
    afterPngBase64 = get("afterPngBase64").nullableString(),
    beforeTextHighlights = requiredArray("beforeTextHighlights").map { it.jsonObject.toPdfTextHighlight() },
    afterTextHighlights = requiredArray("afterTextHighlights").map { it.jsonObject.toPdfTextHighlight() },
)

private fun JsonObject.toPdfTextHighlight() = PdfTextHighlight(
    x = requiredDouble("x"),
    y = requiredDouble("y"),
    width = requiredDouble("width"),
    height = requiredDouble("height"),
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