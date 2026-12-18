import assert from "node:assert/strict";
import test from "node:test";
import { getReportRows, getReportSummary } from "../report.js";

test("given all semantic changes when preparing a report then it includes before and after values with risk", () => {
    const rows = getReportRows([
        {
            pageNumber: 1,
            changes: [
                "Effective date: January 15, 2026 → February 1, 2026",
                "Uptime 99.90% → 99.99%",
                "Table removed",
            ],
        },
        { pageNumber: 4, changes: ["Page added"] },
    ]);

    assert.deepEqual(rows.map(({ pageNumber, type, item, before, after, risk }) => ({ pageNumber, type, item, before, after, risk })), [
        { pageNumber: 1, type: "Modified", item: "Effective date", before: "January 15, 2026", after: "February 1, 2026", risk: "High" },
        { pageNumber: 1, type: "Modified", item: "Uptime", before: "99.90%", after: "99.99%", risk: "High" },
        { pageNumber: 1, type: "Removed", item: "Table", before: "Present", after: "Not on this page", risk: "High" },
        { pageNumber: 4, type: "Added", item: "New page", before: "None", after: "Page 4", risk: "Medium" },
    ]);
});

test("given report rows when copying a summary then it groups every change by page and counts high risk items", () => {
    const summary = getReportSummary([
        { pageNumber: 1, changes: ["Version: 1.0 → 2.0", "Uptime 99.90% → 99.99%", "Page count footer: 3 → 4"] },
        { pageNumber: 4, changes: ["Page added"] },
    ], "before.pdf", "after.pdf");

    assert.equal(summary, [
        "before.pdf → after.pdf: 4 changes (1 high risk)",
        "Page 1",
        "- Version: 1.0 → 2.0",
        "- Uptime: 99.90% → 99.99%",
        "- Page count footer: 3 → 4",
        "Page 4",
        "- New page: None → Page 4",
    ].join("\n"));
});