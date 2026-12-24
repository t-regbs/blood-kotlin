# Run the same Blood function on multiple targets

The [Blood package](shared/src/commonMain/blood/probe.blood) exports `multiply`. The [shared Kotlin caller](shared/src/commonMain/kotlin/example/shared/Answer.kt) calls `Probe.multiply(6, 7)` and returns `42`.

The sample follows [JetBrains' recommended project structure](https://kotlinlang.org/docs/multiplatform/multiplatform-project-recommended-structure.html). Each app depends on `shared`. Only `shared` applies the Blood plugin. Only `androidApp` needs Compose.

Open `samples/multiplatform` as a separate project in Android Studio. Keep the full checkout because the sample shares the root version catalog and Gradle wrapper. Gradle resolves the [Blood plugin from Maven Central](https://central.sonatype.com/artifact/com.timiaregbesola.blood/com.timiaregbesola.blood.gradle.plugin/0.1.0) by default.

Select **androidApp** and press **Run** on an ARM64 Android device. The screen shows **Blood result = 42**.

To run another target, use one of these commands at the repository root.

| Target | Command |
| --- | --- |
| Desktop JVM | `./gradlew -p samples/multiplatform :desktopApp:run` |
| macOS | `./gradlew -p samples/multiplatform :macosApp:runDebugExecutableMacosArm64` |
| Wasm in Node.js | `./gradlew -p samples/multiplatform :webApp:wasmJsNodeDevelopmentRun` |
| Wasm in a browser | `./gradlew -p samples/multiplatform :webApp:wasmJsBrowserDevelopmentRun` |
| iOS simulator tests | `./gradlew -p samples/multiplatform :shared:iosSimulatorArm64Test` |

Change `a * b` to `a * b + 1` in `probe.blood` and run the app again. The result changes to `43`. Restore the expression before running `./gradlew -p samples/multiplatform :shared:allTests`.

The iOS target produces a framework for a host app. Use `./gradlew -p samples/multiplatform :shared:linkDebugFrameworkIosArm64` to build it.

## Test a local change to the plugin

Run these commands at the repository root.

```sh
./gradlew -p tooling publishAllPublicationsToStagingRepository
./gradlew -p samples/multiplatform -PbloodRepository="$PWD/tooling/build/repository" :desktopApp:run
```

For Android Studio, set `bloodRepository` to that absolute repository path in your user Gradle properties. Remove the property to switch back to Maven Central.

To use the [distribution ZIP](../../docs/installation.md), pass `-PbloodRepository=/absolute/path/to/repository` to Gradle.
