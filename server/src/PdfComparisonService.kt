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
private const val MIN_VISUAL_DIFFERENCE_PERCENT = 0.001
private const val MAX_TEXT_DIFF_CELLS = 1_000_000L

internal class PdfComparisonService {

    suspend fun compare(beforeBytes: ByteArray, afterBytes: ByteArray): PdfComparisonResult =
        withContext(Dispatchers.IO) {
            try {
                Loader.loadPDF(beforeBytes).use { before ->
                    Loader.loadPDF(afterBytes).use { after ->
                        validateDocument(before)
                        validateDocument(after)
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
        val alignedPage = alignPages(extractPageTexts(before), extractPageTexts(after)).getOrNull(pageIndex)
            ?: throw PdfComparisonException("Requested page does not exist in either PDF")
        val beforeSize = alignedPage.beforeIndex?.let { pageSize(before, it) }
        val afterSize = alignedPage.afterIndex?.let { pageSize(after, it) }
        val dpi = highResolutionDpi(beforeSize, afterSize)
        val beforeImage = alignedPage.beforeIndex?.let { PDFRenderer(before).renderImageWithDPI(it, dpi, ImageType.RGB) }
        val afterImage = alignedPage.afterIndex?.let { PDFRenderer(after).renderImageWithDPI(it, dpi, ImageType.RGB) }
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
        val alignedPages = alignPages(beforeTexts, afterTexts)
        validateComparisonSize(before, after, alignedPages)
        val pageResults = alignedPages.mapIndexed { pageIndex, alignedPage ->
            val beforePageText = alignedPage.beforeIndex?.let(beforeTexts::get)
            val afterPageText = alignedPage.afterIndex?.let(afterTexts::get)
            val beforeText = beforePageText?.text
            val afterText = afterPageText?.text
            val textChanged = beforeText == null || afterText == null ||
                normalizeText(beforeText) != normalizeText(afterText)
            val beforeImage = alignedPage.beforeIndex?.let { beforeRenderer.renderImageWithDPI(it, RENDER_DPI, ImageType.RGB) }
            val afterImage = alignedPage.afterIndex?.let { afterRenderer.renderImageWithDPI(it, RENDER_DPI, ImageType.RGB) }
            val visualDifference = if (beforeImage != null && afterImage != null) {
                compareImages(beforeImage, afterImage)
            } else {
                VisualDifference(0, 0, 0.0, null)
            }
            val textComparison = if (textChanged) {
                comparePageText(beforePageText, afterPageText, beforeImage, afterImage)
            } else {
                TextComparison(emptyList(), TextHighlights(emptyList(), emptyList()), emptyList())
            }
            val visualChanged = beforeImage != null && afterImage != null &&
                visualDifference.differencePercent >= MIN_VISUAL_DIFFERENCE_PERCENT
            PdfPageComparison(
                pageNumber = pageIndex + 1,
                beforePageNumber = alignedPage.beforeIndex?.plus(1),
                afterPageNumber = alignedPage.afterIndex?.plus(1),
                textChanged = textChanged,
                beforeText = beforeText.takeIf { textChanged },
                afterText = afterText.takeIf { textChanged },
                changes = textComparison.changes.ifEmpty {
                    if (visualChanged) listOf("Layout changed") else emptyList()
                },
                visualChanged = visualChanged,
                beforeWidth = beforeImage?.width,
                beforeHeight = beforeImage?.height,
                afterWidth = afterImage?.width,
                afterHeight = afterImage?.height,
                beforePngBase64 = beforeImage?.let(::encodePng),
                afterPngBase64 = afterImage?.let(::encodePng),
                beforeTextHighlights = textComparison.highlights.before,
                afterTextHighlights = textComparison.highlights.after,
                changeHighlights = textComparison.changeHighlights,
                changedPixels = visualDifference.changedPixels,
                totalPixels = visualDifference.totalPixels,
                differencePercent = visualDifference.differencePercent,
                differencePngBase64 = visualDifference.pngBase64,
            )
        }
        val pagesWithMovedTables = reconcileMovedTables(pageResults, beforeTexts, afterTexts, alignedPages)

        return PdfComparisonResult(
            beforePageCount = before.numberOfPages,
            afterPageCount = after.numberOfPages,
            textEqual = before.numberOfPages == after.numberOfPages && pageResults.none { it.textChanged },
            visualEqual = before.numberOfPages == after.numberOfPages && pageResults.none { it.visualChanged },
            pages = pagesWithMovedTables,
        )
    }

    private fun reconcileMovedTables(
        pages: List<PdfPageComparison>,
        before: List<ExtractedPageText>,
        after: List<ExtractedPageText>,
        alignment: List<AlignedPages>,
    ): List<PdfPageComparison> {
        val movedTables = findMovedTables(before, after, alignment)
        if (movedTables.isEmpty()) return pages

        val reconciled = pages.toMutableList()
        movedTables.forEach { (beforePageIndex, afterPageIndex) ->
            val fromPageIndex = alignment.indexOfFirst { it.beforeIndex == beforePageIndex }
            val toPageIndex = alignment.indexOfFirst { it.afterIndex == afterPageIndex }
            if (fromPageIndex < 0 || toPageIndex < 0) return@forEach
            val moveSummary = "Table moved from page ${beforePageIndex + 1} to page ${afterPageIndex + 1}"
            val source = reconciled[fromPageIndex]
            reconciled[fromPageIndex] = source.copy(
                changes = source.changes.filterNot { it.equals("Table removed", ignoreCase = true) } + moveSummary,
                changeHighlights = source.changeHighlights.map { highlight ->
                    if (highlight.change.equals("Table removed", ignoreCase = true)) highlight.copy(change = moveSummary)
                    else highlight
                },
            )
            val destination = reconciled[toPageIndex]
            reconciled[toPageIndex] = destination.copy(
                changes = destination.changes.filterNot { it.equals("Table added", ignoreCase = true) },
                changeHighlights = destination.changeHighlights.filterNot { it.change.equals("Table added", ignoreCase = true) },
            )
        }
        return reconciled
    }

    private fun findMovedTables(
        before: List<ExtractedPageText>,
        after: List<ExtractedPageText>,
        alignment: List<AlignedPages>,
    ): List<Pair<Int, Int>> {
        val alignedAfterByBefore = alignment.mapNotNull { pair ->
            pair.beforeIndex?.let { beforeIndex -> pair.afterIndex?.let { afterIndex -> beforeIndex to afterIndex } }
        }.toMap()
        val alignedBeforeByAfter = alignedAfterByBefore.entries.associate { (beforeIndex, afterIndex) -> afterIndex to beforeIndex }
        val removedTables = before.indices.mapNotNull { pageIndex ->
            val tableWords = tableWords(before[pageIndex])
            val alignedPage = alignedAfterByBefore[pageIndex]?.let(after::get)
            if (tableWords.isNotEmpty() && tableWords(alignedPage).isEmpty()) pageIndex to tableWords else null
        }
        val addedTables = after.indices.mapNotNull { pageIndex ->
            val tableWords = tableWords(after[pageIndex])
            val alignedPage = alignedBeforeByAfter[pageIndex]?.let(before::get)
            if (tableWords.isNotEmpty() && tableWords(alignedPage).isEmpty()) pageIndex to tableWords else null
        }
        val usedDestinations = mutableSetOf<Int>()
        return removedTables.mapNotNull { (fromPageIndex, sourceWords) ->
            addedTables.asSequence()
                .filter { (toPageIndex, _) -> toPageIndex != fromPageIndex && toPageIndex !in usedDestinations }
                .map { (toPageIndex, destinationWords) ->
                    toPageIndex to sourceWords.intersect(destinationWords).size.toDouble() /
                        minOf(sourceWords.size, destinationWords.size)
                }
                .filter { (_, overlap) -> overlap >= MIN_TABLE_MOVE_OVERLAP }
                .maxByOrNull { (_, overlap) -> overlap }
                ?.first
                ?.also { usedDestinations.add(it) }
                ?.let { toPageIndex -> fromPageIndex to toPageIndex }
        }
    }

    private fun tableWords(page: ExtractedPageText?): Set<String> = page?.let {
        findTableWordIndices(it.words).map { wordIndex ->
            it.words[wordIndex].text.lowercase().filter(Char::isLetterOrDigit)
        }.filter(String::isNotEmpty).toSet()
    }.orEmpty()

    private fun extractPageTexts(document: PDDocument): List<ExtractedPageText> {
        return (0 until document.numberOfPages).map { pageIndex ->
            val stripper = PositionedTextStripper()
            stripper.startPage = pageIndex + 1
            stripper.endPage = pageIndex + 1
            val text = stripper.getText(document)
            ExtractedPageText(text, stripper.words)
        }
    }

    private fun alignPages(before: List<ExtractedPageText>, after: List<ExtractedPageText>): List<AlignedPages> {
        val scores = Array(before.size + 1) { DoubleArray(after.size + 1) }
        val moves = Array(before.size + 1) { ByteArray(after.size + 1) }
        for (beforeIndex in 1..before.size) {
            scores[beforeIndex][0] = beforeIndex * PAGE_GAP_SCORE
            moves[beforeIndex][0] = ALIGN_BEFORE_GAP
        }
        for (afterIndex in 1..after.size) {
            scores[0][afterIndex] = afterIndex * PAGE_GAP_SCORE
            moves[0][afterIndex] = ALIGN_AFTER_GAP
        }

        for (beforeIndex in 1..before.size) {
            for (afterIndex in 1..after.size) {
                val similarity = pageTextSimilarity(before[beforeIndex - 1], after[afterIndex - 1])
                val matchScore = if (similarity >= MIN_PAGE_MATCH_SIMILARITY) {
                    scores[beforeIndex - 1][afterIndex - 1] + similarity * 2 - 1
                } else {
                    Double.NEGATIVE_INFINITY
                }
                val beforeGapScore = scores[beforeIndex - 1][afterIndex] + PAGE_GAP_SCORE
                val afterGapScore = scores[beforeIndex][afterIndex - 1] + PAGE_GAP_SCORE
                when {
                    matchScore >= beforeGapScore && matchScore >= afterGapScore -> {
                        scores[beforeIndex][afterIndex] = matchScore
                        moves[beforeIndex][afterIndex] = ALIGN_MATCH
                    }
                    beforeGapScore >= afterGapScore -> {
                        scores[beforeIndex][afterIndex] = beforeGapScore
                        moves[beforeIndex][afterIndex] = ALIGN_BEFORE_GAP
                    }
                    else -> {
                        scores[beforeIndex][afterIndex] = afterGapScore
                        moves[beforeIndex][afterIndex] = ALIGN_AFTER_GAP
                    }
                }
            }
        }

        val reversed = mutableListOf<AlignedPages>()
        var beforeIndex = before.size
        var afterIndex = after.size
        while (beforeIndex > 0 || afterIndex > 0) {
            when (moves[beforeIndex][afterIndex]) {
                ALIGN_MATCH -> reversed += AlignedPages(--beforeIndex, --afterIndex)
                ALIGN_BEFORE_GAP -> reversed += AlignedPages(--beforeIndex, null)
                ALIGN_AFTER_GAP -> reversed += AlignedPages(null, --afterIndex)
                else -> break
            }
        }

        val raw = reversed.asReversed()
        val aligned = mutableListOf<AlignedPages>()
        var index = 0
        while (index < raw.size) {
            if (raw[index].beforeIndex != null && raw[index].afterIndex != null) {
                aligned += raw[index++]
                continue
            }
            val unmatched = mutableListOf<AlignedPages>()
            while (index < raw.size && (raw[index].beforeIndex == null || raw[index].afterIndex == null)) {
                unmatched += raw[index++]
            }
            val beforePages = unmatched.mapNotNull { it.beforeIndex }
            val afterPages = unmatched.mapNotNull { it.afterIndex }
            val pairedCount = minOf(beforePages.size, afterPages.size)
            for (pairIndex in 0 until pairedCount) aligned += AlignedPages(beforePages[pairIndex], afterPages[pairIndex])
            for (pageIndex in pairedCount until beforePages.size) aligned += AlignedPages(beforePages[pageIndex], null)
            for (pageIndex in pairedCount until afterPages.size) aligned += AlignedPages(null, afterPages[pageIndex])
        }
        return aligned
    }

    private fun pageTextSimilarity(before: ExtractedPageText, after: ExtractedPageText): Double {
        val overallSimilarity = tokenSimilarity(before.text, after.text)
        val beforeHeader = topLineText(before)
        val afterHeader = topLineText(after)
        if (beforeHeader.isBlank() || afterHeader.isBlank()) return overallSimilarity
        val headerSimilarity = tokenSimilarity(beforeHeader, afterHeader)
        return overallSimilarity * (1 - PAGE_HEADER_WEIGHT) + headerSimilarity * PAGE_HEADER_WEIGHT
    }

    private fun topLineText(page: ExtractedPageText): String {
        val positionedWords = page.words.filter { it.bounds != null }
        val top = positionedWords.minOfOrNull { it.bounds!!.y } ?: return ""
        return positionedWords.filter { it.bounds!!.y <= top + PAGE_HEADER_LINE_TOLERANCE }
            .joinToString(" ") { it.text }
    }

    private fun tokenSimilarity(before: String, after: String): Double {
        val beforeTokens = before.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter(String::isNotEmpty).groupingBy { it }.eachCount()
        val afterTokens = after.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter(String::isNotEmpty).groupingBy { it }.eachCount()
        val totalTokens = beforeTokens.values.sum() + afterTokens.values.sum()
        if (totalTokens == 0) return 0.0
        val commonTokens = beforeTokens.entries.sumOf { (token, count) -> minOf(count, afterTokens[token] ?: 0) }
        return commonTokens * 2.0 / totalTokens
    }

    private fun comparePageText(
        before: ExtractedPageText?,
        after: ExtractedPageText?,
        beforeImage: BufferedImage?,
        afterImage: BufferedImage?,
    ): TextComparison {
        if (before == null) {
            val highlights = after?.words.orEmpty().mapNotNull { word -> word.bounds?.toHighlight(afterImage) }
            return TextComparison(
                changes = listOf("Page added"),
                highlights = TextHighlights(emptyList(), highlights),
                changeHighlights = listOf(PdfChangeTextHighlights("Page added", emptyList(), highlights)),
            )
        }
        if (after == null) {
            val highlights = before.words.mapNotNull { word -> word.bounds?.toHighlight(beforeImage) }
            return TextComparison(
                changes = listOf("Page removed"),
                highlights = TextHighlights(highlights, emptyList()),
                changeHighlights = listOf(PdfChangeTextHighlights("Page removed", highlights, emptyList())),
            )
        }
        val beforeWords = before.words
        val afterWords = after.words
        val changedWords = findChangedWordIndices(beforeWords, afterWords)
        val beforeTable = findTableWordIndices(beforeWords)
        val afterTable = findTableWordIndices(afterWords)
        val removedTable = beforeTable.size >= MIN_TABLE_WORDS && afterTable.isEmpty() &&
            beforeTable.count { it in changedWords.before }.toDouble() / beforeTable.size >= MIN_TABLE_CHANGE_RATIO
        val addedTable = afterTable.size >= MIN_TABLE_WORDS && beforeTable.isEmpty() &&
            afterTable.count { it in changedWords.after }.toDouble() / afterTable.size >= MIN_TABLE_CHANGE_RATIO
        val beforeTableWords = if (removedTable) beforeTable else emptySet()
        val afterTableWords = if (addedTable) afterTable else emptySet()
        val remainingChanges = ChangedWordIndices(
            before = changedWords.before.filterNot { it in beforeTableWords },
            after = changedWords.after.filterNot { it in afterTableWords },
        )
        val tableChanges = buildList {
            if (removedTable) {
                add(PdfChangeTextHighlights(
                    "Table removed",
                    beforeTable.mapNotNull { beforeWords[it].bounds?.toHighlight(beforeImage) },
                    emptyList(),
                ))
            }
            if (addedTable) {
                add(PdfChangeTextHighlights(
                    "Table added",
                    emptyList(),
                    afterTable.mapNotNull { afterWords[it].bounds?.toHighlight(afterImage) },
                ))
            }
        }
        val wordChanges = summarizeWordChanges(beforeWords, afterWords, remainingChanges, beforeImage, afterImage)
        val changeHighlights = tableChanges + wordChanges
        return TextComparison(
            changes = changeHighlights.map { it.change },
            highlights = TextHighlights(
                before = wordChanges.flatMap { it.before },
                after = wordChanges.flatMap { it.after },
            ),
            changeHighlights = changeHighlights,
        )
    }

    private fun findTableWordIndices(words: List<PositionedWord>): Set<Int> {
        findPricingTableWordIndices(words).takeIf { it.isNotEmpty() }?.let { return it }
        val rows = mutableListOf<MutableList<Int>>()
        val rowCenters = mutableListOf<Double>()
        words.mapIndexedNotNull { index, word ->
            word.bounds?.let { index to (it.y + it.height / 2) }
        }.sortedBy { it.second }.forEach { (index, centerY) ->
            val row = rows.lastOrNull()
            val rowCenter = rowCenters.lastOrNull()
            if (row == null || rowCenter == null || abs(rowCenter - centerY) > TABLE_ROW_TOLERANCE) {
                rows.add(mutableListOf(index))
                rowCenters.add(centerY)
            } else {
                row.add(index)
                rowCenters[rowCenters.lastIndex] = rowCenter + (centerY - rowCenter) / row.size
            }
        }
        if (rows.size < MIN_TABLE_ROWS) return emptySet()

        val columnRows = mutableListOf<Pair<Double, MutableSet<Int>>>()
        val tableRows = mutableSetOf<Int>()
        rows.forEachIndexed { rowIndex, row ->
            var previousRight: Double? = null
            var cellCount = 0
            row.mapNotNull { wordIndex -> words[wordIndex].bounds?.let { wordIndex to it } }
                .sortedBy { it.second.x }
                .forEach { (_, bounds) ->
                    val gap = previousRight?.let { bounds.x - it }
                    if (gap == null || gap >= TABLE_CELL_GAP_TOLERANCE) {
                        cellCount++
                        val column = columnRows.firstOrNull { abs(it.first - bounds.x) <= TABLE_COLUMN_TOLERANCE }
                        if (column == null) columnRows.add(bounds.x to mutableSetOf(rowIndex)) else column.second.add(rowIndex)
                    }
                    previousRight = maxOf(previousRight ?: bounds.x, bounds.x + bounds.width)
                }
            if (cellCount >= MIN_TABLE_COLUMNS) tableRows.add(rowIndex)
        }
        val repeatedColumns = columnRows.count { (_, rowIndices) -> rowIndices.size >= MIN_TABLE_ROWS }
        if (repeatedColumns < MIN_TABLE_COLUMNS) return emptySet()
        return rows.mapIndexedNotNull { rowIndex, row -> row.takeIf { rowIndex in tableRows } }
            .flatten()
            .toSet()
    }

    private fun findPricingTableWordIndices(words: List<PositionedWord>): Set<Int> {
        val normalizedWords = words.map { word -> word.text.lowercase().filter(Char::isLetterOrDigit) }
        val hasPricingColumns = ("sku" in normalizedWords || "skucode" in normalizedWords) &&
            "service" in normalizedWords && "component" in normalizedWords &&
            "unit" in normalizedWords && "rate" in normalizedWords &&
            "monthly" in normalizedWords && "total" in normalizedWords
        if (!hasPricingColumns) return emptySet()

        val headerIndex = normalizedWords.indexOfFirst { it == "sku" || it == "skucode" }
        val tableEndIndex = (headerIndex + 1 until normalizedWords.size)
            .firstOrNull { normalizedWords[it] == "fee" } ?: normalizedWords.lastIndex
        val tableBounds = words.subList(headerIndex, tableEndIndex + 1).mapNotNull { it.bounds }
        if (tableBounds.isEmpty()) return emptySet()
        val top = tableBounds.minOf { it.y }
        val bottom = tableBounds.maxOf { it.y + it.height }
        return words.mapIndexedNotNull { index, word ->
            val bounds = word.bounds ?: return@mapIndexedNotNull null
            index.takeIf {
                bounds.y + bounds.height >= top - TABLE_ROW_TOLERANCE && bounds.y <= bottom + TABLE_ROW_TOLERANCE
            }
        }.toSet()
    }

    private fun summarizeWordChanges(
        before: List<PositionedWord>,
        after: List<PositionedWord>,
        changed: ChangedWordIndices,
        beforeImage: BufferedImage?,
        afterImage: BufferedImage?,
    ): List<PdfChangeTextHighlights> {
        val beforeRuns = changed.before.toIndexRuns()
        val afterRuns = changed.after.toIndexRuns()
        return (0 until maxOf(beforeRuns.size, afterRuns.size)).mapNotNull { runIndex ->
            val beforeRun = beforeRuns.getOrNull(runIndex).orEmpty()
            val afterRun = afterRuns.getOrNull(runIndex).orEmpty()
            val oldText = beforeRun.joinToString(" ") { before[it].text }.trim()
            val newText = afterRun.joinToString(" ") { after[it].text }.trim()
            if (oldText.isEmpty() && newText.isEmpty()) return@mapNotNull null

            val changedIndex = beforeRun.firstOrNull() ?: afterRun.firstOrNull()
            val context = changedIndex?.let { index ->
                val words = if (beforeRun.isNotEmpty()) before else after
                lineText(words, index)
            }.orEmpty()
            val normalizedContext = context.lowercase()
            val summary = when {
                oldText.isEmpty() -> "Added: $newText"
                newText.isEmpty() -> "Removed: $oldText"
                normalizedContext.contains("version") -> "Version: $oldText → $newText"
                normalizedContext.contains("page") && normalizedContext.contains(" of ") ->
                    "Page count footer: $oldText → $newText"
                normalizedContext.contains("uptime") || normalizedContext.contains("availability") ->
                    "Uptime $oldText → $newText"
                normalizedContext.contains("maintenance") &&
                    (normalizedContext.contains("notice") || normalizedContext.contains("hour")) ->
                    "Maintenance notice ${formatHours(oldText, normalizedContext)} → ${formatHours(newText, normalizedContext)}"
                else -> "$oldText → $newText"
            }
            PdfChangeTextHighlights(
                change = summary,
                before = beforeRun.mapNotNull { before[it].bounds?.toHighlight(beforeImage) },
                after = afterRun.mapNotNull { after[it].bounds?.toHighlight(afterImage) },
            )
        }
    }

    private fun lineText(words: List<PositionedWord>, index: Int): String {
        val targetBounds = words.getOrNull(index)?.bounds ?: return ""
        return words.mapIndexedNotNull { wordIndex, word ->
            val bounds = word.bounds ?: return@mapIndexedNotNull null
            if (abs(bounds.y - targetBounds.y) <= TABLE_ROW_TOLERANCE) wordIndex to word else null
        }.sortedBy { it.second.bounds?.x ?: Double.MAX_VALUE }
            .joinToString(" ") { it.second.text }
    }

    private fun formatHours(value: String, context: String): String {
        val normalized = value.replace(Regex("\\s+hours?\\b", RegexOption.IGNORE_CASE), "h")
        return if (normalized.matches(Regex("\\d+(?:\\.\\d+)?")) && context.contains("hour")) {
            "${normalized}h"
        } else {
            normalized
        }
    }

    private fun List<Int>.toIndexRuns(): List<List<Int>> = fold(mutableListOf<MutableList<Int>>()) { runs, index ->
        if (runs.isEmpty() || index != runs.last().last() + 1) runs.add(mutableListOf(index))
        else runs.last().add(index)
        runs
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

    private fun validateComparisonSize(before: PDDocument, after: PDDocument, alignment: List<AlignedPages>) {
        var totalPixels = 0L
        for (pair in alignment) {
            val beforeSize = pair.beforeIndex?.let { pageSize(before, it) }
            val afterSize = pair.afterIndex?.let { pageSize(after, it) }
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
            append(",\"changes\":${page.changes.toJsonStringArray()}")
            append(",\"beforePageNumber\":${page.beforePageNumber.toJsonValue()},\"afterPageNumber\":${page.afterPageNumber.toJsonValue()}")
            append(",\"visualChanged\":${page.visualChanged},\"beforeWidth\":${page.beforeWidth.toJsonValue()}")
            append(",\"beforeHeight\":${page.beforeHeight.toJsonValue()},\"afterWidth\":${page.afterWidth.toJsonValue()}")
            append(",\"afterHeight\":${page.afterHeight.toJsonValue()},\"changedPixels\":${page.changedPixels}")
            append(",\"beforePngBase64\":${page.beforePngBase64.toJsonValue()}")
            append(",\"afterPngBase64\":${page.afterPngBase64.toJsonValue()}")
            append(",\"beforeTextHighlights\":${page.beforeTextHighlights.toJsonValue()}")
            append(",\"afterTextHighlights\":${page.afterTextHighlights.toJsonValue()}")
            append(",\"changeHighlights\":${page.changeHighlights.toChangeHighlightJsonValue()}")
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
    val changes: List<String>,
    val visualChanged: Boolean,
    val beforeWidth: Int?,
    val beforeHeight: Int?,
    val afterWidth: Int?,
    val afterHeight: Int?,
    val beforePngBase64: String?,
    val afterPngBase64: String?,
    val beforeTextHighlights: List<PdfTextHighlight>,
    val afterTextHighlights: List<PdfTextHighlight>,
    val changeHighlights: List<PdfChangeTextHighlights>,
    val changedPixels: Long,
    val totalPixels: Long,
    val differencePercent: Double,
    val differencePngBase64: String?,
    val beforePageNumber: Int? = null,
    val afterPageNumber: Int? = null,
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
    val pngBase64: String?,
)

internal data class PdfTextHighlight(val x: Double, val y: Double, val width: Double, val height: Double)

internal data class PdfChangeTextHighlights(
    val change: String,
    val before: List<PdfTextHighlight>,
    val after: List<PdfTextHighlight>,
)

private data class TextHighlights(
    val before: List<PdfTextHighlight>,
    val after: List<PdfTextHighlight>,
)

private data class TextComparison(
    val changes: List<String>,
    val highlights: TextHighlights,
    val changeHighlights: List<PdfChangeTextHighlights>,
)

private data class ChangedWordIndices(val before: List<Int>, val after: List<Int>)

private data class ExtractedPageText(val text: String, val words: List<PositionedWord>)

private data class AlignedPages(val beforeIndex: Int?, val afterIndex: Int?)

private data class PositionedWord(val text: String, val bounds: PdfTextBounds?)

private data class PdfTextBounds(val x: Double, val y: Double, val width: Double, val height: Double)

private const val MIN_TABLE_WORDS = 6
private const val MIN_TABLE_ROWS = 3
private const val MIN_TABLE_COLUMNS = 2
private const val TABLE_ROW_TOLERANCE = 4.0
private const val TABLE_COLUMN_TOLERANCE = 18.0
private const val TABLE_CELL_GAP_TOLERANCE = 16.0
private const val MIN_TABLE_CHANGE_RATIO = 0.75
private const val MIN_TABLE_MOVE_OVERLAP = 0.55
private const val MIN_PAGE_MATCH_SIMILARITY = 0.35
private const val PAGE_HEADER_WEIGHT = 0.6
private const val PAGE_HEADER_LINE_TOLERANCE = 12.0
private const val PAGE_GAP_SCORE = -0.2
private const val ALIGN_MATCH: Byte = 1
private const val ALIGN_BEFORE_GAP: Byte = 2
private const val ALIGN_AFTER_GAP: Byte = 3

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

private fun List<PdfChangeTextHighlights>.toChangeHighlightJsonValue(): String = joinToString(prefix = "[", postfix = "]") { highlight ->
    "{\"change\":${highlight.change.toJsonString()},\"before\":${highlight.before.toJsonValue()},\"after\":${highlight.after.toJsonValue()}}"
}

private fun List<String>.toJsonStringArray(): String = joinToString(prefix = "[", postfix = "]") { it.toJsonString() }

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