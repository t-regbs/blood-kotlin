package com.timiaregbesola.blood.android

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.UntrackedTask
import org.gradle.process.ExecOperations
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal const val BLOOD_VERSION = "0.0.23"
private const val SHA256 = "f211878a859e2c230a952092a10b07979783afc18d68ab321f4ea927c3e34355"
private const val VERSION_TIMEOUT_SECONDS = 5L
private const val INSTALL_LOCK_RETRY_MILLIS = 100L
private const val ARCHIVE = "blood-$BLOOD_VERSION-macos-arm64.tar.gz"
private const val DOWNLOAD = "https://github.com/anomalyco/blood/releases/download/v$BLOOD_VERSION/$ARCHIVE"

internal fun Project.prepareBloodCompiler() = tasks.register("prepareBloodCompiler", PrepareBloodCompiler::class.java) {
    val home = gradle.gradleUserHomeDir.resolve("blood/$BLOOD_VERSION")
    val executable = providers.of(BloodLocation::class.java) { spec ->
        with(spec.parameters) {
            explicit.set(providers.gradleProperty("blood.executable"))
            checkout.set(layout.settingsDirectory.file(".tools/blood/bin/blood"))
            managed.set(home.resolve("bin/blood"))
        }
    }
    it.home.set(home)
    it.executable.set(layout.file(executable))
    it.offline.set(gradle.startParameter.isOffline)
}

internal abstract class BloodLocation : ValueSource<File, BloodLocation.Parameters> {
    interface Parameters : ValueSourceParameters {
        val explicit: Property<String>
        val checkout: RegularFileProperty
        val managed: RegularFileProperty
    }

    override fun obtain(): File = selectCompiler(
        parameters.explicit.orNull, parameters.checkout.get().asFile, parameters.managed.get().asFile,
        File(System.getProperty("user.home")), System.getenv("PATH").orEmpty(), System.getenv("BLOOD_HOME")
    )
}

internal fun selectCompiler(
    explicit: String?, checkout: File, managed: File, userHome: File, path: String, bloodHome: String?,
): File {
    if (explicit != null) {
        val file = File(explicit)
        val found = if (file.isAbsolute) compilerVersion(file) else null
        if (found != "blood $BLOOD_VERSION") throw GradleException(
            "Expected blood $BLOOD_VERSION at '$explicit', found ${found ?: "no usable compiler"}. " +
                "Set blood.executable to an absolute path or remove it to enable automatic discovery."
        )
        return file
    }
    val managedPresent = managed.isFile
    val candidates = buildList {
        add(checkout)
        if (managed.parentFile.resolve("std-store/sysroot.k2").isFile) add(managed)
        path.split(File.pathSeparator).filter { File(it).isAbsolute }.forEach { add(File(it, "blood")) }
        // Android Studio launched from Finder can have a much shorter PATH than the shell.
        val custom = bloodHome?.let(::File)?.takeIf { it.isAbsolute }
        for (root in listOfNotNull(custom, userHome.resolve(".blood"))) {
            add(root.resolve("toolchains/v$BLOOD_VERSION/blood"))
            add(root.resolve("bin/blood"))
        }
        add(userHome.resolve(".local/bin/blood"))
        add(File("/opt/homebrew/bin/blood"))
        add(File("/usr/local/bin/blood"))
    }
    candidates.distinct().firstOrNull { compilerVersion(it) == "blood $BLOOD_VERSION" }?.let { return it }
    if (managedPresent) throw GradleException(
        "Unusable Blood $BLOOD_VERSION installation at $managed. Move it aside or set blood.executable."
    )
    return managed
}

private fun compilerVersion(file: File): String? {
    if (!file.isFile || !file.canExecute()) return null
    return try {
        val process = ProcessBuilder(file.absolutePath, "--version")
            .directory(file.parentFile)
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(VERSION_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        process.inputStream.bufferedReader().use { output ->
            if (process.exitValue() == 0) output.readLine()?.trim()?.substringBefore(" (") else null
        }
    } catch (_: IOException) {
        null
    }
}

// Gradle can run different modules in one daemon, or independent builds in different daemons.
internal fun <T> withInstallLock(lockFile: File, action: () -> T): T {
    lockFile.parentFile.mkdirs()
    FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
        while (true) {
            val lock = try { channel.lock() } catch (_: OverlappingFileLockException) { null }
            if (lock != null) return lock.use { action() }
            Thread.sleep(INSTALL_LOCK_RETRY_MILLIS)
        }
    }
}

