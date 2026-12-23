package com.timilehinaregbesola.blood.android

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
        check(!pluginManager.hasPlugin("com.timilehinaregbesola.blood.android")) {
            "Use com.timilehinaregbesola.blood alone in a shared module. It also configures Android."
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
                "Apply org.jetbrains.kotlin.multiplatform in this module or use com.timilehinaregbesola.blood.android."
            }
        }
        Unit
    }

    private fun configureTargets(project: Project, module: BloodModule) = with(project) {
        val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
        val name = module.name
        val ns = requireNotNull(module.sharedNamespace)
        val out = layout.buildDirectory.dir("intermediates/blood/kmp")
        val generated = layout.buildDirectory.dir("generated/blood/kmp")
        fun configure(task: BloodCompilation, target: String, wasm: Boolean = false) {
            module.configure(task)
            task.store.set(out.map { it.dir("$target/store") })
            task.header.set(out.zip(name) { dir, pkg -> dir.file("$target/$pkg.h") })
            task.library.set(out.zip(name) { dir, pkg ->
                dir.file(if (wasm) "$target/$pkg.wasm" else "$target/lib$pkg.a")
            })
        }
        val host = tasks.register("compileBloodHost", CompileBloodHost::class.java) { configure(it, "host") }
        val bindings = tasks.register("generateSharedBloodBindings", GenerateSharedBindings::class.java) {
            it.header.set(host.flatMap { task -> task.header })
            it.module.set(name)
            it.namespace.set(ns)
            it.buffers.set(module.options.mutableBuffers)
            it.commonDir.set(generated.map { dir -> dir.dir("common") })
            it.jvmDir.set(generated.map { dir -> dir.dir("jvm") })
            it.appleDir.set(generated.map { dir -> dir.dir("apple") })
            it.jni.set(out.map { dir -> dir.file("host/bindings.c") })
        }
        kotlin.sourceSets.named("commonMain").configure {
            it.kotlin.srcDir(bindings.flatMap { task -> task.commonDir })
        }

        val desktop by lazy {
            tasks.register("linkBloodDesktop", LinkBloodDesktop::class.java) {
                configureDesktopToolchain(it)
                it.header.set(host.flatMap { task -> task.header })
                it.library.set(host.flatMap { task -> task.library })
                it.source.set(bindings.flatMap { task -> task.jni })
                it.namespace.set(ns)
                it.module.set(name)
                it.resources.set(generated.map { dir -> dir.dir("jvmResources") })
            }
        }
        val wasm by lazy {
            val linker = prepareWasmLinker()
            val binary = tasks.register("compileBloodWasm", CompileBloodWasm::class.java) {
                configure(it, "wasm", wasm = true)
                it.dependsOn(linker)
                it.linker.set(linker.flatMap { task -> task.executable })
            }
            tasks.register("generateWasmBloodBindings", GenerateWasmBindings::class.java) {
                it.wasm.set(binary.flatMap { task -> task.library })
                it.header.set(binary.flatMap { task -> task.header })
                it.namespace.set(ns)
                it.module.set(name)
                it.buffers.set(module.options.mutableBuffers)
                it.kotlinDir.set(generated.map { dir -> dir.dir("wasm") })
            }
        }

        kotlin.targets.all { target ->
            fun unsupported(): Nothing = throw GradleException(
                "Blood does not support '${target.name}'. Supported targets are Android, JVM on Apple Silicon, " +
                    "macosArm64, iosArm64, iosSimulatorArm64 and wasmJs."
            )
            when (target.platformType) {
                KotlinPlatformType.common, KotlinPlatformType.androidJvm -> Unit
                KotlinPlatformType.jvm -> {
                    // AGP 8 also reports its Android KMP target as jvm.
                    if (target !is KotlinJvmTarget) return@all
                    val bridge = desktop
                    target.compilations.named("main").configure {
                        it.defaultSourceSet.kotlin.srcDir(bindings.flatMap { task -> task.jvmDir })
                        it.defaultSourceSet.resources.srcDir(bridge.flatMap { task -> task.resources })
                    }
                }
                KotlinPlatformType.native -> {
                    val native = target as KotlinNativeTarget
                    val triple = when (native.konanTarget.name) {
                        "macos_arm64" -> null
                        "ios_arm64" -> "arm64-apple-ios17.0"
                        "ios_simulator_arm64" -> "arm64-apple-ios17.0-simulator"
                        else -> unsupported()
                    }
                    val suffix = target.name.replaceFirstChar { it.uppercaseChar() }
                    val archive = if (triple == null) host else
                        tasks.register("compileBlood$suffix", CompileBloodHost::class.java) {
                            configure(it, target.name)
                            it.target.set(triple)
                        }
                    configureMacNative(project, native, archive, ns)
                    native.compilations.named("main").configure {
                        it.defaultSourceSet.kotlin.srcDir(bindings.flatMap { task -> task.appleDir })
                    }
                }
                KotlinPlatformType.wasm -> {
                    if ((target as KotlinWasmTargetDsl).wasmTargetType != KotlinWasmTargetType.JS) unsupported()
                    val wrapper = wasm
                    target.compilations.named("main").configure {
                        it.defaultSourceSet.kotlin.srcDir(wrapper.flatMap { task -> task.kotlinDir })
                    }
                }
                else -> unsupported()
            }
        }
    }
}
