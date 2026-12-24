package com.timilehinaregbesola.blood.android

import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class WasmTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun `an explicit linker takes priority and must be executable`() {
        val bin = temp.newFolder("llvm bin")
        val onPath = bin.resolve("wasm-ld").apply {
            createNewFile()
            check(setExecutable(true))
        }
        val custom = temp.newFile("lld").apply { check(setExecutable(true)) }
        assertEquals(onPath, findWasmLinker(null, bin.path, null))
        assertEquals(custom, findWasmLinker(null, bin.path, custom.path))
        assertThrows(GradleException::class.java) { findWasmLinker(null, bin.path, bin.path) }
        val work = temp.newFolder("work")
        repeat(2) {
            val alias = wasmLinkerExecutable(custom, work)
            assertEquals("wasm-ld", alias.name)
            assertTrue(Files.isSameFile(alias.toPath(), custom.toPath()))
        }
        assertEquals(onPath, wasmLinkerExecutable(onPath, work))
    }

    @Test
    fun `the compiler uses Clang beside the original linker`() {
        val bin = temp.newFolder("llvm", "bin")
        val lld = bin.resolve("lld")
        val clang = bin.resolve("clang")
        assertNull(wasmClang(lld))
        clang.createNewFile()
        assertNull(wasmClang(lld))
        check(clang.setExecutable(true))
        assertEquals(clang, wasmClang(lld))
        assertEquals(clang, wasmClang(bin.resolve("wasm-ld")))
    }

    @Test
    fun `embedded bindings preserve export names and use Kotlin types`() {
        val scale = Export("scale_by", "scaleBy", listOf(Argument("n", AbiType.FLOAT)), AbiType.FLOAT)
        val ping = Export("ping", "ping", emptyList(), AbiType.UNIT)
        val source = wasmSource("sample.shared", "Math", listOf(scale, ping), byteArrayOf(0, 97, 115, 109))
        assertTrue(source.contains("atob('AGFzbQ==')"))
        assertTrue(source.contains("@kotlin.js.JsName(\"scale_by\")"))
        assertTrue(source.contains("public actual fun scaleBy(n: kotlin.Float): kotlin.Float"))
        assertTrue(source.contains("public actual fun ping(): kotlin.Unit"))
        assertFalse(source.contains("blood_alloc"))
    }

    @Test
    fun `a byte array between scalar arguments becomes a pointer and size`() {
        val mutate = Export("mutate", "mutate", listOf(
            Argument("ptr", AbiType.INT), Argument("api", AbiType.BUFFER), Argument("size", AbiType.FLOAT)
        ), AbiType.UNIT)
        val source = wasmSource("sample.shared", "Math", listOf(mutate), byteArrayOf())
        assertTrue(source.contains("public actual fun mutate(ptr: kotlin.Int, api: kotlin.ByteArray, size: kotlin.Float)"))
        assertTrue(source.contains("_withBuffer(api) { _ptr, _size -> this.api.native_mutate(ptr, _ptr, _size, size) }"))
        assertTrue(source.contains("api.blood_alloc(size, 16)"))
        assertTrue(source.contains("api.blood_free(ptr, size)"))
        assertFalse(source.contains("java.nio"))
    }
}
