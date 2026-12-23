# blood-kotlin

Call Blood functions directly from Kotlin, including `commonMain`. The Gradle plugins compile the Blood package, read the compiler's C header, generate Kotlin bindings and package the target libraries.

**0.1.0-dev** is an independent development build for Apple Silicon Macs. The [multiplatform sample](samples/multiplatform) uses one Blood source file and one shared Kotlin caller across Android, desktop JVM on Apple Silicon, macOS ARM64, iOS ARM64 and Wasm JS. [Probe](samples/probe) and [Mini Flux](samples/mini-flux) are Android apps. Mini Flux runs a 3D particle simulation and surface extraction in Blood and draws it with OpenGL ES 3.0.

## Install without cloning

[Configure the plugin repository](docs/installation.md) using Maven Local or the distribution ZIP. For a shared Kotlin Multiplatform module, add this line to its existing `plugins` block.

```kotlin
id("com.timilehinaregbesola.blood") version "0.1.0-dev"
```

Create `src/commonMain/blood/probe.blood`.

```blood
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

Call it from `commonMain`.

```kotlin
import blood.Probe

fun answer() = Probe.add(2, 3)
```

Press **Run** for your target. The plugin reuses a compatible [Blood 0.0.19](https://github.com/anomalyco/blood/releases/tag/v0.0.19) installation. If needed, it downloads the release, verifies its checksum and caches it in the Gradle user home.

For an Android-only module, apply `id("com.timilehinaregbesola.blood.android") version "0.1.0-dev"`, write `src/main/blood/probe.blood` and import `example.app.blood.Probe` using your app's namespace. This plugin also works in `androidMain` when other KMP targets should be independent. See the [installation guide](docs/installation.md) and [tested versions](docs/verification.md).

## Run this checkout

1. Use an ARM64 JDK 17 and an Android Studio version compatible with AGP 9.4.1. Set `ANDROID_HOME` to the Android SDK. The samples use SDK platforms 37.0 and 37.1, Build Tools 36.0.0 and 37.0.0, Platform Tools and NDK 29.0.14206865.
2. Open this directory in Android Studio, sync and select an authorized ARM64 device. Run **samples.probe** to check that `Probe.add(2, 3)` returns 5 and `Probe.multiply(6, 7)` returns 42. Switch to **samples.mini-flux** and press **Run**. Drag to pull a thread, tap to scatter the liquid, or try the same path at two speeds with Pull and Flick. Tap Tilt to enable motion controls.

Use the [device runbook](docs/device-runbook.md) for command-line deployment, automated replays and measurement. Build from the terminal with `./gradlew assembleDebug`.

## Build the distribution

```sh
./gradlew -p tooling distributionZip
```

The file `tooling/build/distributions/blood-kotlin-0.1.0-dev.zip` includes both Gradle markers, the plugin implementation and instructions. To use the plugins on the development machine without an included build, run `./gradlew -p tooling publishToMavenLocal`. The [Central release guide](docs/central.md) covers namespace verification, signing and release bundles.

## Supported boundary

The [architecture notes](docs/architecture.md) describe compiler selection, binding generation and the packaging boundaries between targets.

One local package per Android or KMP module. The generator maps `i32`, `f32` and void returns, and converts snake_case names to lowerCamelCase. Unsupported declarations fail the build. Runtime traps throw `IllegalStateException` with the original export name.

A function can borrow one writable `mut data: [u8]` parameter. Buffer support is off by default. Each sample opts in once per module in `build.gradle.kts`.

```kotlin
blood { mutableBuffers.add("*") }
```

Use this option only when each matching writable byte pointer and length pair represents a borrowed Blood slice. To restrict the opt-in to a particular export, use its exact symbol instead, such as `mutableBuffers.add("fill_buffer")`. The plugin still rejects unsupported pointers, mismatched lengths and multiple buffers.

The multiplatform plugin accepts a nonempty `ByteArray`. The Android-only plugin accepts a direct, writable, little-endian `ByteBuffer` with nonzero capacity, position zero and limit equal to capacity. Give the call exclusive access. Blood must validate its own data layout. See [Mini Flux](samples/mini-flux/build.gradle.kts) for optimized native code in debug builds.

## Verify

```sh
./gradlew -p tooling validatePlugins test -Pfunctional=true distributionZip
./scripts/test-published-plugin.sh
./scripts/test-kmp.sh
BLOOD_SHARED=1 ./scripts/test-kmp.sh
./scripts/test-desktop-link.sh
./scripts/test-multiplatform.sh
./scripts/test-agp8.sh
./gradlew assembleDebug assembleDebugAndroidTest assembleRelease --parallel
node docs/fixtures/verify-mini-flux.mjs
python3 samples/mini-flux/src/main/blood/verify.py
```

For AGP 8 also install SDK platform 36 and Build Tools 35.0.0. Set `BLOOD_TEST_SERIAL` to an unlocked, dedicated ARM64 test emulator for optional APK execution. The consumer scripts install their test apps on that device and verify the displayed results with the Android CLI. Without this variable they only build and inspect artifacts.

The TestKit suite checks consumer edits, failure recovery and NDK selection. The multi-module test packages two libraries with the same Blood package and export into one app. Both AGP versions exercise debug and R8 builds. The publishing test uses only a local Maven repository and development signing. See the [implementation plan](docs/implementation-plan.md), [verification record](docs/verification.md) and [Mini Flux design](docs/mini-flux.md).
