package io.gitlab.arturbosch.detekt.idea.engine.impl

import dev.detekt.api.Issue
import dev.detekt.api.Severity
import dev.detekt.tooling.api.BaselineProvider
import dev.detekt.tooling.api.DetektProvider
import dev.detekt.tooling.api.UnexpectedError
import dev.detekt.tooling.api.spec.ProcessingSpec
import dev.detekt.tooling.api.spec.RulesSpec
import io.gitlab.arturbosch.detekt.idea.DetektIssueDto
import io.gitlab.arturbosch.detekt.idea.DetektIssueSeverity
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngine
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunResult
import java.nio.file.Paths
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.io.path.name

class DefaultDetektEngine : DetektEngine {

    override fun run(request: DetektRunRequest): DetektRunResult {
        val outputMessages = mutableListOf<String>()
        val errorMessages = mutableListOf<String>()
        val spec = request.toProcessingSpec(outputMessages, errorMessages)
        val detekt = DetektProvider.load(DefaultDetektEngine::class.java.classLoader).get(spec)
        val result = detekt.run()

        when (val error = result.error) {
            is UnexpectedError -> throw error.cause
            null -> Unit
            else -> throw error
        }

        return DetektRunResult(
            issues = result.container?.issues?.map { it.toDto() } ?: emptyList(),
            outputMessages = outputMessages,
            errorMessages = errorMessages,
        )
    }

    override fun addToBaseline(baselinePath: String, baselineId: String) {
        val path = Paths.get(baselinePath)
        val provider = BaselineProvider.load()
        val baseline = provider.read(path)
        val newBaseline = provider.of(
            baseline.manuallySuppressedIssues + baselineId,
            baseline.currentIssues,
        )
        provider.write(path, newBaseline)
    }

    private fun DetektRunRequest.toProcessingSpec(
        outputMessages: MutableList<String>,
        errorMessages: MutableList<String>,
    ) = ProcessingSpec {
        project {
            projectBasePath?.let { basePath = Paths.get(it) }
            inputPaths = listOf(Paths.get(filePath))
        }
        rules {
            autoCorrect = this@toProcessingSpec.autoCorrect
            activateAllRules = this@toProcessingSpec.activateAllRules
            failurePolicy = RulesSpec.FailurePolicy.NeverFail
        }
        config {
            // Do not throw an error during annotation mode as it is a common scenario
            // that the IntelliJ plugin is behind detekt core version-wise (new unknown config properties).
            shouldValidateBeforeAnalysis = false
            useDefaultConfig = buildUponDefaultConfig
            configPaths = this@toProcessingSpec.configPaths.map { Paths.get(it) }
        }
        baseline {
            path = baselinePath?.let { Paths.get(it) }
        }
        extensions {
            fromPaths { pluginPaths.map { Paths.get(it) } }
            if (!enableFormatting) {
                disableExtension(FORMATTING_RULE_SET_ID)
            }
        }
        execution {
            executorService = DirectExecutor()
        }
        if (redirectChannels) {
            logging {
                debug = this@toProcessingSpec.debug
                outputChannel = MessageAppendable(outputMessages)
                errorChannel = MessageAppendable(errorMessages)
            }
        }
    }

    private fun Issue.toDto(): DetektIssueDto {
        val ruleId = ruleInstance.id
        val entitySignature = entity.signature
        return DetektIssueDto(
            ruleId = ruleId,
            message = message,
            description = ruleInstance.description,
            severity = severity.toDto(),
            textStart = location.text.start,
            textEnd = location.text.end,
            line = location.source.line,
            column = location.source.column,
            filePath = location.path.toString(),
            baselineId = "$ruleId:${location.path.name}:$entitySignature",
            entitySignature = entitySignature,
        )
    }

    private fun Severity.toDto(): DetektIssueSeverity =
        when (this) {
            Severity.Error -> DetektIssueSeverity.Error
            Severity.Warning -> DetektIssueSeverity.Warning
            Severity.Info -> DetektIssueSeverity.Info
        }

    private class MessageAppendable(
        private val messages: MutableList<String>,
    ) : Appendable {

        override fun append(csq: CharSequence): Appendable {
            val text = csq.toString().trim()
            if (text.isNotEmpty()) {
                messages += text
            }
            return this
        }

        override fun append(csq: CharSequence, start: Int, end: Int): Appendable {
            append(csq.subSequence(start, end))
            return this
        }

        override fun append(c: Char): Appendable {
            append(c.toString())
            return this
        }
    }

    private class DirectExecutor : AbstractExecutorService() {

        override fun isTerminated(): Boolean = true

        override fun execute(command: Runnable) {
            command.run()
        }

        override fun shutdown() = Unit

        override fun shutdownNow(): MutableList<Runnable> = mutableListOf()

        override fun isShutdown(): Boolean = true

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
    }

    private companion object {

        private const val FORMATTING_RULE_SET_ID = "ktlint"
    }
}
