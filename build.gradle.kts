import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.intellijPlatform)
    alias(libs.plugins.versions)
    alias(libs.plugins.github.release)
}

project.group = "io.gitlab.arturbosch.detekt"
project.version = libs.versions.detektIJ.get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

val detektEngine by sourceSets.creating
val detektEngineTestSourceSet = sourceSets.create("detektEngineTest")

configurations.named(detektEngineTestSourceSet.implementationConfigurationName) {
    extendsFrom(configurations.getByName(detektEngine.implementationConfigurationName))
}

configurations.named(detektEngineTestSourceSet.runtimeOnlyConfigurationName) {
    extendsFrom(configurations.getByName(detektEngine.runtimeOnlyConfigurationName))
}

dependencies {
    constraints {
        runtimeOnly(libs.slf4j.api) {
            because("transitive ktlint logging dependency (2.0.3) does not use the module classloader in ServiceLoader")
        }
    }

    add("detektEngineCompileOnly", sourceSets.main.get().output)
    add("detektEngineImplementation", libs.detekt.api)
    add("detektEngineImplementation", libs.detekt.tooling)
    add("detektEngineRuntimeOnly", libs.detekt.core)
    add("detektEngineRuntimeOnly", libs.detekt.rules)
    add("detektEngineRuntimeOnly", libs.detekt.formatting)

    runtimeOnly(kotlin("stdlib"))

    add("detektEngineTestImplementation", sourceSets.main.get().output)
    add("detektEngineTestImplementation", detektEngine.output)
    add("detektEngineTestImplementation", libs.assertj.core)
    add("detektEngineTestImplementation", libs.junit.jupiter)
    add("detektEngineTestRuntimeOnly", libs.junit.platform)

    testImplementation(libs.detekt.testUtils)
    testImplementation(libs.assertj.core)
    testImplementation(libs.junit.jupiter)

    testRuntimeOnly(libs.junit.platform)
    testRuntimeOnly(libs.junit4)

    intellijPlatform {
        intellijIdeaCommunity("2022.3")

        bundledPlugin("com.intellij.java")
        bundledPlugin("org.intellij.intelliLang")
        bundledPlugin("org.jetbrains.kotlin")

        testFramework(TestFrameworkType.Platform)

        pluginVerifier()
    }
}

configurations.testRuntimeClasspath {
    exclude(group = "dev.detekt", module = "detekt-kotlin-analysis-api")
    exclude(group = "dev.detekt", module = "detekt-kotlin-analysis-api-standalone")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-compiler")
}

kotlin {
    jvmToolchain(17)
}

val detektEngineJar by tasks.registering(Jar::class) {
    archiveClassifier.set("detekt-engine")
    from(detektEngine.output)
    exclude("META-INF/plugin.xml")
}

tasks.named<Sync>("prepareSandbox") {
    into("${project.name}/detekt-engine/lib") {
        from(detektEngineJar)
        from(detektEngine.runtimeClasspath) {
            include("*.jar")
        }
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        showStandardStreams = true
        showExceptions = true
        showCauses = true
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.test {
    exclude("**/ConfiguredPluginVerificationTest.class")
}

val detektEngineTest by tasks.registering(Test::class) {
    description = "Runs integration tests for the isolated detekt engine."
    group = "verification"
    testClassesDirs = detektEngineTestSourceSet.output.classesDirs
    classpath = detektEngineTestSourceSet.runtimeClasspath
    shouldRunAfter(tasks.test)
}

tasks.check {
    dependsOn(detektEngineTest)
}

val configuredPluginVerification by tasks.registering(Test::class) {
    description = "Runs a configured plugin verification against the sandboxed detekt engine."
    group = "verification"
    dependsOn(tasks.named("prepareSandbox"), tasks.named("prepareTest"))
    testClassesDirs = tasks.test.get().testClassesDirs
    classpath = tasks.test.get().classpath
    systemProperty(
        "detekt.engine.lib.dir",
        layout.buildDirectory
            .dir("idea-sandbox/IC-2022.3/plugins/${project.name}/detekt-engine/lib")
            .get()
            .asFile
            .absolutePath
    )
    filter {
        includeTestsMatching("io.gitlab.arturbosch.detekt.idea.ConfiguredPluginVerificationTest")
    }
    shouldRunAfter(tasks.test)
}

val prepareDetekt2ManualProject by tasks.registering(Sync::class) {
    description = "Prepares a full Gradle Kotlin project for manual detekt 2 verification in runIde."
    group = "verification"
    val outputDirectory = layout.buildDirectory.dir("manual/detekt2-kotlin-project")
    outputs.upToDateWhen { false }
    doFirst {
        delete(outputDirectory)
    }
    into(outputDirectory)
    from(layout.projectDirectory.dir("src/test/resources/testProjects/detekt2-kotlin-project"))
    from(layout.projectDirectory.file("gradlew")) {
        filePermissions {
            unix("rwxr-xr-x")
        }
    }
    from(layout.projectDirectory.file("gradlew.bat"))
    from(layout.projectDirectory.file("gradle/wrapper/gradle-wrapper.jar")) {
        into("gradle/wrapper")
    }
    from(layout.projectDirectory.file("src/test/resources/testData/detekt2/detekt.yml")) {
        into("config/detekt")
    }
    from(layout.projectDirectory.file("src/test/resources/testData/detekt2/ConfiguredPluginSample.kt")) {
        into("src/main/kotlin")
    }
}

tasks.publishPlugin {
    // This property can be configured via environment variable ORG_GRADLE_PROJECT_intellijPublishToken
    // See: https://docs.gradle.org/current/userguide/build_environment.html#sec:project_properties
    token.set((findProperty("intellijPublishToken") as? String).orEmpty())
    // https://plugins.jetbrains.com/docs/intellij/publishing-plugin.html#specifying-a-release-channel
    // "-beta" is used for pre-releases and https://plugins.jetbrains.com/plugins/beta/list as plugin repository.
    channels.set(listOf(project.version.toString().split('-').getOrElse(1) { "default" }.split('.').first()))
}

intellijPlatform {
    pluginConfiguration {
        name.set("Detekt IntelliJ Plugin")

        ideaVersion {
            untilBuild = provider { null }
        }
    }

    pluginVerification {
        ides { recommended() }
    }
}

githubRelease {
    token((project.findProperty("github.token") as? String).orEmpty())
    owner.set("detekt")
    repo.set("detekt-intellij-plugin")
    targetCommitish.set("main")
    overwrite.set(true)
    dryRun.set(false)
    body.set(
        provider {
            var changelog = project.file("changelog.md").readText()
            val sectionStart = "#### ${project.version}"
            changelog = changelog.substring(changelog.indexOf(sectionStart) + sectionStart.length)
            changelog = changelog.substring(0, changelog.indexOf("#### 1"))
            changelog.trim()
        }
    )
    val distribution = project.layout.buildDirectory
        .file("distributions/Detekt IntelliJ Plugin-${project.version}.zip")
    releaseAssets.setFrom(distribution)
}

tasks.githubRelease.configure {
    dependsOn(tasks.buildPlugin)
}
