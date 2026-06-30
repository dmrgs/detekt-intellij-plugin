package io.gitlab.arturbosch.detekt.idea.engine.impl

import io.gitlab.arturbosch.detekt.idea.DetektIssueDto
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText

class DefaultDetektEngineTest {

    @TempDir
    lateinit var tempDir: Path

    private val engine = DefaultDetektEngine()

    @Test
    fun `runs with detekt 2 default config`() {
        val issues = runDetekt()

        assertThat(issues).anySatisfy {
            assertThat(it.ruleId).isEqualTo("EmptyDefaultConstructor")
        }
    }

    @Test
    fun `runs with detekt 2 custom yaml config`() {
        val config = writeConfig(
            "detekt.yml",
            """
                empty-blocks:
                  active: true
                  EmptyDefaultConstructor:
                    active: false
            """.trimIndent(),
        )

        val issues = runDetekt(configPaths = listOf(config))

        assertThat(issues).noneMatch { it.ruleId == "EmptyDefaultConstructor" }
    }

    @Test
    fun `uses ordered config overrides`() {
        val baseConfig = writeConfig(
            "base.yml",
            """
                empty-blocks:
                  active: true
                  EmptyDefaultConstructor:
                    active: false
            """.trimIndent(),
        )
        val overrideConfig = writeConfig(
            "override.yml",
            """
                empty-blocks:
                  active: true
                  EmptyDefaultConstructor:
                    active: true
            """.trimIndent(),
        )

        val issues = runDetekt(configPaths = listOf(baseConfig, overrideConfig))

        assertThat(issues).anyMatch { it.ruleId == "EmptyDefaultConstructor" }
    }

    @Test
    fun `does not fail on detekt 2 config validation keys during editor analysis`() {
        val config = writeConfig(
            "validation.yml",
            """
                config:
                  validation: true
                  warningsAsErrors: true
                custom-rule-set-from-newer-detekt:
                  active: true
                  NewRule:
                    active: true
                empty-blocks:
                  active: true
                  EmptyDefaultConstructor:
                    active: true
            """.trimIndent(),
        )

        val issues = runDetekt(configPaths = listOf(config))

        assertThat(issues).anyMatch { it.ruleId == "EmptyDefaultConstructor" }
    }

    @Test
    fun `suppresses issues from baseline`() {
        val baselineId = runDetekt()
            .single { it.ruleId == "EmptyDefaultConstructor" }
            .baselineId
        val baseline = writeConfig(
            "baseline.xml",
            """
                <?xml version="1.0" encoding="UTF-8"?>
                <SmellBaseline>
                    <ManuallySuppressedIssues>
                    </ManuallySuppressedIssues>
                    <CurrentIssues>
                        <ID>$baselineId</ID>
                    </CurrentIssues>
                </SmellBaseline>
            """.trimIndent(),
        )

        val issues = runDetekt(baselinePath = baseline)

        assertThat(issues).noneMatch { it.ruleId == "EmptyDefaultConstructor" }
    }

    @Test
    fun `toggles ktlint formatting rules`() {
        val config = writeConfig(
            "formatting.yml",
            """
                ktlint:
                  active: true
                  NoTrailingSpaces:
                    active: true
            """.trimIndent(),
        )

        val disabledIssues = runDetekt(
            source = FORMATTING_SOURCE,
            configPaths = listOf(config),
            enableFormatting = false,
        )
        val enabledIssues = runDetekt(
            source = FORMATTING_SOURCE,
            configPaths = listOf(config),
            enableFormatting = true,
        )

        assertThat(disabledIssues).noneMatch { it.ruleId == "NoTrailingSpaces" }
        assertThat(enabledIssues).anyMatch { it.ruleId == "NoTrailingSpaces" }
    }

