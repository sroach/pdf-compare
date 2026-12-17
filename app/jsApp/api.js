export const DEFAULT_COMPARE_URL = "/compare";

export function getRenderPageUrl(compareUrl) {
    const trimmedUrl = compareUrl.trim().replace(/\/+$/, "");
    const comparePath = trimmedUrl.endsWith("/compare")
        ? trimmedUrl.slice(0, -"/compare".length)
        : trimmedUrl;
    return `${comparePath}/render-page` || "/render-page";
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

async function postMultipart(url, fields, fetchImpl) {
    const formData = new FormData();
    for (const [name, value] of Object.entries(fields)) {
        formData.append(name, value);
    }

    let response;
    try {
        response = await fetchImpl(url, { method: "POST", body: formData });
    } catch {
        throw new Error("Could not reach the comparison server. Check the URL and server CORS configuration.");
    }

    const body = await response.text();
    if (!response.ok) {
        throw new Error(readServerError(body) || `Request failed with HTTP ${response.status}`);
    }
    return body;
}

export async function comparePdfs(before, after, compareUrl, fetchImpl = fetch) {
    const body = await postMultipart(compareUrl, { before, after }, fetchImpl);
    return parseComparisonResponse(body);
}

export async function renderPage(before, after, pageNumber, compareUrl, fetchImpl = fetch) {
    const body = await postMultipart(getRenderPageUrl(compareUrl), {
        before,
        after,
        pageNumber: String(pageNumber),
    }, fetchImpl);
    const result = JSON.parse(body);
    if (!result || result.pageNumber !== pageNumber) {
        throw new Error("The server returned an invalid page render response");
    }
    return result;
}