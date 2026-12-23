package com.timilehinaregbesola.blood.android

import org.gradle.api.GradleException
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class NdkTest {
    @get:Rule val temp = TemporaryFolder()
    private val sdk get() = temp.root
    private val version = "29.0.14206865"

    private fun executable(path: String) = sdk.resolve(path).apply {
        parentFile.mkdirs()
        createNewFile()
        check(setExecutable(true))
    }

    @Test
    fun `both tasks use the final NDK version regardless of plugin order`() {
        assumeTrue(java.lang.Boolean.getBoolean("blood.functional"))
        val metadata = Properties()
        checkNotNull(javaClass.getResourceAsStream("/plugin-under-test-metadata.properties")).use { metadata.load(it) }
        val gradleHome = System.getenv("GRADLE_USER_HOME")?.let(::File)
            ?: File(System.getProperty("user.home"), ".gradle")
        for ((agp, gradle) in listOf("8.13.2" to "8.14.3", "9.4.1" to "9.7.1")) {
            val project = temp.newFolder("ndk-$agp")
            project.resolve("plugin-classpath.txt").writeText(metadata.getProperty("implementation-classpath")
                .split(File.pathSeparator).joinToString("\n"))
            val modules = listOf("early", "late", "explicitDefault", "untouched", "finalized")
            modules.forEach { project.resolve(it).mkdir() }
            project.resolve("settings.gradle").writeText("include " + modules.joinToString { "'$it'" })
            project.resolve("build.gradle").writeText("""
                buildscript {
                    repositories { google(); mavenCentral() }
                    dependencies {
                        classpath 'com.android.tools.build:gradle:$agp'
                        classpath files(file('plugin-classpath.txt').readLines('UTF-8'))
                    }
                }
                subprojects {
                    apply plugin: 'com.android.library'
                    android {
                        namespace = "example." + project.name
                        compileSdk = 36
                        defaultConfig { minSdk = 28 }
                    }
                    def expected = name in ['explicitDefault', 'untouched'] ? android.ndkVersion : '26.3.11579264'
                    if (name == 'early') android.ndkVersion = expected
                    apply plugin: 'com.timilehinaregbesola.blood.android'
                    if (name in ['late', 'explicitDefault']) android.ndkVersion = expected
                    if (name == 'finalized') androidComponents.finalizeDsl { it.ndkVersion = expected }
                    afterEvaluate {
                        assert android.ndkVersion == expected
                        assert tasks.named('prepareBloodNdk').get().revision.get() == expected
                        def revision = tasks.named('compileBloodDebug').get().ndkRevision.get().asFile
                        assert revision.parentFile.name == expected
                    }
                }
            """.trimIndent())
            GradleRunner.create().withProjectDir(project).withTestKitDir(gradleHome)
                .withGradleVersion(gradle).withArguments("help", "--max-workers=2", "-Pandroid.builder.sdkDownload=false")
                .build()
        }
    }

    @Test
    fun `parallel builds install the NDK once and reuse it offline`() {
        val manager = executable("cmdline-tools/latest/bin/sdkmanager")
        val calls = AtomicInteger()
        val workers = Executors.newFixedThreadPool(2)
        try {
            List(2) {
                workers.submit {
                    ensureNdk(sdk, version, true) {
                        assertEquals(manager, it)
                        calls.incrementAndGet()
                        val ndk = sdk.resolve("ndk/$version")
                        ndk.resolve("meta").mkdirs()
                        ndk.resolve("source.properties").writeText("Pkg.Revision = $version")
                        ndk.resolve("meta/system_libs.json").writeText("{}")
                        executable("ndk/$version/toolchains/llvm/prebuilt/darwin-x86_64/bin/clang")
                        0
                    }
                }
            }.forEach { it.get() }
        } finally {
            workers.shutdownNow()
        }
        assertEquals(1, calls.get())
        ensureNdk(sdk, version, false) { error("Unexpected install") }
    }

    @Test
    fun `a missing NDK fails offline and after an incomplete installation`() {
        val manager = executable("cmdline-tools/19.0/bin/sdkmanager")
        val offline = assertThrows(GradleException::class.java) {
            ensureNdk(sdk, version, false) { error("Unexpected install") }
        }
        assertTrue(offline.message.orEmpty().contains("online"))
        val skipped = assertThrows(GradleException::class.java) {
            ensureNdk(sdk, version, true) { assertEquals(manager, it); 0 }
        }
        assertTrue(skipped.message.orEmpty().contains("licenses"))
    }
}