    @Test
    fun `uses source content snapshot when provided`() {
        val issues = runDetekt(
            source = "package testData\n\nclass Clean",
            fileContent = EMPTY_CONSTRUCTOR_SOURCE,
        )

        assertThat(issues).anySatisfy {
            assertThat(it.ruleId).isEqualTo("EmptyDefaultConstructor")
            assertThat(it.filePath).isEqualTo(tempDir.resolve("Sample.kt").toString())
        }
    }

    @Test
    fun `preserves project relative path for source content snapshot`() {
        val config = writeConfig(
            "detekt.yml",
            """
                empty-blocks:
                  active: true
                  EmptyDefaultConstructor:
                    active: true
                    excludes:
                      - '**/generated/**'
            """.trimIndent(),
        )

        val issues = runDetekt(
            source = "package testData\n\nclass Clean",
            sourcePath = tempDir.resolve("src/generated/Sample.kt"),
            fileContent = EMPTY_CONSTRUCTOR_SOURCE,
            configPaths = listOf(config),
        )

        assertThat(issues).noneMatch { it.ruleId == "EmptyDefaultConstructor" }
    }

    @Test
    fun `rewrites source content snapshot paths in captured output`() {
        val sourcePath = tempDir.resolve("Sample.kt")
        sourcePath.writeText("package testData\n\nclass Clean")

        val result = engine.run(
            DetektRunRequest(
                filePath = sourcePath.toString(),
                projectBasePath = tempDir.toString(),
                configPaths = emptyList(),
                pluginPaths = emptyList(),
                baselinePath = null,
                autoCorrect = false,
                activateAllRules = false,
                buildUponDefaultConfig = true,
                enableFormatting = false,
                redirectChannels = true,
                debug = false,
                fileContent = EMPTY_CONSTRUCTOR_SOURCE,
            )
        )

        val output = result.outputMessages.joinToString("\n")
        assertThat(output).contains(sourcePath.toString())
        assertThat(output).doesNotContain("detekt-intellij-analysis")
    }

    @Test
    fun `bounds captured detekt output messages`() {
        val output = BoundedMessageAppendable(maxMessages = 2, maxChars = 10)

        output.append("12345")
        output.append("67890")
        output.append("ignored")

        assertThat(output.messages()).containsExactly(
            "12345",
            "67890",
            "detekt output truncated: 1 message(s) omitted.",
        )
    }

    @Test
    fun `bounds captured detekt output characters`() {
        val output = BoundedMessageAppendable(maxMessages = 10, maxChars = 5)

        output.append("1234567890")

        assertThat(output.messages()).containsExactly(
            "12345",
            "detekt output truncated: 1 message(s) omitted.",
        )
    }

    private fun runDetekt(
        source: String = EMPTY_CONSTRUCTOR_SOURCE,
        sourcePath: Path = tempDir.resolve("Sample.kt"),
        fileContent: String? = null,
        configPaths: List<Path> = emptyList(),
        baselinePath: Path? = null,
        buildUponDefaultConfig: Boolean = true,
        enableFormatting: Boolean = false,
    ): List<DetektIssueDto> {
        sourcePath.parent?.let { Files.createDirectories(it) }
        sourcePath.writeText(source)

        return engine.run(
            DetektRunRequest(
                filePath = sourcePath.toString(),
                projectBasePath = tempDir.toString(),
                configPaths = configPaths.map { it.toString() },
                pluginPaths = emptyList(),
                baselinePath = baselinePath?.toString(),
                autoCorrect = false,
                activateAllRules = false,
                buildUponDefaultConfig = buildUponDefaultConfig,
                enableFormatting = enableFormatting,
                redirectChannels = true,
                debug = false,
                fileContent = fileContent,
            )
        ).issues
    }

    private fun writeConfig(name: String, content: String): Path =
        tempDir.resolve(name).also { it.writeText(content) }

    private companion object {

        private val EMPTY_CONSTRUCTOR_SOURCE = """
            package testData

            class Poko(

            ) {
            }
        """.trimIndent()

        private val FORMATTING_SOURCE = "fun main() {    \n}\n"
    }
}
