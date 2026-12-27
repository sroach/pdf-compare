import { comparePdfs, createCorrelationId, DEFAULT_COMPARE_URL, renderPage } from "./api.js";
import { getChangeItems, getChangePresentation, getPageChangeCount, getPageChangeDensity } from "./change-list.js";
import { loadDemoPdfs } from "./demo-files.js";
import { renderPageSurface } from "./highlights.js";
import { getReportRows, getReportSummary } from "./report.js";

const PDFJS_VERSION = "6.5.438";
const PDFJS_BASE_URL = `https://cdn.jsdelivr.net/npm/pdfjs-dist@${PDFJS_VERSION}/build`;
const STORAGE_KEY = "pdf-compare-server-url";
const root = document.querySelector("#app");

const state = {
    before: null,
    after: null,
    result: null,
    correlationId: null,
    serverUrl: readServerUrl(),
    error: "",
    isComparing: false,
    comparisonProgress: null,
    editingFiles: false,
    settingsOpen: false,
    infoDialog: null,
    isLoadingDemo: false,
    appVersion: "development",
    exportOpen: false,
    printingReport: false,
    copyStatus: "",
    mode: "side-by-side",
    selectedPageIndex: 0,
    selectedChangeKey: null,
    pendingChangeFocusKey: null,
    changeFilter: "all",
    ignoreFormattingWhitespace: false,
    fit: "page",
    zoom: 1,
    overlayOpacity: 0.5,
    sidebarCollapsed: false,
    highResolutionPages: new Map(),
    highResolutionLoading: null,
    highResolutionError: "",
    pdfJsPages: new Map(),
    pdfJsLoading: null,
    pdfJsError: "",
    panX: 0,
    panY: 0,
};

let pdfJsPromise;
let highResolutionRequest = 0;
let pdfJsRequest = 0;
let dragState = null;

function readServerUrl() {
    try {
        return localStorage.getItem(STORAGE_KEY) || DEFAULT_COMPARE_URL;
    } catch {
        return DEFAULT_COMPARE_URL;
    }
}

function escapeHtml(value) {
    return String(value ?? "").replace(/[&<>"']/g, (character) => ({
        "&": "&amp;",
        "<": "&lt;",
        ">": "&gt;",
        '"': "&quot;",
        "'": "&#39;",
    })[character]);
}

