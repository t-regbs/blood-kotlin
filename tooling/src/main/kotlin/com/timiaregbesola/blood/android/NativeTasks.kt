package com.timiaregbesola.blood.android

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.LocalState
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject

internal fun Project.bloodPackageName(directory: Directory) =
    providers.fileContents(directory.file("package.blood")).asText.map { manifest ->
        val source = manifest.lines().joinToString("\n") { it.substringBefore("//") }
        Regex("""\bname\s*:\s*"([A-Za-z_][A-Za-z0-9_]*)"""").find(source)
            ?.groupValues?.get(1) ?: throw GradleException("Set a simple package name in ${directory.asFile}/package.blood")
    }.orElse(singleBloodModule(directory))

internal fun singleBloodModule(directory: Directory): Provider<String> =
    directory.asFileTree.matching {
        it.include("**/*.blood")
        it.exclude(".blood/**")
    }.elements.map { files ->
        val file = files.singleOrNull()?.asFile?.takeIf { it.parentFile == directory.asFile && it.name != "workspace.blood" }
        if (file == null || !file.nameWithoutExtension.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
            throw GradleException("Add one file such as ${directory.asFile}/probe.blood or define a full package with package.blood.")
        }
        file.nameWithoutExtension
    }

private fun File.publishTo(destination: RegularFileProperty) {
    val target = destination.get().asFile
    target.parentFile.mkdirs()
    Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

@DisableCachingByDefault(because = "Blood's local database records the workspace and host toolchain")
abstract class BloodCompilation : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal
    abstract val sources: DirectoryProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    val sourceFiles get() = sources.asFileTree.matching {
        it.exclude(".blood/**", "**/.DS_Store")
    }
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val compiler: RegularFileProperty
    @get:Input abstract val module: Property<String>
    @get:OutputFile abstract val header: RegularFileProperty
    @get:OutputFile abstract val library: RegularFileProperty
    @get:LocalState abstract val store: DirectoryProperty

    private fun workspace(): File {
        val root = sources.get().asFile
        if (root.resolve("package.blood").isFile) return root
        val packageName = module.get()
        return temporaryDir.resolve("workspace/$packageName").apply {
            // Blood requires regular files inside the package and rejects symlinks.
            root.resolve("$packageName.blood").copyTo(resolve("src/$packageName.blood"), overwrite = true)
            resolve("workspace.blood").writeText("""Workspace { members: ["."] }""")
            resolve("package.blood").writeText(
                """Package { name: "$packageName", src: "src", ffi: Ffi { symbols: ["*"] } }"""
            )
        }
    }

    protected fun compile(target: String?, format: String, development: Boolean, environment: Map<String, String>) {
        val blood = compiler.get().asFile
        val out = temporaryDir.resolve(library.get().asFile.name)
        val api = temporaryDir.resolve(header.get().asFile.name)
        Files.deleteIfExists(api.toPath())
        Files.deleteIfExists(out.toPath())
        val workspace = workspace()
        // Blood reuses the original workspace recorded in its database, even when the working directory changes.
        val checkout = if (workspace == sources.get().asFile) "package" else "single-${module.get()}"
        exec.exec {
            it.workingDir(workspace)
            it.environment.keys.removeAll { key -> key.startsWith("BLOOD_") }
            it.environment(environment)
            it.commandLine(blood, "--db", store.get().asFile.resolve(checkout), "build", module.get())
            if (target != null) it.args("--target", target)
            it.args(if (development) "--dev" else "--release", "--emit", format, "--emit-header", api, "-o", out)
        }
        check(out.length() > 0 && api.length() > 0) { "Blood did not emit the library and C header" }
        api.publishTo(header)
        out.publishTo(library)
    }
}

@DisableCachingByDefault(because = "Native paths and compiler store are host-specific")
abstract class CompileBlood : BloodCompilation() {
    @get:Input val soname: String get() = library.get().asFile.name
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val ndkRevision: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val platformLibraries: RegularFileProperty
    @get:Input abstract val development: Property<Boolean>

    @TaskAction fun build() {
        require(!platformLibraries.get().asFile.readText().contains("\"$soname\"")) {
            "Package '${module.get()}' would shadow the Android system library $soname. Rename the Blood package."
        }
        compile("android-arm64", "cdylib", development.get(), mapOf("ANDROID_NDK_HOME" to ndkRevision.get().asFile.parent))
    }
}

@DisableCachingByDefault(because = "The static library uses a host SDK and a local compiler store")
abstract class CompileBloodHost : BloodCompilation() {
    @get:Input @get:Optional abstract val target: Property<String>
    @TaskAction fun build() = compile(target.orNull, "staticlib", false, emptyMap())
}

@DisableCachingByDefault(because = "The Wasm linker and compiler store are local")
abstract class CompileBloodWasm : BloodCompilation() {
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val linker: RegularFileProperty
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE)
    val clang: File? get() = wasmClang(linker.get().asFile)

    @TaskAction fun build() {
        val tool = wasmLinkerExecutable(linker.get().asFile, temporaryDir)
        val environment = buildMap {
            put("BLOOD_WASM_LD", tool.absolutePath)
            // A different host Clang can emit LLVM bitcode this linker cannot read.
            clang?.let { put("BLOOD_CC", it.absolutePath) }
        }
        compile("wasm32-unknown-unknown", "cdylib", false, environment)
    }
}

