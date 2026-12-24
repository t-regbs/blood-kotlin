package com.timiaregbesola.blood.android

import java.security.MessageDigest
import java.util.HexFormat

private const val LIBRARY_NAME_PREFIX_LENGTH = 40
private const val LIBRARY_DIGEST_BYTES = 12
private const val MAX_JVM_INSTANCE_ARGUMENTS = 254

internal fun androidLibraryName(namespace: String, packageName: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$namespace:$packageName".toByteArray())
    val suffix = HexFormat.of().formatHex(digest, 0, LIBRARY_DIGEST_BYTES)
    return "blood_${packageName.take(LIBRARY_NAME_PREFIX_LENGTH)}_$suffix"
}

data class Generated(val kotlin: String, val c: String, val rules: String, val className: String)

internal enum class HeaderFormat { NATIVE, WASM }

object Bindings {
    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val keywords = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
        "in", "interface", "is", "null", "object", "package", "return", "super", "this",
        "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while"
    )
    private val objectMethods = setOf(
        "equals", "hashCode", "toString", "getClass", "clone", "wait", "notify", "notifyAll", "finalize"
    )

    fun generate(
        header: String, packageName: String, namespace: String, buffers: Set<String>, shared: Boolean = false,
    ): Generated {
        val exports = exports(header, packageName, namespace, buffers)
        val className = className(packageName)
        return Generated(
            kotlin = kotlinSource(namespace, className, exports, shared,
                """java.lang.System.loadLibrary("${androidLibraryName(namespace, packageName)}_jni")"""),
            c = jniSource(namespace, className, packageName, exports),
            rules = keepRules(namespace, packageName),
            className = className
        )
    }

    internal fun exports(
        header: String, packageName: String, namespace: String, buffers: Set<String>,
        format: HeaderFormat = HeaderFormat.NATIVE,
    ): List<Export> {
        require(identifier.matches(packageName)) { "Invalid Blood package name '$packageName'" }
        require(namespace.split('.').all {
            identifier.matches(it) && it !in keywords && it.any { ch -> ch != '_' }
        }) { "Invalid Kotlin namespace '$namespace'" }
        className(packageName)
        val exports = parseHeader(header, buffers, format)
        val methods = mutableSetOf<String>()
        for (export in exports) {
            val name = export.method
            require(name !in keywords && name !in objectMethods &&
                export.symbol !in setOf("JNI_OnLoad", "JNI_OnUnload") &&
                !export.symbol.startsWith("blood_kotlin_jni_")) {
                "Export '${export.symbol}' has a reserved name. Rename its @export symbol."
            }
            require(methods.add(name)) { "Export '${export.symbol}' collides with another Kotlin method '$name'" }
        }
        return exports
    }

    internal fun className(packageName: String) = camel(packageName).replaceFirstChar { it.uppercaseChar() }

    internal fun keepRules(namespace: String, packageName: String) =
        "-keep class $namespace.${className(packageName)} { private native <methods>; }\n"

    internal fun kotlinSource(
        namespace: String, className: String, exports: List<Export>, shared: Boolean, load: String,
    ) = buildString {
        val modifier = if (shared) "actual " else ""
        if (shared) appendLine("@file:Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
        appendLine("package $namespace")
        appendLine()
        appendLine("public ${modifier}object $className {")
        appendLine("    init {")
        appendLine(load.prependIndent("        "))
        appendLine("    }")
        for (export in exports) {
            val params = export.args.joinToString { "${it.name}: ${it.type.kotlin}" }
            val publicParams = if (shared) export.args.joinToString { "${it.name}: ${it.type.commonKotlin}" } else params
            val args = export.args.joinToString { if (shared && it.type == AbiType.BUFFER) "_direct" else it.name }
            val result = export.result.kotlin
            appendLine()
            appendLine("    public ${modifier}fun ${export.method}($publicParams): $result {")
            val n = export.args.find { it.type == AbiType.BUFFER }?.name
            if (n != null && shared) {
                appendLine("        kotlin.require($n.isNotEmpty()) { \"${export.symbol}: empty buffer\" }")
                appendLine("        val _direct = java.nio.ByteBuffer.allocateDirect($n.size)")
                appendLine("        _direct.duplicate().put($n)")
                appendLine("        try {")
                appendLine("            return ${export.native}($args)")
                appendLine("        } finally {")
                appendLine("            _direct.get($n)")
                appendLine("        }")
            } else {
                if (n != null) {
                    appendLine("        kotlin.require($n.isDirect && !$n.isReadOnly && $n.capacity() > 0 &&")
                    appendLine("            $n.position() == 0 && $n.limit() == $n.capacity() &&")
                    appendLine("            $n.order() == java.nio.ByteOrder.LITTLE_ENDIAN) {")
                    append("            \"${export.symbol}: $n must be a non-empty, writable direct little-endian buffer")
                    appendLine(" at position 0 with limit == capacity\"")
                    appendLine("        }")
                }
                appendLine("        return ${export.native}($args)")
            }
            appendLine("    }")
            appendLine("    private external fun ${export.native}($params): $result")
        }
        appendLine("}")
    }

    // Blood v0.0.19 prints one declaration per line. Reject unfamiliar scaffolding or ABI changes.
    private val comment = Regex("""(?s)/\*.*?\*/""")
    private val prototype = Regex("""extern (\w+) ([A-Za-z_]\w*)\(([^()]*)\);""")
    private val scalar = Regex("""(int32_t|float) ([A-Za-z_]\w*)""")
    private val buffer = Regex("""uint8_t \*([A-Za-z_]\w*)_ptr""")
    private val hooks = listOf(
        "extern int32_t blood_thread_enter(void);",
        "extern void blood_thread_leave(void);",
        "extern int32_t blood_last_trap_code(void);",
        "extern const char *blood_last_trap_msg(void);",
        "extern int32_t blood_cdylib_last_trap(void);"
    )
    private val hookNames = hooks.map { it.substringBefore("(").substringAfterLast(" ").trimStart('*') }
    private const val SUPPORTED = "Use i32, f32, a void result or one explicitly enabled mut [u8] parameter."

    private fun headerDeclarations(header: String, format: HeaderFormat): List<String> {
        val lines = comment.replace(header, " ").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val guard = lines.firstOrNull()?.removePrefix("#ifndef ").orEmpty()
        require(identifier.matches(guard)) { "Expected a guarded Blood --emit-header file" }
        val start = listOf(
            "#ifndef $guard", "#define $guard", "#include <stdbool.h>", "#include <stddef.h>",
            "#include <stdint.h>", "#ifdef __cplusplus", "extern \"C\" {", "#endif"
        )
        val closingGuards = listOf("#ifdef __cplusplus", "}", "#endif", "#endif")
        val end = when (format) {
            HeaderFormat.NATIVE -> hooks + closingGuards
            HeaderFormat.WASM -> closingGuards
        }
        for ((line, expected) in start.withIndex()) {
            require(lines.getOrNull(line) == expected) {
                "Unsupported Blood header line '${lines.getOrNull(line)}', expected '$expected'. $SUPPORTED"
            }
        }
        require(lines.takeLast(end.size) == end) {
            when (format) {
                HeaderFormat.NATIVE -> "Expected the five Blood runtime hooks (${hooks.joinToString()}) and standard closing guards"
                HeaderFormat.WASM -> "Expected standard closing guards in the Blood Wasm header"
            }
        }
        val declarations = lines.drop(start.size).dropLast(end.size)
        require(declarations.isNotEmpty()) { "No Blood @export functions in header" }
        return declarations
    }

    private fun parseHeader(header: String, buffers: Set<String>, format: HeaderFormat): List<Export> {
        val declarations = headerDeclarations(header, format)
        val allBuffers = "*" in buffers
        require(!allBuffers || buffers.size == 1) { "Use either '*' or individual export names in mutableBuffers" }
        val exports = declarations.map { line ->
            val (type, symbol, params) = prototype.matchEntire(line)?.destructured
                ?: errorHeader("Unsupported Blood declaration '$line'")
            require(symbol !in hookNames) {
                "Export '$symbol' collides with a Blood runtime hook"
            }
            val result = when (type) {
                "void" -> AbiType.UNIT
                "int32_t" -> AbiType.INT
                "float" -> AbiType.FLOAT
                else -> errorHeader("Unsupported result '$type' on export '$symbol'")
            }
            val args = parseArguments(symbol, params, allBuffers || symbol in buffers)
            if (!allBuffers && symbol in buffers) {
                require(args.any { it.type == AbiType.BUFFER }) { "Expected a mutable byte slice for buffer export '$symbol'" }
            }
            Export(symbol, camel(symbol), args, result)
        }
        val missing = buffers - "*" - exports.map { it.symbol }.toSet()
        require(missing.isEmpty()) { "Unknown buffer export(s) ${missing.sorted().joinToString()}" }
        return exports
    }

    private fun parseArguments(symbol: String, params: String, allowBuffer: Boolean): List<Argument> {
        val args = mutableListOf<Argument>()
        val fields = if (params == "void") emptyList() else params.split(',').map { it.trim() }
        var index = 0
        var hasBuffer = false
        while (index < fields.size) {
            val field = fields[index++]
            val simple = scalar.matchEntire(field)
            val arg = if (simple != null) {
                val (type, name) = simple.destructured
                Argument(camel(name), if (type == "float") AbiType.FLOAT else AbiType.INT)
            } else {
                val stem = buffer.matchEntire(field)?.groupValues?.get(1)
                    ?: errorHeader("Unsupported parameter '$field' on export '$symbol'")
                if (!allowBuffer) errorHeader(
                    "Buffer '$field' on export '$symbol' requires explicit opt-in with blood { mutableBuffers.add(\"$symbol\") }"
                )
                if (hasBuffer) errorHeader("Multiple buffers on export '$symbol'")
                if (fields.getOrNull(index) != "size_t ${stem}_len") {
                    errorHeader("Expected 'size_t ${stem}_len' following '$field' on export '$symbol'")
                }
                index++
                hasBuffer = true
                Argument(camel(stem), AbiType.BUFFER)
            }
            require(arg.name !in keywords && arg.name !in setOf("java", "kotlin") && args.none { it.name == arg.name }) {
                "Export '$symbol' has a reserved or duplicate parameter '${arg.name}'"
            }
            args += arg
        }
        require(args.size <= MAX_JVM_INSTANCE_ARGUMENTS) { "Export '$symbol' exceeds the JVM instance method argument limit" }
        return args
    }

    private fun camel(name: String): String {
        val parts = name.split('_').filter { it.isNotEmpty() }
        require(parts.isNotEmpty() && parts.first().first().isLetter()) { "Invalid binding name '$name'" }
        return parts.first().replaceFirstChar { it.lowercaseChar() } +
            parts.drop(1).joinToString("") { it.replaceFirstChar { ch -> ch.uppercaseChar() } }
    }

    private fun errorHeader(reason: String): Nothing = throw IllegalArgumentException("$reason. $SUPPORTED")
}

internal enum class AbiType(val kotlin: String, val jni: String, val descriptor: String) {
    INT("kotlin.Int", "jint", "I"),
    FLOAT("kotlin.Float", "jfloat", "F"),
    UNIT("kotlin.Unit", "void", "V"),
    BUFFER("java.nio.ByteBuffer", "jobject", "Ljava/nio/ByteBuffer;");

    val commonKotlin: String get() = if (this == BUFFER) "kotlin.ByteArray" else kotlin
}

internal data class Argument(val name: String, val type: AbiType)

internal data class Export(val symbol: String, val method: String, val args: List<Argument>, val result: AbiType) {
    val native = "native_$symbol"
    val descriptor = args.joinToString("", "(", ")") { it.type.descriptor } + result.descriptor
}
