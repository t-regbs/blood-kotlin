package com.timiaregbesola.blood.android

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import com.android.build.api.dsl.LibraryDefaultConfig
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.LibraryVariant
import com.android.build.api.variant.Variant
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSetContainer

private const val APP = "com.android.application"
private const val LIBRARY = "com.android.library"
internal const val MIN_ANDROID_API = 28

class BloodAndroidPlugin : Plugin<Project> {
    override fun apply(project: Project) = with(project) {
        check(!pluginManager.hasPlugin("com.timiaregbesola.blood")) {
            "The multiplatform Blood plugin already handles Android. Apply only one Blood plugin per module."
        }
        val options = extensions.create("blood", BloodExtension::class.java)
        registerAndroidTargets(BloodModule(project, options))
        afterEvaluate {
            check(listOf(APP, LIBRARY, KMP_LIBRARY).any(pluginManager::hasPlugin)) {
                "Blood requires $APP, $LIBRARY or $KMP_LIBRARY in the same module."
            }
        }
    }
}

internal fun Project.registerAndroidTargets(module: BloodModule) {
    pluginManager.withPlugin(APP) { AndroidTargets.application(this, module) }
    pluginManager.withPlugin(LIBRARY) { AndroidTargets.library(this, module) }
    pluginManager.withPlugin(KMP_LIBRARY) { AndroidTargets.kmpLibrary(this, module) }
}

private object AndroidTargets {
    fun application(project: Project, module: BloodModule) {
        val components = project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
        components.finalizeDsl { configureAbis(it, application = true) }
        configureAndroid(project, module, components)
    }

    fun library(project: Project, module: BloodModule) {
        val components = project.extensions.getByType(LibraryAndroidComponentsExtension::class.java)
        components.finalizeDsl { configureAbis(it, application = false) }
        configureAndroid(project, module, components)
    }

    fun kmpLibrary(project: Project, module: BloodModule) {
        val components = project.extensions.getByType(KotlinMultiplatformAndroidComponentsExtension::class.java)
        configureAndroid(project, module, components)
    }

    // CommonExtension keeps the same JVM method descriptors across AGP 8 and 9.
    private fun configureAbis(dsl: CommonExtension, application: Boolean) {
        val defaults = dsl.defaultConfig.ndk.abiFilters
        val filters = defaults + dsl.productFlavors.flatMap { it.ndk.abiFilters } +
            dsl.buildTypes.flatMap { it.ndk.abiFilters }
        require(filters.all { it == "arm64-v8a" } && !dsl.splits.abi.isEnable) {
            "Blood currently supports only arm64-v8a. Set defaultConfig.ndk.abiFilters to " +
                "[arm64-v8a] and disable ABI splits. Requested filters: $filters."
        }
        if (application && defaults.isEmpty()) defaults.add("arm64-v8a")
    }

    private fun configureAndroid(
        project: Project,
        module: BloodModule,
        components: AndroidComponentsExtension<*, *, *>,
    ) = with(project) {
        val ndk by lazy { androidNdk(project, components) }
        // AGP 8 accepts consumer rules on the module DSL only. All variants share one Blood package.
        val agp8 = components.pluginVersion.major < 9
        val legacyLibrary = agp8 && components !is ApplicationAndroidComponentsExtension
        val rulesFile = layout.buildDirectory.file("intermediates/blood/consumer/keep.pro")
        if (legacyLibrary) {
            components.finalizeDsl { dsl ->
                when (dsl) {
                    is KotlinMultiplatformAndroidLibraryExtension -> {
                        val rules = dsl.optimization.consumerKeepRules
                        rules.publish = true
                        rules.file(rulesFile.get().asFile)
                    }
                    is CommonExtension -> (dsl.defaultConfig as LibraryDefaultConfig).consumerProguardFile(rulesFile.get().asFile)
                }
            }
        }
        var consumerRules: TaskProvider<WriteBloodConsumerRules>? = null
        components.onVariants { variant ->
            val namespace = module.sharedNamespace ?: variant.namespace.map { "$it.blood" }
            if (legacyLibrary) {
                if (consumerRules == null) {
                    consumerRules = tasks.register("writeBloodConsumerRules", WriteBloodConsumerRules::class.java) {
                        it.namespace.set(namespace)
                        it.module.set(module.name)
                        it.rules.set(rulesFile)
                    }
                }
                variant.lifecycleTasks.registerPreBuild(requireNotNull(consumerRules))
            }
            configureVariant(project, module, variant, namespace, ndk, agp8)
        }
    }

