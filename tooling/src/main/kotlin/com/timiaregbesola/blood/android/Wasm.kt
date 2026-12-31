package com.timiaregbesola.blood.android

import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import java.util.Base64

internal fun findWasmLinker(sdk: File?, path: String, override: String?): File? {
    fun File.usable() = isFile && canExecute()
    if (!override.isNullOrBlank()) {
        val explicit = File(override)
        if (!explicit.usable()) throw GradleException("BLOOD_WASM_LD is not executable at $explicit")
        return explicit
    }
    val candidates = sequence {
        for (dir in path.split(File.pathSeparator)) if (dir.isNotBlank()) yield(File(dir, "wasm-ld"))
        for (prefix in listOf("/opt/homebrew", "/usr/local")) {
            for (bin in listOf("bin", "opt/lld/bin", "opt/llvm/bin")) yield(File("$prefix/$bin/wasm-ld"))
        }
        for (ndk in sdk?.resolve("ndk")?.listFiles().orEmpty().sortedByDescending { it.name }) {
            yield(ndk.resolve("toolchains/llvm/prebuilt/darwin-x86_64/bin/wasm-ld"))
        }
        val dependencies = File(System.getProperty("user.home"), ".konan/dependencies")
        for (llvm in dependencies.listFiles().orEmpty().sortedByDescending { it.name }) {
            if (llvm.name.startsWith("llvm-")) yield(llvm.resolve("bin/lld"))
        }
    }
    return candidates.firstOrNull { it.usable() }
}

internal fun wasmClang(linker: File): File? =
    linker.resolveSibling("clang").takeIf { it.isFile && it.canExecute() }

// Kotlin/Native bundles the multi-driver LLD. Its executable name selects the Wasm driver.
internal fun wasmLinkerExecutable(linker: File, work: File): File {
    if (linker.name != "lld") return linker
    val alias = work.resolve("wasm-ld").toPath()
    if (Files.isSymbolicLink(alias)) Files.delete(alias)
    return Files.createSymbolicLink(alias, linker.absoluteFile.toPath()).toFile()
}

