package com.timilehinaregbesola.blood.android

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import javax.inject.Inject

internal fun commonSource(namespace: String, className: String, exports: List<Export>) = buildString {
    appendLine("@file:Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
    appendLine("package $namespace")
    appendLine()
    appendLine("public expect object $className {")
    for (export in exports) {
        val args = export.args.joinToString { "${it.name}: ${it.type.commonKotlin}" }
        appendLine("    public fun ${export.method}($args): ${export.result.kotlin}")
    }
    appendLine("}")
}

private fun desktopLibrary(namespace: String, module: String) =
    "META-INF/blood/${namespace.replace('.', '/')}/macos-arm64/lib${module}_jni.dylib"

private fun loadDesktop(className: String, resource: String) = """
    val stream = $className::class.java.getResourceAsStream("/$resource")
        ?: kotlin.error("Missing Blood desktop library $resource")
    stream.use { input ->
        val path = java.nio.file.Files.createTempFile("blood-", ".dylib")
        try {
            java.nio.file.Files.copy(input, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            java.lang.System.load(path.toAbsolutePath().toString())
        } finally {
            java.nio.file.Files.deleteIfExists(path)
        }
    }
""".trimIndent()

@CacheableTask
abstract class GenerateSharedBindings : DefaultTask() {
    @get:Input abstract val buffers: SetProperty<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val header: RegularFileProperty
    @get:Input abstract val module: Property<String>
    @get:Input abstract val namespace: Property<String>
    @get:OutputDirectory abstract val commonDir: DirectoryProperty
    @get:OutputDirectory abstract val jvmDir: DirectoryProperty
    @get:OutputDirectory abstract val appleDir: DirectoryProperty
    @get:OutputFile abstract val jni: RegularFileProperty

    @TaskAction fun generate() {
        val name = module.get()
        val ns = namespace.get()
        val exports = Bindings.exports(header.get().asFile.readText(), name, ns, buffers.get())
        val owner = Bindings.className(name)
        fun write(dir: DirectoryProperty, source: String) = dir.file("Blood.kt").get().asFile.writeText(source)
        write(commonDir, commonSource(ns, owner, exports))
        write(jvmDir, Bindings.kotlinSource(ns, owner, exports, true, loadDesktop(owner, desktopLibrary(ns, name))))
        write(appleDir, nativeSource(ns, owner, exports))
        jni.get().asFile.writeText(jniSource(ns, owner, name, exports))
    }
}

@CacheableTask
abstract class GenerateWasmBindings : DefaultTask() {
    @get:Input abstract val buffers: SetProperty<String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val header: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val wasm: RegularFileProperty
    @get:Input abstract val module: Property<String>
    @get:Input abstract val namespace: Property<String>
    @get:OutputDirectory abstract val kotlinDir: DirectoryProperty

    @TaskAction fun generate() {
        val name = module.get()
        val ns = namespace.get()
        val exports = Bindings.exports(header.get().asFile.readText(), name, ns, buffers.get(), HeaderFormat.WASM)
        val source = wasmSource(ns, Bindings.className(name), exports, wasm.get().asFile.readBytes())
        kotlinDir.file("Blood.kt").get().asFile.writeText(source)
    }
}

internal fun Project.configureDesktopToolchain(task: LinkBloodDesktop) {
    val sdk = providers.environmentVariable("SDKROOT").filter { it.isNotBlank() }.orElse("macosx")
    fun xcrun(vararg args: String) = providers.exec {
        it.commandLine("/usr/bin/xcrun", "--sdk", sdk.get(), *args)
    }.standardOutput.asText.map { File(it.trim()) }

    task.jniHeaders.set(File(System.getProperty("java.home"), "include"))
    task.clang.set(layout.file(xcrun("--find", "clang")))
    task.linker.set(layout.file(xcrun("--find", "ld")))
    task.sdk.set(layout.dir(xcrun("--show-sdk-path")))
    task.deploymentTarget.set(providers.environmentVariable("MACOSX_DEPLOYMENT_TARGET")
        .filter { it.isNotBlank() }.orElse("15.0"))
}

@DisableCachingByDefault(because = "Uses the active macOS SDK and Gradle JDK headers")
abstract class LinkBloodDesktop : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val header: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val library: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val source: RegularFileProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val jniHeaders: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val clang: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val linker: RegularFileProperty
    @get:Internal abstract val sdk: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val sdkMetadata get() = listOf(sdk.file("SDKSettings.json"), sdk.file("System/Library/CoreServices/SystemVersion.plist"))
    @get:Input abstract val deploymentTarget: Property<String>
    @get:Input abstract val module: Property<String>
    @get:Input abstract val namespace: Property<String>
    @get:OutputDirectory abstract val resources: DirectoryProperty

    @TaskAction fun link() {
        val include = jniHeaders.get().asFile
        val path = File(desktopLibrary(namespace.get(), module.get()))
        val tmp = temporaryDir.resolve(path.name)
        exec.exec {
            it.setEnvironment(mapOf("PATH" to "/usr/bin:/bin", "TMPDIR" to temporaryDir.absolutePath))
            it.commandLine(clang.get().asFile, "-dynamiclib", "-O2", "-fvisibility=hidden",
                "--ld-path=${linker.get().asFile}", "-isysroot", sdk.get().asFile,
                "-mmacosx-version-min=${deploymentTarget.get()}",
                "-I$include", "-I$include/darwin", "-iquote", header.get().asFile.parent,
                source.get().asFile, library.get().asFile, "-o", tmp)
        }
        files.sync {
            it.from(tmp) { spec -> spec.into(path.parent) }
            it.into(resources)
        }
    }
}
