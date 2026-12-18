import assert from "node:assert/strict";
import test from "node:test";
import { renderPageSurface, renderTextHighlights } from "../highlights.js";

test("given a changed-word rectangle when rendering the before page then it marks the normalized bounds", () => {
    const markup = renderPageSurface({
        base64: "cG5n",
        label: "Before",
        alt: "Before page preview",
        side: "before",
        page: {
            beforeWidth: 100,
            beforeHeight: 200,
            beforeTextHighlights: [{ x: 0.1, y: 0.2, width: 0.3, height: 0.05 }],
        },
    });

    assert.match(markup, /class="page-surface" style="--page-aspect:0\.5;"/);
    assert.match(markup, /class="text-highlight text-highlight--before" style="left:10%;top:20%;width:30%;height:5%"/);
});

test("given changed words on the after page when rendering highlights then it uses the added-text style", () => {
    const markup = renderTextHighlights([{ x: 0.25, y: 0.5, width: 0.2, height: 0.1 }], "after");

    assert.match(markup, /text-highlight--after/);
    assert.match(markup, /left:25%;top:50%;width:20%;height:10%/);
});

test("given a selected change when rendering a page then its target rectangle pulses", () => {
    const markup = renderPageSurface({
        base64: "cG5n",
        label: "Before",
        side: "before",
        page: { beforeWidth: 100, beforeHeight: 200 },
        highlights: [{ x: 0.1, y: 0.2, width: 0.3, height: 0.05 }],
        pulse: true,
    });

    assert.match(markup, /text-highlight--before text-highlight--focus/);
});

test("given invalid and out-of-page rectangles when rendering highlights then it skips or clips them", () => {
    const markup = renderTextHighlights([
        { x: 1, y: 0, width: 0.1, height: 0.1 },
        { x: 0.95, y: 0.9, width: 0.2, height: 0.2 },
        { x: "0%;color:red", y: 0, width: 0.2, height: 0.1 },
    ], "before");

    assert.equal((markup.match(/class="text-highlight/g) ?? []).length, 1);
    assert.match(markup, /left:95%;top:90%;width:5%;height:10%/);
    assert.doesNotMatch(markup, /color:red/);
});