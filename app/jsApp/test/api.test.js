import assert from "node:assert/strict";
import test from "node:test";
import {
    comparePdfs,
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
        onProgress: (state) => progress.push(state),
    });
    const request = getRequest();

    assert.deepEqual(result, comparisonResponse);
    assert.equal(request.url, "/compare");
    assert.equal(request.method, "POST");
    assert.equal(request.body.get("before"), "before.pdf");
    assert.equal(request.body.get("after"), "after.pdf");
    assert.deepEqual(progress, [
        { phase: "uploading", percent: 50 },
        { phase: "processing", percent: null },
    ]);
});

test("given a render request when posting then it includes both PDFs and the page number", async () => {
    let request;
    const page = { pageNumber: 2, dpi: 144, beforePngBase64: "abc", afterPngBase64: "def" };
    const result = await renderPage("before.pdf", "after.pdf", 2, "/compare", async (url, options) => {
        request = { url, options };
        return new Response(JSON.stringify(page), { status: 200 });
    });

    assert.deepEqual(result, page);
    assert.equal(request.url, "/render-page");
    assert.equal(request.options.body.get("pageNumber"), "2");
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