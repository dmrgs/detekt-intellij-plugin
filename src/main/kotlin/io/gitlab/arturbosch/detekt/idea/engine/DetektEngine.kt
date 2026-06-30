package io.gitlab.arturbosch.detekt.idea.engine

import io.gitlab.arturbosch.detekt.idea.DetektIssueDto

interface DetektEngine {

    fun run(request: DetektRunRequest): DetektRunResult

    fun addToBaseline(baselinePath: String, baselineId: String)
}

data class DetektRunRequest(
    val filePath: String,
    val projectBasePath: String?,
    val configPaths: List<String>,
    val pluginPaths: List<String>,
    val baselinePath: String?,
    val autoCorrect: Boolean,
    val activateAllRules: Boolean,
    val buildUponDefaultConfig: Boolean,
    val enableFormatting: Boolean,
    val redirectChannels: Boolean,
    val debug: Boolean,
    val fileContent: String? = null,
)

data class DetektRunResult(
    val issues: List<DetektIssueDto>,
    val outputMessages: List<String> = emptyList(),
    val errorMessages: List<String> = emptyList(),
)
