package com.timiaregbesola.blood.android

internal fun jniSource(
    namespace: String, className: String, packageName: String, exports: List<Export>
) = buildString {
    appendLine("#include <jni.h>")
    appendLine("#include <stdio.h>")
    appendLine("#include \"$packageName.h\"")
    appendLine()
    appendLine(
        """
        static void blood_kotlin_jni_throw(JNIEnv *env, const char *name, const char *message) {
            if ((*env)->ExceptionCheck(env)) return;
            jclass exception = (*env)->FindClass(env, name);
            if (exception != NULL) {
                (*env)->ThrowNew(env, exception, message);
                (*env)->DeleteLocalRef(env, exception);
            }
        }

        static void blood_kotlin_jni_check(JNIEnv *env, const char *symbol) {
            int32_t code = blood_last_trap_code();
            if (code == 0) return;

            // Copy the thread-local message immediately. ThrowNew expects modified UTF-8.
            char text[1152];
            snprintf(text, sizeof(text), "%s trapped (code %d): %.1023s",
                     symbol, (int)code, blood_last_trap_msg());
            for (char *c = text; *c; ++c) {
                if ((unsigned char)*c < 32 || (unsigned char)*c > 126) *c = '?';
            }
            blood_kotlin_jni_throw(env, "java/lang/IllegalStateException", text);
        }
        """.trimIndent()
    )
    exports.forEach { appendWrapper(it) }
    appendLine()
    appendLine("static const JNINativeMethod blood_kotlin_jni_methods[] = {")
    exports.forEach {
        appendLine("""    {"${it.native}", "${it.descriptor}", (void *)blood_kotlin_jni_call_${it.method}},""")
    }
    appendLine("};")
    appendLine()
    val path = namespace.replace('.', '/') + "/" + className
    appendLine(
        """
        JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
            (void)reserved;
            JNIEnv *env = NULL;
            if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
            jclass owner = (*env)->FindClass(env, "$path");
            if (owner == NULL) return JNI_ERR;
            jint result = (*env)->RegisterNatives(env, owner, blood_kotlin_jni_methods, ${exports.size});
            (*env)->DeleteLocalRef(env, owner);
            return result == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
        }
        """.trimIndent()
    )
}

private fun localPrefixAvoiding(symbol: String) = if (symbol.startsWith("bk_")) "arg_" else "bk_"

private fun StringBuilder.appendWrapper(export: Export) {
    val prefix = localPrefixAvoiding(export.symbol)
    val env = "${prefix}env"
    val params = export.args.mapIndexed { i, arg -> ", ${arg.type.jni} $prefix$i" }.joinToString("")
    val unit = export.result == AbiType.UNIT
    appendLine()
    appendLine("static ${export.result.jni} JNICALL blood_kotlin_jni_call_${export.method}(JNIEnv *$env, jobject ${prefix}self$params) {")
    appendLine("    (void)${prefix}self;")
    val arguments = export.args.mapIndexed { index, arg ->
        val input = "$prefix$index"
        if (arg.type != AbiType.BUFFER) return@mapIndexed input
        val size = "${prefix}size"
        val address = "${prefix}address"
        val failure = if (unit) "return;" else "return 0;"
        appendLine("    jlong $size = $input == NULL ? -1 : (*$env)->GetDirectBufferCapacity($env, $input);")
        appendLine("    uint8_t *$address = $size <= 0 ? NULL : (*$env)->GetDirectBufferAddress($env, $input);")
        appendLine("    if ($address == NULL || $size > INT32_MAX || (uint64_t)$size > SIZE_MAX) {")
        val message = "${export.symbol}: invalid direct buffer"
        appendLine("""        blood_kotlin_jni_throw($env, "java/lang/IllegalArgumentException", "$message");""")
        appendLine("        $failure")
        appendLine("    }")
        "$address, (size_t)$size"
    }
    val assignment = if (unit) "" else "${export.result.jni} ${prefix}result = "
    appendLine("    $assignment${export.symbol}(${arguments.joinToString()});")
    appendLine("    blood_kotlin_jni_check($env, \"${export.symbol}\");")
    if (!unit) appendLine("    return ${prefix}result;")
    appendLine("}")
}
