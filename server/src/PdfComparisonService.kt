package gy.roach.pdfcompare.server

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val RENDER_DPI = 72f
private const val HIGH_RESOLUTION_DPI = 144f
private const val MAX_PAGE_COUNT = 30
private const val MAX_RENDER_DIMENSION = 2048
private const val MAX_HIGH_RESOLUTION_DIMENSION = 4096
private const val MAX_HIGH_RESOLUTION_TOTAL_PIXELS = 12_000_000.0
private const val MAX_TOTAL_PAGE_PIXELS = 30_000_000L
private const val COLOR_DIFFERENCE_THRESHOLD = 16
private const val MAX_TEXT_DIFF_CELLS = 1_000_000L

internal class PdfComparisonService {

    suspend fun compare(beforeBytes: ByteArray, afterBytes: ByteArray): PdfComparisonResult =
        withContext(Dispatchers.IO) {
            try {
                Loader.loadPDF(beforeBytes).use { before ->
                    Loader.loadPDF(afterBytes).use { after ->
                        validateDocument(before)
                        validateDocument(after)
                        validateComparisonSize(before, after)
                        compareDocuments(before, after)
                    }
                }
            } catch (exception: PdfComparisonException) {
                throw exception
            } catch (exception: IOException) {
                throw PdfComparisonException("Unable to read one of the uploaded PDFs")
            }
        }

    suspend fun renderSelectedPage(
        beforeBytes: ByteArray,
        afterBytes: ByteArray,
        pageNumber: Int,
    ): HighResolutionPage = withContext(Dispatchers.IO) {
        try {
            Loader.loadPDF(beforeBytes).use { before ->
                Loader.loadPDF(afterBytes).use { after ->
                    validateDocument(before)
                    validateDocument(after)
                    renderSelectedPage(before, after, pageNumber)
                }
            }
        } catch (exception: PdfComparisonException) {
            throw exception
        } catch (exception: IOException) {
            throw PdfComparisonException("Unable to read one of the uploaded PDFs")
        }
    }

    private fun renderSelectedPage(before: PDDocument, after: PDDocument, pageNumber: Int): HighResolutionPage {
        val pageIndex = pageNumber - 1
        if (pageIndex < 0 || pageIndex >= maxOf(before.numberOfPages, after.numberOfPages)) {
            throw PdfComparisonException("Requested page does not exist in either PDF")
        }

        val beforeSize = pageSize(before, pageIndex)
        val afterSize = pageSize(after, pageIndex)
        val dpi = highResolutionDpi(beforeSize, afterSize)
        val beforeImage = beforeSize?.let { PDFRenderer(before).renderImageWithDPI(pageIndex, dpi, ImageType.RGB) }
        val afterImage = afterSize?.let { PDFRenderer(after).renderImageWithDPI(pageIndex, dpi, ImageType.RGB) }
        return HighResolutionPage(
            pageNumber = pageNumber,
            dpi = dpi.toDouble(),
            beforeWidth = beforeImage?.width,
            beforeHeight = beforeImage?.height,
            afterWidth = afterImage?.width,
            afterHeight = afterImage?.height,
            beforePngBase64 = beforeImage?.let(::encodePng),
            afterPngBase64 = afterImage?.let(::encodePng),
        )
    }

    private fun highResolutionDpi(beforeSize: PageSize?, afterSize: PageSize?): Float {
        val pageSizes = listOfNotNull(beforeSize, afterSize)
        val largestDimension = pageSizes.maxOf { maxOf(it.width, it.height) }
        val totalSourcePixels = pageSizes.sumOf { it.width * it.height }
        val dimensionLimitedDpi = (MAX_HIGH_RESOLUTION_DIMENSION * RENDER_DPI / largestDimension).toFloat()
        val pixelLimitedDpi = (sqrt(MAX_HIGH_RESOLUTION_TOTAL_PIXELS / totalSourcePixels) * RENDER_DPI).toFloat()
        return minOf(HIGH_RESOLUTION_DPI, dimensionLimitedDpi, pixelLimitedDpi).coerceAtLeast(RENDER_DPI)
    }

