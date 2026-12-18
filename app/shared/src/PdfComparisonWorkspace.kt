package gy.roach.pdfcompare

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLElement
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.ExperimentalWasmJsInterop

private val WorkspaceBackground = Color(0xFFF8FAFC)
private val ViewerCanvas = Color(0xFFF3F4F6)
private val WorkspacePanel = Color(0xFFFFFFFF)
private val WorkspaceBorder = Color(0xFFE2E8F0)
private val WorkspacePrimary = Color(0xFF3B5BDB)
private val WorkspaceText = Color(0xFF111827)
private val WorkspaceMuted = Color(0xFF64748B)
private val WorkspaceGreen = Color(0xFF16A34A)
private val WorkspaceRed = Color(0xFFDC2626)
private const val PDF_JS_RENDER_ZOOM_HEADROOM = 3f

private enum class ComparisonViewMode(val label: String) {
    SIDE_BY_SIDE("Side by side"),
    OVERLAY("Overlay"),
    TEXT_DIFF("Text diff"),
    PDF_JS("PDF.js"),
}

private enum class PageFitMode(val label: String) {
    WIDTH("Fit width"),
    PAGE("Fit page"),
}

private fun filePaneLabel(label: String, fileName: String?, pageNumber: Int?): String =
    "$label · ${fileName ?: "$label PDF"}${pageNumber?.let { " · PDF page $it" }.orEmpty()}"

@Composable
internal fun PdfComparisonWorkspace(state: PdfComparisonUiState, viewModel: PdfComparisonViewModel) {
    var isEditingFiles by remember { mutableStateOf(false) }
    var showAdvancedSettings by remember { mutableStateOf(false) }

    LaunchedEffect(state.result) {
        if (state.result != null) isEditingFiles = false
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = WorkspacePrimary,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE8EDFF),
            onPrimaryContainer = Color(0xFF1E3A8A),
            secondary = Color(0xFF4F46E5),
            onSecondary = Color.White,
            tertiary = WorkspaceGreen,
            onTertiary = Color.White,
            error = WorkspaceRed,
            onError = Color.White,
            background = WorkspaceBackground,
            onBackground = WorkspaceText,
            surface = WorkspacePanel,
            onSurface = WorkspaceText,
            surfaceVariant = Color(0xFFF1F5F9),
            onSurfaceVariant = WorkspaceMuted,
            outline = WorkspaceBorder,
            outlineVariant = WorkspaceBorder,
        ),
    ) {
        Scaffold(
            containerColor = WorkspaceBackground,
            topBar = { WorkspaceTopBar() },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                val result = state.result
                if (result != null && !isEditingFiles) {
                    FileStatusBar(
                        beforeName = state.before?.name ?: "Before PDF",
                        afterName = state.after?.name ?: "After PDF",
                        onChangeFiles = { isEditingFiles = true },
                        onOpenSettings = { showAdvancedSettings = true },
                    )
                    ComparisonResults(
                        result = result,
                        beforeUpload = state.before,
                        afterUpload = state.after,
                        highResolutionPages = state.highResolutionPages,
                        loadingHighResolutionPage = state.loadingHighResolutionPage,
                        highResolutionErrorPage = state.highResolutionErrorPage,
                        highResolutionErrorMessage = state.highResolutionErrorMessage,
                        onRequestHighResolutionPage = viewModel::loadHighResolutionPage,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    SetupWorkspace(
                        state = state,
                        onSelectBefore = viewModel::selectBefore,
                        onSelectAfter = viewModel::selectAfter,
                        onCompare = viewModel::compare,
                        onOpenSettings = { showAdvancedSettings = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (showAdvancedSettings) {
            AlertDialog(
                onDismissRequest = { showAdvancedSettings = false },
                title = { Text("Advanced settings") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Choose the server that processes both PDFs.")
                        OutlinedTextField(
                            value = state.serverUrl,
                            onValueChange = viewModel::updateServerUrl,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Comparison server URL") },
                            singleLine = true,
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { showAdvancedSettings = false },
                        modifier = Modifier.handCursor(),
                    ) {
                        Text("Done")
                    }
                },
            )
        }
    }
}

@Composable
private fun WorkspaceTopBar() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .drawBehind {
                drawLine(
                    color = WorkspaceBorder,
                    start = Offset(0f, size.height - 1.dp.toPx()),
                    end = Offset(size.width, size.height - 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            },
        color = WorkspacePanel,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = WorkspacePrimary,
                modifier = Modifier.size(30.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("PDF", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
            Text("Compare", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Document review", style = MaterialTheme.typography.bodySmall, color = WorkspaceMuted)
        }
    }
}

@Composable
private fun SetupWorkspace(
    state: PdfComparisonUiState,
    onSelectBefore: (PdfUpload) -> Unit,
    onSelectAfter: (PdfUpload) -> Unit,
    onCompare: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(WorkspaceBackground),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 920.dp)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Choose documents", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Add the original and revised PDFs to compare text and page appearance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = WorkspaceMuted,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PdfDropZone(
                    label = "Before PDF",
                    upload = state.before,
                    enabled = !state.isComparing,
                    onSelected = onSelectBefore,
                    modifier = Modifier.weight(1f),
                )
                PdfDropZone(
                    label = "After PDF",
                    upload = state.after,
                    enabled = !state.isComparing,
                    onSelected = onSelectAfter,
                    modifier = Modifier.weight(1f),
                )
            }

            val selectedCount = listOfNotNull(state.before, state.after).size
            val (selectionHeading, selectionMessage) = when (selectedCount) {
                0 -> "No PDFs selected" to "Choose a Before and an After PDF to begin comparing."
                1 -> "One PDF selected" to "Choose the missing PDF to enable comparison."
                else -> "Both PDFs are ready" to "Start the comparison whenever you’re ready."
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(selectionHeading, style = MaterialTheme.typography.titleSmall)
                    Text(selectionMessage, style = MaterialTheme.typography.bodySmall, color = WorkspaceMuted)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onCompare,
                    enabled = state.before != null && state.after != null &&
                        state.serverUrl.isNotBlank() && !state.isComparing,
                    modifier = Modifier.handCursor().heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WorkspacePrimary),
                ) {
                    Text(if (state.isComparing) "Comparing PDFs…" else "Compare PDFs")
                }
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .handCursor(),
                ) {
                    Text("⚙  Advanced settings")
                }
            }

            state.comparisonProgress?.let { progress ->
                val percentage = progress.percent
                Column(
                    modifier = Modifier
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val message = when {
                        progress.serverProcessing -> "Upload complete · comparing PDFs on the server…"
                        progress.percent != null -> "Uploading both PDFs · ${progress.percent}%"
                        else -> "Preparing PDFs for upload…"
                    }
                    Text(
                        message,
                        modifier = Modifier.semantics { contentDescription = message },
                        style = MaterialTheme.typography.bodyMedium,
                        color = WorkspaceMuted,
                    )
                    if (percentage == null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = WorkspacePrimary)
                    } else {
                        LinearProgressIndicator(
                            progress = { percentage / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = WorkspacePrimary,
                        )
                    }
                    Text(
                        "Large PDFs can take a few minutes to upload and compare. Keep this page open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WorkspaceMuted,
                    )
                }
            }

            state.errorMessage?.let { message ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFFFEF2F2),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = message,
                        modifier = Modifier.padding(12.dp),
                        color = Color(0xFF991B1B),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalWasmJsInterop::class)
