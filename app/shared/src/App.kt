package gy.roach.pdfcompare

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.browser.document
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.w3c.dom.HTMLInputElement
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private val pdfComparisonViewModelFactory = viewModelFactory {
    initializer {
        val repository = BrowserPdfComparisonRepository()
        PdfComparisonViewModel(
            comparePdfs = ComparePdfsUseCase(repository),
            renderPdfPage = RenderPdfPageUseCase(repository),
        )
    }
}

@Composable
@DevelopmentEntryPoint
fun App() {
    val viewModel: PdfComparisonViewModel = viewModel(factory = pdfComparisonViewModelFactory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    PdfComparisonWorkspace(state = state, viewModel = viewModel)
}

@Composable
private fun PdfFilePicker(
    label: String,
    selectedFileName: String?,
    smallSpacing: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean,
    onSelected: (PdfUpload) -> Unit,
) {
    val input = remember {
        (document.createElement("input") as HTMLInputElement).apply {
            type = "file"
            accept = "application/pdf,.pdf"
            style.display = "none"
            document.body?.appendChild(this)
        }
    }

    DisposableEffect(input) {
        input.onchange = {
            input.files?.item(0)?.let { file -> onSelected(PdfUpload(file.name, file)) }
            input.value = ""
        }
        onDispose {
            input.onchange = null
            input.remove()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(smallSpacing),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(smallSpacing),
                horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selectedFileName ?: "No file selected",
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selectedFileName == null) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                OutlinedButton(onClick = { input.click() }, enabled = enabled) {
                    Text(if (selectedFileName == null) "Choose" else "Replace")
                }
            }
        }
    }
}

