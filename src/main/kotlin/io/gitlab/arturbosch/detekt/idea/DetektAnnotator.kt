package io.gitlab.arturbosch.detekt.idea

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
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

    override fun collectInformation(file: PsiFile): PsiFile = file

    override fun doAnnotate(collectedInfo: PsiFile): List<DetektIssueDto> {
        if (
            !collectedInfo.project.isDetektEnabled() ||
            !isKotlinFile(collectedInfo)
        ) {
            return emptyList()
        }

        val service = serviceFactory(collectedInfo)
        val problems = service.validate()

        return if (problems.isNotEmpty()) {
            showNotification(problems, collectedInfo.project)
            emptyList()
        } else {
            service.execute(collectedInfo, autoCorrect = false)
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
        val hasCustomConfig = settings.configurationFilePaths.isNotEmpty()
        for (issue in annotationResult) {
            val textRange = TextRange.create(issue.textStart, issue.textEnd)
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
