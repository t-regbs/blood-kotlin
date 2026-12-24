package com.timiaregbesola.blood.android

import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

internal fun configureMacNative(
    project: Project,
    target: KotlinNativeTarget,
    compile: TaskProvider<CompileBloodHost>,
    namespace: Provider<String>,
) {
    val suffix = target.name.replaceFirstChar { it.uppercaseChar() }
    val header = compile.flatMap { it.header }
    val library = compile.flatMap { it.library }
    val includeDir = project.layout.buildDirectory.dir("intermediates/blood/cinterop/${target.name}")
    val definition = project.tasks.register("writeBloodDef$suffix", WriteBloodDef::class.java) {
        it.header.set(header)
        it.library.set(library)
        it.namespace.set(namespace)
        it.output.set(includeDir)
    }
    val interop = target.compilations.getByName("main").cinterops.create("blood") {
        it.definitionFile.set(definition.flatMap { task -> task.output.file("blood.def") })
        it.includeDirs(includeDir)
    }
    project.tasks.named(interop.interopProcessingTaskName).configure {
        it.inputs.file(library).withPropertyName("bloodLibrary").withPathSensitivity(PathSensitivity.NAME_ONLY)
    }
}

@DisableCachingByDefault(because = "The interop definition contains the absolute library search path")
abstract class WriteBloodDef : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val header: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.ABSOLUTE) abstract val library: RegularFileProperty
    @get:Input abstract val namespace: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun write() {
        // KGP tracks every file in an include directory. Keep the compiler store out of it.
        val dir = output.get().asFile
        header.get().asFile.copyTo(dir.resolve("blood_api.h"), overwrite = true)
        val archive = library.get().asFile
        // Embed the static library in the cinterop KLIB so downstream binaries can also link it.
        dir.resolve("blood.def").writeText(
            """
            headers = blood_api.h
            headerFilter = blood_api.h
            package = ${namespace.get()}.cinterop
            staticLibraries = ${archive.name}
            libraryPaths = "${archive.parent}"
            """.trimIndent() + "\n"
        )
    }
}

internal fun nativeSource(namespace: String, className: String, exports: List<Export>): String = buildString {
    appendLine("@file:Suppress(\"EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING\")")
    appendLine("@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)")
    appendLine("package $namespace")
    appendLine()
    if (exports.any { export -> export.args.any { it.type == AbiType.BUFFER } }) {
        appendLine("import kotlinx.cinterop.UByteVar")
        appendLine("import kotlinx.cinterop.addressOf")
        appendLine("import kotlinx.cinterop.reinterpret")
        appendLine("import kotlinx.cinterop.usePinned")
    }
    appendLine("import kotlinx.cinterop.toKString")
    appendLine("import $namespace.cinterop.blood_last_trap_code as _trapCode")
    appendLine("import $namespace.cinterop.blood_last_trap_msg as _trapMessage")
    for (export in exports) {
        appendLine("import $namespace.cinterop.`${export.symbol}` as ${export.native}")
    }
    appendLine()
    appendLine("public actual object $className {")
    appendLine("    private fun _checkTrap(symbol: kotlin.String) {")
    appendLine("        val code = _trapCode()")
    append("        if (code != 0) throw kotlin.IllegalStateException(")
    appendLine("\"\$symbol trapped (code \$code): \${_trapMessage()?.toKString()}\")")
    appendLine("    }")
    for (export in exports) {
        val buffer = export.args.singleOrNull { it.type == AbiType.BUFFER }?.name
        val params = export.args.joinToString { "${it.name}: ${it.type.commonKotlin}" }
        val args = export.args.joinToString {
            if (it.type == AbiType.BUFFER) "_pinned.addressOf(0).reinterpret<UByteVar>(), ${it.name}.size.toULong()"
            else it.name
        }
        appendLine()
        appendLine("    public actual fun ${export.method}($params): ${export.result.kotlin} {")
        if (buffer == null) {
            appendLine("        val _result = ${export.native}($args)")
        } else {
            appendLine("        kotlin.require($buffer.isNotEmpty()) { \"${export.symbol}: $buffer must not be empty\" }")
            appendLine("        val _result = $buffer.usePinned { _pinned ->")
            appendLine("            ${export.native}($args)")
            appendLine("        }")
        }
        appendLine("        _checkTrap(\"${export.symbol}\")")
        appendLine("        return _result")
        appendLine("    }")
    }
    appendLine("}")
}