    private fun compareDocuments(before: PDDocument, after: PDDocument): PdfComparisonResult {
        val beforeTexts = extractPageTexts(before)
        val afterTexts = extractPageTexts(after)
        val beforeRenderer = PDFRenderer(before)
        val afterRenderer = PDFRenderer(after)
        val pageCount = maxOf(before.numberOfPages, after.numberOfPages)
        val pageResults = (0 until pageCount).map { pageIndex ->
            val beforePageText = beforeTexts.getOrNull(pageIndex)
            val afterPageText = afterTexts.getOrNull(pageIndex)
            val beforeText = beforePageText?.text
            val afterText = afterPageText?.text
            val textChanged = beforeText == null || afterText == null ||
                normalizeText(beforeText) != normalizeText(afterText)
            val beforeImage = if (pageIndex < before.numberOfPages) {
                beforeRenderer.renderImageWithDPI(pageIndex, RENDER_DPI, ImageType.RGB)
            } else {
                null
            }
            val afterImage = if (pageIndex < after.numberOfPages) {
                afterRenderer.renderImageWithDPI(pageIndex, RENDER_DPI, ImageType.RGB)
            } else {
                null
            }
            val visualDifference = compareImages(beforeImage, afterImage)
            val textHighlights = if (textChanged) {
                comparePageText(beforePageText, afterPageText, beforeImage, afterImage)
            } else {
                TextHighlights(emptyList(), emptyList())
            }
            PdfPageComparison(
                pageNumber = pageIndex + 1,
                textChanged = textChanged,
                beforeText = beforeText.takeIf { textChanged },
                afterText = afterText.takeIf { textChanged },
                visualChanged = visualDifference.changedPixels > 0,
                beforeWidth = beforeImage?.width,
                beforeHeight = beforeImage?.height,
                afterWidth = afterImage?.width,
                afterHeight = afterImage?.height,
                beforePngBase64 = beforeImage?.let(::encodePng),
                afterPngBase64 = afterImage?.let(::encodePng),
                beforeTextHighlights = textHighlights.before,
                afterTextHighlights = textHighlights.after,
                changedPixels = visualDifference.changedPixels,
                totalPixels = visualDifference.totalPixels,
                differencePercent = visualDifference.differencePercent,
                differencePngBase64 = visualDifference.pngBase64,
            )
        }

        return PdfComparisonResult(
            beforePageCount = before.numberOfPages,
            afterPageCount = after.numberOfPages,
            textEqual = before.numberOfPages == after.numberOfPages && pageResults.none { it.textChanged },
            visualEqual = before.numberOfPages == after.numberOfPages && pageResults.none { it.visualChanged },
            pages = pageResults,
        )
    }

    private fun extractPageTexts(document: PDDocument): List<ExtractedPageText> {
        return (0 until document.numberOfPages).map { pageIndex ->
            val stripper = PositionedTextStripper()
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            val text = stripper.getText(document)
            ExtractedPageText(text, stripper.words)
        }
    }

    private fun comparePageText(
        before: ExtractedPageText?,
        after: ExtractedPageText?,
        beforeImage: BufferedImage?,
        afterImage: BufferedImage?,
    ): TextHighlights {
        val beforeWords = before?.words.orEmpty()
        val afterWords = after?.words.orEmpty()
        val changedWords = findChangedWordIndices(beforeWords, afterWords)
        return TextHighlights(
            before = changedWords.before.mapNotNull { beforeWords[it].bounds?.toHighlight(beforeImage) },
            after = changedWords.after.mapNotNull { afterWords[it].bounds?.toHighlight(afterImage) },
        )
    }

    private fun findChangedWordIndices(
        before: List<PositionedWord>,
        after: List<PositionedWord>,
    ): ChangedWordIndices {
        val beforeCount = before.size
        val afterCount = after.size
        if (beforeCount == 0) return ChangedWordIndices(emptyList(), after.indices.toList())
        if (afterCount == 0) return ChangedWordIndices(before.indices.toList(), emptyList())
        if ((beforeCount.toLong() + 1) * (afterCount.toLong() + 1) > MAX_TEXT_DIFF_CELLS) {
            var prefix = 0
            while (prefix < beforeCount && prefix < afterCount && before[prefix].text == after[prefix].text) {
                prefix++
            }
            var suffix = 0
            while (suffix < beforeCount - prefix && suffix < afterCount - prefix &&
                before[beforeCount - suffix - 1].text == after[afterCount - suffix - 1].text
            ) {
                suffix++
            }
            return ChangedWordIndices(
                before = (prefix until beforeCount - suffix).toList(),
                after = (prefix until afterCount - suffix).toList(),
            )
        }

        val commonWords = Array(beforeCount + 1) { IntArray(afterCount + 1) }
        for (beforeIndex in beforeCount - 1 downTo 0) {
            for (afterIndex in afterCount - 1 downTo 0) {
                commonWords[beforeIndex][afterIndex] = if (before[beforeIndex].text == after[afterIndex].text) {
                    commonWords[beforeIndex + 1][afterIndex + 1] + 1
                } else {
                    maxOf(commonWords[beforeIndex + 1][afterIndex], commonWords[beforeIndex][afterIndex + 1])
                }
            }
        }

        val changedBefore = mutableListOf<Int>()
        val changedAfter = mutableListOf<Int>()
        var beforeIndex = 0
        var afterIndex = 0
        while (beforeIndex < beforeCount && afterIndex < afterCount) {
            if (before[beforeIndex].text == after[afterIndex].text) {
                beforeIndex++
                afterIndex++
            } else if (commonWords[beforeIndex + 1][afterIndex] >= commonWords[beforeIndex][afterIndex + 1]) {
                changedBefore.add(beforeIndex++)
            } else {
                changedAfter.add(afterIndex++)
            }
        }
        while (beforeIndex < beforeCount) changedBefore.add(beforeIndex++)
        while (afterIndex < afterCount) changedAfter.add(afterIndex++)
        return ChangedWordIndices(changedBefore, changedAfter)
    }

