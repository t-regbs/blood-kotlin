package com.timilehinaregbesola.blood.android

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
import java.util.zip.ZipFile

class ConsumerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `an existing Android app rebuilds after Blood source and export changes`() {
        assumeTrue(java.lang.Boolean.getBoolean("blood.functional"))
        val compiler = System.getProperty("blood.compiler")
        val project = temporary.newFolder("Existing Android App")
        fun write(path: String, content: String) = with(project.resolve(path)) {
            parentFile.mkdirs()
            writeText(content.trimIndent() + "\n")
        }

        // AGP and the plugin under test must share the buildscript classloader.
        val metadata = Properties()
        checkNotNull(javaClass.getResourceAsStream("/plugin-under-test-metadata.properties")).use { metadata.load(it) }
        write("plugin-classpath.txt", metadata.getProperty("implementation-classpath")
            .split(File.pathSeparator).joinToString("\n"))
        write("settings.gradle", """
            dependencyResolutionManagement { repositories { google(); mavenCentral() } }
            rootProject.name = 'consumer'
            include ':app'
        """)
        write("app/build.gradle", """
            buildscript {
                repositories { google(); mavenCentral() }
                dependencies {
                    classpath 'com.android.tools.build:gradle:9.4.1'
                    classpath files(rootProject.file('plugin-classpath.txt').readLines('UTF-8'))
                }
            }
            apply plugin: 'com.android.application'
            apply plugin: 'com.timilehinaregbesola.blood.android'
            android {
                namespace = 'com.timilehinaregbesola.blood.consumer'
                ndkVersion = '29.0.14206865'
                compileSdk = 37
                defaultConfig {
                    minSdk = 28
                    targetSdk = 37
                }
            }
        """)
        write("app/src/main/AndroidManifest.xml", """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application><activity android:name=".MainActivity" /></application>
            </manifest>
        """)
        fun kotlinCall(expression: String) {
            write("app/src/main/kotlin/com/timilehinaregbesola/blood/consumer/MainActivity.kt", """
                package com.timilehinaregbesola.blood.consumer

                import com.timilehinaregbesola.blood.consumer.blood.Probe

                class MainActivity : android.app.Activity() {
                    override fun onCreate(savedInstanceState: android.os.Bundle?) {
                        super.onCreate(savedInstanceState)
                        title = $expression.toString()
                    }
                }
            """)
        }
        var source = "app/src/main/blood/probe.blood"
        fun blood(symbol: String, declaration: String, extra: String = "") {
            write(source, """
                @export("$symbol")
                pub fn $symbol$declaration
                $extra
            """)
        }

        val gradleHome = System.getenv("GRADLE_USER_HOME")?.let(::File)
            ?: File(System.getProperty("user.home"), ".gradle")
        fun assemble(fail: Boolean = false, both: Boolean = false): BuildResult {
            val args = buildList {
                add(":app:assembleDebug")
                add("--no-build-cache")
                add("--max-workers=3")
                add("--stacktrace")
                if (compiler != null) add("-Pblood.executable=$compiler")
                if (both) {
                    add(":app:assembleRelease")
                    add("--parallel")
                }
            }
            val runner = GradleRunner.create()
                .withProjectDir(project)
                .withTestKitDir(gradleHome)
                .withArguments(args)
            return if (fail) runner.buildAndFail() else runner.build()
        }
        fun BuildResult.expect(task: String, state: TaskOutcome) {
            assertEquals(output.takeLast(5000), state, task(":app:$task")?.outcome)
        }
        fun nativeLibrary(variant: String): ByteArray {
            val dir = project.resolve("app/build/outputs/apk/$variant")
            val apk = dir.listFiles().orEmpty().single { it.extension == "apk" }
            return ZipFile(apk).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/") }.toList()
                val base = androidLibraryName("com.timilehinaregbesola.blood.consumer.blood", "probe")
                for (file in listOf("lib$base.so", "lib${base}_jni.so")) {
                    assertEquals(1, names.count { it == "lib/arm64-v8a/$file" })
                }
                zip.getInputStream(zip.getEntry("lib/arm64-v8a/lib$base.so")).use { it.readBytes() }
            }
        }

        kotlinCall("Probe.add(2, 3)")
        blood("add", "(a: i32, b: i32) -> i32 { a + b }")
        assemble().expect("compileBloodDebug", TaskOutcome.SUCCESS)
        assertEquals(listOf("probe.blood"), project.resolve("app/src/main/blood").list()?.toList())
        val original = nativeLibrary("debug")
        val unchanged = assemble()
        for (task in listOf("compileBlood", "generateBindings", "linkBridge", "stageNative")) {
            unchanged.expect("${task}Debug", TaskOutcome.UP_TO_DATE)
        }

        blood("add", "(a: i32, b: i32) -> i32 { a + b + 1 }")
        with(assemble()) {
            expect("compileBloodDebug", TaskOutcome.SUCCESS)
            expect("generateBindingsDebug", TaskOutcome.UP_TO_DATE)
        }
        assertFalse("APK retained old Blood code", original.contentEquals(nativeLibrary("debug")))

        check(project.resolve(source).delete())
        source = "app/src/main/blood/src/lib.blood"
        write("app/src/main/blood/workspace.blood", """Workspace { members: ["."] }""")
        write("app/src/main/blood/package.blood", """
            Package {
                name: "probe"
                src: "src"
                ffi: Ffi { symbols: ["*"] }
            }
        """)
        val signature = "(a: i32, b: i32, c: i32) -> i32 { a + b + c }"
        blood("add", signature)
        assemble(fail = true).expect("compileDebugKotlin", TaskOutcome.FAILED)
        val add = "pub fn add$signature"
        blood("sum", signature, """@export("add") $add""")
        kotlinCall("(Probe.add(2, 3, 4) + Probe.sum(2, 3, 4))")
        assemble().expect("compileDebugKotlin", TaskOutcome.SUCCESS)

        blood("sum", signature, add)
        with(assemble(fail = true)) {
            expect("compileDebugKotlin", TaskOutcome.FAILED)
            assertTrue("MainActivity.kt" in output)
        }
        kotlinCall("Probe.sum(2, 3, 4)")
        blood("sum", signature.replace("i32", "i64"))
        with(assemble(fail = true)) {
            expect("generateBindingsDebug", TaskOutcome.FAILED)
            assertTrue("int64_t" in output)
        }
        blood("sum", "(a: i32) -> i32 { a + }")
        assemble(fail = true).expect("compileBloodDebug", TaskOutcome.FAILED)

        blood("sum", signature)
        val repaired = assemble(both = true)
        for (variant in listOf("Debug", "Release")) {
            repaired.expect("compileBlood$variant", TaskOutcome.SUCCESS)
            assertTrue(nativeLibrary(variant.lowercase()).isNotEmpty())
        }
    }
}