    private fun configureVariant(
        project: Project,
        module: BloodModule,
        variant: Variant,
        namespace: Provider<String>,
        ndk: Provider<Directory>,
        agp8: Boolean,
    ) = with(project) {
        val name = module.name
        val nativeName = namespace.zip(name, ::androidLibraryName)
        val options = module.options
        val ndkRevision = ndk.map { it.file("source.properties") }
        require(variant.minSdk.apiLevel >= MIN_ANDROID_API) { "Blood requires Android API $MIN_ANDROID_API or newer" }
        val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
        val output = layout.buildDirectory.dir("intermediates/blood/${variant.name}")
        val debug = variant.debuggable
        val development = options.optimizeDebug.map { debug && !it }
        val compile = tasks.register("compileBlood$suffix", CompileBlood::class.java) { task ->
            module.configure(task)
            task.development.set(development)
            task.dependsOn("prepareBloodNdk")
            task.ndkRevision.set(ndkRevision)
            task.platformLibraries.set(ndk.map { it.file("meta/system_libs.json") })
            task.store.set(output.map { it.dir("store") })
            task.header.set(output.zip(name) { dir, pkg -> dir.file("native/$pkg.h") })
            task.library.set(output.zip(nativeName) { dir, base -> dir.file("native/lib$base.so") })
        }
        val generate = tasks.register("generateBindings$suffix", GenerateBindings::class.java) { task ->
            task.header.set(compile.flatMap { it.header })
            task.module.set(name)
            task.namespace.set(namespace)
            task.shared.set(module.sharedNamespace != null)
            task.buffers.set(options.mutableBuffers)
            task.source.set(output.map { it.file("bridge/bindings.c") })
            task.rules.set(output.map { it.file("bridge/keep.pro") })
        }
        val link = tasks.register("linkBridge$suffix", LinkBridge::class.java) { task ->
            task.development.set(development)
            task.ndkRevision.set(ndkRevision)
            task.header.set(compile.flatMap { it.header })
            task.source.set(generate.flatMap { it.source })
            task.library.set(compile.flatMap { it.library })
            task.bridge.set(output.zip(nativeName) { dir, base -> dir.file("jni/lib${base}_jni.so") })
        }
        val stage = tasks.register("stageNative$suffix", StageNative::class.java) { task ->
            task.library.set(compile.flatMap { it.library })
            task.bridge.set(link.flatMap { it.bridge })
        }
        if (agp8 && pluginManager.hasPlugin(KMP_LIBRARY)) {
            // AGP 8 KMP has a single Android source set and no Java root unless withJava() is enabled.
            generate.configure { it.kotlinDir.set(layout.buildDirectory.dir("generated/kotlin/${it.name}")) }
            val sourceSets = extensions.getByType(KotlinSourceSetContainer::class.java).sourceSets
            sourceSets.named(variant.name).configure { it.kotlin.srcDir(generate.flatMap { task -> task.kotlinDir }) }
        } else {
            // The external Kotlin Android plugin consumes generated Java roots for both languages.
            val kotlin = if (agp8) variant.sources.java else variant.sources.kotlin
            requireNotNull(kotlin) { "Missing Android source directory for ${variant.name}" }
                .addGeneratedSourceDirectory(generate, GenerateBindings::kotlinDir)
        }
        requireNotNull(variant.sources.jniLibs).addGeneratedSourceDirectory(stage, StageNative::jniDir)
        val rules = generate.flatMap { it.rules }
        variant.proguardFiles.add(rules)
        if (variant is LibraryVariant && !agp8) {
            variant.consumerProguardFiles.add(rules)
        }
    }
}
