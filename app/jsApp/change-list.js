export function getPageChanges(page) {
    if (Array.isArray(page?.changes)) {
        return page.changes.filter((change) => typeof change === "string" && change.trim());
    }
    if (page?.textChanged) return ["Text changed"];
    if (page?.visualChanged) return ["Layout changed"];
    return [];
}

export function getChangePresentation(change) {
    const type = /^(?:moved|page moved|table moved)\b/i.test(change)
        ? "Moved"
        : /^(?:added:|page added\b|table added\b)/i.test(change)
            ? "Added"
            : /^(?:removed:|page removed\b|table removed\b)/i.test(change)
                ? "Removed"
                : "Modified";
    const highImpact = /\b(?:page|table) (?:added|removed|moved)\b/i.test(change);
    const containsValue = /\d|[$€£¥%]/.test(change);
    const pageCountFooter = /^page count footer:/i.test(change);
    return {
        type,
        significance: highImpact || (containsValue && !pageCountFooter)
            ? "High significance"
            : pageCountFooter ? "Low priority" : "Wording",
    };
}

export function getChangeItems(pages, filter = "all", ignoreFormattingWhitespace = false) {
    return pages.flatMap((page, pageIndex) => {
        const changes = getPageChanges(page);
        const summaries = changes.map((change, changeIndex) => ({
            key: `${pageIndex}:${changeIndex}`,
            pageIndex,
            changeIndex,
            pageNumber: page.pageNumber ?? pageIndex + 1,
            change,
            category: /^layout changed$/i.test(change) ? "visual" : "text",
        }));
        if (page?.visualChanged && !summaries.some((item) => item.category === "visual")) {
            summaries.push({
                key: `${pageIndex}:visual`,
                pageIndex,
                changeIndex: changes.length,
                pageNumber: page.pageNumber ?? pageIndex + 1,
                change: `Visual difference · ${page.differencePercent ?? 0}% pixels differ`,
                category: "visual",
            });
        }
        const whitespaceOnly = page?.textChanged && typeof page.beforeText === "string" && typeof page.afterText === "string" &&
            page.beforeText.replace(/\s+/g, " ").trim() === page.afterText.replace(/\s+/g, " ").trim();
        return summaries.filter((item) => {
            const numeric = /\d|[$€£¥%]/.test(item.change);
            const matchesFilter = filter === "all" ||
                (filter === "text" && item.category === "text") ||
                (filter === "visual" && item.category === "visual") ||
                (filter === "numbers" && item.category === "text" && numeric);
            return matchesFilter && !(ignoreFormattingWhitespace && (item.category === "visual" || whitespaceOnly));
        });
    });
}

export function getPageChangeCount(pages) {
    return getChangeItems(pages).length;
}

export function getPageChangeDensity(page) {
    const summaryCount = Math.max(getPageChanges(page).length, page?.textChanged || page?.visualChanged ? 1 : 0);
    const changeLevel = Math.min(summaryCount, 4);
    const differencePercent = Number(page?.differencePercent);
    const visualLevel = page?.visualChanged
        ? !Number.isFinite(differencePercent) || differencePercent < 25 ? 1
            : differencePercent < 50 ? 2
                : differencePercent < 75 ? 3 : 4
        : 0;
    return Math.max(changeLevel, visualLevel);
}