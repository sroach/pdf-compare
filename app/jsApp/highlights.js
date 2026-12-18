function escapeHtml(value) {
    return String(value ?? "").replace(/[&<>"']/g, (character) => ({
        "&": "&amp;",
        "<": "&lt;",
        ">": "&gt;",
        '"': "&quot;",
        "'": "&#39;",
    })[character]);
}

function normalizedCoordinate(value) {
    const coordinate = Number(value);
    return Number.isFinite(coordinate) ? coordinate : null;
}

function pageAspectRatio(page, side, width, height) {
    const pageWidth = Number(width ?? page?.[`${side}Width`]);
    const pageHeight = Number(height ?? page?.[`${side}Height`]);
    const ratio = pageWidth / pageHeight;
    return Number.isFinite(ratio) && ratio > 0 ? ratio : 0.70710678;
}

export function renderTextHighlights(highlights, side, pulse = false) {
    if (!Array.isArray(highlights) || (side !== "before" && side !== "after")) return "";

    return highlights.map((highlight) => {
        const x = normalizedCoordinate(highlight?.x);
        const y = normalizedCoordinate(highlight?.y);
        const width = normalizedCoordinate(highlight?.width);
        const height = normalizedCoordinate(highlight?.height);
        if (x === null || y === null || width === null || height === null || width <= 0 || height <= 0) return "";

        const left = Math.min(1, Math.max(0, x));
        const top = Math.min(1, Math.max(0, y));
        const right = Math.min(1, Math.max(0, x + width));
        const bottom = Math.min(1, Math.max(0, y + height));
        const clippedWidth = right - left;
        const clippedHeight = bottom - top;
        if (clippedWidth <= 0 || clippedHeight <= 0) return "";

        const percent = (coordinate) => `${Number((coordinate * 100).toFixed(4))}%`;
        return `<span class="text-highlight text-highlight--${side}${pulse ? " text-highlight--focus" : ""}" style="left:${percent(left)};top:${percent(top)};width:${percent(clippedWidth)};height:${percent(clippedHeight)}" aria-hidden="true"></span>`;
    }).join("");
}

export function renderPageSurface({
    base64,
    label,
    alt,
    side,
    page,
    width,
    height,
    highlights,
    pulse = false,
    className = "",
    opacity,
}) {
    if (!base64) return `<div class="missing-page">${escapeHtml(label)} page not present</div>`;

    const safeClasses = className.split(/\s+/).filter((name) => /^[\w-]+$/.test(name)).join(" ");
    const surfaceClass = ["page-surface", safeClasses].filter(Boolean).join(" ");
    const ratio = pageAspectRatio(page, side, width, height);
    const opacityValue = Number(opacity);
    const opacityStyle = opacity !== undefined && Number.isFinite(opacityValue)
        ? `opacity:${Math.min(1, Math.max(0, opacityValue))};`
        : "";
    const textHighlights = highlights ?? page?.[`${side}TextHighlights`];
    return `<div class="${surfaceClass}" style="--page-aspect:${ratio};${opacityStyle}"><img class="page-image" src="data:image/png;base64,${escapeHtml(base64)}" alt="${escapeHtml(alt)}">${renderTextHighlights(textHighlights, side, pulse)}</div>`;
}