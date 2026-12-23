# Run the same Blood function on multiple targets

The [Blood package](shared/src/commonMain/blood/probe.blood) exports `multiply`. The [shared Kotlin caller](shared/src/commonMain/kotlin/example/shared/Answer.kt) calls `Probe.multiply(6, 7)` and returns `42`.

1. At the repository root, run `./gradlew -p tooling publishToMavenLocal`.
2. Open `samples/multiplatform` as a separate project in Android Studio.
3. Select the **app** module and press **Run** on an ARM64 Android device. The screen shows **Blood result = 42**.

To run another target, use one of these commands at the repository root.

| Target | Command |
| --- | --- |
| Desktop JVM | `./gradlew -p samples/multiplatform :shared:desktopRun` |
| macOS | `./gradlew -p samples/multiplatform :shared:runDebugExecutableMacosArm64` |
| Wasm in Node.js | `./gradlew -p samples/multiplatform :shared:wasmJsNodeDevelopmentRun` |
| iOS simulator tests | `./gradlew -p samples/multiplatform :shared:iosSimulatorArm64Test` |

Change `a * b` to `a * b + 1` in `probe.blood` and run the app again. The result changes to `43`. Restore the expression before running the tests.

To use the [distribution ZIP](../../docs/installation.md), pass `-PbloodRepository=/absolute/path/to/repository` to Gradle.
