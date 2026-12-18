import assert from "node:assert/strict";
import test from "node:test";
import { getChangeItems, getChangePresentation, getPageChanges, getPageChangeCount, getPageChangeDensity } from "../change-list.js";

test("given semantic server changes when preparing the sidebar then it lists each change and counts them", () => {
    const pages = [
        { changes: ["Version: 1.0 → 2.0", "Uptime 99.90% → 99.99%"] },
        { changes: ["Table removed"] },
        { changes: [] },
    ];

    assert.deepEqual(getPageChanges(pages[0]), ["Version: 1.0 → 2.0", "Uptime 99.90% → 99.99%"]);
    assert.equal(getPageChangeCount(pages), 3);
});

test("given a legacy response without summaries when preparing the sidebar then it provides a useful fallback", () => {
    assert.deepEqual(getPageChanges({ textChanged: true, visualChanged: true }), ["Text changed"]);
    assert.deepEqual(getPageChanges({ textChanged: false, visualChanged: true }), ["Layout changed"]);
    assert.deepEqual(getPageChanges({ textChanged: false, visualChanged: false }), []);
    assert.deepEqual(getPageChanges({ changes: [], textChanged: true }), []);
});

test("given change summaries when preparing badges then it identifies type and significance", () => {
    assert.deepEqual(getChangePresentation("Version: 1.0 → 2.0"), { type: "Modified", significance: "High significance" });
    assert.deepEqual(getChangePresentation("Page added"), { type: "Added", significance: "High significance" });
    assert.deepEqual(getChangePresentation("Table removed"), { type: "Removed", significance: "High significance" });
    assert.deepEqual(getChangePresentation("Table moved from page 1 to page 2"), { type: "Moved", significance: "High significance" });
    assert.deepEqual(getChangePresentation("Added: New security clause"), { type: "Added", significance: "Wording" });
});

test("given a page with several summaries when counting changes then the count is individual change items", () => {
    assert.equal(getPageChangeCount([
        { changes: ["Version: 1.0 → 2.0", "Uptime 99.90% → 99.99%", "Table moved from page 1 to page 2"] },
        { changes: ["Page added"] },
    ]), 4);
});

test("given text and visual summaries when filtering changes then it shows the matching individual items", () => {
    const pages = [
        {
            pageNumber: 1,
            textChanged: true,
            visualChanged: true,
            differencePercent: 4.5,
            changes: ["Version: 1.0 → 2.0", "Preamble wording updated"],
        },
        { pageNumber: 2, textChanged: false, visualChanged: true, changes: ["Layout changed"] },
    ];

    assert.equal(getChangeItems(pages).length, 4);
    assert.deepEqual(getChangeItems(pages, "text").map(({ change }) => change), [
        "Version: 1.0 → 2.0",
        "Preamble wording updated",
    ]);
    assert.equal(getChangeItems(pages, "visual").length, 2);
    assert.deepEqual(getChangeItems(pages, "numbers").map(({ change }) => change), ["Version: 1.0 → 2.0"]);
    assert.equal(getChangeItems(pages, "all", true).length, 2);
});

test("given whitespace-only text variation when ignoring formatting then its change item is hidden", () => {
    const items = getChangeItems([{
        textChanged: true,
        beforeText: "same   words",
        afterText: "same\nwords",
        changes: ["Text changed"],
    }], "all", true);

    assert.deepEqual(items, []);
});

test("given a page count footer change when presenting its significance then it is low priority", () => {
    assert.deepEqual(getChangePresentation("Page count footer: 3 → 4"), {
        type: "Modified",
        significance: "Low priority",
    });
});

test("given page summaries and visual difference when measuring page density then it returns a bounded heat level", () => {
    assert.equal(getPageChangeDensity({ textChanged: false, visualChanged: false }), 0);
    assert.equal(getPageChangeDensity({ changes: [], textChanged: true }), 1);
    assert.equal(getPageChangeDensity({ changes: ["Version changed"], textChanged: true }), 1);
    assert.equal(getPageChangeDensity({ changes: ["One", "Two"], visualChanged: true, differencePercent: 12 }), 2);
    assert.equal(getPageChangeDensity({ changes: ["Page added"], visualChanged: true, differencePercent: 100 }), 4);
    assert.equal(getPageChangeDensity({ changes: ["1", "2", "3", "4", "5"] }), 4);
});