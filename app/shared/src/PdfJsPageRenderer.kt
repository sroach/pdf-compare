package gy.roach.pdfcompare

import kotlinx.coroutines.suspendCancellableCoroutine
import org.w3c.files.File
import kotlin.JsFun
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.ExperimentalWasmJsInterop

internal data class PdfJsPagePreview(
    val beforeImageBase64: String?,
    val afterImageBase64: String?,
)

internal suspend fun renderPdfJsPage(file: File, pageNumber: Int, targetWidthPx: Double): String =
    suspendCancellableCoroutine { continuation ->
        val cancelRendering = startPdfJsRender(
            file = file,
            pageNumber = pageNumber,
            targetWidthPx = targetWidthPx,
            onSuccess = { base64 ->
                if (continuation.isActive) continuation.resume(base64)
            },
            onError = { message ->
                if (continuation.isActive) continuation.resumeWithException(PdfJsRenderException(message))
            },
        )
        continuation.invokeOnCancellation { cancelRendering() }
    }

internal class PdfJsRenderException(message: String) : Exception(message)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun(
    """(file, pageNumber, targetWidthPx, onSuccess, onError) => {
        let loadingTask;
        let renderTask;
        let cancelled = false;
        let destruction;
        const destroyLoadingTask = () => {
            if (!loadingTask) return Promise.resolve();
            if (!destruction) destruction = loadingTask.destroy().catch(() => {});
            return destruction;
        };
        const cancel = () => {
            cancelled = true;
            renderTask?.cancel();
            void destroyLoadingTask();
        };

        const render = async () => {
            let canvas;
            try {
                const pdfjs = await window.loadPdfJs();
                if (!pdfjs || typeof pdfjs.getDocument !== "function") {
                    throw new Error("PDF.js did not load. Check the browser network connection and reload.");
                }
                const data = new Uint8Array(await file.arrayBuffer());
                if (cancelled) return;

                loadingTask = pdfjs.getDocument({ data });
                const document = await loadingTask.promise;
                if (cancelled) return;
                if (pageNumber < 1 || pageNumber > document.numPages) {
                    throw new Error("Page " + pageNumber + " is not present in this PDF.");
                }

                const page = await document.getPage(pageNumber);
                const baseViewport = page.getViewport({ scale: 1 });
                const pixelBudget = 12000000;
                const requestedScale = Math.max(0.1, targetWidthPx / baseViewport.width);
                const maximumScale = Math.sqrt(pixelBudget / (baseViewport.width * baseViewport.height));
                const viewport = page.getViewport({ scale: Math.min(requestedScale, maximumScale) });

                canvas = window.document.createElement("canvas");
                canvas.width = Math.ceil(viewport.width);
                canvas.height = Math.ceil(viewport.height);
                const context = canvas.getContext("2d", { alpha: false });
                if (!context) throw new Error("Could not create a canvas for the PDF.js page.");

                renderTask = page.render({ canvasContext: context, viewport });
                await renderTask.promise;
                if (!cancelled) onSuccess(canvas.toDataURL("image/png").split(",")[1]);
            } catch (error) {
                if (!cancelled) onError(error instanceof Error ? error.message : String(error));
            } finally {
                if (canvas) {
                    canvas.width = 0;
                    canvas.height = 0;
                }
                await destroyLoadingTask();
            }
        };

        void render();
        return cancel;
    }""",
)
private external fun startPdfJsRender(
    file: File,
    pageNumber: Int,
    targetWidthPx: Double,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit,
): () -> Unit