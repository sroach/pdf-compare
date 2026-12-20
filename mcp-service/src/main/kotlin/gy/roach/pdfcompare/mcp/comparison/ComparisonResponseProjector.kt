package gy.roach.pdfcompare.mcp.comparison

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

@Component
class ComparisonResponseProjector(
    private val objectMapper: ObjectMapper,
) {

    fun project(responseBody: String): CompactComparisonReport {
        val root = try {
            objectMapper.readTree(responseBody)
        } catch (_: Exception) {
            throw ComparisonToolException("The comparison API returned an unreadable result; retry the comparison.")
        }
        if (!root.isObject) {
            throw ComparisonToolException("The comparison API returned an invalid result; retry the comparison.")
        }

        return CompactComparisonReport(
            beforePageCount = requiredInt(root, "beforePageCount"),
            afterPageCount = requiredInt(root, "afterPageCount"),
            textEqual = requiredBoolean(root, "textEqual"),
            visualEqual = requiredBoolean(root, "visualEqual"),
            pages = root.path("pages").takeIf(JsonNode::isArray)?.mapIndexed(::projectPage)
                ?: throw ComparisonToolException("The comparison API returned an invalid page report; retry the comparison."),
        )
    }

    fun errorMessage(responseBody: String): String? {
        val error = objectMapper.readTree(responseBody).path("error")
        return error.takeIf(JsonNode::isString)?.asString()
    }

    private fun projectPage(index: Int, page: JsonNode): CompactPageChange {
        val textChanged = page.path("textChanged").booleanValue()
        val visualChanged = page.path("visualChanged").booleanValue()
        val changes = page.path("changes")
            .takeIf(JsonNode::isArray)
            ?.mapNotNull { it.takeIf(JsonNode::isString)?.asString()?.compactSummary() }
            ?.filter(String::isNotEmpty)
            ?.take(MAX_CHANGES_PER_PAGE)
            .orEmpty()
            .ifEmpty {
                listOf(
                    when {
                        textChanged && visualChanged -> "Text and visual differences detected"
                        textChanged -> "Text differences detected"
                        visualChanged -> "Visual differences detected"
                        else -> "No changes detected"
                    },
                )
            }

        return CompactPageChange(
            pageNumber = page.path("pageNumber").takeIf(JsonNode::isInt)?.intValue() ?: index + 1,
            changes = changes,
            textChanged = textChanged,
            visualChanged = visualChanged,
            differencePercent = page.path("differencePercent")
                .takeIf(JsonNode::isNumber)
                ?.doubleValue()
                ?.takeIf(Double::isFinite),
        )
    }

    private fun requiredInt(root: JsonNode, field: String): Int = root.path(field)
        .takeIf(JsonNode::isInt)
        ?.intValue()
        ?: throw ComparisonToolException("The comparison API returned an invalid result; retry the comparison.")

    private fun requiredBoolean(root: JsonNode, field: String): Boolean = root.path(field)
        .takeIf(JsonNode::isBoolean)
        ?.booleanValue()
        ?: throw ComparisonToolException("The comparison API returned an invalid result; retry the comparison.")

    private fun String.compactSummary(): String {
        val normalized = replace(WHITESPACE, " ").trim()
        return if (normalized.length > MAX_SUMMARY_LENGTH) {
            normalized.take(MAX_SUMMARY_LENGTH - 1) + "…"
        } else {
            normalized
        }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        const val MAX_SUMMARY_LENGTH = 180
        const val MAX_CHANGES_PER_PAGE = 3
    }
}