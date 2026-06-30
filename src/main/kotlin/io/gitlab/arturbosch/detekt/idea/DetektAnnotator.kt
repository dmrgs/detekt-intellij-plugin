package io.gitlab.arturbosch.detekt.idea

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.intention.AddToBaselineAction
import io.gitlab.arturbosch.detekt.idea.util.isDetektEnabled
import io.gitlab.arturbosch.detekt.idea.util.showNotification
import org.jetbrains.kotlin.idea.KotlinLanguage

class DetektAnnotator(
    private val serviceFactory: (PsiFile) -> ConfiguredService = { ConfiguredService(it.project) },
) : ExternalAnnotator<PsiFile, List<DetektIssueDto>>() {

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

        if (collectedInfo.project.getService(DumbService::class.java)?.isDumb == true) {
            logIfDebug(collectedInfo) {
                "Skipping detekt editor annotation for ${collectedInfo.virtualFile?.path ?: collectedInfo.name}: dumb mode"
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
        val rangeResolver = VisibleTextRangeResolver(file.text)
        for (issue in annotationResult) {
            val textRange = rangeResolver.visibleDetektIssueTextRange(issue)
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
    return VisibleTextRangeResolver(text).visibleDetektIssueTextRange(issue)
}

internal fun visibleDetektIssueTextRange(text: String, textLength: Int, issue: DetektIssueDto): TextRange {
    return VisibleTextRangeResolver(text.take(textLength)).visibleDetektIssueTextRange(issue)
}

internal class VisibleTextRangeResolver(private val text: String) {

    private val textLength = text.length
    private val lineStarts = buildLineStarts()
    private val visibleLineRanges = buildVisibleLineRanges()
    private val previousVisibleLineRanges = buildPreviousVisibleLineRanges()
    private val nextVisibleLineRanges = buildNextVisibleLineRanges()

    fun visibleDetektIssueTextRange(issue: DetektIssueDto): TextRange {
        val start = issue.textStart.coerceIn(0, textLength)
        val end = issue.textEnd.coerceIn(start, textLength)
        val initialRange = TextRange.create(start, end)

        if (hasVisibleCharacter(start, end)) {
            return initialRange
        }

        return visibleLineRangeNear(start) ?: initialRange
    }

    private fun buildLineStarts(): IntArray {
        val starts = mutableListOf(0)
        text.forEachIndexed { index, char ->
            if (char == '\n' && index + 1 < textLength) {
                starts += index + 1
            }
        }
        return starts.toIntArray()
    }

    private fun hasVisibleCharacter(start: Int, end: Int): Boolean {
        for (index in start until end) {
            if (!text[index].isWhitespace()) {
                return true
            }
        }
        return false
    }

    private fun visibleLineRangeNear(offset: Int): TextRange? {
        val currentLineIndex = lineIndex(offset)
        return previousVisibleLineRanges[currentLineIndex]
            ?: nextVisibleLineRanges.getOrNull(currentLineIndex + 1)
    }

    private fun buildVisibleLineRanges(): Array<TextRange?> =
        Array(lineStarts.size) { lineIndex ->
            val lineStart = lineStarts[lineIndex]
            val lineEnd = if (lineIndex + 1 < lineStarts.size) {
                (lineStarts[lineIndex + 1] - 1).coerceAtLeast(lineStart)
            } else {
                textLength
            }

            var firstVisible = lineStart
            while (firstVisible < lineEnd && text[firstVisible].isWhitespace()) {
                firstVisible++
            }
            if (firstVisible >= lineEnd) {
                return@Array null
            }

            var lastVisible = lineEnd - 1
            while (lastVisible >= firstVisible && text[lastVisible].isWhitespace()) {
                lastVisible--
            }
            TextRange.create(firstVisible, lastVisible + 1)
        }

    private fun buildPreviousVisibleLineRanges(): Array<TextRange?> {
        var previousVisibleLineRange: TextRange? = null
        return Array(lineStarts.size) { lineIndex ->
            previousVisibleLineRange = visibleLineRanges[lineIndex] ?: previousVisibleLineRange
            previousVisibleLineRange
        }
    }

    private fun buildNextVisibleLineRanges(): Array<TextRange?> {
        var nextVisibleLineRange: TextRange? = null
        val ranges = arrayOfNulls<TextRange>(lineStarts.size)
        for (lineIndex in lineStarts.lastIndex downTo 0) {
            nextVisibleLineRange = visibleLineRanges[lineIndex] ?: nextVisibleLineRange
            ranges[lineIndex] = nextVisibleLineRange
        }
        return ranges
    }

    private fun lineIndex(offset: Int): Int {
        if (lineStarts.isEmpty()) {
            return 0
        }

        val normalizedOffset = offset.coerceIn(0, textLength)
        val exactIndex = lineStarts.binarySearch(normalizedOffset)
        return if (exactIndex >= 0) {
            exactIndex
        } else {
            (-exactIndex - 2).coerceAtLeast(0)
        }
    }

}