    private fun PdfTextBounds.toHighlight(image: BufferedImage?): PdfTextHighlight? {
        if (image == null || image.width <= 0 || image.height <= 0) return null
        val left = (x / image.width).coerceIn(0.0, 1.0)
        val top = (y / image.height).coerceIn(0.0, 1.0)
        val right = ((x + width) / image.width).coerceIn(left, 1.0)
        val bottom = ((y + height) / image.height).coerceIn(top, 1.0)
        if (right <= left || bottom <= top) return null
        return PdfTextHighlight(left, top, right - left, bottom - top)
    }

    private fun validateDocument(document: PDDocument) {
        if (document.numberOfPages > MAX_PAGE_COUNT) {
            throw PdfComparisonException("PDFs must contain no more than $MAX_PAGE_COUNT pages")
        }
        for (pageIndex in 0 until document.numberOfPages) {
            pageSize(document, pageIndex)
        }
    }

    private fun validateComparisonSize(before: PDDocument, after: PDDocument) {
        var totalPixels = 0L
        val pageCount = maxOf(before.numberOfPages, after.numberOfPages)
        for (pageIndex in 0 until pageCount) {
            val beforeSize = pageSize(before, pageIndex)
            val afterSize = pageSize(after, pageIndex)
            val width = ceil(maxOf(beforeSize?.width ?: 0.0, afterSize?.width ?: 0.0)).toLong()
            val height = ceil(maxOf(beforeSize?.height ?: 0.0, afterSize?.height ?: 0.0)).toLong()
            totalPixels += width * height
            if (totalPixels > MAX_TOTAL_PAGE_PIXELS) {
                throw PdfComparisonException("PDF comparison exceeds the supported total render size")
            }
        }
    }

    private fun pageSize(document: PDDocument, pageIndex: Int): PageSize? {
        if (pageIndex >= document.numberOfPages) return null
        val page = document.getPage(pageIndex)
        val cropBox = page.cropBox
        val width = cropBox.width.toDouble()
        val height = cropBox.height.toDouble()
        if (!width.isFinite() || !height.isFinite() || width <= 0.0 || height <= 0.0) {
            throw PdfComparisonException("PDF page dimensions must be positive finite values")
        }
        val pageSize = if (page.rotation % 180 == 0) {
            PageSize(width, height)
        } else {
            PageSize(height, width)
        }
        if (pageSize.width > MAX_RENDER_DIMENSION || pageSize.height > MAX_RENDER_DIMENSION) {
            throw PdfComparisonException("PDF page dimensions exceed the supported render size")
        }
        return pageSize
    }

    private fun compareImages(before: BufferedImage?, after: BufferedImage?): VisualDifference {
        val width = maxOf(before?.width ?: 0, after?.width ?: 0)
        val height = maxOf(before?.height ?: 0, after?.height ?: 0)
        val differenceImage = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        var changedPixels = 0L

        for (y in 0 until height) {
            for (x in 0 until width) {
                val beforePixel = if (before != null && x < before.width && y < before.height) {
                    before.getRGB(x, y)
                } else {
                    null
                }
                val afterPixel = if (after != null && x < after.width && y < after.height) {
                    after.getRGB(x, y)
                } else {
                    null
                }
                val differs = beforePixel == null || afterPixel == null || pixelsDiffer(beforePixel, afterPixel)
                val contextPixel = afterPixel ?: beforePixel ?: MATCH_COLOR
                if (differs) {
                    changedPixels++
                }
                differenceImage.setRGB(x, y, if (differs) tintDifference(contextPixel) else contextPixel)
            }
        }

        val totalPixels = width.toLong() * height
        return VisualDifference(
            changedPixels = changedPixels,
            totalPixels = totalPixels,
            differencePercent = if (totalPixels == 0L) 0.0 else changedPixels * 100.0 / totalPixels,
            pngBase64 = encodePng(differenceImage),
        )
    }

