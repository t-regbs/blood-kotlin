package com.timilehinaregbesola.blood.android

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.File
import java.util.Properties
import javax.inject.Inject

private const val SDK = "wasi-sdk-27.0-arm64-macos"
private const val SHA256 = "055c3dc2766772c38e71a05d353e35c322c7b2c6458a36a26a836f9808a550f8"
private const val URL = "https://github.com/WebAssembly/wasi-sdk/releases/download/wasi-sdk-27/$SDK.tar.gz"

internal fun Project.prepareWasmLinker() = tasks.register("prepareBloodWasmLinker", PrepareWasmLinker::class.java) {
    val dir = gradle.gradleUserHomeDir.resolve("blood/$SDK/toolchain")
    val sdk = providers.fileContents(layout.settingsDirectory.file("local.properties")).asText.map { text ->
        Properties().apply { load(text.reader()) }.getProperty("sdk.dir")
    }.orElse(providers.environmentVariable("ANDROID_HOME")).orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
        .orElse(System.getProperty("user.home") + "/Library/Android/sdk")
    val path = providers.environmentVariable("PATH").orElse("")
    val override = providers.environmentVariable("BLOOD_WASM_LD").orElse("")
    val executable = sdk.zip(path) { root, env -> File(root) to env }.zip(override) { (root, env), explicit ->
        findWasmLinker(root, env, explicit) ?: dir.resolve("bin/wasm-ld")
    }
    it.home.set(dir)
    it.executable.set(layout.file(executable))
    it.offline.set(gradle.startParameter.isOffline)
}

@UntrackedTask(because = "The Wasm linker is shared across builds")
abstract class PrepareWasmLinker : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal abstract val home: DirectoryProperty
    @get:Internal abstract val executable: RegularFileProperty
    @get:Internal abstract val offline: Property<Boolean>

    @TaskAction fun prepare() {
        val dir = home.get().asFile
        if (executable.get().asFile != dir.resolve("bin/wasm-ld")) return
        installTool(dir, "$SDK.tar.gz", SHA256, offline.get(), "wasm-ld", "BLOOD_WASM_LD",
            ready = { it.resolve("bin/wasm-ld").canExecute() },
            download = {
                logger.lifecycle("Downloading the WASI SDK 27 linker for Apple Silicon…")
                exec.download(URL, it)
            },
            unpack = { archive, destination ->
                exec.exec {
                    it.commandLine("/usr/bin/tar", "-xzf", archive, "-C", destination, "--strip-components=1",
                        "$SDK/bin/wasm-ld", "$SDK/bin/lld", "$SDK/lib/libLLVM.dylib")
                }
            })
    }
}
