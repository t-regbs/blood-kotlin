# Add Blood to an Android or Kotlin Multiplatform project

Use an Apple Silicon Mac with macOS 15 or later, an ARM64 JDK 17 or later, and the Apple command line tools. Install Xcode for Apple targets. Android apps need an ARM64 device or emulator with API 28 or later.

## 1. Configure the plugin repository

Gradle looks up plugin IDs in `pluginManagement.repositories`. In `settings.gradle.kts`, add `mavenCentral()` there if it is missing. Keep your other plugin repositories.

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
```

For a local build, run `./gradlew -p tooling distributionZip` from the repository root. Extract the ZIP from `tooling/build/distributions` and add `maven { url = uri("/absolute/path/to/repository") }` before `mavenCentral()` in the block above. Use the extracted `repository` directory. Remove the local entry when you switch to Central.

## 2. Choose one plugin per module

Apply the plugin in the `build.gradle.kts` of the module that contains the Blood source. Keep your existing Android and Kotlin plugins.

| Where Kotlin calls Blood | Plugin ID | Blood directory |
| --- | --- | --- |
| Android app or library | `com.timiaregbesola.blood.android` | `src/main/blood` |
| Android code in a KMP library | `com.timiaregbesola.blood.android` | `src/androidMain/blood` |
| Shared KMP code | `com.timiaregbesola.blood` | `src/commonMain/blood` |

For example, add this line to the `plugins` block for shared Kotlin code.

```kotlin
id("com.timiaregbesola.blood") version "0.1.0"
```

The shared plugin uses the targets your module already declares. If the project also supports other targets, put Blood in a separate module with compatible targets.

| Target | Requirement |
| --- | --- |
| Android | `minSdk` 28 or later and `arm64-v8a` |
| Desktop JVM or `macosArm64()` | Apple Silicon and macOS 15 or later |
| `iosArm64()` or `iosSimulatorArm64()` | iOS 17.4 or later for the source build. The published 0.1.0 plugins support iOS 17.0 or later. |
| `wasmJs` | Node.js or a browser with Kotlin/Wasm support. Use Kotlin 2.4.20 or later for mutable buffers. |

For iOS, set the app deployment target and the [Kotlin/Native binary minimum](https://kotlinlang.org/docs/native-target-support.html#supporting-lower-apple-target-versions) to the required version or higher. The Blood plugin leaves those project settings to you.

For Android, these combinations have been tested.

| Android Gradle Plugin | Gradle | Kotlin Multiplatform | Android target in a KMP library |
| --- | --- | --- | --- |
| 9.4.1 | 9.7.1 | 2.4.20 | `android { minSdk = 28 }` |
| 8.13.2 | 8.14.3 | 2.3.21 | `androidLibrary { minSdk = 28 }` or the legacy `androidTarget()` |

If only a library applies Blood, set the ABI filter in the consuming app.

```kotlin
android {
	defaultConfig {
		ndk { abiFilters += "arm64-v8a" }
	}
}
```

If the app applies Blood directly, the plugin sets this filter when none exists. Remove conflicting filters and ABI splits.

## 3. Export a function

Create `probe.blood` in the directory for your module.

```blood
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

The filename gives the package its name. Gradle generates the manifests under the build directory. Each module supports one Blood package.

For a package with several files, follow the layout below. The single file form grants the same wildcard permission for foreign functions. If you need to restrict imports, list the allowed symbols in the package manifest.

```blood
// workspace.blood
Workspace { members: ["."] }

// package.blood
Package {
	name: "probe"
	src: "src"
	ffi: Ffi { symbols: ["*"] }
}

// src/lib.blood
namespace probe;

@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

## 4. Call the generated object

In `commonMain`, use the shared namespace.

```kotlin
import blood.Probe

fun answer(): Int = Probe.add(2, 3)
```

For the Android plugin, prefix the import with the module's Android namespace. For example, use `import example.app.blood.Probe`.

Sync the project and press **Run**. The call returns `5`. You only need `@export` to expose another function.

Two modules can export the same name. Give their generated objects distinct Kotlin namespaces. For a shared module, set `blood { namespace.set("example.filters.blood") }`.

## Pass a mutable byte buffer

The generator supports `i32`, `f32`, and functions that return no value. To pass a writable byte slice, opt in with the exported symbol in `build.gradle.kts`.

```kotlin
blood { mutableBuffers.add("fill_buffer") }
```

Use `mutableBuffers.add("*")` only if every matching pointer and length pair represents a borrowed mutable byte slice. Each function can accept one such slice. Give Blood exclusive access until the call returns.

- For shared Kotlin code, pass a nonempty `ByteArray`. The bindings copy changes back even if the function traps.
- For Android bindings, pass a writable, direct, little-endian `ByteBuffer`. Set its position to zero and its limit to its nonzero capacity.

## Check the toolchain

Run `./gradlew :app:prepareBloodCompiler --info` with your module path to see which compiler Gradle selected.

- **Blood.** Each plugin release pins an exact compiler version. Gradle checks the project, its shared cache, `PATH`, `BLOOD_HOME`, and common install directories for that version. If needed, it verifies the release checksum and installs Blood in `$GRADLE_USER_HOME/blood/<version>`. Set `blood.executable` in `gradle.properties` to use an absolute path. An override must report the pinned version.
- **Android NDK.** Gradle respects `ndkVersion`, `ndkPath`, and local `ndk.dir` settings. The dedicated KMP Android plugin defaults to `29.0.14206865`. To let Gradle install a missing NDK, install Android SDK Command-line Tools and accept the SDK licenses. To disable installation, set `android.builder.sdkDownload=false`.
- **Wasm.** The plugin checks `BLOOD_WASM_LD`, `PATH`, Homebrew, installed NDKs, and Kotlin/Native for a linker. It uses Clang from the same directory when available. If needed, it downloads and verifies the [WASI SDK 27 linker](https://github.com/WebAssembly/wasi-sdk/releases/tag/wasi-sdk-27).

Use `--offline` after the first build to reuse installed tools without downloads.
