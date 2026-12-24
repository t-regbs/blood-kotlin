package com.timilehinaregbesola.blood.android

import org.gradle.api.Project
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty

abstract class BloodExtension {
    abstract val mutableBuffers: SetProperty<String>
    abstract val optimizeDebug: Property<Boolean>
}

abstract class MultiplatformBloodExtension : BloodExtension() {
    abstract val namespace: Property<String>
}

internal const val KMP = "org.jetbrains.kotlin.multiplatform"
internal const val KMP_LIBRARY = "com.android.kotlin.multiplatform.library"

internal class BloodModule(project: Project, val options: BloodExtension) {
    val sharedNamespace = (options as? MultiplatformBloodExtension)?.namespace
    private val compiler = project.prepareBloodCompiler()
    private val sources by lazy {
        val sourceSet = when {
            sharedNamespace != null -> "commonMain"
            project.pluginManager.hasPlugin(KMP) || project.pluginManager.hasPlugin(KMP_LIBRARY) -> "androidMain"
            else -> "main"
        }
        project.layout.projectDirectory.dir("src/$sourceSet/blood")
    }
    val name by lazy { project.bloodPackageName(sources) }

    init {
        options.mutableBuffers.convention(emptySet())
        options.optimizeDebug.convention(false)
    }

    fun configure(task: BloodCompilation) {
        task.dependsOn(compiler)
        task.compiler.set(compiler.flatMap { it.executable })
        task.sources.set(sources)
        task.module.set(name)
    }
}
