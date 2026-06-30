package io.gitlab.arturbosch.detekt.idea

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.lang.ASTNode
import com.intellij.lang.annotation.Annotation
import com.intellij.lang.annotation.AnnotationBuilder
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.mock.MockPsiFile
import com.intellij.mock.MockVirtualFile
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import dev.detekt.test.utils.resourceAsPath
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngine
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunResult
import io.gitlab.arturbosch.detekt.idea.intention.AddToBaselineAction
import io.gitlab.arturbosch.detekt.idea.intention.AutoCorrectIntention
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.jetbrains.kotlin.idea.KotlinLanguage
import kotlin.io.path.readText

class DetektAnnotatorTest : KotlinParsingTestCase() {

    @Test
    fun `test returns empty list when detekt is disabled`() {
        assertThat(runAnnotator(enabled = false)).isEmpty()
    }

    @Test
    fun `test report issues when detekt is enabled`() {
        assertThat(runAnnotator(enabled = true)).isNotEmpty
    }

    @Test
    fun `test maps whitespace-only issue range to visible source line`() {
        project.service<DetektPluginSettings>().enableDetekt = true
        val sourceText = resourceAsPath("testData/detekt2/ConfiguredPluginSample.kt").readText()
        val constructorStart = sourceText.indexOf("class EmptyConstructor(")
        val whitespaceStart = constructorStart + "class EmptyConstructor(".length
        val whitespaceEnd = sourceText.indexOf(") {", whitespaceStart)

        val range = visibleDetektIssueTextRange(
            sourceText,
            sourceText.length,
            DetektIssueDto(
                ruleId = "EmptyDefaultConstructor",
                message = "empty constructor",
                description = "empty",
                severity = DetektIssueSeverity.Warning,
                textStart = whitespaceStart,
                textEnd = whitespaceEnd,
                line = 13,
                column = 1,
                filePath = "ConfiguredPluginSample.kt",
                baselineId = "EmptyDefaultConstructor:ConfiguredPluginSample.kt:EmptyConstructor",
                entitySignature = "EmptyConstructor",
            )
        )

        val highlightedText = range.substring(sourceText)
        assertThat(highlightedText).contains("class EmptyConstructor(")
        assertThat(highlightedText).isNotBlank()
    }

    @Test
    fun `test applies detekt issues as editor annotations`() {
        val settings = project.service<DetektPluginSettings>()
        settings.enableDetekt = true
        settings.configurationFilePaths = emptyList()
        val psi = parseFile(resourceAsPath("testData/detekt2/ConfiguredPluginSample.kt"))
        val sourceText = psi.text
        val issueStart = sourceText.indexOf("import java.io.*")
        val issueEnd = issueStart + "import java.io.*".length
        val issue = DetektIssueDto(
            ruleId = "WildcardImport",
            message = "java.io.* is a wildcard import.",
            description = "Wildcard import",
            severity = DetektIssueSeverity.Warning,
            textStart = issueStart,
            textEnd = issueEnd,
            line = 1,
            column = 1,
            filePath = psi.virtualFile.path,
            baselineId = "WildcardImport:ConfiguredPluginSample.kt",
            entitySignature = "import java.io.*",
        )
        val holder = RecordingAnnotationHolder(psi)

        DetektAnnotator().apply(psi, listOf(issue), holder)

        assertThat(holder.annotations).hasSize(1)
        val annotation = holder.annotations.single()
        assertThat(annotation.message).contains("detekt - WildcardImport")
        assertThat(annotation.severity).isEqualTo(HighlightSeverity.WARNING)
        assertThat(sourceText.substring(annotation.startOffset, annotation.endOffset)).isEqualTo("import java.io.*")
        assertThat(annotation.isFileLevelAnnotation).isFalse()
    }

    @Test
    fun `annotator is not allowed to run in dumb mode`() {
        assertThat(DetektAnnotator()).isNotInstanceOf(DumbAware::class.java)
    }

