package io.gitlab.arturbosch.detekt.idea

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.psi.PsiFile
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngine
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngineService
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunResult
import io.gitlab.arturbosch.detekt.idea.util.absoluteBaselinePath
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.Path
import kotlin.io.path.exists

class ConfiguredService(
    private val project: Project,
    private val detektEngine: DetektEngine = project.service<DetektEngineService>().engine,
) {

    private val logger = logger<ConfiguredService>()
    private val settings = project.service<DetektPluginSettings>()

    private val projectBasePath = project.basePath?.let(::Path)

    fun validate(): List<String> {
        val messages = mutableListOf<String>()

        fun checkPaths(paths: List<Path>, messagePrefix: String) {
            paths.filter { Files.notExists(it) }.forEach { messages += "$messagePrefix <b>$it</b> does not exist." }
            paths.filter { Files.isDirectory(it) }.forEach { messages += "$messagePrefix <b>$it</b> is a directory." }
        }

        checkPaths(pluginPaths(), "Plugin jar")
        checkPaths(configPaths(), "Configuration file")

        val baseline = baseline()
        if (baseline != null && !baseline.exists()) {
            messages += "The provided baseline file <b>$baseline</b> does not exist."
        }

        return messages
    }

    private fun configPaths(): List<Path> =
        settings.configurationFilePaths
            .asSequence()
            .filter { it.isNotBlank() }
            .asAbsolutePaths()
            .toList()

    private fun pluginPaths(): List<Path> =
        settings.pluginJarPaths
            .asSequence()
            .filter { it.isNotBlank() }
            .asAbsolutePaths()
            .toList()

    private fun Sequence<String>.asAbsolutePaths() =
        map { it.replace('/', File.separatorChar) }
            .map { projectBasePath?.resolve(it) ?: Paths.get(it) }

    private fun baseline(): Path? = absoluteBaselinePath(project, settings)

    fun execute(file: PsiFile, autoCorrect: Boolean): List<DetektIssueDto> {
        val pathToAnalyze = file.virtualFile
            ?.canonicalPath
            ?: return emptyList()
        return try {
            if (autoCorrect) {
                executeFile(pathToAnalyze, autoCorrect = true)
            } else {
                val content = runReadAction { file.text }
                execute(content, pathToAnalyze, autoCorrect = false)
            }
        } catch (error: ProcessCanceledException) {
            throw error
        } catch (error: Throwable) {
            logErrorIfAllowed(error, "Unexpected error while running detekt analysis")
            emptyList()
        }
    }

    private fun logErrorIfAllowed(error: Throwable, message: String) {
        if (error is ProcessCanceledException) {
            return // process cancellation is not allowed to be logged and will throw
        }
        logger.error(message, error)
    }

    fun execute(fileContent: String, filename: String, autoCorrect: Boolean): List<DetektIssueDto> {
        return executeRequest(filename, autoCorrect, fileContent.takeUnless { autoCorrect })
    }

    fun executeFile(filename: String, autoCorrect: Boolean): List<DetektIssueDto> {
        return executeRequest(filename, autoCorrect, fileContent = null)
    }

    private fun executeRequest(
        filename: String,
        autoCorrect: Boolean,
        fileContent: String?,
    ): List<DetektIssueDto> {
        if (filename in SPECIAL_FILES_TO_IGNORE) {
            return emptyList()
        }

        val result = detektEngine.run(request(filename, autoCorrect, fileContent))
        logEngineOutput(result)

        return result.issues
    }

    private fun request(
        filename: String,
        autoCorrect: Boolean,
        fileContent: String?,
    ) = DetektRunRequest(
        filePath = filename,
        projectBasePath = project.guessProjectDir()?.canonicalPath,
        configPaths = configPaths().map { it.toString() },
        pluginPaths = pluginPaths().map { it.toString() },
        baselinePath = baseline()?.toString(),
        autoCorrect = autoCorrect,
        activateAllRules = settings.enableAllRules,
        buildUponDefaultConfig = settings.buildUponDefaultConfig,
        enableFormatting = settings.enableFormatting,
        redirectChannels = settings.redirectChannels,
        debug = settings.debug,
        fileContent = fileContent,
    )

    private fun logEngineOutput(result: DetektRunResult) {
        result.outputMessages.forEach { logger.info(it) }
        result.errorMessages.forEach { logger.warn(it) }
    }

    fun addToBaseline(baselineId: String) {
        val baselinePath = requireNotNull(baseline())
        detektEngine.addToBaseline(baselinePath.toString(), baselineId)
    }
}