@CacheableTask
abstract class WriteBloodConsumerRules : DefaultTask() {
    @get:Input abstract val namespace: Property<String>
    @get:Input abstract val module: Property<String>
    @get:OutputFile abstract val rules: RegularFileProperty

    @TaskAction fun write() {
        rules.get().asFile.writeText(Bindings.keepRules(namespace.get(), module.get()))
    }
}

@CacheableTask
abstract class GenerateBindings : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val header: RegularFileProperty
    @get:Input abstract val namespace: Property<String>
    @get:Input abstract val module: Property<String>
    @get:Input abstract val buffers: SetProperty<String>
    @get:Input abstract val shared: Property<Boolean>
    @get:OutputDirectory abstract val kotlinDir: DirectoryProperty
    @get:OutputFile abstract val source: RegularFileProperty
    @get:OutputFile abstract val rules: RegularFileProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction fun generate() {
        val result = Bindings.generate(header.get().asFile.readText(), module.get(), namespace.get(), buffers.get(), shared.get())
        val generated = temporaryDir.resolve("kotlin")
        val file = generated.resolve(namespace.get().replace('.', '/')).resolve("${result.className}.kt")
        file.parentFile.mkdirs()
        file.writeText(result.kotlin)
        files.sync {
            it.from(generated) { spec -> spec.include(file.relativeTo(generated).invariantSeparatorsPath) }
            it.into(kotlinDir)
        }
        source.get().asFile.writeText(result.c)
        rules.get().asFile.writeText(result.rules)
    }
}

@DisableCachingByDefault(because = "The linked library depends on the native toolchain")
abstract class LinkBridge : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val source: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val header: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val library: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val ndkRevision: RegularFileProperty
    @get:Input abstract val development: Property<Boolean>
    @get:OutputFile abstract val bridge: RegularFileProperty

    @TaskAction fun link() {
        val clang = ndkRevision.get().asFile.parentFile.resolve("toolchains/llvm/prebuilt/darwin-x86_64/bin/clang")
        check(clang.canExecute()) { "Missing macOS NDK Clang at $clang. Install the module's ndkVersion." }
        val out = temporaryDir.resolve(bridge.get().asFile.name)
        exec.exec {
            it.commandLine(clang, "--target=aarch64-linux-android$MIN_ANDROID_API", "-shared", "-fPIC", "-fvisibility=hidden",
                if (development.get()) "-g" else "-O2", "-Wall", "-Wextra", "-Werror",
                "-Wl,-z,defs", "-Wl,-z,max-page-size=16384", "-Wl,-soname,${out.name}",
                "-iquote", header.get().asFile.parent, source.get().asFile,
                library.get().asFile, "-o", out)
        }
        out.publishTo(bridge)
    }
}

@CacheableTask
abstract class StageNative : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val library: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val bridge: RegularFileProperty
    @get:OutputDirectory abstract val jniDir: DirectoryProperty
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction fun stage() {
        files.sync {
            it.into(jniDir)
            it.from(listOf(library, bridge)) { spec -> spec.into("arm64-v8a") }
        }
    }
}
