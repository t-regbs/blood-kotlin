# One Blood package across Kotlin targets

This independent Gradle project resolves `com.timilehinaregbesola.blood` from Maven Local by default. It does not include the plugin build. To try it from this repository, run `./gradlew -p tooling publishToMavenLocal` once, then open `samples/multiplatform` as a separate project in Android Studio. The command-line examples below use the repository's wrapper.

The Kotlin caller in [Answer.kt](shared/src/commonMain/kotlin/example/shared/Answer.kt) imports `blood.Probe`. The [Blood package](shared/src/commonMain/blood/probe.blood) defines each exported symbol once. The plugin supplies the Kotlin declarations, target implementations and native libraries. The common caller checks arithmetic, trap recovery and a mutable byte array before returning 42.

| From the repository root | What to expect |
| --- | --- |
| `./gradlew -p samples/multiplatform :shared:desktopRun` | The JVM loads the packaged JNI library and prints 42. |
| `./gradlew -p samples/multiplatform :shared:runDebugExecutableMacosArm64` | The macOS executable prints 42. |
| `./gradlew -p samples/multiplatform :shared:wasmJsNodeDevelopmentRun` | Node prints 42 from the compiled Wasm program. |
| `./gradlew -p samples/multiplatform :shared:iosSimulatorArm64Test` | The common tests run on the iOS simulator. |
| Android Studio **Run** on the `app` module | An ARM64 Android device displays **Blood result = 42**. |

To see the same change on several targets, edit only `a * b` to `a * b + 1` in the Blood file and run the applications again. The result becomes 43. Restore the expression before running the tests, which expect 42.

For the full check on an Apple Silicon Mac with the Android SDK, Xcode and an installed iOS simulator runtime, run `BLOOD_USE_MAVEN_LOCAL=1 ./scripts/test-multiplatform.sh`. To use the unpacked distribution instead, pass `-PbloodRepository=/absolute/path/to/repository` to Gradle or set the `bloodRepository` Gradle property. See [installation](../../docs/installation.md) for supported targets and compiler discovery.
