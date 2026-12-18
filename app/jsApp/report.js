import { getChangeItems, getChangePresentation } from "./change-list.js";

function reportValues(item) {
    const change = item.change.trim();
    if (/^page added\b/i.test(change)) {
        return { item: "New page", before: "None", after: `Page ${item.pageNumber}` };
    }
    if (/^page removed\b/i.test(change)) {
        return { item: "Page removed", before: `Page ${item.pageNumber}`, after: "None" };
    }
    if (/^table removed\b/i.test(change)) {
        return { item: "Table", before: "Present", after: "Not on this page" };
    }
    if (/^table added\b/i.test(change)) {
        return { item: "Table", before: "Not on this page", after: "Present" };
    }
    const movedTable = change.match(/^table moved from page (\d+) to page (\d+)/i);
    if (movedTable) {
        return { item: "Table location", before: `Page ${movedTable[1]}`, after: `Page ${movedTable[2]}` };
    }
    const added = change.match(/^added:\s*(.*)$/i);
    if (added) return { item: "Added text", before: "None", after: added[1] || "Present" };
    const removed = change.match(/^removed:\s*(.*)$/i);
    if (removed) return { item: "Removed text", before: removed[1] || "Present", after: "None" };

    const arrow = change.indexOf("→");
    if (arrow >= 0) {
        const beforeText = change.slice(0, arrow).trim();
        const after = change.slice(arrow + 1).trim();
        const colon = beforeText.indexOf(":");
        if (colon >= 0) {
            return { item: beforeText.slice(0, colon).trim() || "Text change", before: beforeText.slice(colon + 1).trim(), after };
        }
        const namedChange = beforeText.match(/^(Uptime(?: guarantee)?|Maintenance notice|Page count footer|Effective date|P\d+ response time|Response time)\s+(.+)$/i);
        if (namedChange) return { item: namedChange[1], before: namedChange[2].trim(), after };
        return { item: "Text change", before: beforeText, after };
    }

    if (item.category === "visual" || /^layout changed$/i.test(change) || /^visual difference\b/i.test(change)) {
        return { item: "Visual difference", before: "Original appearance", after: change };
    }
    return { item: "Change details", before: "Not reported", after: change || "Change detected" };
}

export function getReportRows(pages) {
    return getChangeItems(pages).map((changeItem) => {
        const presentation = getChangePresentation(changeItem.change);
        const values = reportValues(changeItem);
        const label = values.item.toLowerCase();
        const risk = presentation.significance === "Low priority" || label === "version"
            ? "Low"
            : changeItem.category === "visual" || label === "new page" || label === "page removed" || label === "maintenance notice"
                ? "Medium"
                : presentation.significance === "High significance" ? "High" : "Medium";
        return {
            pageNumber: changeItem.pageNumber,
            type: presentation.type,
            significance: presentation.significance,
            risk,
            ...values,
        };
    });
}

export function getReportSummary(pages, beforeName, afterName) {
    const rows = getReportRows(pages);
    const highRiskCount = rows.filter((row) => row.risk === "High").length;
    const summary = [`${beforeName} → ${afterName}: ${rows.length} ${rows.length === 1 ? "change" : "changes"} (${highRiskCount} high risk)`];
    const pageNumbers = [...new Set(rows.map((row) => row.pageNumber))].sort((a, b) => a - b);
    for (const pageNumber of pageNumbers) {
        summary.push(`Page ${pageNumber}`);
        for (const row of rows.filter((item) => item.pageNumber === pageNumber)) {
            summary.push(`- ${row.item}: ${row.before} → ${row.after}`);
        }
    }
    if (rows.length === 0) summary.push("No changes found.");
    return summary.join("\n");
}