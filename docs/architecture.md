# How Blood reaches Kotlin

Both Gradle plugin IDs resolve to one implementation JAR. The Android entry point serves apps and libraries that use Blood in `main` or `androidMain`. The KMP entry point exposes Blood in `commonMain`. A module applies one of them. No Android plugin or SDK is required for a desktop-only build.

## Who owns each decision

| Decision | Owner |
| --- | --- |
| Which package, compiler and buffer policy a module uses | [BloodModule](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/BloodModule.kt) shares those inputs across target tasks. |
| Which compiler to run | [BloodCompiler](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/BloodCompiler.kt) checks discovered versions lazily. It verifies a downloaded archive and its extracted compiler before publishing the shared installation. |
| Which functions Kotlin can call | [Bindings](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/Bindings.kt) checks the compiler-emitted header and produces typed exports. The source annotation `@export` is the only registration step. |
| Where generated files go | [Android](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/BloodAndroidPlugin.kt) attaches them to variants. [KMP](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/BloodMultiplatformPlugin.kt) attaches them to source sets and target compilations. |

## What an edit rebuilds

Each Blood compilation emits a binary and a C header. A body-only edit can change the binary while leaving the header and generated API unchanged. The native linker, Android packaging and Apple cinterop still need the new binary. Wasm embeds its bytecode in the generated Kotlin, so that source changes too.

The host header defines the shared Kotlin declarations. The desktop JVM bridge and macOS native target reuse the host archive. Android and Wasm generate their implementations from their own headers. Wasm headers omit the native runtime hooks. Apple targets use the shared Kotlin implementation with target-specific cinterop bindings and archives.

## Decisions before wider distribution

1. **Android library names.** Multiple modules in an APK must currently use distinct Blood library names. See [package naming](installation.md#3-write-one-blood-file). Automatic namespacing would need to cover the loader, linker, native dependency names and packaging together.
2. **Existing NDK settings.** [NDK selection](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/Ndk.kt) compares the version at plugin application with the final DSL value. A convention plugin that sets a pin before Blood can look like an untouched default. For now, check the selected version when adopting Blood in an existing native build. A regression test should exercise both plugin orders before changing the default.
3. **Desktop relinking.** [LinkBloodDesktop](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/SharedBindings.kt) uses JDK headers and the active Apple SDK. A toolchain-only update might leave Gradle's local up-to-date check satisfied. A clean build forces relinking. Track these inputs before enabling cross-machine caching.
