# Development verification

Tested on Apple Silicon macOS with Blood 0.0.19, Gradle 9.7.1, AGP 9.4.1, NDK 29.0.14206865 and the Android SDKs listed in the [runbook](device-runbook.md). The Android apps use built-in Kotlin. Both plugins are staged locally at `0.1.0-dev`.

| Milestones | Observed result |
| --- | --- |
| M0–M1 | Compiled the Android ARM64 shared object and inspected its exported functions, SONAME and runtime dependencies. Probe launched on a physical Pixel 9. The device tests exercised the generated bridge, including a genuine zero, divide-by-zero exception and recovery. |
| M2–M3 | Ten generator unit tests and the TestKit consumer test passed. A separate app using the local Maven marker built debug and minified release APKs. On an ARM64 emulator the visible result went from 5 to 6 after editing only Blood. The signature change failed Kotlin compilation and correcting the call produced 9. |
| M4 | 10,000 mutations with guards, invalid buffers, a short native slice and subsequent recovery passed on the Pixel 9. |
| M5 | All 33 replay checkpoints matched the expected centroids and mesh counts on the phone. The host reference also checked all 453 states for connectivity changes. |
| M6 | The Pixel 9 rendered the GLES scene on a Mali-G715 at 1080 × 2424. Two uninterrupted 60-second samples measured 59.96 and 59.94 fps. The third sample had a gap in the host's data collection and was discarded. |
| M7 | The local publication resolves from an independent consumer. APK signature, native dependency, ELF and ZIP alignment checks passed for Probe. The builds used development signing for device tests. No public release was made. |

Both Android instrumentation suites passed on the Pixel 9 (API 37) and ARM64 emulators running API 28 and 36. The Pixel reported 4096-byte pages. The test device and build commands are described in the [device runbook](device-runbook.md).

The two full windows above used actual presentation timestamps for the Mini Flux SurfaceView, with a 30-second warm-up and repeating Pull, Flick and Splash. The measured p90 intervals were 16.711 and 16.709 ms. The p99 intervals were 16.776 and 16.749 ms. Results apply to this device and scene. A separate one-minute check on the final build measured 59.943 fps with a 16.785 ms p99. It was a separate session, so the three-run release check remains open. The recording is separate from the measurements.

In Android Studio, we added `multiply` to Probe and called `Probe.multiply(6, 7)` in Kotlin. **Run** generated the Kotlin and JNI bindings and installed the app on the Pixel 9. The display showed 5 for addition and 42 for multiplication.

## Export discovery

After switching both samples to one-time FFI and buffer permissions, we built debug and release APKs. Both Pixel 9 instrumentation suites passed again over USB. Probe checked multiplication, trap recovery and 10,000 buffer mutations. Mini Flux checked all 33 replay checkpoints, invalid frames and recovery.

The standalone TestKit app added an export, called both methods from Kotlin, then removed only the `@export` annotation from one public function. Kotlin compilation failed at the stale call. The package manifest and Gradle file stayed unchanged throughout. The independent app using the staged plugin also passed debug and minified release packaging checks.

## Distribution and compatibility

The `0.1.0-dev` distribution provides `com.timilehinaregbesola.blood` for shared KMP code and `com.timilehinaregbesola.blood.android` for Android-only code. Separate projects resolved both markers without an included build. The ZIP and Maven Local contained identical marker POMs, implementation POM, module metadata and plugin JAR. All checksums in the ZIP matched.

| Android Gradle Plugin | Gradle | Kotlin | Independent projects checked |
| --- | --- | --- | --- |
| 9.4.1 | 9.7.1 | Built-in Android Kotlin, KMP 2.4.20 | Android app, regular Android library, KMP with `com.android.kotlin.multiplatform.library` |
| 8.13.2 | 8.14.3 | 2.3.21 | Android app with external Kotlin, legacy KMP with `androidTarget()` and `com.android.library`, dedicated Android KMP plugin with `androidLibrary {}` |

The [multi-module test](../scripts/test-kmp.sh) builds one app with a KMP library and a regular Android library. Both libraries export `probe.add` in distinct Kotlin namespaces. One adds and the other multiplies. The app alternates calls between them. All eight APKs displayed `5,6,12,7` on an ARM64 API 28 emulator across both AGP versions, both KMP source sets (`androidMain` and `commonMain`) and both build types (debug and minified release).

The checks inspect the AARs for generated classes and consumer keep rules, verify all four native libraries in each APK and confirm each JNI bridge links to its own Blood library. Both class names survive R8. With the Android-only plugin, the JVM target built independently of Blood. With the shared plugin, the same call in `commonMain` compiled for JVM and Android.

