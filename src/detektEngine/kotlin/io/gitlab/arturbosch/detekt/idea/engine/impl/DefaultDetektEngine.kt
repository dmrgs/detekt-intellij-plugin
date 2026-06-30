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
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.io.path.name

class DefaultDetektEngine : DetektEngine {

    override fun run(request: DetektRunRequest): DetektRunResult {
        val outputMessages = BoundedMessageAppendable()
        val errorMessages = BoundedMessageAppendable()
        val analysisInput = request.toAnalysisInput()
        val result = try {
            val spec = analysisInput.request.toProcessingSpec(outputMessages, errorMessages)
            val detekt = DetektProvider.load(DefaultDetektEngine::class.java.classLoader).get(spec)
            detekt.run()
        } finally {
            analysisInput.close()
        }

        when (val error = result.error) {
            is UnexpectedError -> throw error.cause
            null -> Unit
            else -> throw error
        }

        return DetektRunResult(
            issues = result.container?.issues?.map { it.toDto(request.filePath) } ?: emptyList(),
            outputMessages = outputMessages.messagesIf(request.redirectChannels, analysisInput),
            errorMessages = errorMessages.messagesIf(request.redirectChannels, analysisInput),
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
        outputMessages: Appendable,
        errorMessages: Appendable,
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
        logging {
            debug = this@toProcessingSpec.debug
            outputChannel = outputMessages
            errorChannel = errorMessages
        }
    }

    private fun BoundedMessageAppendable.messagesIf(
        shouldReturnMessages: Boolean,
        analysisInput: AnalysisInput,
    ): List<String> =
        if (shouldReturnMessages) {
            analysisInput.sanitize(messages())
        } else {
            emptyList()
        }

    private fun DetektRunRequest.toAnalysisInput(): AnalysisInput {
        val content = fileContent
        if (content == null || autoCorrect) {
            return AnalysisInput(copy(fileContent = null), cleanup = {})
        }

        val tempProjectBase = Files.createTempDirectory("detekt-intellij-analysis-")
        val originalPath = Paths.get(filePath)
        val relativeSnapshotPath = originalPath.relativeToProject(projectBasePath)
            ?: originalPath.fileName
            ?: Paths.get("Source.kt")
        val snapshotPath = tempProjectBase.resolve(relativeSnapshotPath).normalize()
        snapshotPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(snapshotPath, content)
        return AnalysisInput(
            request = copy(
                filePath = snapshotPath.toString(),
                projectBasePath = tempProjectBase.toString(),
                fileContent = null,
            ),
            messagePathReplacements = snapshotPath.messagePathCandidates(tempProjectBase, relativeSnapshotPath)
                .map { it to filePath },
            cleanup = { tempProjectBase.toFile().deleteRecursively() },
        )
    }

    private data class AnalysisInput(
        val request: DetektRunRequest,
        val messagePathReplacements: List<Pair<String, String>> = emptyList(),
        val cleanup: () -> Unit,
    ) : AutoCloseable {

        fun sanitize(messages: List<String>): List<String> =
            messages.map { message ->
                messagePathReplacements.fold(message) { sanitized, (snapshotPath, originalPath) ->
                    sanitized.replace(snapshotPath, originalPath)
                }
            }

        override fun close() {
            cleanup()
        }
    }

    private fun Path.relativeToProject(projectBasePath: String?): Path? {
        if (projectBasePath == null) {
            return null
        }

        val basePath = Paths.get(projectBasePath).toAbsolutePath().normalize()
        val absolutePath = toAbsolutePath().normalize()
        return runCatching { basePath.relativize(absolutePath) }
            .getOrNull()
            ?.takeIf { it.nameCount > 0 && it.getName(0).toString() != ".." }
    }

    private fun Path.messagePathCandidates(projectBasePath: Path, relativePath: Path): List<String> {
        val absolutePath = toAbsolutePath().normalize()
        val candidates = mutableListOf(toString(), absolutePath.toString(), relativePath.toString())
        runCatching { toRealPath().toString() }.getOrNull()?.let { candidates += it }
        candidates += projectBasePath.resolve(relativePath).normalize().toString()
        val workingDirectory = Paths.get("").toAbsolutePath().normalize()
        runCatching { workingDirectory.resolve(workingDirectory.relativize(absolutePath)).toString() }
            .getOrNull()
            ?.let { candidates += it }
        return candidates.distinct()
    }

    private fun Issue.toDto(originalFilePath: String): DetektIssueDto {
        val ruleId = ruleInstance.id
        val entitySignature = entity.signature
        val originalPath = Paths.get(originalFilePath)
        return DetektIssueDto(
            ruleId = ruleId,
            message = message,
            description = ruleInstance.description,
            severity = severity.toDto(),
            textStart = location.text.start,
            textEnd = location.text.end,
            line = location.source.line,
            column = location.source.column,
            filePath = originalFilePath,
            baselineId = "$ruleId:${originalPath.name}:$entitySignature",
            entitySignature = entitySignature,
        )
    }

    private fun Severity.toDto(): DetektIssueSeverity =
        when (this) {
            Severity.Error -> DetektIssueSeverity.Error
            Severity.Warning -> DetektIssueSeverity.Warning
            Severity.Info -> DetektIssueSeverity.Info
        }

    private companion object {

        private const val FORMATTING_RULE_SET_ID = "ktlint"
    }
}

class BoundedMessageAppendable(
    private val maxMessages: Int = DEFAULT_MAX_MESSAGES,
    private val maxChars: Int = DEFAULT_MAX_CHARS,
) : Appendable {

    private val messages = mutableListOf<String>()
    private var chars = 0
    private var droppedMessages = 0

    init {
        require(maxMessages > 0) { "maxMessages must be positive" }
        require(maxChars > 0) { "maxChars must be positive" }
    }

    fun messages(): List<String> {
        if (droppedMessages == 0) {
            return messages.toList()
        }
        return messages + "detekt output truncated: $droppedMessages message(s) omitted."
    }

    override fun append(csq: CharSequence): Appendable {
        val text = csq.toString().trim()
        if (text.isEmpty()) {
            return this
        }

        val remainingChars = maxChars - chars
        if (messages.size >= maxMessages || remainingChars <= 0) {
            droppedMessages++
            return this
        }

        val storedText = if (text.length > remainingChars) {
            droppedMessages++
            text.take(remainingChars)
        } else {
            text
        }
        messages += storedText
        chars += storedText.length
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

    private companion object {

        private const val DEFAULT_MAX_MESSAGES = 200
        private const val DEFAULT_MAX_CHARS = 200_000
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
