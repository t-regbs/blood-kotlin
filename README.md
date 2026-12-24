# Blood for Kotlin

Call [Blood](https://github.com/anomalyco/blood) functions from Android or Kotlin Multiplatform. The Gradle plugin compiles your Blood code, generates Kotlin bindings for each `@export`, and packages the binaries.

## Call Blood from Android

On an Apple Silicon Mac, check that `pluginManagement.repositories` in `settings.gradle.kts` includes `mavenCentral()`. Gradle reuses Blood 0.0.19 or downloads it on the first build. See the [setup guide](docs/installation.md) for requirements and local builds.

Add the plugin to your app's `build.gradle.kts`.

```kotlin
plugins {
    id("com.android.application")
    id("com.timilehinaregbesola.blood.android") version "0.1.0"
}
```

Create `src/main/blood/probe.blood` in the app module.

```blood
@export("add")
pub fn add(a: i32, b: i32) -> i32 { a + b }
```

For an app with the namespace `example.app`, call the generated object in Kotlin.

```kotlin
import example.app.blood.Probe

val sum = Probe.add(2, 3)
```

Press **Run** in Android Studio. The call returns `5`. Edit the expression in Blood to `a + b + 1` and run again. The same Kotlin call returns `6`.

For shared Kotlin code, apply `com.timilehinaregbesola.blood` in the KMP module. Put the same file in `src/commonMain/blood` and import `blood.Probe`. See [supported targets and setup](docs/installation.md) and [how the bindings work](docs/architecture.md).

## Run the samples

Open the repository in Android Studio and select an ARM64 device with Android 9 or later. The samples use Android SDK 37.1 and NDK 29.0.14206865.

| Sample | What to try |
| --- | --- |
| [Probe](samples/probe) | Run the app and compare the [Blood exports](samples/probe/src/main/blood/src/lib.blood) with the [Kotlin calls](samples/probe/src/main/kotlin/com/timilehinaregbesola/blood/probe/ProbeViewModel.kt). |
| [Mini Flux](samples/mini-flux) | Drag the liquid or tap **Splash**. Blood updates the mesh. OpenGL draws it behind the Compose controls. |
| [Multiplatform](samples/multiplatform) | Open the separate project to run one shared Kotlin caller on Android, desktop JVM, macOS, iOS, and Wasm. |

## Build and test

Run these commands at the repository root. The functional tests also need Android SDK 36 and 37.0.

```sh
./gradlew detekt
./gradlew -p tooling validatePlugins test -Pfunctional=true distributionZip
./gradlew connectedDebugAndroidTest
```

Detekt checks the plugin and samples with [Compose Rules](https://github.com/mrmans0n/compose-rules). The tooling build tests AGP 8 and 9 and writes the ZIP to `tooling/build/distributions`. The last command runs the Probe and Mini Flux tests on a connected ARM64 device.

## License

Blood for Kotlin is licensed under the [Apache License 2.0](LICENSE).
