package io.gitlab.arturbosch.detekt.idea

import io.gitlab.arturbosch.detekt.idea.engine.DetektEngine
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunResult
import kotlin.io.path.Path
import kotlin.io.path.name

class FakeDetektEngine : DetektEngine {

    val addedBaselineIds = mutableListOf<String>()

    override fun run(request: DetektRunRequest): DetektRunResult {
        val inputPath = Path(request.filePath)
        if (inputPath.name != "Poko.kt") {
            throw UnsupportedOperationException("Only Poko.kt runs are supported.")
        }
        return DetektRunResult(
            issues = listOf(
                DetektIssueDto(
                    ruleId = "EmptyDefaultConstructor",
                    message = "empty constructor",
                    description = "empty",
                    severity = DetektIssueSeverity.Warning,
                    textStart = 28,
                    textEnd = 30,
                    line = 3,
                    column = 10,
                    filePath = request.filePath,
                    baselineId = "EmptyDefaultConstructor:${inputPath.name}:Poko",
                    entitySignature = "Poko",
                )
            )
        )
    }

    override fun addToBaseline(baselinePath: String, baselineId: String) {
        addedBaselineIds += baselineId
    }
}
