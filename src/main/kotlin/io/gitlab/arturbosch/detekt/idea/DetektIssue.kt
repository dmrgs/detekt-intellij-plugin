package io.gitlab.arturbosch.detekt.idea

data class DetektIssueDto(
    val ruleId: String,
    val message: String,
    val description: String,
    val severity: DetektIssueSeverity,
    val textStart: Int,
    val textEnd: Int,
    val line: Int,
    val column: Int,
    val filePath: String,
    val baselineId: String,
    val entitySignature: String,
)

enum class DetektIssueSeverity {
    Error,
    Warning,
    Info,
}