    private fun encodePng(image: BufferedImage): String {
        val pngOutput = ByteArrayOutputStream()
        if (!ImageIO.write(image, "png", pngOutput)) {
            throw PdfComparisonException("Unable to create a comparison image")
        }
        return Base64.getEncoder().encodeToString(pngOutput.toByteArray())
    }

    private fun pixelsDiffer(before: Int, after: Int): Boolean {
        val redDifference = abs((before shr 16 and 0xFF) - (after shr 16 and 0xFF))
        val greenDifference = abs((before shr 8 and 0xFF) - (after shr 8 and 0xFF))
        val blueDifference = abs((before and 0xFF) - (after and 0xFF))
        return maxOf(redDifference, greenDifference, blueDifference) > COLOR_DIFFERENCE_THRESHOLD
    }

    private fun tintDifference(pixel: Int): Int {
        val red = blendChannel(pixel shr 16 and 0xFF, 0xFF)
        val green = blendChannel(pixel shr 8 and 0xFF, 0)
        val blue = blendChannel(pixel and 0xFF, 0)
        return (red shl 16) or (green shl 8) or blue
    }

    private fun blendChannel(original: Int, highlight: Int): Int =
        (original * (1 - DIFFERENCE_HIGHLIGHT_OPACITY) + highlight * DIFFERENCE_HIGHLIGHT_OPACITY).roundToInt()

    private fun normalizeText(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    private companion object {
        const val MATCH_COLOR = -0x1
        const val DIFFERENCE_HIGHLIGHT_OPACITY = 0.25f
    }
}

internal data class PdfComparisonResult(
    val beforePageCount: Int,
    val afterPageCount: Int,
    val textEqual: Boolean,
    val visualEqual: Boolean,
    val pages: List<PdfPageComparison>,
) {
    fun toJson(): String = buildString {
        append("{\"beforePageCount\":$beforePageCount,\"afterPageCount\":$afterPageCount")
        append(",\"textEqual\":$textEqual,\"visualEqual\":$visualEqual,\"pages\":[")
        pages.forEachIndexed { index, page ->
            if (index > 0) append(',')
            append("{\"pageNumber\":${page.pageNumber},\"textChanged\":${page.textChanged}")
            append(",\"beforeText\":${page.beforeText.toJsonValue()},\"afterText\":${page.afterText.toJsonValue()}")
            append(",\"visualChanged\":${page.visualChanged},\"beforeWidth\":${page.beforeWidth.toJsonValue()}")
            append(",\"beforeHeight\":${page.beforeHeight.toJsonValue()},\"afterWidth\":${page.afterWidth.toJsonValue()}")
            append(",\"afterHeight\":${page.afterHeight.toJsonValue()},\"changedPixels\":${page.changedPixels}")
            append(",\"beforePngBase64\":${page.beforePngBase64.toJsonValue()}")
            append(",\"afterPngBase64\":${page.afterPngBase64.toJsonValue()}")
            append(",\"beforeTextHighlights\":${page.beforeTextHighlights.toJsonValue()}")
            append(",\"afterTextHighlights\":${page.afterTextHighlights.toJsonValue()}")
            append(",\"totalPixels\":${page.totalPixels},\"differencePercent\":${page.differencePercent}")
            append(",\"differencePngBase64\":${page.differencePngBase64.toJsonValue()}}")
        }
        append("]}")
    }
}

internal data class PdfPageComparison(
    val pageNumber: Int,
    val textChanged: Boolean,
    val beforeText: String?,
    val afterText: String?,
    val visualChanged: Boolean,
    val beforeWidth: Int?,
    val beforeHeight: Int?,
    val afterWidth: Int?,
    val afterHeight: Int?,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
    val beforeTextHighlights: List<PdfTextHighlight>,
    val afterTextHighlights: List<PdfTextHighlight>,
    val changedPixels: Long,
    val totalPixels: Long,
    val differencePercent: Double,
    val differencePngBase64: String?,
)

internal data class HighResolutionPage(
    val pageNumber: Int,
    val dpi: Double,
    val beforeWidth: Int?,
    val beforeHeight: Int?,
    val afterWidth: Int?,
    val afterHeight: Int?,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
) {
    fun toJson(): String = buildString {
        append("{\"pageNumber\":$pageNumber,\"dpi\":$dpi")
        append(",\"beforeWidth\":${beforeWidth.toJsonValue()},\"beforeHeight\":${beforeHeight.toJsonValue()}")
        append(",\"afterWidth\":${afterWidth.toJsonValue()},\"afterHeight\":${afterHeight.toJsonValue()}")
        append(",\"beforePngBase64\":${beforePngBase64.toJsonValue()}")
        append(",\"afterPngBase64\":${afterPngBase64.toJsonValue()}}")
    }
}

internal class PdfComparisonException(message: String) : Exception(message)

private data class VisualDifference(
    val changedPixels: Long,
    val totalPixels: Long,
    val differencePercent: Double,
    val pngBase64: String,
)

internal data class PdfTextHighlight(val x: Double, val y: Double, val width: Double, val height: Double)

private data class TextHighlights(
    val before: List<PdfTextHighlight>,
    val after: List<PdfTextHighlight>,
)

private data class ChangedWordIndices(val before: List<Int>, val after: List<Int>)

private data class ExtractedPageText(val text: String, val words: List<PositionedWord>)

private data class PositionedWord(val text: String, val bounds: PdfTextBounds?)

private data class PdfTextBounds(val x: Double, val y: Double, val width: Double, val height: Double)

private class PositionedTextStripper : PDFTextStripper() {
    val words = mutableListOf<PositionedWord>()

