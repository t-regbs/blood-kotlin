package com.timiaregbesola.blood.android

import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class BloodCompilerTest {
    @get:Rule val temp = TemporaryFolder()
    private val home get() = temp.root
    private val sha256OfAbc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val downloads = AtomicInteger()
    private val checkout get() = home.resolve("project/.tools/blood/bin/blood")
    private val managed get() = home.resolve("gradle/blood/$BLOOD_VERSION/bin/blood")
    private val incompatibleVersion = "$BLOOD_VERSION-dev"

    private fun compiler(file: File, version: String = BLOOD_VERSION) = file.apply {
        parentFile.mkdirs()
        writeText(
            """
            #!/bin/sh
            [ "$1" = --version ] || exit 1
            echo 'blood $version (test)'
            """.trimIndent() + "\n"
        )
        check(setExecutable(true))
    }

    @Test
    fun `a pinned installation works without PATH when the default version differs`() {
        compiler(home.resolve(".blood/bin/blood"), incompatibleVersion)
        val pinned = compiler(home.resolve(".blood/toolchains/v$BLOOD_VERSION/blood"))
        assertEquals(pinned, selectCompiler(null, checkout, managed, home, "", null))
        assertFalse(managed.exists())
    }

    @Test
    fun `compiler discovery skips incompatible versions and checks BLOOD_HOME and PATH`() {
        compiler(checkout, incompatibleVersion)
        val other = compiler(home.resolve("other/blood"), "${BLOOD_VERSION}0")
        val correct = compiler(home.resolve("my tools/bin/blood"))
        val custom = compiler(home.resolve("custom/bin/blood"))
        assertEquals(custom, selectCompiler(null, checkout, managed, home, other.parent, home.resolve("custom").path))
        val path = listOf(other.parent, correct.parent).joinToString(File.pathSeparator)
        assertEquals(correct, selectCompiler(null, checkout, managed, home, path, null))
    }

    @Test
    fun `an explicit compiler path takes priority and must be valid`() {
        compiler(checkout)
        val explicit = compiler(home.resolve("explicit/blood"))
        assertEquals(explicit, selectCompiler(explicit.path, checkout, managed, home, "", null))
        compiler(explicit, incompatibleVersion)
        for (path in listOf(explicit.path, home.resolve("missing").path)) {
            val failure = assertThrows(GradleException::class.java) {
                selectCompiler(path, checkout, managed, home, "", null)
            }
            assertTrue(failure.message.orEmpty().contains("blood.executable"))
        }
    }

    @Test
    fun `the cache must contain a compatible compiler and standard library`() {
        val shell = compiler(home.resolve("path/blood"))
        compiler(managed)
        assertEquals(shell, selectCompiler(null, checkout, managed, home, shell.parent, null))
        managed.parentFile.resolve("std-store").mkdir()
        managed.parentFile.resolve("std-store/sysroot.k2").writeText("test")
        assertEquals(managed, selectCompiler(null, checkout, managed, home, shell.parent, null))
        compiler(managed, incompatibleVersion)
        assertEquals(shell, selectCompiler(null, checkout, managed, home, shell.parent, null))
    }

    private fun install(offline: Boolean = false, version: String = BLOOD_VERSION) {
        installCompiler(home, offline, sha256OfAbc, { file ->
            downloads.incrementAndGet()
            file.writeText("abc")
        }) { _, bin ->
            compiler(bin.resolve("blood"), version)
            bin.resolve("std-store").mkdir()
            bin.resolve("std-store/sysroot.k2").writeText("test")
        }
    }

    @Test
    fun `a mismatched compiler never enters the cache`() {
        val error = assertThrows(GradleException::class.java) { install(version = incompatibleVersion) }
        assertTrue(error.message.orEmpty().contains(incompatibleVersion))
        assertFalse(home.resolve("bin").exists())
        install()
        assertTrue(home.resolve("bin/blood").canExecute())
    }

    @Test
    fun `concurrent builds share one compiler download and can then run offline`() {
        assertThrows(GradleException::class.java) { install(offline = true) }
        assertEquals(0, downloads.get())
        val pool = Executors.newFixedThreadPool(2)
        try {
            List(2) { pool.submit { install() } }.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        install(offline = true)
        assertEquals(1, downloads.get())
        assertTrue(home.resolve("bin/blood").canExecute())
    }

    @Test
    fun `the installer rejects corrupt downloads before extraction`() {
        val error = assertThrows(GradleException::class.java) {
            installCompiler(home, false, sha256OfAbc, { it.writeText("corrupt") }) { _, _ ->
                error("Unpacked an unverified archive")
            }
        }
        assertTrue(error.message.orEmpty().contains("SHA-256"))
        assertFalse(home.resolve("bin").exists())
        assertTrue(home.listFiles().orEmpty().none(File::isDirectory))
    }

    @Test
    fun `the next build recovers from an interrupted extraction`() {
        assertThrows(IOException::class.java) {
            installCompiler(home, false, sha256OfAbc, { it.writeText("abc") }) { _, bin ->
                bin.resolve("blood").writeText("partial")
                throw IOException("interrupted")
            }
        }
        assertFalse(home.resolve("bin").exists())
        install()
        assertTrue(home.resolve("bin/blood").canExecute())
    }
}