    @Test
    fun `annotator propagates process cancellation from detekt engine`() {
        project.service<DetektPluginSettings>().enableDetekt = true
        val psi = parseFile(resourceAsPath("testData/Poko.kt"))

        assertThatThrownBy {
            DetektAnnotator {
                ConfiguredService(it.project, ThrowingEngine(ProcessCanceledException()))
            }.doAnnotate(psi)
        }.isInstanceOf(ProcessCanceledException::class.java)
    }

    @Test
    fun `apply resolves issue ranges from a single source snapshot`() {
        val sourceText = """
            class First(

            )

            class Second(

            )
        """.trimIndent()
        val psi = CountingPsiFile("Sample.kt", sourceText)
        val firstBlankStart = sourceText.indexOf("\n\n") + 1
        val secondBlankStart = sourceText.lastIndexOf("\n\n") + 1
        val issues = listOf(
            whitespaceIssue("First", firstBlankStart, firstBlankStart + 1),
            whitespaceIssue("Second", secondBlankStart, secondBlankStart + 1),
        )

        DetektAnnotator().apply(psi, issues, RecordingAnnotationHolder(psi))

        assertThat(psi.textReadCount).isEqualTo(1)
    }

    @Test
    fun `detekt intentions do not start in write action`() {
        assertThat(AddToBaselineAction(whitespaceIssue("First", 0, 1)).startInWriteAction()).isFalse()
        assertThat(AutoCorrectIntention().startInWriteAction()).isFalse()
    }

    private fun runAnnotator(enabled: Boolean): List<DetektIssueDto> {
        project.service<DetektPluginSettings>().enableDetekt = enabled
        val psi = parseFile(resourceAsPath("testData/Poko.kt"))
        return DetektAnnotator { ConfiguredService(it.project, FakeDetektEngine()) }.doAnnotate(psi)
    }

    private fun whitespaceIssue(name: String, start: Int, end: Int) = DetektIssueDto(
        ruleId = "EmptyDefaultConstructor",
        message = "empty constructor",
        description = "empty",
        severity = DetektIssueSeverity.Warning,
        textStart = start,
        textEnd = end,
        line = 1,
        column = 1,
        filePath = "Sample.kt",
        baselineId = "EmptyDefaultConstructor:Sample.kt:$name",
        entitySignature = name,
    )

    private inner class CountingPsiFile(
        name: String,
        private val fileText: String,
    ) : MockPsiFile(MockVirtualFile(name, fileText), PsiManager.getInstance(project)) {

        var textReadCount = 0

        override fun getText(): String {
            textReadCount++
            return fileText
        }

        override fun getTextLength(): Int = fileText.length

        init {
            putUserData(TEST_KOTLIN_LANGUAGE_ID_KEY, KotlinLanguage.INSTANCE.id)
        }
    }

