package gy.roach.pdfcompare

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val MAX_HIGH_RESOLUTION_CACHED_PAGES = 2

internal const val DEFAULT_COMPARISON_SERVER_URL = "/compare"

internal data class PdfComparisonUiState(
    val serverUrl: String = DEFAULT_COMPARISON_SERVER_URL,
    val before: PdfUpload? = null,
    val after: PdfUpload? = null,
    val isComparing: Boolean = false,
    val comparisonProgress: PdfComparisonProgress? = null,
    val errorMessage: String? = null,
    val result: PdfComparison? = null,
    val highResolutionPages: Map<Int, PdfHighResolutionPage> = emptyMap(),
    val loadingHighResolutionPage: Int? = null,
    val highResolutionErrorPage: Int? = null,
    val highResolutionErrorMessage: String? = null,
)

internal class PdfComparisonViewModel(
    private val comparePdfs: ComparePdfsUseCase,
    private val renderPdfPage: RenderPdfPageUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(PdfComparisonUiState())
    val state: StateFlow<PdfComparisonUiState> = _state.asStateFlow()
    private var pageRenderJob: Job? = null
    private var pageRenderRequestId = 0

    fun updateServerUrl(serverUrl: String) {
        _state.update { it.copy(serverUrl = serverUrl, errorMessage = null) }
    }

    fun selectBefore(file: PdfUpload) {
        cancelPageRender()
        _state.update {
            it.copy(
                before = file,
                comparisonProgress = null,
                errorMessage = null,
                result = null,
                highResolutionPages = emptyMap(),
                loadingHighResolutionPage = null,
                highResolutionErrorPage = null,
                highResolutionErrorMessage = null,
            )
        }
    }

    fun selectAfter(file: PdfUpload) {
        cancelPageRender()
        _state.update {
            it.copy(
                after = file,
                comparisonProgress = null,
                errorMessage = null,
                result = null,
                highResolutionPages = emptyMap(),
                loadingHighResolutionPage = null,
                highResolutionErrorPage = null,
                highResolutionErrorMessage = null,
            )
        }
    }

    fun loadHighResolutionPage(pageNumber: Int) {
        val current = _state.value
        if (pageNumber <= 0 || current.result?.pages?.none { it.pageNumber == pageNumber } != false) return
        if (pageNumber in current.highResolutionPages || current.loadingHighResolutionPage == pageNumber) return
        val before = current.before ?: return
        val after = current.after ?: return
        if (current.serverUrl.isBlank()) return

        cancelPageRender()
        val requestId = ++pageRenderRequestId
        _state.update {
            it.copy(
                loadingHighResolutionPage = pageNumber,
                highResolutionErrorPage = null,
                highResolutionErrorMessage = null,
            )
        }
        pageRenderJob = viewModelScope.launch {
            try {
                val renderedPage = renderPdfPage(before, after, pageNumber, current.serverUrl.trim())
                if (requestId == pageRenderRequestId) {
                    _state.update {
                        it.copy(
                            highResolutionPages = it.highResolutionPages.cacheMostRecent(pageNumber, renderedPage),
                            loadingHighResolutionPage = null,
                            highResolutionErrorPage = null,
                            highResolutionErrorMessage = null,
                        )
                    }
                    pageRenderJob = null
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                if (requestId == pageRenderRequestId) {
                    _state.update {
                        it.copy(
                            loadingHighResolutionPage = null,
                            highResolutionErrorPage = pageNumber,
                            highResolutionErrorMessage = exception.message ?: "Unable to render a sharper page preview",
                        )
                    }
                    pageRenderJob = null
                }
            }
        }
    }

    fun compare() {
        val current = _state.value
        val before = current.before
        val after = current.after
        if (before == null || after == null || current.isComparing) return
        if (current.serverUrl.isBlank()) {
            _state.update { it.copy(errorMessage = "Enter the comparison server URL") }
            return
        }

        val serverUrl = current.serverUrl.trim()
        cancelPageRender()
        _state.update {
            it.copy(
                isComparing = true,
                comparisonProgress = PdfComparisonProgress(),
                errorMessage = null,
                result = null,
                highResolutionPages = emptyMap(),
                loadingHighResolutionPage = null,
                highResolutionErrorPage = null,
                highResolutionErrorMessage = null,
            )
        }
        viewModelScope.launch {
            try {
                val result = comparePdfs(before, after, serverUrl) { progress ->
                    _state.update { state ->
                        if (state.isComparing) state.copy(comparisonProgress = progress) else state
                    }
                }
                _state.update { it.copy(isComparing = false, comparisonProgress = null, result = result) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _state.update {
                    it.copy(
                        isComparing = false,
                        comparisonProgress = null,
                        errorMessage = exception.message ?: "Unable to compare the PDFs",
                    )
                }
            }
        }
    }

    private fun cancelPageRender() {
        pageRenderRequestId++
        pageRenderJob?.cancel()
        pageRenderJob = null
    }
}

private fun Map<Int, PdfHighResolutionPage>.cacheMostRecent(
    pageNumber: Int,
    renderedPage: PdfHighResolutionPage,
): Map<Int, PdfHighResolutionPage> = (this + (pageNumber to renderedPage))
    .entries
    .toList()
    .takeLast(MAX_HIGH_RESOLUTION_CACHED_PAGES)
    .associate { it.key to it.value }