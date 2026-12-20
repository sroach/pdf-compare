import assert from "node:assert/strict";
import test from "node:test";
import { loadDemoPdfs } from "../demo-files.js";

test("given available sample PDFs when loading the demo then it returns the named PDF files", async () => {
    const fetchedUrls = [];
    const [before, after] = await loadDemoPdfs(async (url) => {
        fetchedUrls.push(url);
        return new Response("%PDF-1.7 sample content", {
            headers: { "content-type": "application/pdf" },
        });
    });

    assert.deepEqual([before.name, after.name], [
        "contract_spec_v1_baseline.pdf",
        "contract_spec_v2_revised.pdf",
    ]);
    assert.equal(before.type, "application/pdf");
    assert.equal(after.type, "application/pdf");
    assert.deepEqual(fetchedUrls.map((url) => new URL(url).pathname.split("/").at(-1)), [
        "contract_spec_v1_baseline.pdf",
        "contract_spec_v2_revised.pdf",
    ]);
});

test("given a missing sample PDF when loading the demo then it reports which file failed", async () => {
    await assert.rejects(
        loadDemoPdfs(async () => new Response("Not found", { status: 404 })),
        /Could not load sample PDF: contract_spec_v1_baseline\.pdf/,
    );
});

test("given a non-PDF response when loading the demo then it rejects the invalid asset", async () => {
    await assert.rejects(
        loadDemoPdfs(async () => new Response("<html>Not found</html>")),
        /sample PDF is unavailable/,
    );
});