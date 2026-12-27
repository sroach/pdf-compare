import assert from "node:assert/strict";
import test from "node:test";
import {
    comparePdfs,
    createCorrelationId,
    DEFAULT_COMPARE_URL,
    getRenderPageUrl,
    parseComparisonResponse,
    readServerError,
    renderPage,
} from "../api.js";

const comparisonResponse = {
    beforePageCount: 1,
    afterPageCount: 1,
    textEqual: false,
    visualEqual: true,
    pages: [{ pageNumber: 1, textChanged: true, visualChanged: false }],
};

function mockRequestFactory({ status = 200, responseText = JSON.stringify(comparisonResponse) } = {}) {
    let request;
    class MockRequest {
        constructor() {
            this.upload = {};
            request = this;
        }

        open(method, url) {
            this.method = method;
            this.url = url;
        }

        setRequestHeader(name, value) {
            this.headers ??= {};
            this.headers[name] = value;
        }

        send(body) {
            this.body = body;
            this.upload.onprogress?.({ lengthComputable: true, loaded: 50, total: 100 });
            this.upload.onload?.();
            this.status = status;
            this.responseText = responseText;
            this.onload();
        }
    }
    return { requestFactory: () => new MockRequest(), getRequest: () => request };
}

test("given a valid compare path when resolving the render endpoint then it replaces the compare suffix", () => {
    assert.equal(getRenderPageUrl("https://example.test/api/compare/"), "https://example.test/api/render-page");
});

test("given a root-relative compare path when resolving the render endpoint then it returns a root-relative URL", () => {
    assert.equal(getRenderPageUrl("/compare"), "/render-page");
});

test("given a versioned compare URL when resolving the render endpoint then it preserves the query string", () => {
    assert.equal(getRenderPageUrl("/compare?api-version=1"), "/render-page?api-version=1");
    assert.equal(getRenderPageUrl("/compare/?api-version=1"), "/render-page?api-version=1");
    assert.equal(
        getRenderPageUrl("https://example.test/api/compare?api-version=1&region=west"),
        "https://example.test/api/render-page?api-version=1&region=west",
    );
});

test("given no saved endpoint when reading the default then it pins requests to API v1", () => {
    assert.equal(DEFAULT_COMPARE_URL, "/compare?api-version=1");
});

test("given a new comparison when creating its correlation ID then it returns a UUID", () => {
    assert.match(createCorrelationId(), /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
});

test("given a complete comparison response when parsing then it returns the server result", () => {
    assert.deepEqual(parseComparisonResponse(JSON.stringify(comparisonResponse)), comparisonResponse);
});

test("given a comparison response without pages when parsing then it rejects the response", () => {
    assert.throws(() => parseComparisonResponse('{"beforePageCount":1}'), /invalid comparison response/i);
});

test("given an API error JSON when reading the error then it returns the server detail", () => {
    assert.equal(readServerError('{"error":"PDF is too large"}'), "PDF is too large");
    assert.equal(readServerError("not json"), null);
});

test("given two PDFs when comparing then it reports upload and processing states", async () => {
    const { requestFactory, getRequest } = mockRequestFactory();
    const progress = [];
    const result = await comparePdfs("before.pdf", "after.pdf", "/compare", {
        requestFactory,
        correlationId: "workflow-456",
        requestId: "compare-123",
        onProgress: (state) => progress.push(state),
    });
    const request = getRequest();

    assert.deepEqual(result, comparisonResponse);
    assert.equal(request.url, "/compare");
    assert.equal(request.method, "POST");
    assert.equal(request.headers["X-Correlation-ID"], "workflow-456");
    assert.equal(request.headers["X-Request-ID"], "compare-123");
    assert.equal(request.body.get("before"), "before.pdf");
    assert.equal(request.body.get("after"), "after.pdf");
    assert.deepEqual(progress, [
        { phase: "uploading", percent: 50 },
        { phase: "processing", percent: null },
    ]);
});

test("given a versioned render request when posting then it includes both PDFs and the page number", async () => {
    let request;
    const page = { pageNumber: 2, dpi: 144, beforePngBase64: "abc", afterPngBase64: "def" };
    const result = await renderPage("before.pdf", "after.pdf", 2, DEFAULT_COMPARE_URL, async (url, options) => {
        request = { url, options };
        return new Response(JSON.stringify(page), { status: 200 });
    }, { correlationId: "workflow-456", requestId: "render-789" });

    assert.deepEqual(result, page);
    assert.equal(request.url, "/render-page?api-version=1");
    assert.equal(request.options.body.get("pageNumber"), "2");
    assert.equal(request.options.headers["X-Correlation-ID"], "workflow-456");
    assert.equal(request.options.headers["X-Request-ID"], "render-789");
});

test("given successive requests when request IDs are generated then each request gets a fresh UUID", async () => {
    const first = mockRequestFactory();
    const second = mockRequestFactory();

    await comparePdfs("before.pdf", "after.pdf", "/compare", { requestFactory: first.requestFactory });
    await comparePdfs("before.pdf", "after.pdf", "/compare", { requestFactory: second.requestFactory });

    const firstRequestId = first.getRequest().headers["X-Request-ID"];
    const secondRequestId = second.getRequest().headers["X-Request-ID"];
    assert.match(firstRequestId, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    assert.match(secondRequestId, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
    assert.notEqual(firstRequestId, secondRequestId);
});

test("given a failed comparison response when comparing then it reports the server error", async () => {
    const { requestFactory } = mockRequestFactory({
        status: 400,
        responseText: '{"error":"Unsupported PDF"}',
    });
    await assert.rejects(
        comparePdfs("before.pdf", "after.pdf", "/compare", { requestFactory }),
        /Unsupported PDF/,
    );
});