    override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
        var wordText = StringBuilder()
        var wordBounds: PdfTextBounds? = null
        var previousPosition: TextPosition? = null

        fun flushWord() {
            if (wordText.isNotEmpty()) {
                words.add(PositionedWord(wordText.toString(), wordBounds))
                wordText = StringBuilder()
                wordBounds = null
            }
        }

        textPositions.forEach { position ->
            val positionText = position.unicode.orEmpty()
            if (positionText.isBlank()) {
                flushWord()
                previousPosition = position
                return@forEach
            }

            val gap = previousPosition?.let { position.x - (it.x + it.width) }
            val wordSpacing = previousPosition?.let {
                maxOf(abs(it.widthOfSpace), abs(position.widthOfSpace)) * 0.5f
            } ?: 0f
            if (wordText.isNotEmpty() && gap != null && gap > maxOf(wordSpacing, 1f)) {
                flushWord()
            }

            val x = position.x.toDouble()
            val y = position.y.toDouble()
            val horizontalEnd = x + position.width.toDouble()
            val verticalEnd = y + position.height.toDouble()
            val bounds = if (x.isFinite() && y.isFinite() && horizontalEnd.isFinite() && verticalEnd.isFinite()) {
                val left = minOf(x, horizontalEnd)
                val top = minOf(y, verticalEnd)
                PdfTextBounds(left, top, maxOf(x, horizontalEnd) - left, maxOf(y, verticalEnd) - top)
            } else {
                null
            }

            wordText.append(positionText)
            val currentBounds = wordBounds
            wordBounds = when {
                currentBounds == null -> bounds
                bounds == null -> currentBounds
                else -> {
                    val left = minOf(currentBounds.x, bounds.x)
                    val top = minOf(currentBounds.y, bounds.y)
                    val right = maxOf(currentBounds.x + currentBounds.width, bounds.x + bounds.width)
                    val bottom = maxOf(currentBounds.y + currentBounds.height, bounds.y + bounds.height)
                    PdfTextBounds(left, top, right - left, bottom - top)
                }
            }
            previousPosition = position
        }

        flushWord()
        if (textPositions.isEmpty() && text.isNotBlank()) words.add(PositionedWord(text, null))
        super.writeString(text, textPositions)
    }
}

private data class PageSize(val width: Double, val height: Double)

private fun Any?.toJsonValue(): String = when (this) {
    null -> "null"
    is String -> toJsonString()
    else -> toString()
}

private fun List<PdfTextHighlight>.toJsonValue(): String = joinToString(prefix = "[", postfix = "]") { highlight ->
    "{\"x\":${highlight.x},\"y\":${highlight.y},\"width\":${highlight.width},\"height\":${highlight.height}}"
}

internal fun String.toJsonString(): String = buildString {
    append('"')
    for (character in this@toJsonString) {
        when (character) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (character.code < 0x20) {
                append("\\u").append(character.code.toString(16).padStart(4, '0'))
            } else {
                append(character)
            }
        }
    }
    append('"')
}