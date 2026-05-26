package io.gitlab.arturbosch.detekt.idea

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.intention.AddToBaselineAction
import io.gitlab.arturbosch.detekt.idea.util.isDetektEnabled
import io.gitlab.arturbosch.detekt.idea.util.showNotification
import org.jetbrains.kotlin.idea.KotlinLanguage

class DetektAnnotator(
    private val serviceFactory: (PsiFile) -> ConfiguredService = { ConfiguredService(it.project) },
) : ExternalAnnotator<PsiFile, List<DetektIssueDto>>(), DumbAware {

    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): PsiFile {
        logIfDebug(file) {
            "Collecting detekt editor annotation information for ${file.virtualFile?.path ?: file.name}; " +
                "language=${file.language.id}; hasErrors=$hasErrors"
        }
        return file
    }

    override fun collectInformation(file: PsiFile): PsiFile {
        logIfDebug(file) {
            "Collecting detekt editor annotation information for ${file.virtualFile?.path ?: file.name}; " +
                "language=${file.language.id}"
        }
        return file
    }

    override fun doAnnotate(collectedInfo: PsiFile): List<DetektIssueDto> {
        logIfDebug(collectedInfo) {
            val settings = collectedInfo.project.service<DetektPluginSettings>()
            "Running detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}; " +
                "enabled=${settings.enableDetekt}; " +
                "language=${collectedInfo.language.id}; " +
                "buildUponDefaultConfig=${settings.buildUponDefaultConfig}; " +
                "configs=${settings.configurationFilePaths}"
        }

        if (!collectedInfo.project.isDetektEnabled()) {
            logIfDebug(collectedInfo) {
                "Skipping detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}: detekt disabled"
            }
            return emptyList()
        }

        if (!isKotlinFile(collectedInfo)) {
            logIfDebug(collectedInfo) {
                "Skipping detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}: " +
                    "not a Kotlin file (${collectedInfo.language.id})"
            }
            return emptyList()
        }

        val service = serviceFactory(collectedInfo)
        val problems = service.validate()

        return if (problems.isNotEmpty()) {
            logIfDebug(collectedInfo) {
                "Skipping detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}: " +
                    "configuration problems=${problems.joinToString()}"
            }
            showNotification(problems, collectedInfo.project)
            emptyList()
        } else {
            service.execute(collectedInfo, autoCorrect = false).also { issues ->
                logIfDebug(collectedInfo) {
                    "Finished detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}: " +
                        "${issues.size} issue(s)"
                }
            }
        }
    }

    private fun isKotlinFile(psiFile: PsiFile): Boolean =
        psiFile.language.id == KotlinLanguage.INSTANCE.id ||
            psiFile.getUserData(TEST_KOTLIN_LANGUAGE_ID_KEY) == KotlinLanguage.INSTANCE.id

    override fun apply(
        file: PsiFile,
        annotationResult: List<DetektIssueDto>,
        holder: AnnotationHolder,
    ) {
        val settings = file.project.service<DetektPluginSettings>()
        if (settings.debug && annotationResult.isNotEmpty()) {
            logger.info("Applying ${annotationResult.size} detekt editor annotations to ${file.virtualFile?.path ?: file.name}")
        }
        val hasCustomConfig = settings.configurationFilePaths.isNotEmpty()
        for (issue in annotationResult) {
            val textRange = file.visibleDetektIssueTextRange(issue)
            val message = buildString {
                append("detekt - ")
                append(issue.ruleId)
                append(": ")
                append(issue.message)
            }
            val severity = getSeverity(issue, hasCustomConfig, settings.treatAsErrors)
            val annotationBuilder = holder.newAnnotation(severity, message)
                .range(textRange)

            if (textRange == file.textRange) {
                annotationBuilder.fileLevel()
            }

            annotationBuilder.withFix(AddToBaselineAction(issue))

            annotationBuilder.create()
        }
    }

    private fun getSeverity(issue: DetektIssueDto, hasCustomConfig: Boolean, treatAsError: Boolean): HighlightSeverity {
        if (treatAsError) {
            return HighlightSeverity.ERROR
        }

        if (!hasCustomConfig) {
            return HighlightSeverity.WARNING
        }

        return when (issue.severity) {
            DetektIssueSeverity.Error -> HighlightSeverity.ERROR
            DetektIssueSeverity.Warning -> HighlightSeverity.WARNING
            DetektIssueSeverity.Info -> HighlightSeverity.WEAK_WARNING
        }
    }
}

private val logger = logger<DetektAnnotator>()

private inline fun logIfDebug(file: PsiFile, message: () -> String) {
    if (file.project.service<DetektPluginSettings>().debug) {
        logger.info(message())
    }
}

internal fun PsiFile.visibleDetektIssueTextRange(issue: DetektIssueDto): TextRange {
    return visibleDetektIssueTextRange(text, textLength, issue)
}

internal fun visibleDetektIssueTextRange(text: String, textLength: Int, issue: DetektIssueDto): TextRange {
    val start = issue.textStart.coerceIn(0, textLength)
    val end = issue.textEnd.coerceIn(start, textLength)
    val initialRange = TextRange.create(start, end)

    if (!initialRange.substring(text).isBlank()) {
        return initialRange
    }

    val visibleLineRange = visibleLineRangeNear(text, textLength, start)
    return visibleLineRange ?: initialRange
}

private fun visibleLineRangeNear(text: String, textLength: Int, offset: Int): TextRange? {
    val currentLineStart = text.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { it + 1 }
    val previousLineRange = generateSequence(currentLineStart) { lineStart ->
        if (lineStart == 0) {
            null
        } else {
            text.lastIndexOf('\n', lineStart - 2).let { it + 1 }
        }
    }.mapNotNull { trimmedLineRange(text, textLength, it) }
        .firstOrNull()

    if (previousLineRange != null) {
        return previousLineRange
    }

    return generateSequence(currentLineStart) { lineStart ->
        val lineEnd = text.indexOf('\n', lineStart).takeIf { it >= 0 } ?: return@generateSequence null
        (lineEnd + 1).takeIf { it < textLength }
    }.mapNotNull { trimmedLineRange(text, textLength, it) }
        .firstOrNull()
}

private fun trimmedLineRange(text: String, textLength: Int, lineStart: Int): TextRange? {
    val lineEnd = text.indexOf('\n', lineStart).takeIf { it >= 0 } ?: textLength
    val line = text.substring(lineStart, lineEnd)
    val firstVisible = line.indexOfFirst { !it.isWhitespace() }
    if (firstVisible < 0) {
        return null
    }

    val lastVisible = line.indexOfLast { !it.isWhitespace() }
    return TextRange.create(lineStart + firstVisible, lineStart + lastVisible + 1)
}