@Composable
private fun ComparisonResults(
    result: PdfComparison,
    smallSpacing: Dp,
    mediumSpacing: Dp,
) {
    var selectedPageIndex by remember(result) { mutableIntStateOf(0) }
    var zoom by remember(result) { mutableFloatStateOf(1f) }
    var pan by remember(result) { mutableStateOf(Offset.Zero) }
    var overlayMode by remember(result) { mutableStateOf(false) }
    var overlayOpacity by remember(result) { mutableFloatStateOf(0.5f) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(mediumSpacing),
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(mediumSpacing),
                verticalArrangement = Arrangement.spacedBy(smallSpacing),
            ) {
                Text("Comparison summary", style = MaterialTheme.typography.titleLarge)
                Text("Pages: ${result.beforePageCount} before, ${result.afterPageCount} after")
                Text(
                    if (result.textEqual && result.visualEqual) "No differences found" else "Differences found",
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                ) {
                    ComparisonStatusCard(
                        label = "Text changes",
                        isIdentical = result.textEqual,
                        spacing = smallSpacing,
                        modifier = Modifier.weight(1f),
                    )
                    ComparisonStatusCard(
                        label = "Visual changes",
                        isIdentical = result.visualEqual,
                        spacing = smallSpacing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (result.pages.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.padding(mediumSpacing),
                    verticalArrangement = Arrangement.spacedBy(mediumSpacing),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(smallSpacing)) {
                        Text("Page review", style = MaterialTheme.typography.headlineSmall)
                        Text("Inspect page content and visual changes side by side or as an overlay.")
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                selectedPageIndex--
                                pan = Offset.Zero
                            },
                            enabled = selectedPageIndex > 0,
                        ) {
                            Text("Previous")
                        }
                        Text("Page ${selectedPageIndex + 1} of ${result.pages.size}")
                        OutlinedButton(
                            onClick = {
                                selectedPageIndex++
                                pan = Offset.Zero
                            },
                            enabled = selectedPageIndex < result.pages.lastIndex,
                        ) {
                            Text("Next")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Zoom ${(zoom * 100).toInt()}%")
                        Slider(
                            value = zoom,
                            onValueChange = {
                                zoom = it
                                if (it <= 1f) pan = Offset.Zero
                            },
                            valueRange = 0.5f..2f,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                zoom = 1f
                                pan = Offset.Zero
                            },
                        ) {
                            Text("Reset to fit")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                    ) {
                        if (overlayMode) {
                            OutlinedButton(onClick = { overlayMode = false }) {
                                Text("Side by side")
                            }
                            Button(onClick = { overlayMode = true }) {
                                Text("Overlay")
                            }
                        } else {
                            Button(onClick = { overlayMode = false }) {
                                Text("Side by side")
                            }
                            OutlinedButton(onClick = { overlayMode = true }) {
                                Text("Overlay")
                            }
                        }
                    }

                    if (overlayMode) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(smallSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("After opacity ${(overlayOpacity * 100).toInt()}%")
                            Slider(
                                value = overlayOpacity,
                                onValueChange = { overlayOpacity = it },
                                valueRange = 0f..1f,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    val page = result.pages[selectedPageIndex]
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(mediumSpacing),
                            verticalArrangement = Arrangement.spacedBy(smallSpacing),
                        ) {
                            Text("Page ${page.pageNumber}", style = MaterialTheme.typography.titleMedium)
                            page.changes.forEach { change ->
                                val presentation = classifyPdfChange(change)
                                val typeColor = when (presentation.type) {
                                    PdfChangeType.REMOVED -> MaterialTheme.colorScheme.error
                                    PdfChangeType.ADDED -> MaterialTheme.colorScheme.tertiary
                                    PdfChangeType.MOVED -> MaterialTheme.colorScheme.primary
                                    PdfChangeType.MODIFIED -> MaterialTheme.colorScheme.secondary
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(smallSpacing)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(smallSpacing)) {
                                        Text(presentation.type.label, color = typeColor)
                                        Text(
                                            if (presentation.highSignificance) "High significance" else "Wording",
                                            color = if (presentation.highSignificance) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(change, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (page.beforeTextHighlights.isNotEmpty() || page.afterTextHighlights.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(smallSpacing)) {
                                    Text("Removed text", color = MaterialTheme.colorScheme.error)
                                    Text("Added text", color = MaterialTheme.colorScheme.tertiary)
                                }
                            }
                            if (overlayMode) {
                                OverlayPageImages(
                                    page = page,
                                    zoom = zoom,
                                    afterOpacity = overlayOpacity,
                                    pan = pan,
                                    onPanBy = { delta -> pan = boundedPan(pan + delta, zoom) },
                                )
                            } else {
                                SideBySidePageImages(
                                    page = page,
                                    zoom = zoom,
                                    spacing = smallSpacing,
                                    pan = pan,
                                    onPanBy = { delta -> pan = boundedPan(pan + delta, zoom) },
                                )
                            }
                            if (page.textChanged) {
                                Text("Text changed")
                                Text("Before: ${page.beforeText ?: "Page not present"}")
                                Text("After: ${page.afterText ?: "Page not present"}")
                            } else {
                                Text("Text unchanged")
                            }
                            if (page.visualChanged) {
                                Text("Visual difference: ${page.changedPixels} pixels (${page.differencePercent}%)")
                            } else {
                                Text("Visuals unchanged")
                            }
                            if (page.visualChanged) {
                                page.differencePngBase64?.let { image ->
                                    OutlinedButton(onClick = { openDifferenceImage(image) }) {
                                        Text("Open visual diff image")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonStatusCard(
    label: String,
    isIdentical: Boolean,
    spacing: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val backgroundColor = if (isIdentical) colors.secondaryContainer else colors.tertiaryContainer
    val contentColor = if (isIdentical) colors.onSecondaryContainer else colors.onTertiaryContainer
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = backgroundColor),
    ) {
        Column(
            modifier = Modifier.padding(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = contentColor)
            Text(
                if (isIdentical) "Identical" else "Differences found",
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor,
            )
        }
    }
}

@Composable
private fun OverlayPageImages(
    page: PdfPageComparison,
    zoom: Float,
    afterOpacity: Float,
    pan: Offset,
    onPanBy: (Offset) -> Unit,
) {
    Text("Before with after overlaid at ${(afterOpacity * 100).toInt()}% opacity")
    val beforeBitmap = remember(page.beforePngBase64) { page.beforePngBase64?.let(::decodePng) }
    val afterBitmap = remember(page.afterPngBase64) { page.afterPngBase64?.let(::decodePng) }
    when {
        page.beforePngBase64 == null -> Text("Page added · not present in Before")
        beforeBitmap == null -> Text("Before page preview unavailable")
    }
    when {
        page.afterPngBase64 == null -> Text("Page removed · not present in After")
        afterBitmap == null -> Text("After page preview unavailable")
    }

    val canvasWidth = maxOf(beforeBitmap?.width ?: 0, afterBitmap?.width ?: 0).coerceAtLeast(1)
    val canvasHeight = maxOf(beforeBitmap?.height ?: 0, afterBitmap?.height ?: 0).coerceAtLeast(1)
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(canvasWidth.toFloat() / canvasHeight)
            .clipToBounds()
            .pagePanGestures(zoom, onPanBy),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = pan.x * size.width
                    translationY = pan.y * size.height
                },
        ) {
            OverlayImageLayer(
                bitmap = beforeBitmap,
                pageNumber = page.beforePageNumber ?: page.pageNumber,
                label = page.beforePageNumber?.let { "Before · PDF page $it" } ?: "Before",
                opacity = 1f,
                highlights = page.beforeTextHighlights,
                highlightColor = colors.error,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
            )
            OverlayImageLayer(
                bitmap = afterBitmap,
                pageNumber = page.afterPageNumber ?: page.pageNumber,
                label = page.afterPageNumber?.let { "After · PDF page $it" } ?: "After",
                opacity = afterOpacity,
                highlights = page.afterTextHighlights,
                highlightColor = colors.tertiary,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
            )
        }
    }
}

@Composable
private fun OverlayImageLayer(
    bitmap: ImageBitmap?,
    pageNumber: Int,
    label: String,
    opacity: Float,
    highlights: List<PdfTextHighlight>,
    highlightColor: Color,
    canvasWidth: Int,
    canvasHeight: Int,
) {
    if (bitmap == null) return
    Image(
        bitmap = bitmap,
        contentDescription = "$label PDF page $pageNumber overlay",
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Fit,
        alpha = opacity,
    )
    TextHighlightCanvas(
        highlights = highlights,
        highlightColor = highlightColor,
        opacity = opacity,
        imageWidth = bitmap.width,
        imageHeight = bitmap.height,
        canvasWidth = canvasWidth,
        canvasHeight = canvasHeight,
    )
}

@Composable
private fun SideBySidePageImages(
    page: PdfPageComparison,
    zoom: Float,
    spacing: Dp,
    pan: Offset,
    onPanBy: (Offset) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isNarrow = maxWidth < 680.dp
        val pageWidth = if (isNarrow) maxWidth else (maxWidth - spacing) / 2
        val pagePanels: @Composable () -> Unit = {
            PageImagePanel(
                label = page.beforePageNumber?.let { "Before · PDF page $it" } ?: "Before",
                pageNumber = page.beforePageNumber,
                fallbackPageNumber = page.pageNumber,
                imageBase64 = page.beforePngBase64,
                width = pageWidth,
                spacing = spacing,
                zoom = zoom,
                pan = pan,
                onPanBy = onPanBy,
                highlights = page.beforeTextHighlights,
                highlightColor = colors.error,
            )
            PageImagePanel(
                label = page.afterPageNumber?.let { "After · PDF page $it" } ?: "After",
                pageNumber = page.afterPageNumber,
                fallbackPageNumber = page.pageNumber,
                imageBase64 = page.afterPngBase64,
                width = pageWidth,
                spacing = spacing,
                zoom = zoom,
                pan = pan,
                onPanBy = onPanBy,
                highlights = page.afterTextHighlights,
                highlightColor = colors.tertiary,
            )
        }
        if (isNarrow) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                pagePanels()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                pagePanels()
            }
        }
    }
}

@Composable
private fun PageImagePanel(
    label: String,
    pageNumber: Int?,
    fallbackPageNumber: Int,
    imageBase64: String?,
    width: Dp,
    spacing: Dp,
    zoom: Float,
    pan: Offset,
    onPanBy: (Offset) -> Unit,
    highlights: List<PdfTextHighlight>,
    highlightColor: Color,
) {
    Column(
        modifier = Modifier.width(width),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        if (imageBase64 == null) {
            Text(
                when {
                    pageNumber != null -> "Page not present"
                    label.startsWith("Before") -> "Page added · not present in Before"
                    else -> "Page removed · not present in After"
                },
            )
        } else {
            val bitmap = remember(imageBase64) { decodePng(imageBase64) }
            if (bitmap == null) {
                Text("Page preview unavailable")
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(bitmap.width.toFloat() / bitmap.height)
                        .clipToBounds()
                        .pagePanGestures(zoom, onPanBy),
                ) {
                    Box(modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x * size.width
                        translationY = pan.y * size.height
                    }) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "$label PDF page ${pageNumber ?: fallbackPageNumber}",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                        TextHighlightCanvas(
                            highlights = highlights,
                            highlightColor = highlightColor,
                            imageWidth = bitmap.width,
                            imageHeight = bitmap.height,
                            canvasWidth = bitmap.width,
                            canvasHeight = bitmap.height,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.pagePanGestures(zoom: Float, onPanBy: (Offset) -> Unit): Modifier {
    val currentOnPanBy by rememberUpdatedState(onPanBy)
    return pointerInput(zoom) {
        if (zoom > 1f) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                currentOnPanBy(
                    Offset(
                        x = dragAmount.x / size.width.coerceAtLeast(1),
                        y = dragAmount.y / size.height.coerceAtLeast(1),
                    ),
                )
            }
        }
    }
}

private fun boundedPan(pan: Offset, zoom: Float): Offset {
    val maxOffset = ((zoom - 1f) / 2f).coerceAtLeast(0f)
    return Offset(
        x = pan.x.coerceIn(-maxOffset, maxOffset),
        y = pan.y.coerceIn(-maxOffset, maxOffset),
    )
}

@Composable
private fun TextHighlightCanvas(
    highlights: List<PdfTextHighlight>,
    highlightColor: Color,
    imageWidth: Int,
    imageHeight: Int,
    canvasWidth: Int,
    canvasHeight: Int,
    opacity: Float = 1f,
) {
    if (highlights.isEmpty()) return
    Canvas(modifier = Modifier.fillMaxSize()) {
        val scale = minOf(size.width / canvasWidth, size.height / canvasHeight)
        val displayedImageWidth = imageWidth * scale
        val displayedImageHeight = imageHeight * scale
        val imageLeft = (size.width - displayedImageWidth) / 2f
        val imageTop = (size.height - displayedImageHeight) / 2f
        highlights.forEach { highlight ->
            drawRect(
                color = highlightColor.copy(alpha = highlightColor.alpha * opacity),
                topLeft = Offset(
                    x = imageLeft + highlight.x.toFloat() * displayedImageWidth,
                    y = imageTop + highlight.y.toFloat() * displayedImageHeight,
                ),
                size = Size(
                    width = highlight.width.toFloat() * displayedImageWidth,
                    height = highlight.height.toFloat() * displayedImageHeight,
                ),
            )
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
private fun decodePng(base64: String) = try {
    Base64.Default.decode(base64).decodeToImageBitmap()
} catch (_: Exception) {
    null
}
