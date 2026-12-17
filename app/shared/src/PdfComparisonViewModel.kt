package gy.roach.pdfcompare

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val DEFAULT_COMPARISON_SERVER_URL = "http://localhost:8091/compare"

internal data class PdfComparisonUiState(
    val serverUrl: String = DEFAULT_COMPARISON_SERVER_URL,
    val before: PdfUpload? = null,
    val after: PdfUpload? = null,
    val isComparing: Boolean = false,
    val errorMessage: String? = null,
    val result: PdfComparison? = null,
)

internal class PdfComparisonViewModel(private val comparePdfs: ComparePdfsUseCase) : ViewModel() {

    private val _state = MutableStateFlow(PdfComparisonUiState())
    val state: StateFlow<PdfComparisonUiState> = _state.asStateFlow()

    fun updateServerUrl(serverUrl: String) {
        _state.update { it.copy(serverUrl = serverUrl, errorMessage = null) }
    }

    fun selectBefore(file: PdfUpload) {
        _state.update { it.copy(before = file, errorMessage = null, result = null) }
    }

    fun selectAfter(file: PdfUpload) {
        _state.update { it.copy(after = file, errorMessage = null, result = null) }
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
        _state.update { it.copy(isComparing = true, errorMessage = null, result = null) }
        viewModelScope.launch {
            try {
                val result = comparePdfs(before, after, serverUrl)
                _state.update { it.copy(isComparing = false, result = result) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                _state.update {
                    it.copy(
                        isComparing = false,
                        errorMessage = exception.message ?: "Unable to compare the PDFs",
                    )
                }
            }
        }
    }
}