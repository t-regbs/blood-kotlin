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

## Packaging and toolchains

**Android library names.** The runtime and JNI bridge share a base name derived from the generated Kotlin namespace and Blood package. A short package prefix makes native traces readable. The first 12 bytes of a SHA-256 digest of the full pair distinguish modules and keep names stable across checkouts and variants. Blood emits the final filename as the ELF SONAME. Clang links the bridge against that exact file and Kotlin loads the matching bridge. [The consumer test](../scripts/test-kmp.sh) checks each AAR and the combined APK.

**NDK selection.** [The Android integration](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/Ndk.kt) reads the finalized DSL when AGP provides the first variant. All variants share the resulting NDK directory. The plugin leaves the project's version and path settings untouched.

**Desktop relinking.** [LinkBloodDesktop](../tooling/src/main/kotlin/com/timilehinaregbesola/blood/android/SharedBindings.kt) uses the selected JDK headers, Clang, linker, SDK metadata and deployment target as Gradle inputs. [The incremental build test](../scripts/test-desktop-link.sh) changes the JNI headers and deployment target independently and checks that the Blood archive is reused.
