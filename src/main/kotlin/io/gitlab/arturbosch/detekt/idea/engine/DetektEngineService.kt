package io.gitlab.arturbosch.detekt.idea.engine

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service

@Service(Service.Level.PROJECT)
class DetektEngineService : Disposable {

    private val engineLoader = IsolatedDetektEngineLoader()

    val engine: DetektEngine
        get() = engineLoader

    override fun dispose() {
        engineLoader.close()
    }
}
