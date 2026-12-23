package com.timilehinaregbesola.blood.android

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.variant.AndroidComponentsExtension
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.File
import java.util.Properties
import javax.inject.Inject

private const val DEFAULT_NDK = "29.0.14206865"

internal fun androidNdk(
    project: Project,
    components: AndroidComponentsExtension<*, *, *>,
    multiplatformLibrary: Boolean,
): Provider<Directory> = with(project) {
    val sdk = components.sdkComponents.sdkDirectory
    val ndk = objects.directoryProperty()
    val initialVersion = if (multiplatformLibrary) null else
        extensions.getByType(CommonExtension::class.java).ndkVersion
    val version = objects.property(String::class.java)
    components.finalizeDsl { dsl ->
        val android = dsl as? CommonExtension
        val hasLocalPath = providers.fileContents(layout.settingsDirectory.file("local.properties")).asText
            .map { Properties().apply { load(it.reader()) }.containsKey("ndk.dir") }.getOrElse(false)
        if (android?.ndkPath != null || hasLocalPath) {
            ndk.set(components.sdkComponents.ndkDirectory)
        } else {
            if (android != null && android.ndkVersion == initialVersion &&
                android.externalNativeBuild.cmake.path == null && android.externalNativeBuild.ndkBuild.path == null) {
                android.ndkVersion = DEFAULT_NDK
            }
            val selected = android?.ndkVersion ?: DEFAULT_NDK
            require(selected.matches(Regex("""\d+\.\d+\.\d+(?:[- ](?:alpha|beta|rc)\d+)?"""))) {
                "Invalid Android NDK version '$selected'. Set android.ndkVersion to a full revision."
            }
            version.set(selected)
            ndk.set(sdk.map { it.dir("ndk/$selected") })
        }
    }
    val offline = gradle.startParameter.isOffline
    val sdkDownload = providers.gradleProperty("android.builder.sdkDownload").map { it.toBoolean() }.orElse(true)
    tasks.register("prepareBloodNdk", PrepareBloodNdk::class.java) {
        it.sdk.set(sdk)
        it.revision.set(version)
        it.download.set(sdkDownload.map { enabled -> !offline && enabled })
    }
    ndk
}

@UntrackedTask(because = "The Android SDK is shared by builds and managed by SDK Manager")
abstract class PrepareBloodNdk : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal abstract val sdk: DirectoryProperty
    @get:Internal abstract val revision: Property<String>
    @get:Internal abstract val download: Property<Boolean>

    @TaskAction fun prepare() {
        val version = revision.orNull ?: return // AGP resolves explicit local paths.
        val root = sdk.get().asFile
        ensureNdk(root, version, download.get()) { manager ->
            logger.lifecycle("Installing Android NDK $version in $root for Blood")
            exec.exec {
                it.commandLine(manager, "--sdk_root=$root", "--install", "ndk;$version")
                it.environment("JAVA_HOME", System.getProperty("java.home"))
                it.standardInput = "".byteInputStream()
                it.isIgnoreExitValue = true
            }.exitValue
        }
    }
}

internal fun ensureNdk(sdk: File, version: String, download: Boolean, install: (File) -> Int) {
    val target = sdk.resolve("ndk/$version")
    fun ready() = target.resolve("source.properties").isFile &&
        target.resolve("meta/system_libs.json").isFile &&
        target.resolve("toolchains/llvm/prebuilt/darwin-x86_64/bin/clang").canExecute()
    if (ready()) return
    if (!download) throw GradleException("Android NDK $version is missing at $target. Run once online with SDK downloads enabled.")
    withInstallLock(sdk.resolve(".blood-ndk.lock")) {
        if (ready()) return@withInstallLock
        val tools = sdk.resolve("cmdline-tools")
        val manager = (listOf(tools.resolve("latest")) + tools.listFiles().orEmpty()
            .sortedByDescending { it.name.substringBefore('.').toIntOrNull() ?: 0 })
            .map { it.resolve("bin/sdkmanager") }.firstOrNull { it.isFile && it.canExecute() }
            ?: throw GradleException("Use Android Studio's SDK Manager to install Android SDK Command-line Tools or NDK $version in $sdk.")
        if (install(manager) != 0 || !ready()) {
            throw GradleException("Could not install Android NDK $version in $sdk. Check network access and SDK licenses in Android Studio's SDK Manager.")
        }
    }
}