function formatFileSize(bytes) {
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function comparisonProgressMessage(progress) {
    if (progress?.phase === "processing") return "Upload complete · comparing PDFs on the server…";
    if (Number.isFinite(progress?.percent)) return `Uploading both PDFs · ${progress.percent}%`;
    return "Preparing PDFs for upload…";
}

function updateComparisonProgress(progress) {
    state.comparisonProgress = progress;
    const status = root.querySelector("[data-comparison-progress]");
    if (!status) return;
    status.querySelector("[data-comparison-progress-message]").textContent = comparisonProgressMessage(progress);
    const bar = status.querySelector("progress");
    if (progress.phase === "uploading" && Number.isFinite(progress.percent)) {
        bar.value = progress.percent;
        bar.setAttribute("aria-valuetext", `${progress.percent}% uploaded`);
    } else {
        bar.removeAttribute("value");
        bar.removeAttribute("aria-valuetext");
    }
}

function currentPage() {
    return state.result?.pages[state.selectedPageIndex] ?? null;
}

function invalidatePageRenders() {
    highResolutionRequest += 1;
    pdfJsRequest += 1;
    state.highResolutionLoading = null;
    state.highResolutionError = "";
    state.pdfJsLoading = null;
    state.pdfJsError = "";
}

function fileCard(label, side, file) {
    const selected = file
        ? `<span class="file-name">${escapeHtml(file.name)}</span><span class="file-meta">${formatFileSize(file.size)} · PDF selected</span>`
        : `<span class="file-name">Drop a PDF here or browse</span><span class="file-meta">PDF documents only</span>`;
    return `<label class="upload-card ${file ? "has-file" : ""}" data-drop="${side}">
        <input type="file" accept="application/pdf,.pdf" data-file="${side}" ${state.isComparing ? "disabled" : ""}>
        <span class="upload-label">${label}</span>
        <span class="upload-icon" aria-hidden="true">${file ? "✓" : "+"}</span>
        ${selected}
        <span class="browse-link">${file ? "Replace file" : "Browse files"}</span>
    </label>`;
}

function settingsDialog() {
    if (!state.settingsOpen) return "";
    return `<div class="dialog-backdrop" data-action="dismiss-settings">
        <section class="settings-dialog" role="dialog" aria-modal="true" aria-labelledby="settings-title">
            <form id="settings-form">
                <h2 id="settings-title">Advanced settings</h2>
                <p>Choose the Ktor server that processes both PDFs.</p>
                <label for="server-url">Comparison server URL</label>
                <input id="server-url" name="server-url" type="text" inputmode="url" required value="${escapeHtml(state.serverUrl)}" placeholder="/compare?api-version=1 or https://example.com/compare?api-version=1">
                <div class="dialog-actions">
                    <button class="button secondary" type="button" data-action="close-settings">Cancel</button>
                    <button class="button primary" type="submit">Save settings</button>
                </div>
            </form>
        </section>
    </div>`;
}

function infoButtonsMarkup() {
    return `<button class="button quiet info-button" data-action="open-help" aria-label="Help"><span aria-hidden="true">?</span><span>Help</span></button>
        <button class="button quiet info-button" data-action="open-about" aria-label="About PDF Compare"><span aria-hidden="true">ⓘ</span><span>About</span></button>`;
}

function infoDialog() {
    if (!state.infoDialog) return "";
    const isHelp = state.infoDialog === "help";
    const title = isHelp ? "Help" : "About PDF Compare";
    const content = isHelp
        ? `<h3>Quick start</h3>
            <ol><li>Choose the original PDF under <strong>Before PDF</strong> and the revised PDF under <strong>After PDF</strong>.</li><li>Select <strong>Compare PDFs</strong>; both files are sent to the configured comparison server.</li><li>Use the page list, filters, and previous/next change controls to review the results.</li></ol>
            <h3>Viewing results</h3>
            <ul><li><strong>Side by side</strong> shows the two page images next to one another.</li><li><strong>Overlay</strong> layers the revised page over the original; adjust the opacity to reveal alignment changes.</li><li><strong>Text diff</strong> compares extracted page text and highlights text changes.</li><li><strong>PDF.js</strong> renders the selected local files in the browser. PDF.js is loaded from jsDelivr; a network connection is required the first time this mode is used.</li></ul>
            <h3>Limits and troubleshooting</h3>
            <p>Each PDF can be up to 10 MiB and 30 pages. Page dimensions are limited to 2048 PDF points and comparisons have a total render-pixel limit. If comparison fails, confirm that both files are valid PDFs and within these limits. For connection or cross-origin errors, check the comparison server URL in <strong>Advanced settings</strong> and ask your administrator to verify gateway routing and browser CORS configuration.</p>
            <h3>Data handling</h3>
            <p>Comparisons upload both PDFs to the configured server. PDF.js displays the selected local files in your browser, but does not replace the server upload used for comparison. Ask your deployment administrator about retention and privacy policies before uploading sensitive documents.</p>
            <p><a href="./api-reference.html">API reference</a> · <a href="./openapi.yaml">OpenAPI contract</a></p>`
        : `<p>PDF Compare helps review text and visual differences between two PDF documents.</p>
            <p><strong>Web UI version:</strong> ${escapeHtml(state.appVersion)}</p>
            <p><strong>License:</strong> MIT · <a href="https://opensource.org/license/mit" target="_blank" rel="noopener">License terms</a></p>
            <p><strong>Third-party component:</strong> PDF.js ${PDFJS_VERSION}, loaded from jsDelivr · <a href="https://www.npmjs.com/package/pdfjs-dist/v/${PDFJS_VERSION}" target="_blank" rel="noopener">PDF.js package and license</a></p>
            <p><strong>Support:</strong> Contact your PDF Compare deployment administrator for access, configuration, or support.</p>
            <p><strong>Privacy:</strong> PDFs are sent to the configured comparison server; consult your deployment administrator for retention and privacy details.</p>
            <p><a href="./api-reference.html">API reference</a> · <a href="./openapi.yaml">OpenAPI contract</a> · <button class="text-link" data-action="open-help">Help and data handling</button></p>`;
    return `<div class="dialog-backdrop" data-action="dismiss-info">
        <section class="info-dialog" role="dialog" aria-modal="true" aria-labelledby="info-dialog-title">
            <header class="info-dialog-header"><h2 id="info-dialog-title">${title}</h2><button class="button secondary" data-action="close-info">Close</button></header>
            <div class="info-dialog-content">${content}</div>
        </section>
    </div>`;
}

async function loadAppVersion() {
    try {
        const response = await fetch(new URL("./version.json", import.meta.url), { cache: "no-store" });
        if (!response.ok) return;
        const version = (await response.json())?.version;
        if (typeof version === "string" && version.trim()) {
            state.appVersion = version.trim();
            if (state.infoDialog === "about") render();
        }
    } catch {
        // The About panel keeps its development fallback if version metadata is unavailable.
    }
}

function renderSetup() {
    const backButton = state.result
        ? `<button class="button secondary" data-action="back-to-results">Back to results</button>`
        : "";
    const selectedCount = Number(Boolean(state.before)) + Number(Boolean(state.after));
    const selectionHeading = selectedCount === 0 ? "No PDFs selected"
        : selectedCount === 1 ? "One PDF selected" : "Both PDFs are ready";
    const selectionMessage = selectedCount === 0 ? "Choose a Before and an After PDF to begin. You can also drop files into either panel."
        : selectedCount === 1 ? `Choose the ${state.before ? "After" : "Before"} PDF to enable comparison.`
            : "Start the comparison when you’re ready.";
    root.innerHTML = `<header class="topbar">
        <a class="brand" href="./" aria-label="PDF Compare home"><span class="brand-mark">PDF</span><span><strong>Compare</strong><small>Document review</small></span></a>
        <div class="topbar-actions">${backButton}${infoButtonsMarkup()}<button class="button quiet settings-button" data-action="open-settings" title="Comparison settings" aria-label="Comparison settings">⚙ <span>Advanced settings</span></button></div>
    </header>
    <main class="setup-main">
        <section class="setup-card" aria-labelledby="setup-title">
            <div class="setup-intro ${selectedCount === 0 ? "setup-intro--preview" : ""}">
                <div class="setup-copy">
                    <div class="eyebrow">PDF REVIEW WORKSPACE</div>
                    <h1 id="setup-title">Choose documents</h1>
                    <p class="lead">Add the original and revised PDFs to compare text and page appearance.</p>
                </div>
                ${selectedCount === 0 ? `<div class="landing-demo" role="button" tabindex="0" data-action="load-demo" aria-disabled="${state.isLoadingDemo}" aria-busy="${state.isLoadingDemo}" aria-label="Run a real comparison with the sample baseline and revised PDFs. The files will be uploaded to the configured comparison server.">
                    <div class="landing-demo__window" aria-hidden="true">
                        <div class="landing-demo__chrome">
                            <span class="landing-demo__window-dots"><i></i><i></i><i></i></span>
                            <span class="landing-demo__window-title">PDF Compare <span>·</span> Sample walkthrough</span>
                            <span class="landing-demo__recording"><i></i> DEMO</span>
                        </div>
                        <div class="landing-demo__stage">
                            <div class="landing-demo__screen landing-demo__screen--setup">
                                <div class="landing-demo__screen-heading"><span>Choose documents</span><small>NEW COMPARISON</small></div>
                                <div class="landing-demo__files">
                                    <div class="landing-demo__file">
                                        <span class="landing-demo__file-side">BEFORE</span>
                                        <span class="landing-demo__file-icon">PDF</span>
                                        <span class="landing-demo__file-info"><strong>contract_spec_v1_baseline.pdf</strong><small>Version 1.0 · 3 pages</small></span>
                                        <span class="landing-demo__file-check">✓</span>
                                    </div>
                                    <div class="landing-demo__file landing-demo__file--after">
                                        <span class="landing-demo__file-side">AFTER</span>
                                        <span class="landing-demo__file-icon">PDF</span>
                                        <span class="landing-demo__file-info"><strong>contract_spec_v2_revised.pdf</strong><small>Version 2.0 · 4 pages</small></span>
                                        <span class="landing-demo__file-check">✓</span>
                                    </div>
                                </div>
                                <div class="landing-demo__action-row"><span>Both PDFs are ready</span><span class="landing-demo__compare-button">${state.isLoadingDemo ? "Loading samples…" : "Compare PDFs"} <b>→</b></span></div>
                                <div class="landing-demo__progress"><span>Comparing sample documents…</span><span class="landing-demo__progress-track"><i></i></span></div>
                            </div>
                            <div class="landing-demo__screen landing-demo__screen--results">
                                <div class="landing-demo__result-heading"><span><strong>Comparison results</strong><small>Baseline → Revised</small></span><b>READY</b></div>
                                <div class="landing-demo__result-layout">
                                    <div class="landing-demo__changes">
                                        <span class="landing-demo__changes-label">EXAMPLE CHANGES</span>
                                        <div class="landing-demo__change landing-demo__change--active"><small>PAGE 1 · SERVICE LEVEL</small><strong>99.90% <i>→</i> 99.99%</strong></div>
                                        <div class="landing-demo__change"><small>PAGE 2 → 3 · SECURITY</small><strong>TLS 1.2 <i>→</i> TLS 1.3</strong></div>
                                        <div class="landing-demo__change"><small>ADDED IN V2</small><strong>Hardware-backed MFA</strong></div>
                                    </div>
                                    <div class="landing-demo__pages">
                                        <figure><figcaption>BEFORE · V1.0</figcaption><img src="./demo-assets/contract-baseline-page-1.png" alt="" loading="eager"></figure>
                                        <figure><figcaption>AFTER · V2.0</figcaption><img src="./demo-assets/contract-revised-page-1.png" alt="" loading="eager"></figure>
                                    </div>
                                </div>
                            </div>
                            <span class="landing-demo__cursor"><svg viewBox="0 0 18 22" aria-hidden="true"><path d="M1 1v18l5-5 3.5 7 3-1.5-3.5-7 7-.5z" fill="white" stroke="#253047" stroke-width="1.5" stroke-linejoin="round"/></svg></span>
                        </div>
                        <div class="landing-demo__playback"><span>▶</span><span class="landing-demo__timeline"><i></i></span><small>00:12</small><b>LOOP</b></div>
                    </div>
                    <p class="landing-demo__caption">${state.isLoadingDemo ? "Loading sample PDFs…" : "Click to compare the synthetic samples · uploads to your configured server"}</p>
                </div>` : ""}
            </div>
            <div class="upload-grid">${fileCard("Before PDF", "before", state.before)}${fileCard("After PDF", "after", state.after)}</div>
            <div class="selection-status" role="status" aria-live="polite"><strong>${selectionHeading}</strong><span>${selectionMessage}</span></div>
            <div class="setup-actions">
                <button class="button primary compare-button" data-action="compare" ${!state.before || !state.after || state.isComparing ? "disabled" : ""}>
                    ${state.isComparing ? "Comparing PDFs…" : "Compare PDFs"}
                </button>
            </div>
            ${state.isComparing ? `<div class="progress-block" data-comparison-progress role="status" aria-live="polite" aria-atomic="true">
                <span data-comparison-progress-message>${comparisonProgressMessage(state.comparisonProgress)}</span>
                <progress class="comparison-progress" max="100" aria-label="PDF upload progress"></progress>
                <small>Large PDFs can take a few minutes to upload and compare. Keep this page open.</small>
            </div>` : ""}
            ${state.error ? `<div class="alert error" role="alert">${escapeHtml(state.error)}</div>` : ""}
            <p class="privacy-note">Your PDFs are sent to the configured comparison server for processing.</p>
        </section>
    </main>${settingsDialog()}${infoDialog()}`;
}

function changeListItem(item) {
    const active = item.key === state.selectedChangeKey;
    const presentation = getChangePresentation(item.change);
    const typeClass = presentation.type.toLowerCase();
    const significanceClass = presentation.significance === "High significance"
        ? "high"
        : presentation.significance === "Low priority" ? "low" : "wording";
    return `<button class="change-item ${active ? "active" : ""} ${item.category === "visual" ? "change-item--visual" : ""}"
        data-action="select-change" data-change-key="${escapeHtml(item.key)}" data-page-index="${item.pageIndex}"
        data-change-index="${item.changeIndex}" aria-current="${active ? "true" : "false"}">
        <span class="change-item-page">Page ${escapeHtml(item.pageNumber)}</span>
        <span class="page-change-entry">
            <span class="page-change-badge page-change-badge--${typeClass}">${presentation.type}</span>
            <span class="page-significance page-significance--${significanceClass}">${presentation.significance}</span>
        </span>
        <span class="page-change">${escapeHtml(item.change)}</span>
    </button>`;
}

function renderImagePanel(label, base64, side, page, dimensions = page, focusedChange = null) {
    const changeHighlight = focusedChange && page.changeHighlights?.[focusedChange.changeIndex];
    const focused = focusedChange && focusedChange.category !== "visual";
    const highlights = focused
        ? changeHighlight?.[side] ?? page[`${side}TextHighlights`]
        : focusedChange ? [] : page[`${side}TextHighlights`];
    const panelLabel = filePaneLabel(label, side, page);
    const image = renderPageSurface({
        base64,
        label: panelLabel,
        alt: `${panelLabel} page preview`,
        side,
        page,
        width: dimensions?.[`${side}Width`],
        height: dimensions?.[`${side}Height`],
        highlights,
        pulse: Boolean(focusedChange),
    });
    const content = base64 ? image : missingPagePlaceholder(page, side);
    return `<section class="image-panel"><header title="${escapeHtml(panelLabel)}">${escapeHtml(panelLabel)}</header><div class="page-frame ${state.fit === "width" ? "fit-width" : "fit-page"} ${focusedChange ? "change-focus" : ""}" data-pan-frame>${content}</div></section>`;
}

function filePaneLabel(label, side, page) {
    const fileName = state[side]?.name || `${label} PDF`;
    const pageNumber = page[`${side}PageNumber`];
    return `${label} · ${fileName}${pageNumber ? ` · PDF page ${pageNumber}` : ""}`;
}

function missingPagePlaceholder(page, side) {
    const added = page.changes?.some((change) => /^page added\b/i.test(change));
    const removed = page.changes?.some((change) => /^page removed\b/i.test(change));
    const title = side === "before" && added ? "Page added"
        : side === "after" && removed ? "Page removed"
            : "Page not present";
    return `<div class="missing-page" role="status"><strong>${title}</strong><span>Not present in ${side === "before" ? "Before" : "After"}</span></div>`;
}

function textReview(page) {
    const beforeText = page.beforeText ?? (page.changes?.includes("Page added") ? "Page added" : "Page not present");
    const afterText = page.afterText ?? (page.changes?.includes("Page removed") ? "Page removed" : "Page not present");
    const beforeLabel = filePaneLabel("Before", "before", page);
    const afterLabel = filePaneLabel("After", "after", page);
    return `<div class="text-review">
        <section class="text-pane"><h3 title="${escapeHtml(beforeLabel)}">${escapeHtml(beforeLabel)}</h3><pre>${escapeHtml(beforeText)}</pre></section>
        <section class="text-pane"><h3 title="${escapeHtml(afterLabel)}">${escapeHtml(afterLabel)}</h3><pre>${escapeHtml(afterText)}</pre></section>
    </div>`;
}

function pageImages(page) {
    const items = state.result ? getChangeItems(state.result.pages, state.changeFilter, state.ignoreFormattingWhitespace) : [];
    const focusedChange = items.find((item) => item.key === state.selectedChangeKey && item.pageIndex === state.selectedPageIndex) ?? null;
    const highResolution = state.highResolutionPages.get(page.pageNumber);
    const before = highResolution?.beforePngBase64 || page.beforePngBase64;
    const after = highResolution?.afterPngBase64 || page.afterPngBase64;
    if (state.mode === "text-diff") return textReview(page);

    if (state.mode === "pdf-js") {
        const preview = state.pdfJsPages.get(page.pageNumber);
        if (state.pdfJsLoading === page.pageNumber) return `<div class="viewer-message" role="status">Rendering PDF pages in your browser…</div>`;
        if (state.pdfJsError) return `<div class="viewer-message error" role="alert">${escapeHtml(state.pdfJsError)}</div>`;
        if (!preview) return `<div class="viewer-message">Select PDF.js to render the original files in your browser.</div>`;
        return `<div class="image-review">${renderImagePanel("Before", preview.before, "before", page, page, focusedChange)}${renderImagePanel("After", preview.after, "after", page, page, focusedChange)}</div>`;
    }

    if (state.mode === "overlay") {
        const beforeLabel = filePaneLabel("Before", "before", page);
        const afterLabel = filePaneLabel("After", "after", page);
        const pairLabel = `${beforeLabel} / ${afterLabel}`;
        const layers = `${before ? renderPageSurface({
            base64: before,
            label: "Before",
            alt: "Before page",
            side: "before",
            page,
            width: highResolution?.beforeWidth ?? page.beforeWidth,
            height: highResolution?.beforeHeight ?? page.beforeHeight,
            highlights: focusedChange ? focusedChange.category === "visual" ? [] : (page.changeHighlights?.[focusedChange.changeIndex]?.before ?? page.beforeTextHighlights) : page.beforeTextHighlights,
            pulse: Boolean(focusedChange),
            className: "overlay-page overlay-page--before",
        }) : ""}${after ? renderPageSurface({
            base64: after,
            label: "After",
            alt: "After page",
            side: "after",
            page,
            width: highResolution?.afterWidth ?? page.afterWidth,
            height: highResolution?.afterHeight ?? page.afterHeight,
            highlights: focusedChange ? focusedChange.category === "visual" ? [] : (page.changeHighlights?.[focusedChange.changeIndex]?.after ?? page.afterTextHighlights) : page.afterTextHighlights,
            pulse: Boolean(focusedChange),
            className: "overlay-page overlay-page--after",
            opacity: state.overlayOpacity,
        }) : ""}`;
        const missing = !before ? missingPagePlaceholder(page, "before") : !after ? missingPagePlaceholder(page, "after") : "";
        return `<div class="image-review overlay-review"><section class="image-panel overlay-panel"><header title="${escapeHtml(pairLabel)}">${escapeHtml(pairLabel)}</header><div class="page-frame ${state.fit === "width" ? "fit-width" : "fit-page"} ${focusedChange ? "change-focus" : ""}" data-pan-frame>${layers || `<div class="missing-page">Page not present</div>`}${missing ? missing.replace('class="missing-page"', 'class="missing-page missing-page--overlay"') : ""}</div></section></div>`;
    }
    const dimensions = highResolution ?? page;
    return `<div class="image-review">${renderImagePanel("Before", before, "before", page, dimensions, focusedChange)}${renderImagePanel("After", after, "after", page, dimensions, focusedChange)}</div>`;
}

function zoomTransform() {
    return `translate(${state.panX}px, ${state.panY}px) scale(${state.zoom})`;
}

function applyViewerTransform() {
    root.querySelectorAll(".page-surface").forEach((surface) => {
        const centerTransform = surface.classList.contains("overlay-page")
            ? state.fit === "width" ? "translateY(-50%)" : "translateX(-50%)"
            : "";
        surface.style.transform = `${centerTransform} ${zoomTransform()}`.trim();
    });
}

function renderResults() {
    const result = state.result;
    if (!result) return renderSetup();
    const pages = Array.isArray(result.pages) ? result.pages : [];
    const textChanges = pages.filter((page) => page.textChanged).length;
    const visualChanges = pages.filter((page) => page.visualChanged).length;
    const changeCount = getPageChangeCount(pages);
    const changeItems = getChangeItems(pages, state.changeFilter, state.ignoreFormattingWhitespace);
    const reportRows = getReportRows(pages);
    const reportSummary = getReportSummary(
        pages,
        state.before?.name || "Before PDF",
        state.after?.name || "After PDF",
    );
    const selectedChangePosition = changeItems.findIndex((item) => item.key === state.selectedChangeKey);
    const page = currentPage();
    const highResolution = page && state.highResolutionPages.get(page.pageNumber);
    const pageContent = page ? pageImages(page) : `<div class="viewer-message">No page results were returned.</div>`;
    const modeOptions = [
        ["side-by-side", "Side by side"],
        ["overlay", "Overlay"],
        ["text-diff", "Text diff"],
        ["pdf-js", "PDF.js"],
    ].map(([value, label]) => `<option value="${value}" ${state.mode === value ? "selected" : ""}>${label}</option>`).join("");
    const canNavigate = pages.length > 0;
    root.innerHTML = `<header class="topbar result-topbar">
        <a class="brand" href="./" aria-label="PDF Compare home"><span class="brand-mark">PDF</span><span><strong>Compare</strong><small>Document review</small></span></a>
        <div class="file-summary"><span><small>BEFORE</small><strong title="${escapeHtml(state.before?.name || "Before PDF")}">${escapeHtml(state.before?.name || "Before PDF")}</strong></span><span class="file-separator">→</span><span><small>AFTER</small><strong title="${escapeHtml(state.after?.name || "After PDF")}">${escapeHtml(state.after?.name || "After PDF")}</strong></span></div>
        <div class="topbar-actions"><button class="button secondary" data-action="open-export">Export report</button><button class="button secondary" data-action="change-files">Change files</button>${infoButtonsMarkup()}<button class="button quiet settings-button" data-action="open-settings" title="Comparison settings" aria-label="Comparison settings">⚙</button></div>
    </header>
    <main class="results-main ${state.sidebarCollapsed ? "sidebar-collapsed" : ""}">
        <aside class="sidebar ${state.sidebarCollapsed ? "collapsed" : ""}">
            <div class="sidebar-heading"><strong>${state.sidebarCollapsed ? "" : "Overview"}</strong><button class="icon-button" data-action="toggle-sidebar" aria-label="${state.sidebarCollapsed ? "Expand" : "Collapse"} overview">${state.sidebarCollapsed ? "›" : "‹"}</button></div>
            ${state.sidebarCollapsed ? "" : `<div class="summary-block">
                <span class="section-label">COMPARISON SUMMARY</span>
                <div class="metric-row"><span>Pages</span><strong>${escapeHtml(result.beforePageCount)} <span class="arrow">→</span> ${escapeHtml(result.afterPageCount)}</strong></div>
                <div class="metric-row"><span>Pages with text changes</span><strong class="${textChanges ? "metric-changed" : "metric-ok"}">${textChanges}</strong></div>
                <div class="metric-row"><span>Pages with visual changes</span><strong class="${visualChanges ? "metric-changed" : "metric-ok"}">${visualChanges}</strong></div>
                <p class="summary-status ${textChanges || visualChanges ? "has-differences" : "all-clear"}">${textChanges || visualChanges ? "Differences found" : "No differences found"}</p>
            </div>
            <section class="page-thumbnail-section" aria-labelledby="page-thumbnails-heading">
                <div class="page-thumbnail-heading"><span id="page-thumbnails-heading">PAGES</span><small>Change density</small></div>
                <nav class="page-thumbnails" aria-label="Page thumbnails">${pages.map(pageThumbnailItem).join("")}</nav>
            </section>
            <div class="page-list-heading" title="Counts individual summaries, not pages or changed words.">CHANGE ITEMS <span aria-label="${changeCount} change items">${changeCount}</span></div>
            <p class="change-count-note">Showing ${changeItems.length} of ${changeCount} changes.</p>
            <div class="change-filters">
                <label for="change-filter">Filter</label>
                <select id="change-filter" data-change-filter>
                    ${[["all", "All"], ["text", "Text"], ["visual", "Visual"], ["numbers", "Numbers only"]]
                        .map(([value, label]) => `<option value="${value}" ${state.changeFilter === value ? "selected" : ""}>${label}</option>`).join("")}
                </select>
                <label class="ignore-formatting"><input type="checkbox" data-ignore-formatting ${state.ignoreFormattingWhitespace ? "checked" : ""}>Ignore formatting or whitespace</label>
            </div>
            <nav class="page-list" aria-label="Changes">${changeItems.length
                ? changeItems.map(changeListItem).join("")
                : `<p class="empty-change-list">No changes match this filter.</p>`}</nav>`}
        </aside>
        <section class="review-area">
            <div class="toolbar">
                <div class="toolbar-group page-navigation">
                    <button class="icon-button" data-action="previous-page" aria-label="Previous page" ${!canNavigate || state.selectedPageIndex <= 0 ? "disabled" : ""}>‹</button>
                    <span>Page <strong>${page ? escapeHtml(page.pageNumber) : "—"}</strong> of ${pages.length}</span>
                    <button class="icon-button" data-action="next-page" aria-label="Next page" ${!canNavigate || state.selectedPageIndex >= pages.length - 1 ? "disabled" : ""}>›</button>
                </div>
                <div class="toolbar-group change-navigation" aria-label="Change navigation">
                    <button class="button secondary" data-action="previous-change" title="Previous change (K or P)" ${!changeItems.length || selectedChangePosition <= 0 ? "disabled" : ""}>Previous change</button>
                    <span>${selectedChangePosition >= 0 ? `Change ${selectedChangePosition + 1} of ${changeItems.length}` : `${changeItems.length} changes`}</span>
                    <button class="button secondary" data-action="next-change" title="Next change (J or N)" ${!changeItems.length || selectedChangePosition >= changeItems.length - 1 ? "disabled" : ""}>Next change</button>
                </div>
                <div class="toolbar-group viewer-controls">
                    <label class="visually-hidden" for="view-mode">View mode</label><select id="view-mode">${modeOptions}</select>
                    ${state.mode === "overlay" ? `<label class="opacity-control" title="After layer opacity"><span>After</span><input type="range" min="0" max="1" step="0.01" value="${state.overlayOpacity}" data-opacity></label>` : ""}
                    ${state.mode !== "text-diff" ? `<button class="icon-button" data-action="zoom-out" aria-label="Zoom out" ${state.zoom <= 0.5 ? "disabled" : ""}>−</button><span class="zoom-value">${Math.round(state.zoom * 100)}%</span><button class="icon-button" data-action="zoom-in" aria-label="Zoom in" ${state.zoom >= 3 ? "disabled" : ""}>+</button><button class="fit-button ${state.fit === "width" ? "selected" : ""}" data-action="fit-width">Fit width</button><button class="fit-button ${state.fit === "page" ? "selected" : ""}" data-action="fit-page">Fit page</button>` : ""}
                </div>
                <div class="toolbar-group toolbar-status">
                    ${page && state.mode !== "pdf-js" && state.mode !== "text-diff" && state.highResolutionLoading === page.pageNumber ? `<span class="viewer-badge" role="status">Loading sharper preview…</span>` : ""}
                    ${page && highResolution && state.mode !== "pdf-js" && state.mode !== "text-diff" ? `<span class="viewer-badge" title="High-resolution preview" role="status">Sharper preview · ${Math.round(highResolution.dpi)} DPI</span>` : ""}
                    ${page && state.highResolutionError === page.pageNumber && state.mode !== "pdf-js" && state.mode !== "text-diff" ? `<span class="viewer-badge muted" role="status">Sharper preview unavailable</span>` : ""}
                    ${page?.visualChanged && page.differencePngBase64 ? `<button class="diff-button" data-action="open-diff" title="Open the visual difference image">Open visual diff image ↗</button>` : ""}
                </div>
            </div>
            <div class="viewer-content" data-viewer-content>
                ${pageContent}
            </div>
        </section>
    </main>${settingsDialog()}${infoDialog()}${state.exportOpen ? exportDialog(reportRows, reportSummary) : ""}${printableReport(reportRows, reportSummary)}`;
    if (state.pendingChangeFocusKey) {
        const target = changeItems.find((item) => item.key === state.pendingChangeFocusKey);
        const targetPage = target && pages[target.pageIndex];
        const highlight = targetPage?.changeHighlights?.[target.changeIndex];
        const regions = [...(highlight?.before ?? []), ...(highlight?.after ?? [])];
        if (target && regions.length) {
            const centerX = regions.reduce((total, item) => total + item.x + item.width / 2, 0) / regions.length;
            const centerY = regions.reduce((total, item) => total + item.y + item.height / 2, 0) / regions.length;
            const frame = root.querySelector(".page-frame");
            if (frame) {
                state.zoom = Math.max(state.zoom, 1.5);
                state.panX = (0.5 - centerX) * frame.clientWidth * state.zoom;
                state.panY = (0.5 - centerY) * frame.clientHeight * state.zoom;
            }
        } else if (target) {
            state.zoom = Math.max(state.zoom, 1.5);
            state.panX = 0;
            state.panY = 0;
        }
        state.pendingChangeFocusKey = null;
    }
    applyViewerTransform();
    if (page && state.mode === "pdf-js") void loadPdfJsPage(page);
    else if (page && state.mode !== "text-diff") void loadHighResolutionPage(page);
}

function reportRowsMarkup(reportRows) {
    return reportRows.map((row) => `<tr>
        <td>${escapeHtml(row.pageNumber)}</td>
        <td><span class="report-badge report-badge--${row.type.toLowerCase()}">${escapeHtml(row.type)}</span></td>
        <td>${escapeHtml(row.item)}</td>
        <td>${escapeHtml(row.before)}</td>
        <td>${escapeHtml(row.after)}</td>
    </tr>`).join("");
}

function exportDialog(reportRows, reportSummary) {
    const beforeName = state.before?.name || "Before PDF";
    const afterName = state.after?.name || "After PDF";
    const highRiskCount = reportRows.filter((row) => row.risk === "High").length;
    return `<div class="dialog-backdrop export-backdrop" data-action="dismiss-export">
        <section class="export-dialog" role="dialog" aria-modal="true" aria-labelledby="export-title">
            <header class="export-header">
                <div><h2 id="export-title">Export report</h2><p title="${escapeHtml(beforeName)} → ${escapeHtml(afterName)}">${escapeHtml(beforeName)} <span aria-hidden="true">→</span> ${escapeHtml(afterName)}</p></div>
                <button class="icon-button" data-action="close-export" aria-label="Close export report">×</button>
            </header>
            <div class="export-content">
                <section class="export-format"><h3>Format</h3><div class="format-card"><strong aria-hidden="true">▤</strong><span><b>PDF</b><small>For sharing and sign-off</small></span><span class="format-selected">Selected</span></div></section>
                <p class="export-includes">Includes all text, number, visual, added, removed, and moved changes.</p>
                <div class="report-preview-heading"><strong>Preview · ${reportRows.length} ${reportRows.length === 1 ? "change" : "changes"}</strong><span>${highRiskCount} high risk</span></div>
                <div class="report-table-wrap"><table class="report-table"><thead><tr><th>Page</th><th>Type</th><th>Item</th><th>Before</th><th>After</th></tr></thead>
                    <tbody>${reportRows.length ? reportRowsMarkup(reportRows) : `<tr><td class="report-empty" colspan="5">No changes found.</td></tr>`}</tbody></table></div>
                <section class="report-summary"><div class="report-summary-heading"><h3>Change summary</h3><button class="button secondary" data-action="copy-summary">Copy summary</button></div>
                    <pre>${escapeHtml(reportSummary)}</pre>${state.copyStatus ? `<p class="copy-status" role="status">${escapeHtml(state.copyStatus)}</p>` : ""}</section>
            </div>
            <footer class="export-footer"><span>PDF report · ${reportRows.length} changes</span><div><button class="button secondary" data-action="close-export">Cancel</button><button class="button primary" data-action="export-pdf">↓ Export as PDF</button></div></footer>
        </section>
    </div>`;
}

function printableReport(reportRows, reportSummary) {
    const beforeName = state.before?.name || "Before PDF";
    const afterName = state.after?.name || "After PDF";
    return `<article class="print-report ${state.printingReport ? "print-report--active" : ""}" aria-label="PDF comparison report">
        <header><span>PDF COMPARE · CHANGE REPORT</span><h1>Comparison report</h1><p>${escapeHtml(beforeName)} <span aria-hidden="true">→</span> ${escapeHtml(afterName)}</p>
            <div class="print-report-meta"><span>${reportRows.length} ${reportRows.length === 1 ? "change" : "changes"}</span><span>${reportRows.filter((row) => row.risk === "High").length} high risk</span></div></header>
        <section><h2>Change summary</h2><pre>${escapeHtml(reportSummary)}</pre></section>
        <section><h2>All changes</h2><div class="report-table-wrap"><table class="report-table"><thead><tr><th>Page</th><th>Type</th><th>Item</th><th>Before</th><th>After</th></tr></thead>
            <tbody>${reportRows.length ? reportRowsMarkup(reportRows) : `<tr><td class="report-empty" colspan="5">No changes found.</td></tr>`}</tbody></table></div></section>
    </article>`;
}

async function copyChangeSummary() {
    const pages = state.result?.pages ?? [];
    const summary = getReportSummary(pages, state.before?.name || "Before PDF", state.after?.name || "After PDF");
    try {
        if (navigator.clipboard?.writeText) {
            await navigator.clipboard.writeText(summary);
        } else {
            const textArea = document.createElement("textarea");
            textArea.value = summary;
            textArea.setAttribute("readonly", "");
            textArea.style.position = "fixed";
            textArea.style.opacity = "0";
            document.body.append(textArea);
            textArea.select();
            const copied = document.execCommand("copy");
            textArea.remove();
            if (!copied) throw new Error("Clipboard access is unavailable.");
        }
        state.copyStatus = "Summary copied to clipboard.";
    } catch {
        state.copyStatus = "Could not copy the summary. Check clipboard permissions and try again.";
    }
    render();
}

function exportReportAsPdf() {
    state.printingReport = true;
    const originalTitle = document.title;
    document.title = `${(state.before?.name || "before").replace(/\.pdf$/i, "")}_comparison`;
    render();
    const restore = () => {
        window.removeEventListener("afterprint", restore);
        state.printingReport = false;
        document.title = originalTitle;
        render();
    };
    window.addEventListener("afterprint", restore, { once: true });
    window.requestAnimationFrame(() => window.print());
}

function render() {
    if (state.result && !state.editingFiles) renderResults();
    else renderSetup();
}

function pageThumbnailItem(page, index) {
    const density = getPageChangeDensity(page);
    const changes = Math.max(getPageChangeCount([page]), page.textChanged || page.visualChanged ? 1 : 0);
    const densityLabel = ["Zero", "Low", "Moderate", "High", "Very high"][density];
    const pageNumber = page.pageNumber ?? index + 1;
    const image = page.afterPngBase64 ?? page.beforePngBase64;
    const description = `Page ${pageNumber}, ${changes} ${changes === 1 ? "change" : "changes"}, ${densityLabel.toLowerCase()} change density`;
    const heatStrip = Array.from({ length: 4 }, (_, segment) =>
        `<span class="page-heat-segment ${segment < density ? `page-heat-segment--${segment + 1}` : ""}"></span>`).join("");
    return `<button class="page-thumbnail ${state.selectedPageIndex === index ? "active" : ""}" data-action="select-page" data-index="${index}" aria-label="${escapeHtml(description)}" aria-current="${state.selectedPageIndex === index ? "page" : "false"}" title="${escapeHtml(description)}">
        <span class="page-thumbnail-image">${image
            ? `<img src="data:image/png;base64,${escapeHtml(image)}" alt="">`
            : `<span>${escapeHtml(pageNumber)}</span>`}</span>
        <span class="page-heat-strip" aria-hidden="true">${heatStrip}</span>
        <span class="page-thumbnail-number">${escapeHtml(pageNumber)}</span>
    </button>`;
}

function chooseFile(side, file) {
    if (!file) return;
    if (!file.name.toLowerCase().endsWith(".pdf") && file.type !== "application/pdf") {
        state.error = "Choose a PDF file.";
        render();
        return;
    }
    invalidatePageRenders();
    state[side] = file;
    state.error = "";
    state.comparisonProgress = null;
    state.result = null;
    state.correlationId = null;
    state.editingFiles = false;
    state.highResolutionPages.clear();
    state.pdfJsPages.clear();
    render();
}

async function loadDemoComparison() {
    if (state.isLoadingDemo || state.isComparing) return;
    state.isLoadingDemo = true;
    state.error = "";
    render();
    try {
        [state.before, state.after] = await loadDemoPdfs();
    } catch (error) {
        state.isLoadingDemo = false;
        state.error = error instanceof Error ? error.message : "Could not load the sample PDFs.";
        render();
        return;
    }
    state.isLoadingDemo = false;
    await compare();
}

async function compare() {
    if (!state.before || !state.after || state.isComparing) return;
    const serverUrl = state.serverUrl.trim();
    if (!serverUrl) {
        state.error = "Enter the comparison server URL in Advanced settings.";
        render();
        return;
    }
    invalidatePageRenders();
    state.isComparing = true;
    state.correlationId = createCorrelationId();
    state.comparisonProgress = { phase: "uploading", percent: null };
    state.error = "";
    state.result = null;
    state.editingFiles = false;
    state.highResolutionPages.clear();
    state.pdfJsPages.clear();
    render();
    try {
        state.result = await comparePdfs(state.before, state.after, serverUrl, {
            correlationId: state.correlationId,
            onProgress: updateComparisonProgress,
        });
        state.selectedPageIndex = 0;
        state.selectedChangeKey = null;
        state.mode = "side-by-side";
        state.zoom = 1;
        state.panX = 0;
        state.panY = 0;
    } catch (error) {
        state.error = error instanceof Error ? error.message : "Unable to compare the PDFs.";
    } finally {
        state.isComparing = false;
        state.comparisonProgress = null;
        render();
    }
}

async function loadHighResolutionPage(page) {
    const pageNumber = page.pageNumber;
    if (state.highResolutionPages.has(pageNumber) || state.highResolutionLoading === pageNumber) return;
    if (state.highResolutionError === pageNumber) return;
    const requestId = ++highResolutionRequest;
    state.highResolutionLoading = pageNumber;
    state.highResolutionError = "";
    render();
    try {
        const rendered = await renderPage(state.before, state.after, pageNumber, state.serverUrl.trim(), undefined, {
            correlationId: state.correlationId,
        });
        if (requestId !== highResolutionRequest) return;
        state.highResolutionPages.set(pageNumber, rendered);
        while (state.highResolutionPages.size > 2) {
            state.highResolutionPages.delete(state.highResolutionPages.keys().next().value);
        }
    } catch {
        if (requestId === highResolutionRequest) state.highResolutionError = pageNumber;
    } finally {
        if (requestId === highResolutionRequest) {
            state.highResolutionLoading = null;
            render();
        }
    }
}

async function loadPdfJs() {
    if (!pdfJsPromise) {
        pdfJsPromise = import(`${PDFJS_BASE_URL}/pdf.mjs`).then((pdfjs) => {
            pdfjs.GlobalWorkerOptions.workerSrc = `${PDFJS_BASE_URL}/pdf.worker.mjs`;
            return pdfjs;
        }).catch((error) => {
            pdfJsPromise = null;
            throw error;
        });
    }
    return pdfJsPromise;
}

async function renderLocalPdfPage(pdfjs, file, pageNumber, targetWidth) {
    const loadingTask = pdfjs.getDocument({ data: new Uint8Array(await file.arrayBuffer()) });
    let canvas;
    try {
        const pdfDocument = await loadingTask.promise;
        if (pageNumber > pdfDocument.numPages) return null;
        const pdfPage = await pdfDocument.getPage(pageNumber);
        const baseViewport = pdfPage.getViewport({ scale: 1 });
        const maximumScale = Math.sqrt(12000000 / (baseViewport.width * baseViewport.height));
        const scale = Math.min(Math.max(0.1, targetWidth / baseViewport.width), maximumScale);
        const viewport = pdfPage.getViewport({ scale });
        canvas = window.document.createElement("canvas");
        canvas.width = Math.ceil(viewport.width);
        canvas.height = Math.ceil(viewport.height);
        const context = canvas.getContext("2d", { alpha: false });
        if (!context) throw new Error("Could not create a canvas for the PDF.js page.");
        await pdfPage.render({ canvasContext: context, viewport }).promise;
        return canvas.toDataURL("image/png").split(",")[1];
    } finally {
        if (canvas) {
            canvas.width = 0;
            canvas.height = 0;
        }
        await loadingTask.destroy();
    }
}

async function loadPdfJsPage(page) {
    const pageNumber = page.pageNumber;
    if (state.pdfJsPages.has(pageNumber) || state.pdfJsLoading === pageNumber) return;
    if (state.pdfJsError) return;
    const requestId = ++pdfJsRequest;
    state.pdfJsLoading = pageNumber;
    state.pdfJsError = "";
    render();
    try {
        const pdfjs = await loadPdfJs();
        const frame = root.querySelector(".page-frame");
        const targetWidth = Math.max(1, (frame?.clientWidth || 600) * 3);
        const [before, after] = await Promise.all([
            page.beforePngBase64 ? renderLocalPdfPage(pdfjs, state.before, page.beforePageNumber ?? pageNumber, targetWidth) : null,
            page.afterPngBase64 ? renderLocalPdfPage(pdfjs, state.after, page.afterPageNumber ?? pageNumber, targetWidth) : null,
        ]);
        if (requestId !== pdfJsRequest) return;
        state.pdfJsPages.set(pageNumber, { before, after });
        while (state.pdfJsPages.size > 2) state.pdfJsPages.delete(state.pdfJsPages.keys().next().value);
    } catch (error) {
        if (requestId === pdfJsRequest) {
            state.pdfJsError = error instanceof Error
                ? error.message
                : "Unable to render this page with PDF.js.";
        }
    } finally {
        if (requestId === pdfJsRequest) {
            state.pdfJsLoading = null;
            render();
        }
    }
}

function selectPage(index) {
    const pageCount = state.result?.pages.length ?? 0;
    if (index < 0 || index >= pageCount || (index === state.selectedPageIndex && !state.selectedChangeKey)) return;
    state.selectedPageIndex = index;
    state.selectedChangeKey = null;
    state.panX = 0;
    state.panY = 0;
    state.highResolutionError = "";
    state.pdfJsError = "";
    render();
}

function selectChange(item) {
    if (!item) return;
    state.selectedPageIndex = item.pageIndex;
    state.selectedChangeKey = item.key;
    state.pendingChangeFocusKey = item.key;
    state.highResolutionError = "";
    state.pdfJsError = "";
    render();
    [...root.querySelectorAll("[data-action='select-change']")]
        .find((button) => button.dataset.changeKey === item.key)
        ?.scrollIntoView({ block: "nearest" });
}

function navigateChange(direction) {
    if (!state.result) return;
    const items = getChangeItems(state.result.pages, state.changeFilter, state.ignoreFormattingWhitespace);
    if (!items.length) return;
    const selectedIndex = items.findIndex((item) => item.key === state.selectedChangeKey);
    const nextIndex = selectedIndex < 0
        ? direction > 0 ? 0 : items.length - 1
        : selectedIndex + direction;
    if (nextIndex >= 0 && nextIndex < items.length) selectChange(items[nextIndex]);
}

function openDifferenceImage() {
    const image = currentPage()?.differencePngBase64;
    if (!image) return;
    const bytes = Uint8Array.from(atob(image), (character) => character.charCodeAt(0));
    const url = URL.createObjectURL(new Blob([bytes], { type: "image/png" }));
    window.open(url, "_blank", "noopener,noreferrer");
    window.setTimeout(() => URL.revokeObjectURL(url), 120000);
}

root.addEventListener("change", (event) => {
    if (event.target.matches("[data-file]")) chooseFile(event.target.dataset.file, event.target.files?.[0]);
    if (event.target.matches("[data-change-filter]")) {
        state.changeFilter = event.target.value;
        state.selectedChangeKey = null;
        state.pendingChangeFocusKey = null;
        render();
    }
    if (event.target.matches("[data-ignore-formatting]")) {
        state.ignoreFormattingWhitespace = event.target.checked;
        state.selectedChangeKey = null;
        state.pendingChangeFocusKey = null;
        render();
    }
    if (event.target.matches("#view-mode")) {
        state.mode = event.target.value;
        state.panX = 0;
        state.panY = 0;
        state.pdfJsError = "";
        state.highResolutionError = "";
        render();
    }
});

root.addEventListener("input", (event) => {
    if (event.target.matches("[data-opacity]")) {
        state.overlayOpacity = Number(event.target.value);
        const overlay = root.querySelector(".overlay-image");
        if (overlay) overlay.style.opacity = String(state.overlayOpacity);
    }
});

root.addEventListener("submit", (event) => {
    if (event.target.id !== "settings-form") return;
    event.preventDefault();
    const input = root.querySelector("#server-url");
    state.serverUrl = input.value.trim();
    try {
        localStorage.setItem(STORAGE_KEY, state.serverUrl);
    } catch {
        // Settings remain available for this page session when storage is disabled.
    }
    state.settingsOpen = false;
    render();
});

root.addEventListener("keydown", (event) => {
    const demo = event.target.closest("[data-action='load-demo']");
    if (!demo || (event.key !== "Enter" && event.key !== " ")) return;
    event.preventDefault();
    void loadDemoComparison();
});

root.addEventListener("click", (event) => {
    const button = event.target.closest("[data-action]");
    if (!button) return;
    switch (button.dataset.action) {
        case "compare": void compare(); break;
        case "load-demo": void loadDemoComparison(); break;
        case "open-export": state.exportOpen = true; state.copyStatus = ""; render(); break;
        case "close-export": state.exportOpen = false; state.copyStatus = ""; render(); break;
        case "dismiss-export":
            if (event.target === button) { state.exportOpen = false; state.copyStatus = ""; render(); }
            break;
        case "copy-summary": void copyChangeSummary(); break;
        case "export-pdf": exportReportAsPdf(); break;
        case "open-settings": state.settingsOpen = true; render(); break;
        case "close-settings": state.settingsOpen = false; render(); break;
        case "dismiss-settings":
            if (event.target === button) { state.settingsOpen = false; render(); }
            break;
        case "open-help": state.infoDialog = "help"; render(); break;
        case "open-about": state.infoDialog = "about"; render(); break;
        case "close-info": state.infoDialog = null; render(); break;
        case "dismiss-info":
            if (event.target === button) { state.infoDialog = null; render(); }
            break;
        case "back-to-results": state.editingFiles = false; state.error = ""; render(); break;
        case "change-files": state.editingFiles = true; render(); break;
        case "select-page": selectPage(Number(button.dataset.index)); break;
        case "select-change": {
            const item = getChangeItems(state.result?.pages ?? [], state.changeFilter, state.ignoreFormattingWhitespace)
                .find((change) => change.key === button.dataset.changeKey);
            selectChange(item);
            break;
        }
        case "previous-page": selectPage(state.selectedPageIndex - 1); break;
        case "next-page": selectPage(state.selectedPageIndex + 1); break;
        case "previous-change": navigateChange(-1); break;
        case "next-change": navigateChange(1); break;
        case "toggle-sidebar": state.sidebarCollapsed = !state.sidebarCollapsed; render(); break;
        case "zoom-out": state.zoom = Math.max(0.5, Math.round((state.zoom - 0.1) * 10) / 10); render(); break;
        case "zoom-in": state.zoom = Math.min(3, Math.round((state.zoom + 0.1) * 10) / 10); render(); break;
        case "fit-width": state.fit = "width"; state.zoom = 1; state.panX = 0; state.panY = 0; render(); break;
        case "fit-page": state.fit = "page"; state.zoom = 1; state.panX = 0; state.panY = 0; render(); break;
        case "open-diff": openDifferenceImage(); break;
    }
});

window.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && (state.infoDialog || state.settingsOpen)) {
        state.infoDialog = null;
        state.settingsOpen = false;
        render();
        return;
    }
    if (!state.result || state.editingFiles || state.exportOpen || event.ctrlKey || event.metaKey || event.altKey ||
        /^(INPUT|TEXTAREA|SELECT)$/.test(event.target?.tagName ?? "") || event.target?.isContentEditable) return;
    const key = event.key.toLowerCase();
    if (key === "j" || key === "n") {
        event.preventDefault();
        navigateChange(1);
    } else if (key === "k" || key === "p") {
        event.preventDefault();
        navigateChange(-1);
    }
});

