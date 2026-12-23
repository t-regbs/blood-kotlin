# Running blood-kotlin on a physical Android phone

Run from the repository root on macOS. The [verification record](verification.md) lists the checks already completed. Select the USB serial below and run `./scripts/test-device.sh "$SERIAL"`. This builds and installs both debug samples and their test packages in the primary profile, exercises the native APIs and opens Mini Flux.

<a id="tools"></a>
## 1. Record one toolchain and one phone

This checkout uses the following versions. Use the USB serial if the same phone is also advertised over Wi-Fi.

| Component | Project configuration |
| --- | --- |
| Host and compiler | macOS 15+ on Apple Silicon, [Blood v0.0.19](https://github.com/anomalyco/blood/releases/tag/v0.0.19) with its matching standard library. The first build downloads and verifies the archive if needed. |
| IDE and build | [Android Studio compatible with AGP 9.4](https://developer.android.com/studio/releases), [AGP 9.4.1, Gradle 9.7.1, JDK 17 or newer for Gradle](https://developer.android.com/build/releases/agp-9-4-0-release-notes) |
| Kotlin | [AGP built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), with the tooling project and Compose plugin pinned to 2.4.20. Install JDK 17 for the tooling JVM target. Match the [Compose compiler plugin](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler) to the resolved Kotlin version. |
| Android SDK Manager | Platforms 37.0 and 37.1, Build Tools 36.0.0 and 37.0.0, Platform Tools and side-by-side NDK 29.0.14206865. Both samples target 37. Mini Flux compiles against 37.1 for Compose 1.13.0. |
| Phone | ARM64, API 28+, with USB debugging. Prefer a device with a 60 Hz mode, GLES 3.0, gravity and accelerometer sensors for the full demo. Record its model before quoting results. |

Follow [Android's hardware device setup](https://developer.android.com/studio/run/device). Enable developer options and USB debugging, connect a data cable, unlock the phone and approve the debugging prompt on that device. Select its row in Studio. Use the same serial in the shell.

```sh
adb devices -l
export SERIAL='<replace with the phone serial>'
adb -s "$SERIAL" shell getprop ro.product.model
adb -s "$SERIAL" shell getprop ro.build.version.sdk
adb -s "$SERIAL" shell getprop ro.product.cpu.abilist
adb -s "$SERIAL" shell getconf PAGE_SIZE
adb -s "$SERIAL" shell getprop ro.opengles.version
```

Expect state `device`, SDK ≥ 28 and `arm64-v8a` in the ABI list. For Mini Flux, check GLES ≥ 3.0 (encoded value ≥ 196608) and confirm the actual context and shader capabilities in the app. Record 4096 or 16384 for page size. Keep personal device serials out of published evidence.

<a id="compiler"></a>
## 2. Inspect the native build

Set `ANDROID_HOME` to your SDK location. The plugin [prepares Blood and the NDK](installation.md#what-happens-on-the-first-build), generates Kotlin and JNI from the same header and invokes [NDK Clang](https://developer.android.com/ndk/guides/other_build_systems). Normal **Run** handles these tasks automatically.

```sh
export ANDROID_NDK_HOME="${ANDROID_HOME:?Set ANDROID_HOME}/ndk/29.0.14206865"
export BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
./gradlew :samples:probe:stageNativeDebug
OUT=samples/probe/build/intermediates/blood/debug
cat "$OUT/native/probe.h"
. scripts/android-libraries.sh
base=$(blood_library_name com.timilehinaregbesola.blood.probe.blood probe)
"$BIN/llvm-readelf" -h -d --dyn-syms --wide "$OUT/native/lib$base.so"
"$BIN/llvm-readelf" -d --dyn-syms --wide "$OUT/jni/lib${base}_jni.so"
```

Look for AArch64, a SONAME matching the library filename, the names marked `@export` in [lib.blood](../samples/probe/src/main/blood/src/lib.blood) and the runtime hooks. The bridge should export `JNI_OnLoad` and depend on the matching runtime SONAME without a host path. For a compiler failure check the [target profile](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/codegen/target_profile.blood) and [NDK discovery](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/drive_core/toolchain/android_ndk.blood).

<a id="probe"></a>
## 3. M1–M3 · Run Probe

1. Open the repository root in Studio. If Studio cannot find the compiler, set `blood.executable=/absolute/path/to/blood` in the user Gradle properties. Sync, select **samples.probe** and the physical phone, then press **Run**. Check that the screen shows `Probe.add(2, 3) = 5` and `Probe.multiply(6, 7) = 42`, and verify a successful library load in Logcat.
2. Run the device tests. With several devices attached, choose this phone in Studio's instrumented test configuration. The Gradle connected task below can target multiple connected devices.
3. Verify `checkedDivide(0, 2) == 0`, `checkedDivide(1, 0)` throws a managed exception, then `checkedDivide(6, 2) == 3`. The second test checks direct buffers and guard bytes for 10,000 calls.

```sh
./gradlew :samples:probe:assembleDebug
./gradlew :samples:probe:connectedDebugAndroidTest
```

<a id="edits"></a>
### Prove both kinds of edit at M3

| Action | Expected result |
| --- | --- |
| From the unchanged app, change just `a + b` to `a + b + 1` in Blood and press Run | The result changes to 6. The APK contains a changed Blood library. No Kotlin edit, clean, manual task or file copy. |
| Restore the original body, then add a third required integer argument used in the sum | The two-argument Kotlin call fails during compilation. The generated declaration takes three arguments. |
| Pass `4` as the third argument at each call site and press Run | The phone shows 9. Restore the baseline fixture afterward. |
| Remove only `@export("multiply")`, keeping the public function, manifest and Gradle settings unchanged | The Kotlin call fails to compile. Restoring the annotation brings the method back on the next Run. |

Use full **Run** throughout. Confirm a new process loads the rebuilt native library. Keep a short recording showing the source diff, build and screen.

## 4. Inspect the packaged APK

Check both samples, then repeat on the signed, minified APK. [ELF segment alignment and APK ZIP alignment](https://developer.android.com/guide/practices/page-sizes) are separate checks.

```sh
APK=samples/probe/build/outputs/apk/debug/probe-debug.apk
CHECK_DIR="$(mktemp -d)"
unzip -Z1 "$APK" | grep '^lib/'
unzip -q "$APK" 'lib/arm64-v8a/*.so' -d "$CHECK_DIR"
for so in "$CHECK_DIR"/lib/arm64-v8a/*.so
do
  printf '%s\n' "$so"
  "$BIN/llvm-objdump" -p "$so" | grep LOAD
done
"$ANDROID_HOME/build-tools/36.0.0/zipalign" -c -P 16 -v 4 "$APK"
```

Expect exactly one copy of each required library under `lib/arm64-v8a/`, every LOAD alignment ≥ `2**14` and successful ZIP verification. Also run the APK on an ARM64 Android environment reporting 16384. Record whether that extra run used hardware or a 16 KB emulator. Mark 16 KB runtime support unverified until it passes. The primary demo still requires a real phone.

## 5. M5–M6 · Run Mini Flux

Choose **mini-flux** and the phone in Studio, then press **Run**. The following is a second, command-line route for the same debug build when the Android CLI is available.

```sh
./gradlew :samples:mini-flux:assembleDebug
APK=samples/mini-flux/build/outputs/apk/debug/mini-flux-debug.apk
android run --device="$SERIAL" --apks="$APK"
```

To inspect a particular frame on an installed build, run the following. Use `pull`, `flick`, `splash` or `idle`. Omit `--ez clean true` to keep the controls. Press Back to restore hidden controls.

```sh
adb -s "$SERIAL" shell am start -S -W --user 0 -n com.timilehinaregbesola.blood.miniflux/.MainActivity --es replay flick --ei tick 60 --ez clean true
```

- [ ] Replay Pull, Flick and Splash from reset with sensors disabled. Compare the [reference checkpoints](mini-flux.md#comparison) and capture the same frames.
- [ ] Drag the large lobe slowly, release, then flick it. Tap different points. Check that input follows the finger after rotating and resizing.
- [ ] Enable motion. Tilt each edge down in portrait and landscape. A shake should trigger a single bounded splash. Repeat with motion disabled and verify touch still works.
- [ ] Pause, resume, lock, unlock, rotate and recreate the activity. Check for a black surface, stale touches, duplicate listeners, lost state and catch-up jumps. A cold start should reset predictably.

<a id="perf"></a>
## 6. Measure the actual fluid surface

For precise presentation times, run `python3 scripts/measure-frames.py "$SERIAL"` with Mini Flux installed. The script uses the Mini Flux BLAST surface on recent Android versions. Add `--soak` to extend the session to ten minutes. Keep the device unlocked. Results go under `build/reports/mini-flux/`. The app returns to live mode at the end. The alternative histogram method below rounds intervals into buckets.

Use a signed release-like build with optimizations, without the debugger or screen recording. Set a dedicated reference phone to 60 Hz and note resolution and quality tier. Loop a 12-second sensor-free sequence continuously, starting Pull at 0 s, Flick at 4 s and Splash at 8 s. Reset the fixture at each event. After a 30-second warm-up, collect five loops per 60-second interval. Repeat the measurement three times.

```sh
adb -s "$SERIAL" shell am start -S -W --user 0 -n com.timilehinaregbesola.blood.miniflux/.MainActivity --ez benchmark true
sleep 30
mkdir -p build/reports/mini-flux
RUN_DIR="$(mktemp -d build/reports/mini-flux/run.XXXXXX)"
(
  trap 'adb -s "$SERIAL" shell dumpsys SurfaceFlinger --timestats -disable' EXIT
  adb -s "$SERIAL" shell dumpsys SurfaceFlinger --timestats -clear -enable || exit 1
  sleep 60
  adb -s "$SERIAL" shell dumpsys SurfaceFlinger --timestats -dump > "$RUN_DIR/frames.txt"
)
```

Repeat the capture block three times after warm-up. The app keeps its window awake for up to 11 minutes in benchmark mode. Tap Exit to return to the live scene. The `MiniFlux` Logcat tag reports mean CPU microseconds spent on solver, meshing, upload and draw submission every four seconds. The GPU may finish later. Restore the default interactive launch with `adb -s "$SERIAL" shell am start -S -W --user 0 -n com.timilehinaregbesola.blood.miniflux/.MainActivity`.

Use a distinct output file per run. Disable collection even if a run fails. Follow [Android's frame-rate guide](https://developer.android.com/games/optimize/framerate) to identify the app's **SurfaceView layer**. Record average FPS and p90/p99 presentation intervals from its `presentToPresent` histogram. If the layer is unavailable, use a [system trace](https://developer.android.com/topic/performance/tracing) with identifiable presentations or report the result as unmeasured. A Compose counter cannot prove GL delivery.

**Proposed 60 fps target** on the named device and quality tier, for all three runs, is at least 59 average fps, p90 ≤ 18 ms and p99 ≤ 34 ms. Also run a 10-minute soak with repeated splashes. Record thermal slowdown, native and GPU memory trends, missed ticks and capacity errors. Require no crash, runaway memory growth, silent truncation or sustained loss of responsiveness.

## Diagnose a failed run

| Symptom | First check |
| --- | --- |
| Phone is absent or unauthorized | Cable, USB debugging authorization and `adb devices -l` |
| Build works in the terminal only | Studio's Gradle JDK, compiler path, selected NDK and inherited overrides |
| Install fails with no matching ABI | Device ABI list and actual paths inside the APK |
| `UnsatisfiedLinkError` at load | Logcat linker message, SONAME, `DT_NEEDED`, available symbols and API floor |
| Only the minified build fails | Registered JVM class and method descriptors against R8 mapping and keep rules |
| Old result after editing | Gradle inputs, staged library, APK contents and process restart |
| Black or stuttering liquid | GL version, shader logs, framebuffer status, context recreation, CPU stage traces and layer timings |

Keep a per-run record with commit, tool versions, phone model, Android version, page size, GPU/driver, build type, resolution, test results, frame statistics, trace and recording links. Separate measured results from targets.
