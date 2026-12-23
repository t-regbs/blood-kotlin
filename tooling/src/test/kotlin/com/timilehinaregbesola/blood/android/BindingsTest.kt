package com.timilehinaregbesola.blood.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BindingsTest {
    private val header = checkNotNull(javaClass.getResource("/probe.h")).readText()
    private val probeBuffers = setOf("fill_buffer")
    private val scale = "extern float scale(float x);"

    private fun generate(source: String = header, buffers: Set<String> = probeBuffers) =
        Bindings.generate(source, "probe", "com.timilehinaregbesola.blood.probe.blood", buffers)

    private fun reject(source: String, reason: String, buffers: Set<String> = probeBuffers) {
        val e = assertThrows(IllegalArgumentException::class.java) { generate(source, buffers) }
        assertTrue("Expected '$reason' in '${e.message}'", e.message.orEmpty().contains(reason))
    }

    @Test
    fun `shared bindings pass byte arrays to JNI through direct buffers`() {
        val api = Bindings.exports(header, "probe", "blood", probeBuffers)
        val common = commonSource("blood", "Probe", api)
        assertTrue(common.contains("public expect object Probe"))
        assertTrue(common.contains("public fun fillBuffer(n: kotlin.Int, data: kotlin.ByteArray)"))
        assertTrue("java." !in common)
        val android = Bindings.generate(header, "probe", "blood", probeBuffers, shared = true)
        assertTrue(android.kotlin.contains("public actual fun fillBuffer(n: kotlin.Int, data: kotlin.ByteArray)"))
        assertTrue(android.kotlin.contains("private external fun native_fill_buffer(n: kotlin.Int, data: java.nio.ByteBuffer)"))
        assertTrue(android.kotlin.contains("_direct.get(data)"))
        assertTrue(android.c.contains("(ILjava/nio/ByteBuffer;)I"))
    }

    @Test
    fun `the ARM64 header generates stable Kotlin bindings and JNI registrations`() {
        val actual = generate()
        assertEquals(actual, generate())
        assertEquals(actual, generate(header.replace("\n", "\r\n")))
        assertEquals("Probe", actual.className)
        assertEquals("-keep class com.timilehinaregbesola.blood.probe.blood.Probe { private native <methods>; }\n", actual.rules)
        assertTrue(actual.kotlin.contains("package com.timilehinaregbesola.blood.probe.blood"))
        assertTrue(actual.kotlin.contains("System.loadLibrary(\"blood_probe_7496f5aca8d82a8d8607b6b1_jni\")"))
        assertTrue(actual.kotlin.contains("public fun checkedDivide(a: kotlin.Int, b: kotlin.Int): kotlin.Int"))
        assertTrue(actual.kotlin.contains("private external fun native_scale(x: kotlin.Float): kotlin.Float"))
        assertTrue(actual.kotlin.contains("fillBuffer(n: kotlin.Int, data: java.nio.ByteBuffer)"))
        assertTrue(actual.c.contains("#include \"probe.h\""))
        assertTrue(actual.c.contains("FindClass(env, \"com/timilehinaregbesola/blood/probe/blood/Probe\")"))
        assertTrue(actual.c.contains("RegisterNatives(env, owner, blood_kotlin_jni_methods, 4)"))
        assertEquals(
            listOf("native_add (II)I", "native_checked_divide (II)I", "native_fill_buffer (ILjava/nio/ByteBuffer;)I", "native_scale (F)F"),
            Regex("""\{"(native_\w+)", "([^"]+)",""").findAll(actual.c).map { it.groupValues.drop(1).joinToString(" ") }.toList()
        )
        assertTrue(actual.c.contains("checked_divide(bk_0, bk_1);\n    blood_kotlin_jni_check(bk_env, \"checked_divide\");"))
        assertTrue(actual.c.contains("blood_last_trap_code()"))
        assertTrue(actual.c.contains("blood_last_trap_msg()"))
    }

    @Test
    fun `functions can take no arguments and return nothing`() {
        val g = generate(header.replace(scale, "extern void reset_scene(void);"))
        assertTrue(g.kotlin.contains("fun resetScene(): kotlin.Unit"))
        assertTrue(g.c.contains("\"native_reset_scene\", \"()V\""))
        assertTrue(g.c.contains("    reset_scene();\n    blood_kotlin_jni_check(bk_env, \"reset_scene\");"))
    }

    @Test
    fun `library names and Kotlin class names follow separate rules`() {
        val g = Bindings.generate(header, "my_probe", "example.demo.blood", probeBuffers)
        assertEquals("MyProbe", g.className)
        assertTrue(g.kotlin.contains("System.loadLibrary(\"blood_my_probe_5a4ba4a3b09c07b26e731e64_jni\")"))
        assertTrue(g.c.contains("\"example/demo/blood/MyProbe\""))
        assertTrue(g.c.contains("#include \"my_probe.h\""))
    }

    @Test
    fun `Android libraries and JNI bridges have unique names across modules`() {
        val packages = listOf("probe", "probe_jni", "x".repeat(80), "x".repeat(81))
        val names = listOf("example.peer", "example.shared").flatMap { ns ->
            packages.flatMap { pkg ->
                val name = androidLibraryName(ns, pkg)
                listOf(name, "${name}_jni")
            }
        }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { it.length <= 75 && it.matches(Regex("[A-Za-z0-9_]+")) })
    }

    @Test
    fun `a signature change updates both Kotlin and JNI`() {
        val g = generate(header.replace("add(int32_t a, int32_t b)", "add(int32_t a, int32_t b, int32_t c)"))
        assertTrue(g.kotlin.contains("add(a: kotlin.Int, b: kotlin.Int, c: kotlin.Int)"))
        assertTrue(g.c.contains("\"native_add\", \"(III)I\""))
        assertTrue(g.c.contains("add(bk_0, bk_1, bk_2)"))
    }

    @Test
    fun `JNI borrows only full writable direct buffers`() {
        val g = generate()
        for (guard in listOf("data.isDirect", "!data.isReadOnly", "data.capacity() > 0",
                "data.position() == 0", "data.limit() == data.capacity()", "java.nio.ByteOrder.LITTLE_ENDIAN")) {
            assertTrue(guard, g.kotlin.contains(guard))
        }
        assertTrue(g.c.contains("GetDirectBufferAddress"))
        assertTrue(g.c.contains("GetDirectBufferCapacity"))
        assertTrue(g.c.contains("fill_buffer(bk_0, bk_address, (size_t)bk_size)"))
    }

    @Test
    fun `module permissions cover renamed exports and still require valid byte slices`() {
        val all = setOf("*")
        assertEquals(generate(), generate(header, all))
        val renamed = header.replace("fill_buffer", "write_bytes")
        assertEquals(generate(renamed, setOf("write_bytes")), generate(renamed, all))
        val scalars = header.lines().filterNot { "fill_buffer(" in it }.joinToString("\n")
        assertEquals(generate(scalars, emptySet()), generate(scalars, all))
        reject(header, "individual export names", all + "fill_buffer")
        reject(header.replace("uint8_t *data_ptr", "const uint8_t *data_ptr"), "fill_buffer", all)
        reject(header.replace("size_t data_len", "size_t other_len"), "data_len", all)
        reject(header.replace("size_t data_len", "size_t data_len, uint8_t *x_ptr, size_t x_len"), "Multiple buffers", all)
    }

    @Test
    fun `buffer exports require explicit approval and a valid signature`() {
        reject(header, "explicit opt-in", emptySet())
        reject(header, "absent", probeBuffers + "absent")
        reject(header, "scale", probeBuffers + "scale")
        reject(header.replace("uint8_t *data_ptr", "const uint8_t *data_ptr"), "fill_buffer")
        reject(header.replace("size_t data_len", "size_t other_len"), "data_len")
        reject(header.replace("size_t data_len", "size_t data_len, uint8_t *x_ptr, size_t x_len"), "Multiple buffers")
    }

    @Test
    fun `the parser rejects unsupported types and malformed declarations`() {
        for (bad in listOf("extern double scale(float x);", "extern float scale(double x);",
                "extern float scale(float *x);", "extern void scale();", "extern float scale(float);",
                "extern float scale(float x, ...);", "extern float scale(float x)", "extern float scale(float x); int x;")) {
            reject(header.replace(scale, bad), "scale")
        }
        reject(header.replace(scale, "extern int32_t scale(int64_t x);"), "i32")
    }

    @Test
    fun `the parser rejects unexpected header directives and runtime hooks`() {
        reject(header.replace("#define PROBE_H", "#define WRONG"), "WRONG")
        reject(header.replace("extern const char *blood_last_trap_msg", "extern char *blood_last_trap_msg"), "blood_last_trap_msg")
        reject(header.replace(scale, "extern int32_t blood_last_trap_code(void);"), "runtime hook")
        reject(header.replace(scale, "#define SCALE 1"), "#define SCALE 1")
        reject(header.replace(Regex("(?m)^extern (int32_t|float) (add|scale|fill_buffer|checked_divide)\\(.*$"), ""), "No Blood @export")
    }

    @Test
    fun `Wasm headers omit native runtime hooks`() {
        val wasm = header.substringBefore("/* Embedding runtime") + header.substring(header.lastIndexOf("#ifdef __cplusplus"))
        fun parse(source: String) = Bindings.exports(source, "probe", "blood", probeBuffers, HeaderFormat.WASM)
        assertEquals(Bindings.exports(header, "probe", "blood", probeBuffers), parse(wasm))
        reject(wasm, "runtime hooks")
        assertThrows(IllegalArgumentException::class.java) { parse(header) }
        assertThrows(IllegalArgumentException::class.java) { parse(wasm.replace(scale, "extern double scale(double x);")) }
    }

    @Test
    fun `bindings reject reserved and conflicting names`() {
        reject(header.replace(scale, "extern float checkedDivide(float x);"), "collides")
        reject(header.replace(scale, "extern float when(float x);"), "reserved")
        reject(header.replace(scale, "extern float hash_code(float x);"), "reserved")
        reject(header.replace(scale, "extern float scale(float a_b, float aB);"), "duplicate")
        assertThrows(IllegalArgumentException::class.java) { Bindings.generate(header, "../probe", "example.blood", probeBuffers) }
        assertThrows(IllegalArgumentException::class.java) { Bindings.generate(header, "probe", "example..blood", probeBuffers) }
    }
}
