package io.gitlab.arturbosch.detekt.idea

import com.intellij.openapi.components.service
import dev.detekt.test.utils.resourceAsPath
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.engine.IsolatedDetektEngineLoader
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ConfiguredPluginVerificationTest : MockProjectTestCase() {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `runs configured plugin with detekt 2 yaml config`() {
        val engineLibDirectory = engineLibDirectory()
        val configPath = copyResourceToProject("testData/detekt2/detekt.yml", "config/detekt/detekt.yml")
        val sourcePath = copyResourceToProject(
            "testData/detekt2/ConfiguredPluginSample.kt",
            "src/main/kotlin/ConfiguredPluginSample.kt",
        )
        val settings = project.service<DetektPluginSettings>()
        settings.enableDetekt = true
        settings.buildUponDefaultConfig = false
        settings.enableFormatting = false
        settings.configurationFilePaths = listOf(configPath.toString())

        val service = ConfiguredService(
            project,
            IsolatedDetektEngineLoader { engineLibDirectory },
        )

        val issues = service.execute(
            fileContent = sourcePath.readText(),
            filename = sourcePath.toString(),
            autoCorrect = false,
        )

        assertThat(issues).allSatisfy {
            assertThat(it.filePath).endsWith("src/main/kotlin/ConfiguredPluginSample.kt")
        }
        assertThat(issues.map { it.ruleId }).contains(
            "ClassNaming",
            "EmptyCatchBlock",
            "EmptyClassBlock",
            "EmptyDefaultConstructor",
            "EmptyDoWhileBlock",
            "EmptyElseBlock",
            "EmptyFinallyBlock",
            "EmptyForBlock",
            "EmptyFunctionBlock",
            "EmptyIfBlock",
            "EmptyTryBlock",
            "EmptyWhileBlock",
            "ForbiddenComment",
            "FunctionNaming",
            "FunctionParameterNaming",
            "MagicNumber",
            "NestedBlockDepth",
            "ThrowingExceptionsWithoutMessageOrCause",
            "TooGenericExceptionThrown",
            "VariableNaming",
            "WildcardImport",
        )
    }

    private fun engineLibDirectory(): Path {
        val path = Path.of(requireNotNull(System.getProperty("detekt.engine.lib.dir")) {
            "detekt.engine.lib.dir system property must point to the sandboxed detekt engine lib directory"
        })
        require(Files.isDirectory(path)) {
            "detekt engine lib directory does not exist: $path"
        }
        return path
    }

    private fun copyResourceToProject(resourcePath: String, projectRelativePath: String): Path {
        val target = tempDir.resolve(projectRelativePath)
        Files.createDirectories(target.parent)
        target.writeText(resourceAsPath(resourcePath).readText())
        return target
    }
}