root.addEventListener("dragover", (event) => {
    const zone = event.target.closest("[data-drop]");
    if (!zone) return;
    event.preventDefault();
    zone.classList.add("dragging");
});

root.addEventListener("dragleave", (event) => {
    const zone = event.target.closest("[data-drop]");
    if (zone && !zone.contains(event.relatedTarget)) zone.classList.remove("dragging");
});

root.addEventListener("drop", (event) => {
    const zone = event.target.closest("[data-drop]");
    if (!zone) return;
    event.preventDefault();
    const file = [...(event.dataTransfer?.files ?? [])].find((item) =>
        item.type === "application/pdf" || item.name.toLowerCase().endsWith(".pdf"));
    if (file) chooseFile(zone.dataset.drop, file);
    else {
        state.error = "Drop a PDF file to add it.";
        render();
    }
});

root.addEventListener("pointerdown", (event) => {
    const frame = event.target.closest("[data-pan-frame]");
    if (!frame || state.zoom <= 1 || !event.target.closest(".page-image")) return;
    dragState = { pointerId: event.pointerId, x: event.clientX, y: event.clientY };
    frame.setPointerCapture(event.pointerId);
    frame.classList.add("panning");
});

root.addEventListener("pointermove", (event) => {
    if (!dragState || dragState.pointerId !== event.pointerId) return;
    state.panX += event.clientX - dragState.x;
    state.panY += event.clientY - dragState.y;
    dragState.x = event.clientX;
    dragState.y = event.clientY;
    applyViewerTransform();
});

root.addEventListener("pointerup", (event) => {
    if (!dragState || dragState.pointerId !== event.pointerId) return;
    dragState = null;
    root.querySelectorAll(".page-frame.panning").forEach((frame) => frame.classList.remove("panning"));
});

render();
void loadAppVersion();