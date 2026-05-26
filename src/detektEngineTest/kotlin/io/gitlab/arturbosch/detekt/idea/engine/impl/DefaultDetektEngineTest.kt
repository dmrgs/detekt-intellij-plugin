package io.gitlab.arturbosch.detekt.idea.engine.impl

import io.gitlab.arturbosch.detekt.idea.DetektIssueDto
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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

    private fun runDetekt(
        source: String = EMPTY_CONSTRUCTOR_SOURCE,
        configPaths: List<Path> = emptyList(),
        baselinePath: Path? = null,
        buildUponDefaultConfig: Boolean = true,
        enableFormatting: Boolean = false,
    ): List<DetektIssueDto> {
        val sourcePath = tempDir.resolve("Sample.kt")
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
