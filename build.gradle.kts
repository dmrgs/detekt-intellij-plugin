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
