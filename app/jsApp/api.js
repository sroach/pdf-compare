export const DEFAULT_COMPARE_URL = "/compare?api-version=1";

export function createCorrelationId() {
    return globalThis.crypto.randomUUID();
}

function createRequestId() {
    return globalThis.crypto.randomUUID();
}

function traceHeaders(correlationId, requestId) {
    return {
        ...(correlationId ? { "X-Correlation-ID": correlationId } : {}),
        "X-Request-ID": requestId,
    };
}

export function getRenderPageUrl(compareUrl) {
    const trimmedUrl = compareUrl.trim();
    const suffixIndex = trimmedUrl.search(/[?#]/);
    const comparePath = (suffixIndex < 0 ? trimmedUrl : trimmedUrl.slice(0, suffixIndex)).replace(/\/+$/, "");
    const queryAndHash = suffixIndex < 0 ? "" : trimmedUrl.slice(suffixIndex);
    const renderPath = comparePath.endsWith("/compare")
        ? comparePath.slice(0, -"/compare".length)
        : comparePath;
    return `${renderPath}/render-page${queryAndHash}` || "/render-page";
}

export function parseComparisonResponse(body) {
    const result = JSON.parse(body);
    if (!result || !Array.isArray(result.pages)) {
        throw new Error("The server returned an invalid comparison response");
    }
    for (const field of ["beforePageCount", "afterPageCount", "textEqual", "visualEqual"]) {
        if (!(field in result)) {
            throw new Error("The server returned an invalid comparison response");
        }
    }
    return result;
}

export function readServerError(body) {
    try {
        const detail = JSON.parse(body)?.error;
        return typeof detail === "string" && detail.trim() ? detail : null;
    } catch {
        return null;
    }
}

async function postMultipart(url, fields, fetchImpl, headers) {
    const formData = new FormData();
    for (const [name, value] of Object.entries(fields)) {
        formData.append(name, value);
    }

    let response;
    try {
        response = await fetchImpl(url, { method: "POST", body: formData, headers });
    } catch {
        throw new Error("Could not reach the comparison server. Check the URL and server CORS configuration.");
    }

    const body = await response.text();
    if (!response.ok) {
        throw new Error(readServerError(body) || `Request failed with HTTP ${response.status}`);
    }
    return body;
}

function postMultipartWithProgress(url, fields, onProgress, requestFactory, headers) {
    const formData = new FormData();
    for (const [name, value] of Object.entries(fields)) {
        formData.append(name, value);
    }

    return new Promise((resolve, reject) => {
        const request = requestFactory();
        request.open("POST", url);
        for (const [name, value] of Object.entries(headers)) {
            request.setRequestHeader(name, value);
        }
        request.upload.onprogress = (event) => {
            if (event.lengthComputable && event.total > 0) {
                onProgress({ phase: "uploading", percent: Math.min(100, Math.round(event.loaded / event.total * 100)) });
            }
        };
        request.upload.onload = () => onProgress({ phase: "processing", percent: null });
        request.onload = () => {
            const body = request.responseText;
            if (request.status >= 200 && request.status < 300) {
                resolve(body);
            } else {
                reject(new Error(readServerError(body) || `Request failed with HTTP ${request.status}`));
            }
        };
        request.onerror = () => reject(new Error("Could not reach the comparison server. Check the URL and server CORS configuration."));
        request.onabort = () => reject(new Error("The comparison request was aborted"));
        request.send(formData);
    });
}

export async function comparePdfs(before, after, compareUrl, {
    onProgress = () => {},
    requestFactory = () => new XMLHttpRequest(),
    correlationId,
    requestId = createRequestId(),
} = {}) {
    const body = await postMultipartWithProgress(
        compareUrl,
        { before, after },
        onProgress,
        requestFactory,
        traceHeaders(correlationId, requestId),
    );
    return parseComparisonResponse(body);
}

export async function renderPage(before, after, pageNumber, compareUrl, fetchImpl = fetch, {
    correlationId,
    requestId = createRequestId(),
} = {}) {
    const body = await postMultipart(getRenderPageUrl(compareUrl), {
        before,
        after,
        pageNumber: String(pageNumber),
    }, fetchImpl, traceHeaders(correlationId, requestId));
    const result = JSON.parse(body);
    if (!result || result.pageNumber !== pageNumber) {
        throw new Error("The server returned an invalid page render response");
    }
    return result;
}