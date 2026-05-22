package io.gitlab.arturbosch.detekt.idea.problems

import com.intellij.analysis.problemsView.FileProblem
import com.intellij.codeHighlighting.HighlightDisplayLevel
import com.intellij.openapi.vfs.VirtualFile
import io.gitlab.arturbosch.detekt.idea.DetektIssueDto
import io.gitlab.arturbosch.detekt.idea.DetektIssueSeverity
import javax.swing.Icon

class DetektProblem(
    override val provider: DetektProblemsProvider,
    override val file: VirtualFile,
    private val issue: DetektIssueDto,
) : FileProblem {

    override val text: String
        get() = issue.message

    override val description: String
        get() = issue.description

    override val group: String
        get() = issue.ruleId

    override val icon: Icon
        get() = when (issue.severity) {
            DetektIssueSeverity.Error -> HighlightDisplayLevel.ERROR.icon
            DetektIssueSeverity.Warning -> HighlightDisplayLevel.WARNING.icon
            DetektIssueSeverity.Info -> HighlightDisplayLevel.WEAK_WARNING.icon
        }

    override val line: Int
        get() = issue.line - 1

    override val column: Int
        get() = issue.column - 1
}
