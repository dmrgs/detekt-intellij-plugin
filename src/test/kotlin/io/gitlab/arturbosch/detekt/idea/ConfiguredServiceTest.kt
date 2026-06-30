package io.gitlab.arturbosch.detekt.idea

import com.intellij.openapi.components.service
import dev.detekt.test.utils.resourceAsPath
import io.gitlab.arturbosch.detekt.idea.config.DetektPluginSettings
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngine
import io.gitlab.arturbosch.detekt.idea.engine.DetektEngineService
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunRequest
import io.gitlab.arturbosch.detekt.idea.engine.DetektRunResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.io.path.readText

class ConfiguredServiceTest : MockProjectTestCase() {

    @Test
    fun `non configured plugin has no problems`() {
        val service = ConfiguredService(project)

        val problems = service.validate()

        assertThat(problems).isEmpty()
    }

    @Test
    fun `invalid config found`() {
        val settings = project.service<DetektPluginSettings>()
        settings.configurationFilePaths = mutableListOf("example")

        val problems = ConfiguredService(project).validate()

        assertThat(problems).hasSize(1)
        assertThat(problems.first()).contains("Configuration file")
        assertThat(problems.first()).contains("does not exist")
    }

    @Test
    fun `invalid baseline file found`() {
        val settings = project.service<DetektPluginSettings>()
        settings.baselinePath = "example"

        val problems = ConfiguredService(project).validate()

        assertThat(problems).hasSize(1)
        assertThat(problems.first()).contains("baseline file")
        assertThat(problems.first()).contains("does not exist")
    }

    @Test
    fun `invalid plugin found`() {
        val settings = project.service<DetektPluginSettings>()
        settings.pluginJarPaths = mutableListOf("example")

        val problems = ConfiguredService(project).validate()

        assertThat(problems).hasSize(1)
        assertThat(problems.first()).contains("Plugin jar")
        assertThat(problems.first()).contains("does not exist")
    }

    @Test
    fun `expect detekt runs successfully`() {
        val service = ConfiguredService(project, FakeDetektEngine())
        val testPath = resourceAsPath("testData/Poko.kt")

        assertThat(
            service.execute(
                testPath.readText(),
                testPath.toString(),
                autoCorrect = false
            )
        ).isNotEmpty
    }

    @Test
    fun `special fragments are excluded from analysis`() {
        val service = ConfiguredService(project, FakeDetektEngine())

        assertThat(service.execute("", SPECIAL_FILENAME_FOR_DEBUGGING, false)).isEmpty()
        assertThat(service.execute("", SPECIAL_FILENAME_AI_SNIPPED, false)).isEmpty()
    }

    @Test
    fun `default configured services share the project detekt engine`() {
        val projectEngine = project.service<DetektEngineService>().engine

        assertThat(ConfiguredService(project).detektEngineForTest()).isSameAs(projectEngine)
        assertThat(ConfiguredService(project).detektEngineForTest()).isSameAs(projectEngine)
    }

    @Test
    fun `source content is included in editor analysis request`() {
        val engine = CapturingEngine()
        val service = ConfiguredService(project, engine)

        service.execute("class First", "/tmp/Sample.kt", autoCorrect = false)

        assertThat(engine.requests.single().fileContent).isEqualTo("class First")
    }

    @Test
    fun `disk analysis request does not include source content`() {
        val engine = CapturingEngine()
        val service = ConfiguredService(project, engine)

        service.executeFile("/tmp/Sample.kt", autoCorrect = false)

        assertThat(engine.requests.single().fileContent).isNull()
    }

    @Test
    fun `auto correct analysis request does not include source content`() {
        val engine = CapturingEngine()
        val service = ConfiguredService(project, engine)

        service.execute("class First", "/tmp/Sample.kt", autoCorrect = true)

        assertThat(engine.requests.single().autoCorrect).isTrue()
        assertThat(engine.requests.single().fileContent).isNull()
    }

    private fun ConfiguredService.detektEngineForTest(): DetektEngine {
        val field = ConfiguredService::class.java.getDeclaredField("detektEngine")
        field.isAccessible = true
        return field.get(this) as DetektEngine
    }

    private class CapturingEngine : DetektEngine {

        val requests = mutableListOf<DetektRunRequest>()

        override fun run(request: DetektRunRequest): DetektRunResult {
            requests += request
            return DetektRunResult(emptyList())
        }

        override fun addToBaseline(baselinePath: String, baselineId: String) = Unit
    }
}
