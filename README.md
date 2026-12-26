# Blood for Kotlin

Write [Blood](https://github.com/anomalyco/blood) in an Android or Kotlin Multiplatform module and call it from Kotlin. Gradle compiles the Blood source, generates a Kotlin method for each `@export`, and packages the binaries.

[Watch Mini Flux on a Pixel 9 (17 seconds)](#mini-flux-on-a-pixel-9)

## Install from Maven Central

Both plugins are available on [Maven Central](https://central.sonatype.com/artifact/com.timiaregbesola.blood.android/blood-android-gradle-plugin/0.1.0). You can use them in an existing project without cloning this repository. Plugin version 0.1.0 requires Blood 0.0.19. Gradle reuses a matching compiler or downloads and verifies it on the first build.

Build on an Apple Silicon Mac with macOS 15 or later, an ARM64 JDK 17 or later, and the Xcode Command Line Tools. Android builds require `minSdk` 28 or higher and support only `arm64-v8a`. See the [setup guide](docs/installation.md) for NDK setup, Apple targets and tested Gradle versions.

In `settings.gradle.kts`, add `mavenCentral()` to the **plugin repositories**. Keep your existing repositories.

```kotlin
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
```

Choose one plugin per module. Add the matching line to the existing `plugins` block in that module's `build.gradle.kts`.

| Module | Gradle Kotlin DSL | Blood source file |
| --- | --- | --- |
| [Android app or library](https://central.sonatype.com/artifact/com.timiaregbesola.blood.android/com.timiaregbesola.blood.android.gradle.plugin/0.1.0) | `id("com.timiaregbesola.blood.android") version "0.1.0"` | `src/main/blood/probe.blood` |
| [Kotlin Multiplatform library](https://central.sonatype.com/artifact/com.timiaregbesola.blood/com.timiaregbesola.blood.gradle.plugin/0.1.0) | `id("com.timiaregbesola.blood") version "0.1.0"` | `src/commonMain/blood/probe.blood` |

If only a library applies Blood, [set the ARM64 ABI filter](docs/installation.md#2-choose-one-plugin-per-module) in the consuming Android app.

## Call an exported function

Create `probe.blood` at the path for your module.

```blood
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

Gradle generates `Probe` from the filename and `add` from the export. An Android app with the namespace `example.app` can call it from Kotlin.

```kotlin
import example.app.blood.Probe

val sum = Probe.add(2, 3)
```

In Kotlin Multiplatform, import `blood.Probe` in `commonMain` and use the same call.

Sync Gradle and press **Run** in Android Studio. The call returns `5`. Change the Blood expression to `a + b + 1` and run again. The same Kotlin call returns `6`. See [how the bindings work](docs/architecture.md).

## Mini Flux on a Pixel 9

[Mini Flux](samples/mini-flux) runs its fluid simulation in Blood. Each frame, Kotlin calls [`Flux.advanceFrame`](samples/mini-flux/src/main/kotlin/com/timiaregbesola/blood/miniflux/FluxFrame.kt) to update the mesh that OpenGL draws.

In the recording, white rings mark taps and drags. The red dot next to **Tilt** follows the phone's motion.

https://github.com/user-attachments/assets/55935a53-bdc5-4626-be54-1ada41da7d9f

## Run the samples

The two Android samples use the plugin source in this checkout. Open the repository in Android Studio and select an ARM64 device with Android 9 or later. The samples use Android SDK 37.1 and NDK 29.0.14206865.

| Sample | What to try |
| --- | --- |
| [Probe](samples/probe) | Run the app and compare the [Blood exports](samples/probe/src/main/blood/src/lib.blood) with the [Kotlin calls](samples/probe/src/main/kotlin/com/timiaregbesola/blood/probe/ProbeViewModel.kt). |
| [Mini Flux](samples/mini-flux) | Drag the liquid or tap **Splash**. Blood updates the mesh. OpenGL draws it behind the Compose controls. |
| [Multiplatform](samples/multiplatform) | Open this separate project to try the published plugin on Android, desktop JVM, macOS and Wasm. It also builds an iOS framework and runs tests on the iOS simulator. |

## Build and test

Run these commands at the repository root. The functional tests also need Android SDK 36 and 37.0.

```sh
./gradlew detekt
./gradlew -p tooling validatePlugins test -Pfunctional=true distributionZip
./gradlew connectedDebugAndroidTest
```

Detekt checks the plugin and samples with [Compose Rules](https://github.com/mrmans0n/compose-rules). The tooling build tests AGP 8 and 9 and writes the ZIP to `tooling/build/distributions`. The last command runs the Probe and Mini Flux tests on a connected ARM64 device.

[Build and test](.github/workflows/android.yml) runs automation tests, plugin validation, unit tests, Detekt and packaging on Linux for every PR and push to `main`. Changes to the plugins, samples, Gradle build or build workflow also run functional tests, Android builds and the multiplatform sample on Apple Silicon. A validated release PR runs on Linux. Its merge to `main` must pass the macOS checks before publication.

If GitHub reports that it could not assign a hosted runner and no steps ran, the [recovery workflow](.github/workflows/retry-runner.yml) retries the affected check up to twice. For build failures or interrupted publishing, inspect the failed step and follow the [release recovery guide](docs/releasing.md#recover-an-interrupted-release) if needed.

## Update the Blood compiler

Both plugins in this checkout share the [compiler version and macOS ARM64 checksum](tooling/src/main/kotlin/com/timiaregbesola/blood/android/BloodCompiler.kt#L29-L30). The [Update Blood compiler workflow](.github/workflows/update-blood.yml) checks [upstream releases](https://github.com/anomalyco/blood/releases) daily and can also run manually on `main`. It opens one PR per new release. Closing a PR skips that release.

Review the release notes, select **Approve workflows to run** if GitHub prompts you, and check the Android and multiplatform results before merging. The update leaves published plugins unchanged. To try the same update locally, run `python3 scripts/update_blood.py` with the GitHub CLI signed in, then run the tests above.

## Release the Gradle plugins

After changes to the plugins pass CI on `main`, GitHub Actions proposes a separate release PR with the plugin version, installation examples and [changelog](CHANGELOG.md). Merging that PR authorizes publication to Maven Central after the merged commit passes CI. See the [release guide](docs/releasing.md) for setup and recovery.

## License

Blood for Kotlin is licensed under the [Apache License 2.0](LICENSE).