internal fun wasmSource(namespace: String, className: String, exports: List<Export>, wasm: ByteArray): String = buildString {
    val buffers = exports.any { e -> e.args.any { it.type == AbiType.BUFFER } }
    val memory = if (buffers) ", kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class" else ""
    appendLine("@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class$memory)")
    appendLine("@file:Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
    appendLine("package $namespace")
    appendLine()
    if (buffers) {
        appendLine(copyBytesHelper)
        appendLine()
    }
    appendLine("private external interface ${className}Exports : kotlin.js.JsAny {")
    if (buffers) {
        appendLine("    val memory: kotlin.js.JsAny")
        appendLine("    fun blood_alloc(size: kotlin.Int, alignment: kotlin.Int): kotlin.Int")
        appendLine("    fun blood_free(ptr: kotlin.Int, size: kotlin.Int): kotlin.Unit")
    }
    for (export in exports) {
        val params = export.args.joinToString {
            if (it.type == AbiType.BUFFER) "_ptr: kotlin.Int, _size: kotlin.Int" else "${it.name}: ${it.type.kotlin}"
        }
        appendLine("    @kotlin.js.JsName(\"${export.symbol}\")")
        appendLine("    fun ${export.native}($params): ${export.result.kotlin}")
    }
    appendLine("}")
    appendLine()
    appendWasmLoader(className, wasm, buffers)
    appendLine()
    appendLine("public actual object $className {")
    appendLine("    private val api = _load$className()")
    if (buffers) appendLine(bufferHelper.prependIndent("    "))
    for (export in exports) {
        val params = export.args.joinToString { "${it.name}: ${it.type.commonKotlin}" }
        val buffer = export.args.singleOrNull { it.type == AbiType.BUFFER }
        val args = export.args.joinToString { if (it.type == AbiType.BUFFER) "_ptr, _size" else it.name }
        val call = "this.api.${export.native}($args)"
        appendLine("    public actual fun ${export.method}($params): ${export.result.kotlin} = try {")
        if (buffer == null) appendLine("        $call")
        else appendLine("        _withBuffer(${buffer.name}) { _ptr, _size -> $call }")
        appendLine("    } catch (_trap: kotlin.js.JsException) {")
        appendLine("        throw kotlin.IllegalStateException(\"${export.symbol} trapped: \" + _trap.message, _trap)")
        appendLine("    }")
    }
    appendLine("}")
}

private fun StringBuilder.appendWasmLoader(className: String, wasm: ByteArray, buffers: Boolean) {
    appendLine("private fun _load$className(): ${className}Exports = js(\"\"\"{")
    appendLine("    const bytes = Uint8Array.from(atob('${Base64.getEncoder().encodeToString(wasm)}'), c => c.charCodeAt(0));")
    appendLine("    const compiled = new WebAssembly.Module(bytes);")
    appendLine("    const calls = Object.create(null);")
    appendLine("    const instantiate = () => {")
    appendLine("        const api = new WebAssembly.Instance(compiled).exports;")
    appendLine("        if (api.__wasm_call_ctors) api.__wasm_call_ctors();")
    if (buffers) appendLine("        calls.memory = api.memory;")
    appendLine("        return api;")
    appendLine("    };")
    appendLine("    let api = instantiate();")
    appendLine("    for (const name of Object.keys(api)) {")
    appendLine("        if (typeof api[name] !== 'function') continue;")
    appendLine("        calls[name] = (...args) => {")
    // Blood retires a trapped instance. Keep its memory for copy-back, but never free
    // its pointer in either the retired instance or the next one.
    appendLine("            if (api === null) {")
    if (buffers) appendLine("                if (name === 'blood_free') return;")
    appendLine("                api = instantiate();")
    appendLine("            }")
    // Rethrow in JavaScript so Kotlin can catch the original Wasm trap.
    appendLine("            try { return api[name](...args); }")
    appendLine("            catch (e) { api = null; throw new Error(String(e)); }")
    appendLine("        };")
    appendLine("    }")
    appendLine("    return calls;")
    appendLine("}\"\"\")")
}

private val copyBytesHelper = """
    private fun _copyBytes(src: kotlin.js.JsAny, from: kotlin.Int, dst: kotlin.js.JsAny, to: kotlin.Int, size: kotlin.Int): kotlin.Unit =
        js("new Uint8Array(dst.buffer, to >>> 0, size).set(new Uint8Array(src.buffer, from >>> 0, size))")
""".trimIndent()

// Kotlin and Blood use different linear memories. Recreate both views after the call in case memory grew.
private val bufferHelper = """
    private inline fun <R> _withBuffer(bytes: kotlin.ByteArray, call: (kotlin.Int, kotlin.Int) -> R): R {
        kotlin.require(bytes.isNotEmpty()) { "Blood requires a nonempty buffer" }
        return kotlin.wasm.unsafe.withScopedMemoryAllocator { allocator ->
            val size = bytes.size
            val staging = allocator.allocate(size)
            for (i in bytes.indices) (staging + i).storeByte(bytes[i])
            val offset = staging.address.toInt()
            val memory = kotlin.wasm.unsafe.wasmMemory
            val ptr = api.blood_alloc(size, 16)
            kotlin.check(ptr != 0) { "Blood could not allocate a Wasm buffer" }
            try {
                _copyBytes(memory, offset, api.memory, ptr, size)
                try {
                    call(ptr, size)
                } finally {
                    _copyBytes(api.memory, ptr, memory, offset, size)
                    for (i in bytes.indices) bytes[i] = (staging + i).loadByte()
                }
            } finally {
                api.blood_free(ptr, size)
            }
        }
    }
""".trimIndent()
