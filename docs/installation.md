# Use Blood in an existing Android or KMP project

Choose one plugin per module. Use `com.timilehinaregbesola.blood` for shared Kotlin Multiplatform code and `com.timilehinaregbesola.blood.android` for an Android-only package. Both are available as `0.1.0-dev` without a checkout of blood-kotlin. This version has not been published to Maven Central.

Start with a working Android or KMP project on an Apple Silicon Mac running macOS 15+ with an ARM64 JDK 17 or newer and Apple command-line developer tools. Apple SDK builds require Xcode. Android builds require an ARM64 device or emulator and `minSdk` 28 or higher. Standalone KMP projects can omit Android and its SDK entirely.

## 1. Resolve the plugin

**On a Mac with the plugin installed in Maven Local**, add this repository inside your existing `pluginManagement.repositories` in `settings.gradle.kts`. Keep `google()`, `mavenCentral()` and any existing plugin repositories.

```kotlin
mavenLocal {
    content {
        includeGroup("com.timilehinaregbesola.blood")
        includeGroup("com.timilehinaregbesola.blood.android")
    }
}
```

**From the distribution ZIP**, unpack into a directory outside your Android project.

```sh
dest="$HOME/.local/share/blood-kotlin/0.1.0-dev"
mkdir -p "$dest"
unzip blood-kotlin-0.1.0-dev.zip -d "$dest"
```

Add the unpacked Maven repository to `pluginManagement.repositories` instead of Maven Local.

```kotlin
maven {
    url = uri("${System.getProperty("user.home")}/.local/share/blood-kotlin/0.1.0-dev/repository")
    content {
        includeGroup("com.timilehinaregbesola.blood")
        includeGroup("com.timilehinaregbesola.blood.android")
    }
}
```

## 2. Choose the module that owns the native code

Keep both groups in the repository filter. The new marker and the existing Android marker point at the same implementation. If the project centralizes plugin versions, put the version in the root with `apply false` and omit the version in the module.

**For shared KMP code**, add this line to the existing `plugins` block alongside `org.jetbrains.kotlin.multiplatform`.

```kotlin
id("com.timilehinaregbesola.blood") version "0.1.0-dev"
```

Keep your existing targets. The plugin generates the shared Kotlin declarations and a platform implementation for each supported target. It adds no extra targets. Use any combination of the following.

| Target | Runtime and packaging |
| --- | --- |
| Android KMP library | ARM64 Android 9+. The Android library includes the native libraries and R8 rules. |
| `jvm()` or `jvm("desktop")` | Apple Silicon macOS 15+. The JAR contains the JNI library and loads it automatically. |
| `macosArm64()` | macOS 15+. Kotlin/Native cinterop links the Blood static library. |
| `iosArm64()`, `iosSimulatorArm64()` | iOS 17+ and the ARM64 simulator. Set the app deployment target accordingly. |
| `wasmJs` | Browser or Node.js with Kotlin/Wasm support. The generated code embeds the Blood Wasm module. Use Kotlin 2.4.20+ for shared mutable byte arrays. |

For a project with additional targets such as Linux, Windows, Intel macOS, Kotlin/JS or WASI, isolate Blood in a module that declares only supported targets. The plugin reports unsupported targets at configuration time.

**For Android-only code**, add the following line instead. This keeps other KMP targets independent of Blood.

```kotlin
id("com.timilehinaregbesola.blood.android") version "0.1.0-dev"
```

| Module | Existing plugins | Blood directory |
| --- | --- | --- |
| Android app | `com.android.application`, with built-in Kotlin on AGP 9 or `org.jetbrains.kotlin.android` on AGP 8 | `src/main/blood` |
| Android library | `com.android.library` with Kotlin | `src/main/blood` |
| Android-only code in KMP | `org.jetbrains.kotlin.multiplatform` and `com.android.kotlin.multiplatform.library` | `src/androidMain/blood` |
| Legacy KMP shared library | `org.jetbrains.kotlin.multiplatform` and `com.android.library` with `androidTarget()` | `src/androidMain/blood` |

## 3. Write one Blood file

Create `src/commonMain/blood/probe.blood` for the shared plugin. For the Android-only plugin, create `probe.blood` in the directory from the table.

```blood
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

The filename supplies the package name. Use a simple identifier such as `probe` or `image_filter`. Gradle creates the workspace and package manifests under the build directory.

Multiple Android libraries can each contain `probe.blood` and export the same function. The plugin scopes the native filenames to the generated Kotlin namespace and Blood package. Give the Kotlin objects distinct fully qualified names, as you would for any two libraries. Android-only modules use their Android namespaces automatically. For two shared KMP modules that both generate `blood.Probe`, set a different `blood { namespace.set("example.filters.blood") }` in one module.

## 4. Call it from Kotlin

For the shared plugin, use the generated object directly in `commonMain`.

```kotlin
import blood.Probe

