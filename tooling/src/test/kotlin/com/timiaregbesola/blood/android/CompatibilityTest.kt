package com.timiaregbesola.blood.android

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class CompatibilityTest {
    @get:Rule val project = TemporaryFolder()
    private val version = System.getProperty("blood.version")
    private val gradleHome = System.getenv("GRADLE_USER_HOME")?.let(::File)
        ?: File(System.getProperty("user.home"), ".gradle")

    private fun write(path: String, text: String) = with(project.root.resolve(path)) {
        parentFile.mkdirs()
        writeText(text.trimIndent() + "\n")
    }

    @Before fun setUp() {
        assumeTrue(java.lang.Boolean.getBoolean("blood.functional"))
        write("gradle.properties", "org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8")
        write("settings.gradle.kts", """
            pluginManagement {
                repositories {
                    maven { url = uri("${System.getProperty("blood.repository")}") }
                    google()
                    mavenCentral()
                }
            }
            dependencyResolutionManagement { repositories { google(); mavenCentral() } }
            rootProject.name = "consumer"
        """)
    }

    private fun runner(vararg tasks: String): GradleRunner {
        val args = buildList {
            add("--max-workers=2")
            add("--no-build-cache")
            System.getProperty("blood.compiler")?.let { add("-Pblood.executable=$it") }
            addAll(tasks)
        }
        return GradleRunner.create()
            .withProjectDir(project.root)
            .withTestKitDir(gradleHome)
            .withArguments(args)
    }

    @Test
    fun `desktop relinks when the JNI headers or deployment target change`() {
        val headers = project.root.resolve("include")
        File(System.getProperty("java.home"), "include").copyRecursively(headers)
        write("build.gradle.kts", """
            import com.timiaregbesola.blood.android.LinkBloodDesktop
            plugins {
                kotlin("multiplatform") version "2.4.20"
                id("com.timiaregbesola.blood") version "$version"
            }
            kotlin { jvm() }
            val headers = layout.projectDirectory.dir("include")
            tasks.named<LinkBloodDesktop>("linkBloodDesktop") { jniHeaders.set(headers) }
        """)
        write("src/commonMain/blood/probe.blood", """
            @export("answer")
            pub fn answer() -> i32 { 42 }
        """)
        fun link(target: String) = runner("linkBloodDesktop", "--configuration-cache")
            .withEnvironment(System.getenv() + ("MACOSX_DEPLOYMENT_TARGET" to target)).build()

        link("15.0")
        assertEquals(TaskOutcome.UP_TO_DATE, link("15.0").task(":linkBloodDesktop")?.outcome)
        headers.resolve("darwin/jni_md.h").appendText("\n#define BLOOD_LINK_TEST 1\n")
        for (target in listOf("15.0", "15.1")) {
            val changed = link(target)
            assertEquals(TaskOutcome.UP_TO_DATE, changed.task(":compileBloodHost")?.outcome)
            assertEquals(TaskOutcome.SUCCESS, changed.task(":linkBloodDesktop")?.outcome)
        }
    }

    @Test
    fun `AGP 8 packages separate native libraries for each module`() =
        checkApp("8.13.2", "8.14.3", "2.3.21", 36)

    @Test
    fun `AGP 9 packages separate native libraries for each module`() =
        checkApp("9.4.1", "9.7.1", "2.4.20", 37)

    private fun checkApp(agp: String, gradle: String, kotlin: String, sdk: Int) {
        val agp8 = agp.startsWith("8.")
        val modules = mutableListOf("shared", "mobile", "peer")
        if (agp8) modules.add("legacy")
        writeProject(agp, agp8, kotlin, modules)
        writeKmpLibraries(agp8, sdk)
        writeAndroidModules(agp8, sdk, modules)

        val jvm = runner(":mobile:jvmJar").withGradleVersion(gradle).build()
        assertNull(jvm.task(":mobile:prepareBloodCompiler"))
        runner(":app:assembleDebug", ":app:assembleRelease", ":shared:jvmJar")
            .withGradleVersion(gradle).build()
        val outputs = project.root.resolve("app/build/outputs")
        val mapping = outputs.resolve("mapping/release/mapping.txt").readText()
        for (module in modules + "app") {
            val name = "example.$module.blood.Probe"
            assertTrue("R8 renamed $name", "$name -> $name:" in mapping)
        }
        for (variant in listOf("debug", "release")) {
            val apk = outputs.resolve("apk/$variant/app-$variant.apk")
            verifyLibraries(apk, modules + "app")
            apk.copyTo(File("build/compatibility/$agp/${apk.name}"), overwrite = true)
        }
    }

    private fun writeProject(agp: String, agp8: Boolean, kotlin: String, modules: List<String>) {
        val androidPlugin = if (agp8) """kotlin("android") version "$kotlin" apply false""" else ""
        project.root.resolve("settings.gradle.kts").appendText(
            (modules + "app").joinToString("\n", postfix = "\n") { """include(":$it")""" }
        )
        write("build.gradle.kts", """
            plugins {
                id("com.android.application") version "$agp" apply false
                id("com.android.library") version "$agp" apply false
                id("com.android.kotlin.multiplatform.library") version "$agp" apply false
                kotlin("multiplatform") version "$kotlin" apply false
                $androidPlugin
                id("com.timiaregbesola.blood.android") version "$version" apply false
                id("com.timiaregbesola.blood") version "$version" apply false
            }
        """)
    }

    private fun probe(module: String, sourceSet: String, expression: String) {
        write("$module/src/$sourceSet/blood/probe.blood", """
            @export("add")
            pub fn add(a: i32, b: i32) -> i32 { $expression }
        """)
    }

    private fun writeKmpLibraries(agp8: Boolean, sdk: Int) {
        for (module in listOf("shared", "mobile")) {
            val shared = module == "shared"
            write("$module/build.gradle.kts", """
                plugins {
                    kotlin("multiplatform")
                    id("com.android.kotlin.multiplatform.library")
                    id("com.timiaregbesola.blood${if (shared) "" else ".android"}")
                }
                kotlin {
                    jvmToolchain(17)
                    ${if (agp8) "androidLibrary" else "android"} {
                        namespace = "example.$module"
                        compileSdk = $sdk
                        minSdk = 28
                    }
                    jvm()
                }
                ${if (shared) "blood { namespace.set(\"example.shared.blood\") }" else ""}
            """)
        }
        probe("shared", "commonMain", "a + b")
        probe("mobile", "androidMain", "a - b")
        write("shared/src/commonMain/kotlin/Api.kt", """
            package example.shared
            fun add(a: Int, b: Int) = example.shared.blood.Probe.add(a, b)
        """)
    }

    private fun writeAndroidModules(agp8: Boolean, sdk: Int, modules: List<String>) {
        val android = """
            namespace = "example." + project.name
            compileSdk = $sdk
            ndkVersion = "29.0.14206865"
            defaultConfig { minSdk = 28 }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        """
        val kotlinAndroid = if (agp8) "kotlin(\"android\")" else ""
        write("peer/build.gradle.kts", """
            plugins {
                id("com.android.library")
                $kotlinAndroid
                id("com.timiaregbesola.blood.android")
            }
            android { $android }
        """)
        probe("peer", "main", "a * b")
        if (agp8) {
            write("legacy/build.gradle.kts", """
                plugins {
                    kotlin("multiplatform")
                    id("com.android.library")
                    id("com.timiaregbesola.blood.android")
                }
                kotlin { jvmToolchain(17); androidTarget(); jvm() }
                android { $android }
            """)
            probe("legacy", "androidMain", "b - a")
        }
        write("app/build.gradle.kts", """
            plugins {
                id("com.android.application")
                $kotlinAndroid
                id("com.timiaregbesola.blood.android")
            }
            android {
                $android
                buildTypes {
                    release {
                        isMinifyEnabled = true
                        signingConfig = signingConfigs.getByName("debug")
                        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
                    }
                }
            }
            dependencies {
                ${modules.joinToString("\n") { "implementation(project(\":$it\"))" }}
            }
        """)
        probe("app", "main", "a + b + 2")
        write("app/src/main/AndroidManifest.xml", """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application><activity android:name=".MainActivity" android:exported="true" /></application>
            </manifest>
        """)
        write("app/src/main/kotlin/MainActivity.kt", """
            package example.app
            class MainActivity : android.app.Activity() {
                override fun onCreate(state: android.os.Bundle?) {
                    super.onCreate(state)
                    val values = listOf(example.shared.add(2, 3), example.mobile.blood.Probe.add(2, 3),
                        example.peer.blood.Probe.add(2, 3), example.app.blood.Probe.add(2, 3)
                        ${if (agp8) ", example.legacy.blood.Probe.add(2, 3)" else ""})
                    title = values.joinToString()
                    android.util.Log.i("BloodResult", title.toString())
                }
            }
        """)
    }

    private fun verifyLibraries(apk: File, modules: List<String>) {
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        val objdump = File(sdk, "ndk/29.0.14206865/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-objdump")
        ZipFile(apk).use { zip ->
            for (module in modules) {
                val base = androidLibraryName("example.$module.blood", "probe")
                for (lib in listOf("lib$base.so", "lib${base}_jni.so")) {
                    val entry = requireNotNull(zip.getEntry("lib/arm64-v8a/$lib")) { "$lib missing in $apk" }
                    val file = project.root.resolve(lib)
                    zip.getInputStream(entry).use { file.writeBytes(it.readBytes()) }
                    val process = ProcessBuilder(objdump.path, "-p", file.path).redirectErrorStream(true).start()
                    val headers = process.inputStream.bufferedReader().readLines().map { it.trim().split(Regex("\\s+")) }
                    assertEquals(0, process.waitFor())
                    assertTrue("Wrong SONAME for $lib", listOf("SONAME", lib) in headers)
                    if (lib.endsWith("_jni.so")) {
                        val needed = headers.filter { it.first() == "NEEDED" && it.last().startsWith("libblood_") }
                        assertEquals("Wrong dependency for $lib", listOf("lib$base.so"), needed.map { it.last() })
                    }
                }
            }
        }
    }
}