    private class ThrowingEngine(
        private val error: RuntimeException,
    ) : DetektEngine {

        override fun run(request: DetektRunRequest): DetektRunResult {
            throw error
        }

        override fun addToBaseline(baselinePath: String, baselineId: String) = Unit
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private class RecordingAnnotationHolder(
        private val psiFile: PsiFile,
    ) : AnnotationHolder {

        val annotations = mutableListOf<Annotation>()

        override fun newAnnotation(severity: HighlightSeverity, message: String): AnnotationBuilder =
            RecordingAnnotationBuilder(this, severity, message)

        override fun newSilentAnnotation(severity: HighlightSeverity): AnnotationBuilder =
            RecordingAnnotationBuilder(this, severity, "")

        override fun createErrorAnnotation(element: PsiElement, message: String?): Annotation =
            createAnnotation(HighlightSeverity.ERROR, element.textRange, message)

        override fun createErrorAnnotation(node: ASTNode, message: String?): Annotation =
            createAnnotation(HighlightSeverity.ERROR, node.textRange, message)

        override fun createErrorAnnotation(range: TextRange, message: String?): Annotation =
            createAnnotation(HighlightSeverity.ERROR, range, message)

        override fun createWarningAnnotation(element: PsiElement, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WARNING, element.textRange, message)

        override fun createWarningAnnotation(node: ASTNode, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WARNING, node.textRange, message)

        override fun createWarningAnnotation(range: TextRange, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WARNING, range, message)

        override fun createWeakWarningAnnotation(element: PsiElement, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WEAK_WARNING, element.textRange, message)

        override fun createWeakWarningAnnotation(node: ASTNode, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WEAK_WARNING, node.textRange, message)

        override fun createWeakWarningAnnotation(range: TextRange, message: String?): Annotation =
            createAnnotation(HighlightSeverity.WEAK_WARNING, range, message)

        override fun createInfoAnnotation(element: PsiElement, message: String?): Annotation =
            createAnnotation(HighlightSeverity.INFORMATION, element.textRange, message)

        override fun createInfoAnnotation(node: ASTNode, message: String?): Annotation =
            createAnnotation(HighlightSeverity.INFORMATION, node.textRange, message)

        override fun createInfoAnnotation(range: TextRange, message: String?): Annotation =
            createAnnotation(HighlightSeverity.INFORMATION, range, message)

        override fun createAnnotation(severity: HighlightSeverity, range: TextRange, message: String?): Annotation =
            createAnnotation(severity, range, message, message)

        override fun createAnnotation(
            severity: HighlightSeverity,
            range: TextRange,
            message: String?,
            tooltip: String?,
        ): Annotation {
            val annotation = Annotation(range.startOffset, range.endOffset, severity, message, tooltip)
            annotations += annotation
            return annotation
        }

        override fun getCurrentAnnotationSession() = com.intellij.lang.annotation.AnnotationSession(psiFile)

        override fun isBatchMode(): Boolean = false
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private class RecordingAnnotationBuilder(
        private val holder: RecordingAnnotationHolder,
        private val severity: HighlightSeverity,
        private val message: String,
    ) : AnnotationBuilder {

        private var range = TextRange.EMPTY_RANGE
        private var isFileLevel = false

        override fun range(range: TextRange): AnnotationBuilder = apply {
            this.range = range
        }

        override fun range(node: ASTNode): AnnotationBuilder = range(node.textRange)

        override fun range(element: PsiElement): AnnotationBuilder = range(element.textRange)

        override fun afterEndOfLine(): AnnotationBuilder = this

        override fun fileLevel(): AnnotationBuilder = apply {
            isFileLevel = true
        }

        override fun gutterIconRenderer(renderer: com.intellij.openapi.editor.markup.GutterIconRenderer) = this

        override fun problemGroup(problemGroup: com.intellij.lang.annotation.ProblemGroup) = this

        override fun enforcedTextAttributes(attributes: com.intellij.openapi.editor.markup.TextAttributes) = this

        override fun textAttributes(attributes: com.intellij.openapi.editor.colors.TextAttributesKey) = this

        override fun highlightType(highlightType: com.intellij.codeInspection.ProblemHighlightType) = this

        override fun tooltip(tooltip: String): AnnotationBuilder = this

        override fun needsUpdateOnTyping(): AnnotationBuilder = this

        override fun needsUpdateOnTyping(needsUpdateOnTyping: Boolean): AnnotationBuilder = this

        override fun withFix(fix: IntentionAction): AnnotationBuilder = this

        override fun newFix(fix: IntentionAction): AnnotationBuilder.FixBuilder = RecordingFixBuilder(this)

        override fun newLocalQuickFix(
            fix: com.intellij.codeInspection.LocalQuickFix,
            descriptor: com.intellij.codeInspection.ProblemDescriptor,
        ): AnnotationBuilder.FixBuilder = RecordingFixBuilder(this)

        override fun create() {
            createAnnotation()
        }

        override fun createAnnotation(): Annotation =
            holder.createAnnotation(severity, range, message).apply {
                isFileLevelAnnotation = isFileLevel
            }
    }

    private class RecordingFixBuilder(
        private val builder: AnnotationBuilder,
    ) : AnnotationBuilder.FixBuilder {

        override fun range(range: TextRange): AnnotationBuilder.FixBuilder = this

        override fun key(key: com.intellij.codeInsight.daemon.HighlightDisplayKey): AnnotationBuilder.FixBuilder = this

        override fun batch(): AnnotationBuilder.FixBuilder = this

        override fun universal(): AnnotationBuilder.FixBuilder = this

        override fun registerFix(): AnnotationBuilder = builder
    }
}