fun answer(): Int = Probe.add(2, 3)
```

To change the shared Kotlin package, use `blood { namespace.set("example.shared.blood") }`. The Android-only plugin uses the module namespace plus `.blood` automatically. For example, a module with namespace `example.shared` imports `example.shared.blood.Probe` in Android code.

Sync once and press **Run** for your target. The call returns 5. Change only `a + b` to `a + b + 1`, then press **Run** again for 6.

## What happens on the first build

- Both plugins check for [Blood 0.0.19](https://github.com/anomalyco/blood/releases/tag/v0.0.19) only when a task needs it. An explicit `blood.executable=/absolute/path/to/blood` in Gradle properties takes precedence. An invalid override fails immediately.
- Automatic discovery checks the project's `.tools/blood/bin/blood`, the Gradle user cache, PATH, versioned and default installs under `BLOOD_HOME` and `~/.blood`, then `~/.local/bin`, `/opt/homebrew/bin` and `/usr/local/bin`. It checks `--version` and skips incompatible candidates. Run the module's `prepareBloodCompiler --info` task to see the selected path.
- If no compatible installation is available, Gradle downloads the 116 MiB macOS ARM64 release, verifies SHA-256 before extraction and caches it under `$GRADLE_USER_HOME/blood/0.0.19` (normally `~/.gradle/blood/0.0.19`). Modules and projects share this cache. With `--offline`, a missing compiler produces a diagnostic and no download.
- Only Wasm builds need `wasm-ld`. The plugin checks `BLOOD_WASM_LD`, PATH, Homebrew, installed Android NDKs and Kotlin/Native's LLVM tools. When the linker has a `clang` executable in the same directory, the plugin uses it to avoid incompatible LLVM bitcode. If no linker is installed, the plugin downloads and verifies [WASI SDK 27](https://github.com/WebAssembly/wasi-sdk/releases/tag/wasi-sdk-27) and caches the linker in the Gradle user home. Kotlin Gradle Plugin manages its own compiler and Node tooling.
- Android apps and libraries use the project's final `android.ndkVersion`, including the AGP default and pins set by convention plugins. Explicit `ndkPath` and local `ndk.dir` paths go through AGP. The dedicated Android KMP library plugin has no NDK version setting and uses `29.0.14206865` unless a local path is configured.
- For a missing side-by-side NDK, the plugin asks the Android SDK's `sdkmanager` to install that revision. This requires Android SDK Command-line Tools, write access to the SDK and [accepted SDK licenses](https://developer.android.com/studio/projects/install-ndk). The plugin never accepts licenses. It skips installation with `--offline` or `android.builder.sdkDownload=false`. Use Android Studio's SDK Manager if the tools or permissions are missing.
- The plugin selects `arm64-v8a` for an app with no ABI filters. Explicit incompatible filters and ABI splits produce an error. When only a library applies the plugin, the consuming app must limit distribution to ARM64, for example with `android { defaultConfig { ndk { abiFilters += "arm64-v8a" } } }`. The plugin leaves the app's minimum SDK unchanged.

## Multi-file packages and permissions

To use multiple source files or restrict FFI, replace the single file with an explicit package. Create these three files relative to the Blood directory in the table.

```blood
// workspace.blood
Workspace { members: ["."] }
```

```blood
// package.blood
Package {
    name: "probe"
    src: "src"
    ffi: Ffi { symbols: ["*"] }
}
```

```blood
// src/lib.blood
namespace probe;

@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

The single-file shorthand uses the same wildcard FFI permission, which also permits named C imports. Use a narrower prefix or exact names for packages that need a restricted FFI policy. Only `@export` functions become Kotlin methods. Scalar exports need no additional Gradle settings. For modules that use the supported borrowed mutable byte slice convention, explicitly enable `blood { mutableBuffers.add("*") }` or opt in by symbol.

In shared KMP code, use a nonempty `ByteArray`. Kotlin/Native pins it for the call. The JVM and Android bridges copy it through a direct buffer. Wasm copies it between the Kotlin and Blood memories. Writes are copied back before the call returns or reports a trap. Give the function exclusive access for the duration of the call. For Android-only bindings use a direct, writable little-endian `ByteBuffer` at position zero and limit equal to capacity.

## Tested versions

The dedicated Android KMP plugin uses `kotlin { android { minSdk = 28 } }` on AGP 9.4 and `kotlin { androidLibrary { minSdk = 28 } }` on AGP 8.13. The consuming app depends on the library. Apply the Blood plugin only where Blood source lives.

The tested combinations are AGP 9.4.1 with Gradle 9.7.1 and AGP 8.13.2 with Gradle 8.14.3. KMP tests used Kotlin 2.4.20 and 2.3.21 respectively. For a project using the external Kotlin Android plugin, match the Kotlin and Java JVM targets. The AGP 8 examples use JDK 17 and Java 17 compile options.