private fun PdfDropZone(
    label: String,
    upload: PdfUpload?,
    enabled: Boolean,
    onSelected: (PdfUpload) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnSelected by rememberUpdatedState(onSelected)
    val density = LocalDensity.current.density
    val input = remember(label) {
        (document.createElement("input") as HTMLInputElement).apply {
            type = "file"
            accept = "application/pdf,.pdf"
            style.position = "fixed"
            style.display = "block"
            style.opacity = "0"
            style.zIndex = "20"
            style.padding = "0"
            style.border = "0"
            style.background = "transparent"
            style.cursor = "pointer"
            tabIndex = -1
            setAttribute("aria-label", "Upload $label PDF")
            document.body?.appendChild(this)
        }
    }
    SideEffect {
        input.style.setProperty("pointer-events", if (enabled) "auto" else "none")
    }

    DisposableEffect(input) {
        input.onchange = {
            input.files?.item(0)?.let { file -> currentOnSelected(PdfUpload(file.name, file)) }
            input.value = ""
        }
        onDispose {
            input.onchange = null
            input.remove()
        }
    }

    val shape = RoundedCornerShape(12.dp)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = WorkspaceText)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(184.dp)
                .clip(shape)
                .background(Color(0xFFFBFCFE))
                .drawBehind {
                    drawRoundRect(
                        color = if (enabled) Color(0xFF94A3B8) else WorkspaceBorder,
                        cornerRadius = CornerRadius(12.dp.toPx()),
                        style = Stroke(
                            width = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 6.dp.toPx())),
                        ),
                    )
                }
                .then(
                    if (enabled) {
                        Modifier
                            .clickable { input.click() }
                            .handCursor()
                    } else {
                        Modifier
                    },
                )
                .onGloballyPositioned { coordinates ->
                    val bounds = coordinates.boundsInWindow()
                    input.style.left = "${bounds.left / density}px"
                    input.style.top = "${bounds.top / density}px"
                    input.style.width = "${bounds.width / density}px"
                    input.style.height = "${bounds.height / density}px"
                }
                .semantics { contentDescription = "Choose $label. Drop a PDF here or browse files." },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("▤", style = MaterialTheme.typography.headlineMedium, color = WorkspacePrimary)
                Text(
                    text = upload?.name ?: "Drop a PDF here or browse files",
                    style = MaterialTheme.typography.titleSmall,
                    color = WorkspaceText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (upload == null) "PDF document" else "Selected PDF",
                    style = MaterialTheme.typography.bodySmall,
                    color = WorkspaceMuted,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White,
                    border = androidx.compose.foundation.BorderStroke(1.dp, WorkspaceBorder),
                ) {
                    Text(
                        text = upload?.let { formatFileSize(it.file.size.toDouble()) } ?: "PDF",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = WorkspaceMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun FileStatusBar(
    beforeName: String,
    afterName: String,
    onChangeFiles: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(WorkspacePanel)
            .drawBehind {
                drawLine(
                    color = WorkspaceBorder,
                    start = Offset(0f, size.height - 1.dp.toPx()),
                    end = Offset(size.width, size.height - 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FileNameStatus(label = "Before", name = beforeName, modifier = Modifier.weight(1f))
        FileNameStatus(label = "After", name = afterName, modifier = Modifier.weight(1f))
        WorkspaceTooltip("Choose different PDFs") {
            OutlinedButton(onClick = onChangeFiles, modifier = Modifier.handCursor()) {
                Text("Change files", maxLines = 1)
            }
        }
        WorkspaceTooltip("Comparison settings") {
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .semantics { contentDescription = "Comparison settings" }
                    .handCursor(),
            ) {
                Text("⚙", color = WorkspaceMuted)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceTooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content,
    )
}

@Composable
private fun FileNameStatus(label: String, name: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = WorkspaceMuted)
        WorkspaceTooltip(name, Modifier.fillMaxWidth()) {
            Text(
                name,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = name },
                style = MaterialTheme.typography.labelMedium,
                color = WorkspaceText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComparisonResults(
    result: PdfComparison,
    beforeUpload: PdfUpload?,
    afterUpload: PdfUpload?,
    highResolutionPages: Map<Int, PdfHighResolutionPage>,
    loadingHighResolutionPage: Int?,
    highResolutionErrorPage: Int?,
    highResolutionErrorMessage: String?,
    onRequestHighResolutionPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (result.pages.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No page results were returned.", color = WorkspaceMuted)
        }
        return
    }

    var selectedPageIndex by remember(result) { mutableIntStateOf(0) }
    var selectedChangeKey by remember(result) { mutableStateOf<String?>(null) }
    var changeFilter by remember(result) { mutableStateOf(PdfChangeFilter.ALL) }
    var ignoreFormatting by remember(result) { mutableStateOf(false) }
    var zoom by remember(result) { mutableFloatStateOf(1f) }
    var pan by remember(result) { mutableStateOf(Offset.Zero) }
    var viewMode by remember(result) { mutableStateOf(ComparisonViewMode.SIDE_BY_SIDE) }
    var fitMode by remember(result) { mutableStateOf(PageFitMode.PAGE) }
    var sidebarExpanded by remember(result) { mutableStateOf(true) }
    var overlayOpacity by remember(result) { mutableFloatStateOf(0.5f) }
    val changeItems = getPdfChangeItems(result.pages, changeFilter, ignoreFormatting)
    val selectedChangeIndex = changeItems.indexOfFirst { it.key == selectedChangeKey }
    val selectedChange = changeItems.getOrNull(selectedChangeIndex)
    val page = result.pages[selectedPageIndex.coerceIn(result.pages.indices)]
    val focusedChange = selectedChange?.takeIf { it.pageIndex == selectedPageIndex }
    val focusedHighlights = focusedChange?.let { item ->
        page.changeHighlights.getOrNull(item.changeIndex)
    }
    val reviewPage = if (focusedChange != null) {
        page.copy(
            beforeTextHighlights = if (focusedChange.visual) emptyList() else focusedHighlights?.before ?: page.beforeTextHighlights,
            afterTextHighlights = if (focusedChange.visual) emptyList() else focusedHighlights?.after ?: page.afterTextHighlights,
        )
    } else {
        page
    }
    val highResolutionPage = highResolutionPages[page.pageNumber]
    val pageRenderError = highResolutionErrorMessage.takeIf { highResolutionErrorPage == page.pageNumber }
    val previewStatus = when {
        viewMode == ComparisonViewMode.PDF_JS || viewMode == ComparisonViewMode.TEXT_DIFF -> null
        loadingHighResolutionPage == page.pageNumber -> "Loading sharper preview…"
        highResolutionPage != null -> "Sharper preview · ${highResolutionPage.dpi.toInt()} DPI"
        pageRenderError != null -> "Sharper preview unavailable; standard preview shown"
        else -> null
    }
    val textDiffCount = result.pages.count { it.textChanged }
    val visualDiffCount = result.pages.count { it.visualChanged }

    fun selectChange(item: PdfChangeItem) {
        selectedPageIndex = item.pageIndex
        selectedChangeKey = item.key
        val targetPage = result.pages[item.pageIndex]
        val target = targetPage.changeHighlights.getOrNull(item.changeIndex)
        val regions = (target?.before.orEmpty() + target?.after.orEmpty())
        zoom = maxOf(zoom, 1.5f)
        pan = if (regions.isEmpty()) {
            Offset.Zero
        } else {
            val centerX = regions.map { it.x + it.width / 2 }.average().toFloat()
            val centerY = regions.map { it.y + it.height / 2 }.average().toFloat()
            boundedPan(Offset((0.5f - centerX) * zoom, (0.5f - centerY) * zoom), zoom)
        }
    }

    fun navigateChange(direction: Int) {
        if (changeItems.isEmpty()) return
        val nextIndex = if (selectedChangeIndex < 0) {
            if (direction > 0) 0 else changeItems.lastIndex
        } else {
            selectedChangeIndex + direction
        }
        changeItems.getOrNull(nextIndex)?.let(::selectChange)
    }

    LaunchedEffect(result, page.pageNumber, viewMode) {
        if (viewMode != ComparisonViewMode.PDF_JS) onRequestHighResolutionPage(page.pageNumber)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(WorkspaceBackground),
    ) {
        val compact = maxWidth < 650.dp
        val showSidebar = sidebarExpanded && !compact
        val sidebarWidth = when {
            compact -> 0.dp
            showSidebar -> 300.dp
            else -> 48.dp
        }
        Row(modifier = Modifier.fillMaxSize()) {
            ComparisonSidebar(
                result = result,
                selectedPageIndex = selectedPageIndex,
                selectedChangeKey = selectedChangeKey,
                changeItems = changeItems,
                changeFilter = changeFilter,
                ignoreFormatting = ignoreFormatting,
                textDiffCount = textDiffCount,
                visualDiffCount = visualDiffCount,
                expanded = showSidebar,
                width = sidebarWidth,
                onToggle = { sidebarExpanded = !sidebarExpanded },
                onSelectPage = { index ->
                    selectedPageIndex = index
                    selectedChangeKey = null
                    zoom = 1f
                    pan = Offset.Zero
                },
                onSelectChange = ::selectChange,
                onFilterChange = { changeFilter = it; selectedChangeKey = null },
                onIgnoreFormattingChange = { ignoreFormatting = it; selectedChangeKey = null },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                if (compact) {
                    PageThumbnailRail(
                        pages = result.pages,
                        selectedPageIndex = selectedPageIndex,
                        compact = true,
                        onSelectPage = { index ->
                            selectedPageIndex = index
                            selectedChangeKey = null
                            zoom = 1f
                            pan = Offset.Zero
                        },
                    )
                }
                ViewerToolbar(
                    selectedPage = selectedPageIndex,
                    pageCount = result.pages.size,
                    selectedChangeIndex = selectedChangeIndex,
                    changeCount = changeItems.size,
                    viewMode = viewMode,
                    zoom = zoom,
                    fitMode = fitMode,
                    previewStatus = previewStatus,
                    hasDifferenceImage = page.visualChanged && page.differencePngBase64 != null,
                    onOpenDifferenceImage = { page.differencePngBase64?.let(::openWorkspaceDifferenceImage) },
                    onPrevious = {
                        selectedPageIndex--
                        selectedChangeKey = null
                        pan = Offset.Zero
                    },
                    onNext = {
                        selectedPageIndex++
                        selectedChangeKey = null
                        pan = Offset.Zero
                    },
                    onPreviousChange = { navigateChange(-1) },
                    onNextChange = { navigateChange(1) },
                    onModeChange = {
                        viewMode = it
                        pan = Offset.Zero
                    },
                    onZoomChange = {
                        zoom = it.coerceIn(0.5f, 3f)
                        if (zoom <= 1f) pan = Offset.Zero
                    },
                    onFitChange = {
                        fitMode = it
                        zoom = 1f
                        pan = Offset.Zero
                    },
                )
                PageReviewCanvas(
                    page = reviewPage,
                    focusedChange = focusedChange != null,
                    beforeUpload = beforeUpload,
                    afterUpload = afterUpload,
                    highResolutionPage = highResolutionPage,
                    viewMode = viewMode,
                    fitMode = fitMode,
                    zoom = zoom,
                    pan = pan,
                    overlayOpacity = overlayOpacity,
                    onOverlayOpacityChange = { overlayOpacity = it },
                    onPanBy = { delta -> pan = boundedPan(pan + delta, zoom) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ComparisonSidebar(
    result: PdfComparison,
    selectedPageIndex: Int,
    selectedChangeKey: String?,
    changeItems: List<PdfChangeItem>,
    changeFilter: PdfChangeFilter,
    ignoreFormatting: Boolean,
    textDiffCount: Int,
    visualDiffCount: Int,
    expanded: Boolean,
    width: Dp,
    onToggle: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onSelectChange: (PdfChangeItem) -> Unit,
    onFilterChange: (PdfChangeFilter) -> Unit,
    onIgnoreFormattingChange: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(WorkspacePanel)
            .drawBehind {
                drawLine(
                    color = WorkspaceBorder,
                    start = Offset(size.width - 1.dp.toPx(), 0f),
                    end = Offset(size.width - 1.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = if (expanded) 16.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.SpaceBetween else Arrangement.Center,
        ) {
            if (expanded) {
                Text("Overview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            IconButton(
                onClick = onToggle,
                modifier = Modifier
                    .semantics { contentDescription = if (expanded) "Collapse sidebar" else "Expand sidebar" }
                    .handCursor(),
            ) {
                Text(if (expanded) "‹" else "›", style = MaterialTheme.typography.titleLarge, color = WorkspaceMuted)
            }
        }

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Comparison summary",
                    style = MaterialTheme.typography.labelLarge,
                    color = WorkspaceText,
                    fontWeight = FontWeight.SemiBold,
                )
                MetricBadge("Pages", "${result.beforePageCount} → ${result.afterPageCount}", BadgeTone.NEUTRAL)
                MetricBadge(
                    "Pages with text changes",
                    textDiffCount.toString(),
                    if (textDiffCount == 0) BadgeTone.SUCCESS else BadgeTone.MODIFIED,
                )
                MetricBadge(
                    "Pages with visual changes",
                    visualDiffCount.toString(),
                    if (visualDiffCount == 0) BadgeTone.SUCCESS else BadgeTone.MODIFIED,
                )
                Text(
                    if (textDiffCount == 0 && visualDiffCount == 0) "✓ No differences found" else "! Differences found",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (textDiffCount == 0 && visualDiffCount == 0) Color(0xFF166534) else Color(0xFF8A4B08),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                )
            }
            Text(
                "Pages · change density",
                modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp),
                style = MaterialTheme.typography.labelLarge,
                color = WorkspaceText,
                fontWeight = FontWeight.SemiBold,
            )
            PageThumbnailRail(
                pages = result.pages,
                selectedPageIndex = selectedPageIndex,
                onSelectPage = onSelectPage,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .height(1.dp)
                    .background(WorkspaceBorder),
            )
            Text(
                "Change items (${changeItems.size})",
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = WorkspaceText,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Filtered individual summaries",
                modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = WorkspaceMuted,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            ) {
                SingleChoiceSegmentedButtonRow {
                    PdfChangeFilter.values().forEachIndexed { index, filter ->
                        SegmentedButton(
                            selected = changeFilter == filter,
                            onClick = { onFilterChange(filter) },
                            shape = SegmentedButtonDefaults.itemShape(index, PdfChangeFilter.values().size),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Text(filter.label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = ignoreFormatting,
                    onCheckedChange = onIgnoreFormattingChange,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    "Ignore formatting or whitespace",
                    modifier = Modifier.clickable { onIgnoreFormattingChange(!ignoreFormatting) },
                    style = MaterialTheme.typography.labelSmall,
                    color = WorkspaceMuted,
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(changeItems, key = { _, item -> item.key }) { _, item ->
                    ChangeNavigationRow(
                        page = result.pages[item.pageIndex],
                        item = item,
                        selected = selectedChangeKey == item.key,
                        onClick = { onSelectChange(item) },
                    )
                }
                if (changeItems.isEmpty()) {
                    item {
                        Text(
                            "No changes match this filter.",
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = WorkspaceMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageThumbnailRail(
    pages: List<PdfPageComparison>,
    selectedPageIndex: Int,
    compact: Boolean = false,
    onSelectPage: (Int) -> Unit,
) {
    Column {
        if (compact) {
            Text(
                "Pages · change density",
                modifier = Modifier.padding(start = 12.dp, top = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = WorkspaceText,
                fontWeight = FontWeight.SemiBold,
            )
        }
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp),
            contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(pages, key = { index, page -> "${page.pageNumber}:$index" }) { index, page ->
                PageThumbnail(
                    page = page,
                    selected = selectedPageIndex == index,
                    onClick = { onSelectPage(index) },
                )
            }
        }
    }
}

@Composable
private fun PageThumbnail(page: PdfPageComparison, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val thumbnail = remember(page.beforePngBase64, page.afterPngBase64) {
        (page.afterPngBase64 ?: page.beforePngBase64)?.let(::decodeWorkspacePng)
    }
    val density = getPdfChangeDensity(page)
    val changeCount = maxOf(page.changes.size, if (page.textChanged || page.visualChanged) 1 else 0)
    val densityLabel = listOf("zero", "low", "moderate", "high", "very high")[density]
    Column(
        modifier = Modifier
            .width(54.dp)
            .clip(shape)
            .background(if (selected) Color(0xFFF1F4FF) else Color.Transparent)
            .border(1.dp, if (selected) Color(0xFFCBD6FF) else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .handCursor()
            .semantics {
                contentDescription = "Page ${page.pageNumber}, $changeCount changes, $densityLabel change density"
            }
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                modifier = Modifier
                    .size(width = 40.dp, height = 58.dp)
                    .background(Color.White)
                    .border(1.dp, WorkspaceBorder, RoundedCornerShape(2.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 58.dp)
                    .background(Color(0xFFF1F5F9), RoundedCornerShape(2.dp))
                    .border(1.dp, WorkspaceBorder, RoundedCornerShape(2.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(page.pageNumber.toString(), style = MaterialTheme.typography.labelSmall, color = WorkspaceMuted)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(4) { segment ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (segment < density) pageDensityColor(segment) else Color(0xFFE2E8F0)),
                )
            }
        }
        Text(page.pageNumber.toString(), style = MaterialTheme.typography.labelSmall, color = WorkspaceMuted)
    }
}

private fun pageDensityColor(segment: Int): Color = when (segment) {
    0 -> Color(0xFFEAB308)
    1 -> Color(0xFFF97316)
    2 -> Color(0xFFEF4444)
    else -> Color(0xFFB91C1C)
}

private enum class BadgeTone { NEUTRAL, SUCCESS, MODIFIED, DELETED, INSERTED }

@Composable
private fun MetricBadge(label: String, value: String, tone: BadgeTone) {
    val (background, foreground) = when (tone) {
        BadgeTone.NEUTRAL -> Color(0xFFF1F5F9) to Color(0xFF334155)
        BadgeTone.SUCCESS -> Color(0xFFDCFCE7) to Color(0xFF166534)
        BadgeTone.MODIFIED -> Color(0xFFFEF3C7) to Color(0xFF92400E)
        BadgeTone.DELETED -> Color(0xFFFEE2E2) to Color(0xFF991B1B)
        BadgeTone.INSERTED -> Color(0xFFDCFCE7) to Color(0xFF166534)
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = background,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = foreground)
            Text(
                value,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = foreground,
            )
        }
    }
}

@Composable
private fun ChangeNavigationRow(
    page: PdfPageComparison,
    item: PdfChangeItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val thumbnail = remember(page.beforePngBase64, page.afterPngBase64) {
        (page.beforePngBase64 ?: page.afterPngBase64)?.let(::decodeWorkspacePng)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Color(0xFFE8EDFF) else Color.Transparent)
            .clickable(onClick = onClick)
            .handCursor()
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = "Page ${page.pageNumber} thumbnail",
                modifier = Modifier
                    .size(width = 38.dp, height = 50.dp)
                    .background(Color.White)
                    .border(1.dp, WorkspaceBorder, RoundedCornerShape(2.dp)),
                contentScale = ContentScale.Fit,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 38.dp, height = 50.dp)
                    .background(Color(0xFFF1F5F9), RoundedCornerShape(2.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(page.pageNumber.toString(), style = MaterialTheme.typography.labelSmall, color = WorkspaceMuted)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Page ${page.pageNumber}", style = MaterialTheme.typography.labelMedium, color = WorkspaceText)
            ChangeSummaryBadge(item.change)
        }
    }
}


@Composable
private fun ChangeSummaryBadge(change: String) {
    val presentation = classifyPdfChange(change)
    val lowPriority = change.startsWith("Page count footer:", ignoreCase = true)
    val typeColors = when (presentation.type) {
        PdfChangeType.MODIFIED -> Color(0xFFFFF3D4) to Color(0xFF8B5A00)
        PdfChangeType.ADDED -> Color(0xFFDCFCE7) to Color(0xFF166534)
        PdfChangeType.REMOVED -> Color(0xFFFEE2E2) to Color(0xFF991B1B)
        PdfChangeType.MOVED -> Color(0xFFE0E7FF) to Color(0xFF3730A3)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Surface(shape = RoundedCornerShape(50), color = typeColors.first) {
                Text(
                    presentation.type.label,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = typeColors.second,
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = when {
                    presentation.highSignificance -> Color(0xFFFFE8CC)
                    lowPriority -> MaterialTheme.colorScheme.surfaceVariant
                    else -> Color(0xFFF1F5F9)
                },
            ) {
                Text(
                    when {
                        presentation.highSignificance -> "High significance"
                        lowPriority -> "Low priority"
                        else -> "Wording"
                    },
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (presentation.highSignificance) Color(0xFF9A4F00) else WorkspaceMuted,
                )
            }
        }
        Text(
            change,
            style = MaterialTheme.typography.labelSmall,
            color = WorkspaceMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ViewerToolbar(
    selectedPage: Int,
    pageCount: Int,
    selectedChangeIndex: Int,
    changeCount: Int,
    viewMode: ComparisonViewMode,
    zoom: Float,
    fitMode: PageFitMode,
    previewStatus: String?,
    hasDifferenceImage: Boolean,
    onOpenDifferenceImage: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPreviousChange: () -> Unit,
    onNextChange: () -> Unit,
    onModeChange: (ComparisonViewMode) -> Unit,
    onZoomChange: (Float) -> Unit,
    onFitChange: (PageFitMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .background(WorkspacePanel)
            .drawBehind {
                drawLine(
                    color = WorkspaceBorder,
                    start = Offset(0f, size.height - 1.dp.toPx()),
                    end = Offset(size.width, size.height - 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToolbarIconButton("‹", "Previous page", onClick = onPrevious, enabled = selectedPage > 0)
            Surface(
                shape = RoundedCornerShape(7.dp),
                color = Color(0xFFF1F5F9),
                modifier = Modifier.semantics {
                    contentDescription = "Page ${selectedPage + 1} of $pageCount"
                },
            ) {
                Text(
                    "${selectedPage + 1} / $pageCount",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = WorkspaceText,
                )
            }
            ToolbarIconButton("›", "Next page", onClick = onNext, enabled = selectedPage < pageCount - 1)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToolbarIconButton(
                "‹",
                "Previous change (K or P)",
                onClick = onPreviousChange,
                enabled = selectedChangeIndex > 0,
            )
            Text(
                if (selectedChangeIndex >= 0) "${selectedChangeIndex + 1} / $changeCount changes" else "$changeCount changes",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = WorkspaceMuted,
            )
            ToolbarIconButton(
                "›",
                "Next change (J or N)",
                onClick = onNextChange,
                enabled = changeCount > 0 && selectedChangeIndex < changeCount - 1,
            )
        }

        SingleChoiceSegmentedButtonRow {
            ComparisonViewMode.values().forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = viewMode == mode,
                    onClick = { onModeChange(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = ComparisonViewMode.values().size),
                    modifier = Modifier.height(36.dp).handCursor(),
                ) {
                    Text(mode.label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToolbarIconButton("−", "Zoom out", onClick = { onZoomChange(zoom - 0.1f) }, enabled = zoom > 0.5f)
            Surface(shape = RoundedCornerShape(7.dp), color = Color(0xFFF1F5F9)) {
                Text(
                    "${(zoom * 100).toInt()}%",
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = WorkspaceText,
                )
            }
            ToolbarIconButton("+", "Zoom in", onClick = { onZoomChange(zoom + 0.1f) }, enabled = zoom < 3f)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FitToggleButton(PageFitMode.WIDTH, fitMode == PageFitMode.WIDTH, onFitChange)
            FitToggleButton(PageFitMode.PAGE, fitMode == PageFitMode.PAGE, onFitChange)
        }
        previewStatus?.let { status ->
            Surface(shape = RoundedCornerShape(7.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    status,
                    modifier = Modifier.widthIn(max = 220.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = WorkspaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hasDifferenceImage) {
            TextButton(onClick = onOpenDifferenceImage, modifier = Modifier.handCursor()) {
                Text("Open visual diff image ↗", maxLines = 1)
            }
        }
    }
}

@Composable
private fun ToolbarIconButton(symbol: String, description: String, onClick: () -> Unit, enabled: Boolean) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(34.dp)
            .semantics { contentDescription = description }
            .handCursor(),
    ) {
        Text(symbol, style = MaterialTheme.typography.titleMedium, color = if (enabled) WorkspaceText else WorkspaceMuted)
    }
}

@Composable
private fun FitToggleButton(mode: PageFitMode, selected: Boolean, onFitChange: (PageFitMode) -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    TextButton(
        onClick = { onFitChange(mode) },
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(if (selected) Color(0xFFE8EDFF) else Color.Transparent)
            .semantics { contentDescription = mode.label }
            .handCursor(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            if (mode == PageFitMode.WIDTH) "Fit width" else "Fit page",
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) WorkspacePrimary else WorkspaceMuted,
        )
    }
}

@Composable
private fun PageReviewCanvas(
    page: PdfPageComparison,
    focusedChange: Boolean,
    beforeUpload: PdfUpload?,
    afterUpload: PdfUpload?,
    highResolutionPage: PdfHighResolutionPage?,
    viewMode: ComparisonViewMode,
    fitMode: PageFitMode,
    zoom: Float,
    pan: Offset,
    overlayOpacity: Float,
    onOverlayOpacityChange: (Float) -> Unit,
    onPanBy: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(ViewerCanvas)
            .padding(16.dp),
    ) {
        val panelWidth = maxWidth / 2
        val targetWidthPx = with(LocalDensity.current) {
            (panelWidth * PDF_JS_RENDER_ZOOM_HEADROOM).roundToPx().coerceAtLeast(1).toDouble()
        }
        var pdfJsPreview by remember(page.pageNumber, beforeUpload, afterUpload) {
            mutableStateOf<PdfJsPagePreview?>(null)
        }
        var isPdfJsLoading by remember(page.pageNumber, beforeUpload, afterUpload) { mutableStateOf(false) }
        var pdfJsError by remember(page.pageNumber, beforeUpload, afterUpload) { mutableStateOf<String?>(null) }

        LaunchedEffect(viewMode, page.pageNumber, beforeUpload, afterUpload, targetWidthPx) {
            if (viewMode != ComparisonViewMode.PDF_JS) return@LaunchedEffect
            val beforeFile = beforeUpload?.file
            val afterFile = afterUpload?.file
            if (beforeFile == null || afterFile == null) {
                pdfJsError = "Select both PDFs to render this page with PDF.js."
                return@LaunchedEffect
            }

            isPdfJsLoading = true
            pdfJsError = null
            pdfJsPreview = null
            try {
                val (beforeImage, afterImage) = coroutineScope {
                    val before = async {
                        if (page.beforePngBase64 == null) null
                        else renderPdfJsPage(beforeFile, page.beforePageNumber ?: page.pageNumber, targetWidthPx)
                    }
                    val after = async {
                        if (page.afterPngBase64 == null) null
                        else renderPdfJsPage(afterFile, page.afterPageNumber ?: page.pageNumber, targetWidthPx)
                    }
                    before.await() to after.await()
                }
                pdfJsPreview = PdfJsPagePreview(
                    beforeImageBase64 = beforeImage,
                    afterImageBase64 = afterImage,
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                pdfJsError = exception.message ?: "Unable to render this page with PDF.js."
            } finally {
                isPdfJsLoading = false
            }
        }

        when (viewMode) {
            ComparisonViewMode.SIDE_BY_SIDE -> Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                PageImagePanel(
                    label = filePaneLabel("Before", beforeUpload?.name, page.beforePageNumber),
                    pageNumber = page.beforePageNumber,
                    fallbackPageNumber = page.pageNumber,
                    imageBase64 = highResolutionPage?.beforePngBase64 ?: page.beforePngBase64,
                    highlights = page.beforeTextHighlights,
                    highlightColor = WorkspaceRed,
                    fitMode = fitMode,
                    zoom = zoom,
                    pan = pan,
                    onPanBy = onPanBy,
                    focusedChange = focusedChange,
                    modifier = Modifier.weight(1f),
                )
                PageImagePanel(
                    label = filePaneLabel("After", afterUpload?.name, page.afterPageNumber),
                    pageNumber = page.afterPageNumber,
                    fallbackPageNumber = page.pageNumber,
                    imageBase64 = highResolutionPage?.afterPngBase64 ?: page.afterPngBase64,
                    highlights = page.afterTextHighlights,
                    highlightColor = WorkspaceGreen,
                    fitMode = fitMode,
                    zoom = zoom,
                    pan = pan,
                    onPanBy = onPanBy,
                    focusedChange = focusedChange,
                    modifier = Modifier.weight(1f),
                )
            }

            ComparisonViewMode.OVERLAY -> Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("After opacity", style = MaterialTheme.typography.labelMedium, color = WorkspaceMuted)
                    TextButton(
                        onClick = { onOverlayOpacityChange((overlayOpacity - 0.1f).coerceAtLeast(0f)) },
                        modifier = Modifier.handCursor(),
                    ) { Text("−") }
                    Text(
                        "${(overlayOpacity * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = WorkspaceText,
                    )
                    TextButton(
                        onClick = { onOverlayOpacityChange((overlayOpacity + 0.1f).coerceAtMost(1f)) },
                        modifier = Modifier.handCursor(),
                    ) { Text("+") }
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    OverlayPagePanel(
                        page = page,
                        beforeName = beforeUpload?.name,
                        afterName = afterUpload?.name,
                        highResolutionPage = highResolutionPage,
                        fitMode = fitMode,
                        zoom = zoom,
                        pan = pan,
                        afterOpacity = overlayOpacity,
                        onPanBy = onPanBy,
                        focusedChange = focusedChange,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            ComparisonViewMode.TEXT_DIFF -> TextDiffReview(
                page = page,
                beforeName = beforeUpload?.name,
                afterName = afterUpload?.name,
                modifier = Modifier.fillMaxSize(),
            )

            ComparisonViewMode.PDF_JS -> {
                when {
                    isPdfJsLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Rendering selected page with PDF.js…", color = WorkspaceMuted)
                    }

                    pdfJsError != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(pdfJsError ?: "PDF.js rendering failed.", color = WorkspaceMuted)
                    }

                    pdfJsPreview != null -> Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        PageImagePanel(
                            label = filePaneLabel("Before", beforeUpload?.name, page.beforePageNumber),
                            pageNumber = page.beforePageNumber,
                            fallbackPageNumber = page.pageNumber,
                            imageBase64 = pdfJsPreview?.beforeImageBase64,
                            highlights = page.beforeTextHighlights,
                            highlightColor = WorkspaceRed,
                            fitMode = fitMode,
                            zoom = zoom,
                            pan = pan,
                            onPanBy = onPanBy,
                            focusedChange = focusedChange,
                            modifier = Modifier.weight(1f),
                        )
                        PageImagePanel(
                            label = filePaneLabel("After", afterUpload?.name, page.afterPageNumber),
                            pageNumber = page.afterPageNumber,
                            fallbackPageNumber = page.pageNumber,
                            imageBase64 = pdfJsPreview?.afterImageBase64,
                            highlights = page.afterTextHighlights,
                            highlightColor = WorkspaceGreen,
                            fitMode = fitMode,
                            zoom = zoom,
                            pan = pan,
                            onPanBy = onPanBy,
                            focusedChange = focusedChange,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    else -> Unit
                }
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
    highlights: List<PdfTextHighlight>,
    highlightColor: Color,
    fitMode: PageFitMode,
    zoom: Float,
    pan: Offset,
    onPanBy: (Offset) -> Unit,
    focusedChange: Boolean,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(imageBase64) { imageBase64?.let(::decodeWorkspacePng) }
    if (bitmap == null) {
        Box(modifier = modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val missingPage = pageNumber == null && imageBase64 == null
                Text(
                    when {
                        !missingPage -> "Page preview unavailable"
                        label.startsWith("Before") -> "Page added"
                        else -> "Page removed"
                    },
                    color = WorkspaceMuted,
                )
                if (missingPage) Text("Not present in ${label.substringBefore(" ·")}", color = WorkspaceMuted)
            }
        }
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxHeight()) {
        val aspectRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        val fitPageWidth = minOf(maxWidth, maxHeight * aspectRatio)
        val fitPageHeight = minOf(maxHeight, maxWidth / aspectRatio)
        val panelWidth = if (fitMode == PageFitMode.WIDTH) maxWidth else fitPageWidth
        val panelHeight = if (fitMode == PageFitMode.WIDTH) maxHeight else fitPageHeight
        PageSurface(
            label = label,
            pageNumber = pageNumber ?: fallbackPageNumber,
            beforeBitmap = bitmap,
            afterBitmap = null,
            beforeHighlights = highlights,
            afterHighlights = emptyList(),
            canvasWidth = bitmap.width,
            canvasHeight = bitmap.height,
            beforeHighlightColor = highlightColor,
            afterHighlightColor = WorkspaceGreen,
            fitMode = fitMode,
            zoom = zoom,
            pan = pan,
            afterOpacity = 0f,
            onPanBy = onPanBy,
            focusedChange = focusedChange,
            modifier = Modifier
                .align(Alignment.Center)
                .width(panelWidth)
                .height(panelHeight),
        )
    }
}

@Composable
private fun OverlayPagePanel(
    page: PdfPageComparison,
    beforeName: String?,
    afterName: String?,
    highResolutionPage: PdfHighResolutionPage?,
    fitMode: PageFitMode,
    zoom: Float,
    pan: Offset,
    afterOpacity: Float,
    onPanBy: (Offset) -> Unit,
    focusedChange: Boolean,
    modifier: Modifier = Modifier,
) {
    val beforeImageBase64 = highResolutionPage?.beforePngBase64 ?: page.beforePngBase64
    val afterImageBase64 = highResolutionPage?.afterPngBase64 ?: page.afterPngBase64
    val beforeBitmap = remember(beforeImageBase64) { beforeImageBase64?.let(::decodeWorkspacePng) }
    val afterBitmap = remember(afterImageBase64) { afterImageBase64?.let(::decodeWorkspacePng) }
    val canvasWidth = maxOf(beforeBitmap?.width ?: 0, afterBitmap?.width ?: 0).coerceAtLeast(1)
    val canvasHeight = maxOf(beforeBitmap?.height ?: 0, afterBitmap?.height ?: 0).coerceAtLeast(1)
    BoxWithConstraints(modifier = modifier) {
        val aspectRatio = canvasWidth.toFloat() / canvasHeight.toFloat()
        val fitPageWidth = minOf(maxWidth, maxHeight * aspectRatio)
        val fitPageHeight = minOf(maxHeight, maxWidth / aspectRatio)
        val panelWidth = if (fitMode == PageFitMode.WIDTH) maxWidth else fitPageWidth
        val panelHeight = if (fitMode == PageFitMode.WIDTH) maxHeight else fitPageHeight
        PageSurface(
            label = "${filePaneLabel("Before", beforeName, page.beforePageNumber)} / ${filePaneLabel("After", afterName, page.afterPageNumber)}",
            pageNumber = page.afterPageNumber ?: page.beforePageNumber ?: page.pageNumber,
            beforeBitmap = beforeBitmap,
            afterBitmap = afterBitmap,
            beforeHighlights = page.beforeTextHighlights,
            afterHighlights = page.afterTextHighlights,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            beforeHighlightColor = WorkspaceRed,
            afterHighlightColor = WorkspaceGreen,
            fitMode = fitMode,
            zoom = zoom,
            pan = pan,
            afterOpacity = afterOpacity,
            onPanBy = onPanBy,
            focusedChange = focusedChange,
            modifier = Modifier
                .align(Alignment.Center)
                .width(panelWidth)
                .height(panelHeight),
        )
        val missingPageMessage = when {
            beforeBitmap == null && page.beforePageNumber == null -> "Page added · not present in Before"
            afterBitmap == null && page.afterPageNumber == null -> "Page removed · not present in After"
            else -> null
        }
        if (missingPageMessage != null) Surface(
            modifier = Modifier.align(Alignment.Center),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            shape = RoundedCornerShape(6.dp),
            shadowElevation = 2.dp,
        ) {
            Text(missingPageMessage, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = WorkspaceText)
        }
    }
}

@Composable
private fun PageSurface(
    label: String,
    pageNumber: Int,
    beforeBitmap: ImageBitmap?,
    afterBitmap: ImageBitmap?,
    beforeHighlights: List<PdfTextHighlight>,
    afterHighlights: List<PdfTextHighlight>,
    canvasWidth: Int,
    canvasHeight: Int,
    beforeHighlightColor: Color,
    afterHighlightColor: Color,
    fitMode: PageFitMode,
    zoom: Float,
    pan: Offset,
    afterOpacity: Float,
    onPanBy: (Offset) -> Unit,
    focusedChange: Boolean,
    modifier: Modifier = Modifier,
) {
    val focusPulse = if (focusedChange) {
        rememberInfiniteTransition(label = "change target pulse")
            .animateFloat(
                initialValue = 0.25f,
                targetValue = 0.9f,
                animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
                label = "change target pulse alpha",
            ).value
    } else {
        0f
    }
    val shape = RoundedCornerShape(3.dp)
    Box(
        modifier = modifier
            .shadow(2.dp, shape)
            .background(Color.White, shape)
            .border(
                if (focusedChange) 2.dp else 1.dp,
                if (focusedChange) WorkspacePrimary.copy(alpha = focusPulse) else WorkspaceBorder,
                shape,
            )
            .clip(shape)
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
            beforeBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = if (afterBitmap == null) "$label PDF page $pageNumber" else "Before PDF page $pageNumber",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = fitMode.contentScale,
                )
                TextHighlightCanvas(
                    highlights = beforeHighlights,
                    highlightColor = beforeHighlightColor,
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                    canvasWidth = canvasWidth,
                    canvasHeight = canvasHeight,
                    fitMode = fitMode,
                    focusedChange = focusedChange,
                )
            }
            afterBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap,
                    contentDescription = "After PDF page $pageNumber",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = fitMode.contentScale,
                    alpha = afterOpacity,
                )
                TextHighlightCanvas(
                    highlights = afterHighlights,
                    highlightColor = afterHighlightColor,
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                    canvasWidth = canvasWidth,
                    canvasHeight = canvasHeight,
                    opacity = afterOpacity,
                    fitMode = fitMode,
                    focusedChange = focusedChange,
                )
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
            color = Color.White.copy(alpha = 0.9f),
            shape = RoundedCornerShape(5.dp),
        ) {
            Text(
                label,
                modifier = Modifier.widthIn(max = 320.dp).padding(horizontal = 7.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                color = WorkspaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PageFitMode.contentScale: ContentScale
    get() = if (this == PageFitMode.WIDTH) ContentScale.FillWidth else ContentScale.Fit

@Composable
private fun TextDiffReview(
    page: PdfPageComparison,
    beforeName: String?,
    afterName: String?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val stacked = maxWidth < 620.dp
        val beforeLabel = filePaneLabel("Before", beforeName, page.beforePageNumber)
        val afterLabel = filePaneLabel("After", afterName, page.afterPageNumber)
        val beforeText = page.beforeText ?: if (page.changes.contains("Page added")) "Page added" else null
        val afterText = page.afterText ?: if (page.changes.contains("Page removed")) "Page removed" else null
        if (stacked) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextDiffPane(beforeLabel, beforeText, Modifier.weight(1f))
                TextDiffPane(afterLabel, afterText, Modifier.weight(1f))
            }
        } else {
            Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextDiffPane(beforeLabel, beforeText, Modifier.weight(1f))
                TextDiffPane(afterLabel, afterText, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TextDiffPane(label: String, text: String?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .shadow(2.dp, RoundedCornerShape(4.dp))
            .background(Color.White, RoundedCornerShape(4.dp))
            .border(1.dp, WorkspaceBorder, RoundedCornerShape(4.dp))
            .clip(RoundedCornerShape(4.dp)),
    ) {
        Text(
            label,
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFFF8FAFC))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge,
            color = WorkspaceText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = text ?: "Page not present",
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (text == null) WorkspaceMuted else WorkspaceText,
        )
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
    fitMode: PageFitMode,
    focusedChange: Boolean,
) {
    if (highlights.isEmpty()) return
    val focusPulse = if (focusedChange) {
        rememberInfiniteTransition(label = "text target pulse")
            .animateFloat(
                initialValue = 0.25f,
                targetValue = 0.9f,
                animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
                label = "text target pulse alpha",
            ).value
    } else {
        0f
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        val scale = if (fitMode == PageFitMode.WIDTH) {
            size.width / canvasWidth
        } else {
            minOf(size.width / canvasWidth, size.height / canvasHeight)
        }
        val displayedImageWidth = imageWidth * scale
        val displayedImageHeight = imageHeight * scale
        val imageLeft = (size.width - displayedImageWidth) / 2f
        val imageTop = (size.height - displayedImageHeight) / 2f
        highlights.forEach { highlight ->
            val topLeft = Offset(
                    x = imageLeft + highlight.x.toFloat() * displayedImageWidth,
                    y = imageTop + highlight.y.toFloat() * displayedImageHeight,
                )
            val size = Size(
                    width = highlight.width.toFloat() * displayedImageWidth,
                    height = highlight.height.toFloat() * displayedImageHeight,
                )
            drawRect(
                color = highlightColor.copy(alpha = 0.24f * opacity),
                topLeft = topLeft,
                size = size,
            )
            if (focusedChange) {
                drawRect(
                    color = WorkspacePrimary.copy(alpha = focusPulse),
                    topLeft = topLeft,
                    size = size,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
    }
}

private fun Modifier.handCursor(): Modifier = pointerHoverIcon(PointerIcon.Hand)

private fun formatFileSize(bytes: Double): String = when {
    bytes >= 1024 * 1024 -> "${(bytes / (1024 * 1024)).formatOneDecimal()} MB"
    bytes >= 1024 -> "${(bytes / 1024).formatOneDecimal()} KB"
    else -> "${bytes.toInt()} B"
}

private fun Double.formatOneDecimal(): String = ((this * 10).toInt() / 10.0).toString()

@OptIn(ExperimentalEncodingApi::class)
private fun decodeWorkspacePng(base64: String): ImageBitmap? = try {
    Base64.Default.decode(base64).decodeToImageBitmap()
} catch (_: Exception) {
    null
}

@OptIn(ExperimentalEncodingApi::class)
private fun openWorkspaceDifferenceImage(base64: String) {
    window.open("data:image/png;base64,$base64", "_blank")
}