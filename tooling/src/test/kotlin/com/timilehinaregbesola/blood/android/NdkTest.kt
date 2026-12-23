package com.timilehinaregbesola.blood.android

import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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

    @Test fun parallelRequestsInstallOnceAndOfflineBuildReusesTheToolchain() {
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

    @Test fun missingNdkDoesNotInstallOfflineAndChecksFilesAfterSdkManagerExits() {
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
