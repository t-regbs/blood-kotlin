package com.timiaregbesola.blood.android

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.targets.js.KotlinWasmTargetType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinWasmTargetDsl
import org.jetbrains.kotlin.gradle.targets.jvm.KotlinJvmTarget

class BloodMultiplatformPlugin : Plugin<Project> {
    override fun apply(project: Project) = with(project) {
        check(!pluginManager.hasPlugin("com.timiaregbesola.blood.android")) {
            "Use com.timiaregbesola.blood alone in a shared module. It also configures Android."
        }
        val options = extensions.create("blood", MultiplatformBloodExtension::class.java)
        options.namespace.convention("blood")
        val module = BloodModule(project, options)
        registerAndroidTargets(module)
        pluginManager.withPlugin(KMP) {
            configureTargets(project, module)
        }
        afterEvaluate {
            check(pluginManager.hasPlugin(KMP)) {
                "Apply org.jetbrains.kotlin.multiplatform in this module or use com.timiaregbesola.blood.android."
            }
        }
    }

    private class TargetTasks(private val project: Project, private val module: BloodModule) {
        private val tasks = project.tasks
        private val name = module.name
        private val namespace = requireNotNull(module.sharedNamespace)
        private val out = project.layout.buildDirectory.dir("intermediates/blood/kmp")
        private val generated = project.layout.buildDirectory.dir("generated/blood/kmp")
        private val host = tasks.register("compileBloodHost", CompileBloodHost::class.java) { configure(it, "host") }
        val bindings = tasks.register("generateSharedBloodBindings", GenerateSharedBindings::class.java) {
            it.header.set(host.flatMap { task -> task.header })
            it.module.set(name)
            it.namespace.set(namespace)
            it.buffers.set(module.options.mutableBuffers)
            it.commonDir.set(generated.map { dir -> dir.dir("common") })
            it.jvmDir.set(generated.map { dir -> dir.dir("jvm") })
            it.appleDir.set(generated.map { dir -> dir.dir("apple") })
            it.jni.set(out.map { dir -> dir.file("host/bindings.c") })
        }
        val desktop by lazy {
            tasks.register("linkBloodDesktop", LinkBloodDesktop::class.java) {
                project.configureDesktopToolchain(it)
                it.header.set(host.flatMap { task -> task.header })
                it.library.set(host.flatMap { task -> task.library })
                it.source.set(bindings.flatMap { task -> task.jni })
                it.namespace.set(namespace)
                it.module.set(name)
                it.resources.set(generated.map { dir -> dir.dir("jvmResources") })
            }
        }
        val wasm by lazy {
            val linker = project.prepareWasmLinker()
            val binary = tasks.register("compileBloodWasm", CompileBloodWasm::class.java) {
                configure(it, "wasm", wasm = true)
                it.dependsOn(linker)
                it.linker.set(linker.flatMap { task -> task.executable })
            }
            tasks.register("generateWasmBloodBindings", GenerateWasmBindings::class.java) {
                it.wasm.set(binary.flatMap { task -> task.library })
                it.header.set(binary.flatMap { task -> task.header })
                it.namespace.set(namespace)
                it.module.set(name)
                it.buffers.set(module.options.mutableBuffers)
                it.kotlinDir.set(generated.map { dir -> dir.dir("wasm") })
            }
        }

        private fun configure(task: BloodCompilation, target: String, wasm: Boolean = false) {
            module.configure(task)
            task.store.set(out.map { it.dir("$target/store") })
            task.header.set(out.zip(name) { dir, pkg -> dir.file("$target/$pkg.h") })
            task.library.set(out.zip(name) { dir, pkg ->
                dir.file(if (wasm) "$target/$pkg.wasm" else "$target/lib$pkg.a")
            })
        }

        fun configureNative(target: KotlinNativeTarget) {
            // Explicit triples make a higher minimum iOS version fail CI during compiler upgrades.
            val triple = when (target.konanTarget.name) {
                "macos_arm64" -> null
                "ios_arm64" -> "arm64-apple-ios17.4"
                "ios_simulator_arm64" -> "arm64-apple-ios17.4-simulator"
                else -> unsupported(target.name)
            }
            val archive = if (triple == null) {
                host
            } else {
                val suffix = target.name.replaceFirstChar { it.uppercaseChar() }
                tasks.register("compileBlood$suffix", CompileBloodHost::class.java) {
                    configure(it, target.name)
                    it.target.set(triple)
                }
            }
            configureMacNative(project, target, archive, namespace)
            target.compilations.named("main").configure {
                it.defaultSourceSet.kotlin.srcDir(bindings.flatMap { task -> task.appleDir })
            }
        }
    }

    private fun configureTargets(project: Project, module: BloodModule) {
        val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
        val tasks = TargetTasks(project, module)
        kotlin.sourceSets.named("commonMain").configure {
            it.kotlin.srcDir(tasks.bindings.flatMap { task -> task.commonDir })
        }
        kotlin.targets.all { target ->
            when (target.platformType) {
                KotlinPlatformType.common, KotlinPlatformType.androidJvm -> Unit
                KotlinPlatformType.jvm -> {
                    // AGP 8 also reports its Android KMP target as jvm.
                    if (target !is KotlinJvmTarget) return@all
                    val bridge = tasks.desktop
                    target.compilations.named("main").configure {
                        it.defaultSourceSet.kotlin.srcDir(tasks.bindings.flatMap { task -> task.jvmDir })
                        it.defaultSourceSet.resources.srcDir(bridge.flatMap { task -> task.resources })
                    }
                }
                KotlinPlatformType.native -> tasks.configureNative(target as KotlinNativeTarget)
                KotlinPlatformType.wasm -> {
                    if ((target as KotlinWasmTargetDsl).wasmTargetType != KotlinWasmTargetType.JS) unsupported(target.name)
                    val wrapper = tasks.wasm
                    target.compilations.named("main").configure {
                        it.defaultSourceSet.kotlin.srcDir(wrapper.flatMap { task -> task.kotlinDir })
                    }
                }
                else -> unsupported(target.name)
            }
        }
    }
}

private fun unsupported(target: String): Nothing = throw GradleException(
    "Blood does not support '$target'. Supported targets are Android, JVM on Apple Silicon, " +
        "macosArm64, iosArm64, iosSimulatorArm64 and wasmJs."
)