Probe displayed 42 using the unpacked ZIP. The standalone AGP 8 app displayed 5 in debug, then 44 when it called both its own Blood package and the legacy KMP library. Probe and the combined AGP 8 app returned the same values in debug and minified release builds signed with development keys.

On both AGP versions, a five-library TestKit build checked NDK selection before and after applying Blood, in a `finalizeDsl` callback, with an explicit default and with no override. The Android DSL, NDK preparation and native compilation agreed on the revision in each case. This test checks configuration without installing the alternate NDK.

The [installation guide](installation.md) describes supported hosts, targets and module configuration. These checks cover the versions listed above.

## First build and offline edits

An independent AGP 9.4.1 app used a fresh Gradle user home with read-only access to cached Gradle dependencies. It had no Blood compiler, no Blood manifests, no compiler property, no explicit NDK version and no ABI filters. The only Blood source was `src/main/blood/probe.blood`.

- Gradle configured the app offline without downloading Blood. Asking for the missing compiler offline produced the expected diagnostic.
- The first online Android build downloaded the 116 MiB Blood 0.0.19 release, verified SHA-256, and installed the compiler and standard library under the test Gradle user home. The API 28 ARM64 emulator displayed 5.
- Changing only the Blood expression to `a + b + 1` and rebuilding with `--offline` produced 6 on the emulator. A repeat build reused the configuration cache. The source directory still contained only `probe.blood`.
- A separate JVM-only KMP project used the unpacked ZIP with no Android plugin or SDK configured. With the compiler outside PATH under `BLOOD_HOME` and no managed Blood cache, the offline build selected the installed 0.0.19 compiler and returned 42. Editing only the Blood expression changed the result to 43. Neither build created a Blood download directory.
- All 29 plugin tests passed, including strict parsing of native and Wasm headers, the consumer edit cycle, switching to a full package, compiler discovery, parallel provisioning, offline reuse, checksum and version rejection and recovery from interrupted extraction. The NDK was present on this Mac. Tests used a simulated SDK for missing NDK and license handling.
- A compiler wrapper recorded one version probe across five compilations in a shared module. In a standalone JVM consumer, changing the installed version to 0.0.18 failed the next offline build, even with the configuration cache enabled. Renaming the generated Kotlin namespace left only the new JNI library in the JAR.

## Shared KMP sample

The [multiplatform sample](../samples/multiplatform) used Kotlin 2.4.20, Gradle 9.7.1 and the shared plugin from Maven Local. One Kotlin function in `commonMain` called the same Blood exports on each target. It checked arithmetic, recovery after division by zero and writes to a mutable byte array. A repeat offline build reused the configuration cache.

| Target | Result |
| --- | --- |
| Android ARM64 | The app displayed 42 on the API 28 emulator. |
| Desktop JVM on Apple Silicon | The JAR packaged the JNI library. The app printed 42 and both common tests passed. |
| macOS ARM64 | The native executable printed 42 and both common tests passed. |
| iOS ARM64 | Both common tests passed on the simulator. Device and simulator frameworks linked. A physical iPhone remains untested. |
| Wasm JS | Node and a browser both displayed 42. Both common tests passed on Node. |

The [desktop link test](../scripts/test-desktop-link.sh) reused the configuration cache on an unchanged build. Changing a JNI header or the macOS deployment target relinked the library without recompiling Blood. A separate check switched between Command Line Tools and Xcode. The linked SDK changed from 27.0 to 27.3 and back to 27.0.

Run `BLOOD_USE_MAVEN_LOCAL=1 ./scripts/test-multiplatform.sh` to repeat the builds and tests. Set `BLOOD_TEST_SERIAL` to include the Android device check. The browser check used a local HTTP server and the Gradle-generated executable.

## Remaining release checks

- Repeat the Blood-only edit and signature change in Android Studio on the Pixel from a separate app using the versioned plugin. Capture the edit, build failure and recovery for the demo.
- Sign off touch, tilt and shake by hand, including rotation. Automated tests covered input commands and the emulator controls.
- Complete three contiguous benchmark windows and the full ten-minute stability run on an uninterrupted phone. Use `python3 scripts/measure-frames.py "$SERIAL" --soak` with the minified build installed. Tap Exit in the app to leave benchmark mode early.
- Run on a 16 KB page-size device and verify the hosted CI result for the release commit.
- Verify the publishing namespace, confirm repository and license metadata, and sign the [Central release bundle](central.md) with the owner's key. No public publication has taken place.