@UntrackedTask(because = "The versioned compiler is shared across builds in the Gradle user home")
abstract class PrepareBloodCompiler : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations
    @get:Internal abstract val home: DirectoryProperty
    @get:Internal abstract val executable: RegularFileProperty
    @get:Internal abstract val offline: Property<Boolean>

    @TaskAction fun prepare() {
        val root = home.get().asFile
        val binary = executable.get().asFile
        if (binary != root.resolve("bin/blood")) {
            if (!binary.isFile || !binary.canExecute()) {
                throw GradleException("Cannot execute Blood at $binary. Fix or remove blood.executable.")
            }
            logger.info("Using Blood $BLOOD_VERSION at $binary")
            return
        }
        if (System.getProperty("os.name") != "Mac OS X" || System.getProperty("os.arch") !in listOf("aarch64", "arm64")) {
            throw GradleException("Automatic Blood installation requires an Apple Silicon Mac and an ARM64 JDK.")
        }
        installCompiler(root, offline.get(), SHA256,
            download = { archive ->
                logger.lifecycle("Downloading Blood $BLOOD_VERSION for Apple Silicon from GitHub…")
                exec.download(DOWNLOAD, archive)
            },
            unpack = { archive, bin ->
                exec.exec { it.commandLine("/usr/bin/tar", "-xzf", archive, "-C", bin) }
            })
        logger.info("Using Blood $BLOOD_VERSION at $binary")
    }
}

internal fun ExecOperations.download(url: String, archive: File) {
    exec {
        it.commandLine("/usr/bin/curl", "-q", "--fail", "--silent", "--show-error", "--location",
            "--proto", "=https", "--retry", "3", "--connect-timeout", "20", "--max-time", "600",
            "--output", archive, url)
    }
}

internal fun installCompiler(
    root: File,
    offline: Boolean,
    expectedHash: String,
    download: (File) -> Unit,
    unpack: (File, File) -> Unit,
) {
    fun ready(bin: File) = bin.resolve("blood").let { it.isFile && it.canExecute() } &&
        bin.resolve("std-store/sysroot.k2").isFile

    installTool(root.resolve("bin"), ARCHIVE, expectedHash, offline,
        "Blood $BLOOD_VERSION", "blood.executable", ::ready, download) { archive, bin ->
        unpack(archive, bin)
        val found = compilerVersion(bin.resolve("blood"))
        if (found != "blood $BLOOD_VERSION") throw GradleException(
            "Expected blood $BLOOD_VERSION in $ARCHIVE, found ${found ?: "no usable compiler"}."
        )
    }
}

internal fun installTool(
    bin: File, archiveName: String, expectedHash: String, offline: Boolean, tool: String, override: String,
    ready: (File) -> Boolean, download: (File) -> Unit, unpack: (File, File) -> Unit,
) {
    val root = bin.parentFile
    if (ready(bin)) return
    withInstallLock(root.resolve("install.lock")) {
        if (ready(bin)) return@withInstallLock
        if (bin.exists()) throw GradleException("Incomplete $tool installation at $bin. Move it aside or set $override.")
        if (offline) throw GradleException(
            "$tool is not cached. Run once without --offline or set $override to an existing executable."
        )
        val work = Files.createTempDirectory(root.toPath(), "install-").toFile()
        try {
            val archive = work.resolve(archiveName)
            download(archive)
            verifyArchive(archive, expectedHash)
            val staged = work.resolve("bin").also { it.mkdir() }
            unpack(archive, staged)
            if (!ready(staged)) throw GradleException("Missing files for $tool in $archiveName")
            Files.move(staged.toPath(), bin.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            work.deleteRecursively()
        }
    }
}

private fun verifyArchive(archive: File, expectedHash: String) {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(archive.inputStream(), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
    if (HexFormat.of().formatHex(digest.digest()) != expectedHash) {
        throw GradleException("SHA-256 mismatch for ${archive.name}. Refusing to unpack the download.")
    }
}
