package gy.roach.pdfcompare

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.xhr.FormData
import org.w3c.xhr.XMLHttpRequest
import kotlin.JsFun
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.ExperimentalWasmJsInterop

internal class BrowserPdfComparisonRepository : PdfComparisonRepository {

    @OptIn(ExperimentalWasmJsInterop::class)
    override suspend fun compare(
        before: PdfUpload,
        after: PdfUpload,
        serverUrl: String,
        onProgress: (PdfComparisonProgress) -> Unit,
    ): PdfComparison =
        suspendCancellableCoroutine { continuation ->
            val request = XMLHttpRequest()
            val formData = FormData()
            formData.append("before", before.file, before.name)
            formData.append("after", after.file, after.name)

            request.open("POST", serverUrl)
            request.upload.onprogress = { event ->
                if (continuation.isActive && event.lengthComputable) {
                    onProgress(
                        PdfComparisonProgress(
                            event.loaded.toString().toDouble().toLong(),
                            event.total.toString().toDouble().toLong(),
                        ),
                    )
                }
            }
            request.upload.onload = {
                if (continuation.isActive) onProgress(PdfComparisonProgress(serverProcessing = true))
            }
            request.onload = {
                if (continuation.isActive) {
                    val status = request.status.toInt()
                    if (status in 200..299) {
                        try {
                            continuation.resume(parsePdfComparisonResponse(request.responseText))
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            continuation.resumeWithException(
                                ComparisonRequestException("The server returned an invalid comparison response"),
                            )
                        }
                    } else {
                        val detail = serverErrorMessage(request.responseText)
                        continuation.resumeWithException(
                            ComparisonRequestException(detail ?: "Comparison failed with HTTP $status"),
                        )
                    }
                }
            }
            request.onerror = {
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        ComparisonRequestException(
                            "Could not reach the comparison server. Check the URL and server CORS configuration.",
                        ),
                    )
                }
            }
            request.onabort = {
                if (continuation.isActive) {
                    continuation.resumeWithException(ComparisonRequestException("The comparison request was aborted"))
                }
            }
            continuation.invokeOnCancellation { request.abort() }
            if (continuation.isActive) request.send(formData)
        }

    override suspend fun renderPage(
        before: PdfUpload,
        after: PdfUpload,
        pageNumber: Int,
        serverUrl: String,
    ): PdfHighResolutionPage = suspendCancellableCoroutine { continuation ->
        val request = XMLHttpRequest()
        val formData = FormData()
        formData.append("before", before.file, before.name)
        formData.append("after", after.file, after.name)
        formData.append("pageNumber", pageNumber.toString())

        request.open("POST", highResolutionPageUrl(serverUrl))
        request.onload = {
            if (continuation.isActive) {
                val status = request.status.toInt()
                if (status in 200..299) {
                    try {
                        continuation.resume(parseHighResolutionPageResponse(request.responseText))
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (_: Exception) {
                        continuation.resumeWithException(
                            ComparisonRequestException("The server returned an invalid page render response"),
                        )
                    }
                } else {
                    val detail = serverErrorMessage(request.responseText)
                    continuation.resumeWithException(
                        ComparisonRequestException(detail ?: "Page render failed with HTTP $status"),
                    )
                }
            }
        }
        request.onerror = {
            if (continuation.isActive) {
                continuation.resumeWithException(
                    ComparisonRequestException(
                        "Could not reach the comparison server. Check the URL and server CORS configuration.",
                    ),
                )
            }
        }
        request.onabort = {
            if (continuation.isActive) {
                continuation.resumeWithException(ComparisonRequestException("The page render request was aborted"))
            }
        }
        continuation.invokeOnCancellation { request.abort() }
        if (continuation.isActive) request.send(formData)
    }
}

private fun highResolutionPageUrl(serverUrl: String): String {
    val url = serverUrl.trimEnd('/')
    val serverPath = if (url.endsWith("/compare")) url.removeSuffix("/compare") else url
    return "$serverPath/render-page"
}

internal class ComparisonRequestException(message: String) : Exception(message)

private fun serverErrorMessage(responseBody: String): String? = try {
    val error = Json.parseToJsonElement(responseBody).jsonObject["error"]
    if (error == null || error is JsonNull) null else error.jsonPrimitive.content
} catch (_: SerializationException) {
    null
} catch (_: IllegalStateException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

internal fun openDifferenceImage(base64: String) {
    openDiffImageInNewTab(base64)
}

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun(
    """(base64) => {
        const bytes = Uint8Array.from(atob(base64), character => character.charCodeAt(0));
        const imageUrl = URL.createObjectURL(new Blob([bytes], { type: 'image/png' }));
        window.open(imageUrl, '_blank', 'noopener,noreferrer');
        setTimeout(() => URL.revokeObjectURL(imageUrl), 120000);
    }""",
)
private external fun openDiffImageInNewTab(base64: String)