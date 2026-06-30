package io.gitlab.arturbosch.detekt.idea.engine

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import java.util.Enumeration
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

class IsolatedDetektEngineLoader(
    private val engineLibDirectoryProvider: () -> Path = ::findEngineLibDirectory,
) : DetektEngine, AutoCloseable {

    @Volatile
    private var loadedEngine: LoadedEngine? = null

    override fun run(request: DetektRunRequest): DetektRunResult =
        loaded().withContextClassLoader { engine.run(request) }

    override fun addToBaseline(baselinePath: String, baselineId: String) {
        loaded().withContextClassLoader {
            engine.addToBaseline(baselinePath, baselineId)
        }
    }

    override fun close() {
        synchronized(this) {
            loadedEngine?.classLoader?.close()
            loadedEngine = null
        }
    }

    private fun loaded(): LoadedEngine {
        loadedEngine?.let { return it }
        return synchronized(this) {
            loadedEngine ?: loadEngine().also { loadedEngine = it }
        }
    }

    private fun loadEngine(): LoadedEngine {
        val engineLibDirectory = engineLibDirectoryProvider()
        require(Files.isDirectory(engineLibDirectory)) {
            "detekt engine directory does not exist: $engineLibDirectory"
        }

        val jarUrls = Files.list(engineLibDirectory).use { paths ->
            paths
                .filter { it.isRegularFile() && it.extension == "jar" }
                .sorted(compareBy<Path> { it.name })
                .map { it.toUri().toURL() }
                .toList()
                .toTypedArray()
        }
        require(jarUrls.isNotEmpty()) {
            "detekt engine directory does not contain jars: $engineLibDirectory"
        }

        val classLoader = ChildFirstDetektClassLoader(
            urls = jarUrls,
            parent = DetektEngine::class.java.classLoader,
        )
        val engine = classLoader.loadClass(ENGINE_IMPLEMENTATION_CLASS)
            .getDeclaredConstructor()
            .newInstance() as DetektEngine
        return LoadedEngine(engine, classLoader)
    }

    private inline fun <T> LoadedEngine.withContextClassLoader(action: LoadedEngine.() -> T): T {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = classLoader
        return try {
            action()
        } finally {
            thread.contextClassLoader = previous
        }
    }

    private data class LoadedEngine(
        val engine: DetektEngine,
        val classLoader: ChildFirstDetektClassLoader,
    )

    private class ChildFirstDetektClassLoader(
        urls: Array<URL>,
        parent: ClassLoader,
    ) : URLClassLoader(urls, parent) {

        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let {
                    if (resolve) {
                        resolveClass(it)
                    }
                    return it
                }

                val loadedClass = if (name.shouldLoadChildFirst()) {
                    findClassOrNull(name) ?: super.loadClass(name, false)
                } else {
                    super.loadClass(name, false)
                }

                if (resolve) {
                    resolveClass(loadedClass)
                }
                return loadedClass
            }
        }

        override fun getResource(name: String): URL? {
            return if (name.shouldLoadChildFirst()) {
                findResource(name) ?: super.getResource(name)
            } else {
                super.getResource(name)
            }
        }

        override fun getResources(name: String): Enumeration<URL> {
            if (!name.shouldLoadChildFirst()) {
                return super.getResources(name)
            }

            val childResources = findResources(name).toList()
            val parentResources = super.getResources(name).toList()
            return Collections.enumeration(childResources + parentResources)
        }

        private fun findClassOrNull(name: String): Class<*>? =
            runCatching { findClass(name) }.getOrNull()

        private fun String.shouldLoadChildFirst(): Boolean =
            CHILD_FIRST_PREFIXES.any { startsWith(it) || startsWith(it.replace('.', '/')) }
    }

    private companion object {

        private const val PLUGIN_ID = "detekt"
        private const val ENGINE_LIB_DIRECTORY = "detekt-engine/lib"
        private const val ENGINE_IMPLEMENTATION_CLASS =
            "io.gitlab.arturbosch.detekt.idea.engine.impl.DefaultDetektEngine"

        private val CHILD_FIRST_PREFIXES = listOf(
            "io.gitlab.arturbosch.detekt.idea.engine.impl.",
            "com.intellij.",
            "dev.detekt.",
            "org.jetbrains.kotlin.",
            "kotlin.",
            "kotlinx.coroutines.",
            "org.snakeyaml.",
            "org.slf4j.",
        )

        private fun findEngineLibDirectory(): Path {
            PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))
                ?.pluginPath
                ?.resolve(ENGINE_LIB_DIRECTORY)
                ?.takeIf { Files.isDirectory(it) }
                ?.let { return it }

            val codeSourcePath = Paths.get(
                IsolatedDetektEngineLoader::class.java.protectionDomain.codeSource.location.toURI()
            )
            val pluginRoot = if (codeSourcePath.isRegularFile()) {
                codeSourcePath.parent.parent
            } else {
                codeSourcePath
            }
            return pluginRoot.resolve(ENGINE_LIB_DIRECTORY)
        }
    }
}
