# blood-kotlin 0.1 implementation plan

**Release test.** Start with an ordinary Kotlin Android app. Add the plugin and a Blood package, call an export from Kotlin and press **Run**. Change only the Blood implementation and run again. The phone must show the new result. Then change the export signature. The old Kotlin call must fail at compile time, and the corrected call must work on the next Run.

The first four milestones establish that workflow. Mini Flux then exercises a larger, stateful workload through the same public API. This document preserves the original acceptance criteria. See the [verification record](verification.md) for completed work and outstanding checks.

The scope has since expanded to include shared `commonMain` bindings and automatic compiler provisioning. See the [installation guide](installation.md) for the current plugin IDs, target list and source directories.

## Original scope and decisions

| Area | First release |
| --- | --- |
| Consumer | Android app, Android library or the Android target of a KMP project. One Blood package per module. |
| Platform | Physical `arm64-v8a` phone, API 28 or newer. Only Mini Flux needs OpenGL ES 3.0. Start with an Apple Silicon macOS host. |
| Source | Use `src/main/blood/` for Android and `src/androidMain/blood/` for KMP. The samples grant FFI permission once. Only `@export` functions enter the generated API. |
| API | Signed 32-bit integers and 32-bit floats in and out. Add one caller-owned mutable byte slice per call for the demo. |
| Distribution | Included build for plugin development. Consumers can use Maven Local or the versioned Maven repository ZIP. Prepare both marker and implementation for Maven Central. |

Defer x86 emulator support, non-Android targets, editor plugins, automatic compiler downloads by Gradle, general pointer mappings, strings, callbacks and user-defined records. Fail with a concrete diagnostic when a project requests an unsupported target or type. Never silently change an existing app's ABI filters or minimum SDK.

### Repository layout

```text
settings.gradle.kts               pluginManagement { includeBuild("tooling") }
gradlew, gradle/                  wrapper and pinned dependency versions
tooling/                          standalone Gradle plugin build
  src/main/kotlin/                toolchain, ABI reader, emitters, variant tasks
  src/test/                       header fixtures, golden outputs, Gradle TestKit
samples/probe/                    smallest Android consumer and on-device contract tests
samples/mini-flux/                Compose shell, GLES renderer, Blood engine
docs/fixtures/                    browser replay checkpoints and CPU reference
```

Use `com.timilehinaregbesola.blood.android` as the plugin ID. Verify the Maven Central namespace before release. Keep the plugin independent of Compose, GL and the simulation's data layout.

## Milestones

| Step | Deliverable | Depends on | Evidence |
| --- | --- | --- | --- |
| [M0](#m0) | Compiler and NDK fixture | — | Real header, ARM64 ELF report and reproducible command |
| [M1](#m1) | First phone execution | M0 | Physical device returns 5, handles a trap and recovers |
| [M2](#m2) | Generated Kotlin and JNI | M0, verified against M1 | Same tests pass with generated glue |
| [M3](#m3) | Android Studio workflow | M2 | Clean Run, body edit and signature edit in an existing app |
| [M4](#m4) | Stateful buffer calls | M3 | Repeated device calls and negative tests |
| [M5](#m5) | Suspended Blood on the phone | M4 | Three fixed replays, rendered by GLES from Blood output |
| [M6](#m6) | Touch, tilt, shake and performance | M5 | Physical interaction video, stability results and frame timings |
| [M7](#m7) | Release candidate | M3–M6 | Independent consumer, minified APK and documented limitations |

The ABI reader can start as soon as M0 captures a real header. A static GLES rendering test can run alongside M2–M4. Keep the physical phone on the critical path from M1.

### Decisions if a milestone stalls

| Finding | Next action |
| --- | --- |
| An ARM64 library builds but the phone cannot load it | Isolate the dependency with the two-library Probe, inspect the linker error and check the minimum API. Keep the failure reproducible before changing compiler versions. |
| The compiler header loses information needed to generate safe bindings | Narrow the accepted declarations and report the missing information. Test an explicit mapping for the byte slice in M4. Keep handwritten JNI confined to M1. |
| Android Studio skips a Blood-only edit | Trace the source inputs through the variant tasks, packaged APK and installed process. Keep M3 open until full Run works consistently. |
| The full scene misses 60 fps | Time the solver, surface extraction, upload and shading. Limit field updates to occupied regions or lower the offscreen pass resolution according to the trace. Preserve the gesture, visible breakup and reflections, then rerun the same tests. |

<a id="m0"></a>
### M0 · Prove the compiler contract

- [ ] Pin the [project tools](device-runbook.md#tools) and Gradle wrapper. Create a normal Empty Activity app as `:samples:probe`. Build it once with no Blood integration. Save this baseline for the M3 adoption test.
- [ ] Add the following fixture under `samples/probe/src/main/blood/`. Run the [compiler experiment](device-runbook.md#compiler) outside the plugin once. Capture the exact header, tool versions, export names and dependency table. Keep the small header as a versioned test fixture and native binaries under `build/`.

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

@export("checked_divide")
pub fn checked_divide(a: i32, b: i32) -> i32 { a / b }
```

**Exit when** the same Android build emits a usable C header and a loadable-format AArch64 shared object with matching symbols. Verify the denominator remains a runtime input. If the pinned compiler rejects the example, minimize the failure here and update the fixture before writing a generator. The [upstream Android smoke test](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/drive_core/toolchain/android_cdylib_e2e_tests.blood#L158-L234) inspects the file. M1 tests execution.

<a id="m1"></a>
### M1 · Run a real export on a phone

- [ ] Build a temporary, test-only Kotlin declaration and small C bridge against the M0 header with NDK Clang. Link `libprobe_jni.so` to `libprobe.so`. Check `DT_NEEDED` and package both through a temporary generated JNI directory. Keep this experiment out of the consumer API.
- [ ] Load `probe_jni` once and use [JNI_OnLoad and RegisterNatives](https://developer.android.com/ndk/guides/jni-tips) in the bridge. A separate bridge avoids depending on arbitrary C entry points surviving [Blood's export rules](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/drive_core/link_policy.blood#L1232-L1247).
- [ ] Immediately after each export, read `blood_last_trap_code()` on that thread. Copy any message with a bound and safe encoding before another call. Throw a Kotlin-visible exception containing the symbol and code. A [trapped call can return zero](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/llvm/ffi/cdylib_embed.blood#L17-L40).

**Exit when** [Probe on a physical device](device-runbook.md#probe) shows `add(2, 3) == 5`. Instrumentation also verifies a genuine zero, a divide-by-zero exception and a successful subsequent call in the same process. Record the APK and device details. Stop here to resolve any loader or runtime failures.

<a id="m2"></a>
### M2 · Generate the binding pair

- [ ] Read the [compiler-emitted declarations](https://github.com/anomalyco/blood/blob/v0.0.19/compiler/emit/cdylib_header/render.blood#L695-L740) into one typed model. Use a strict parser for the pinned header subset. Ignore only known scaffolding and the five runtime hooks. Reject unknown exports, ambiguous declarations and collisions. Compile generated C against the original header with warnings treated as errors.
- [ ] Emit a public Kotlin object per package, snake_case to lowerCamelCase methods, private native entry points, JVM descriptors, library loading, C registration and narrow R8 keep rules. Use the Android namespace plus `.blood` by default. Keep native class names stable across application ID suffixes.
- [ ] Test integers, floats, zero arguments, reserved names, collisions, unsupported signatures and malformed headers. Generate twice and compare bytes. Replace every temporary M1 declaration and shim.

**Exit when** the unchanged phone tests call `Probe.add` and `Probe.checkedDivide` through generated files. Add a float round-trip. A rejected export names the symbol, unsupported type and available alternatives.

<a id="m3"></a>
### M3 · Make Run own the build

- [ ] Apply the plugin to the existing probe app. Resolve Blood from the proposed `blood.executable` Gradle property or PATH at task execution. Use the NDK selected by AGP. Map debug to `--dev` and release to the optimized build. Report expected and found versions, path and actionable setup advice. Android Studio sync must work without starting a native compilation.
- [ ] Use `androidComponents.onVariants`, [variant sources](https://developer.android.com/reference/tools/gradle-api/9.3/com/android/build/api/variant/Sources) and [generated directory providers](https://developer.android.com/reference/tools/gradle-api/9.3/com/android/build/api/variant/SourceDirectories). Register Kotlin output on `sources.kotlin` and the staged ABI root on `sources.jniLibs`. Supply generated keep rules to shrinking variants.

```text
compileBlood<Variant>       → lib<package>.so + header
generateBindings<Variant>   ← header → Kotlin + JNI C + keep rules
linkBridge<Variant>         ← JNI C + header + Blood library → lib<package>_jni.so
stageNative<Variant>        ← both libraries → arm64-v8a/ → AGP packaging
```

- [ ] Isolate outputs and compiler scratch space per variant under `build/`. Declare sources, manifest, lockfile, tool identities, target, flags and namespace as appropriate inputs. Stage complete outputs atomically, remove stale files and propagate compiler failures with original file locations. Keep native build caching off until relocatability is verified.
- [ ] Cover clean, no-op, body-only, signature, deletion, broken input, repair, path-with-spaces and parallel debug/release builds with TestKit. A body-only edit must update the APK even when the header stays identical.

**Exit when** a clean Studio Run after setup requires no shell step, manual JNI or library copy. Run the [two edit tests](device-runbook.md#edits), then repeat in a separate Android project. Verify a second unchanged build skips unnecessary native work.

<a id="m4"></a>
### M4 · Cross JNI once per rendered frame

- [ ] Support one explicit mutable `[u8]` convention from the [Blood FFI contract](https://github.com/anomalyco/blood/blob/v0.0.19/docs/guide/ffi.md). Match the compiler's writable byte pointer and length pair. Require explicit opt-in for the module or for named exports. Never guess that arbitrary pointers are buffers.
- [ ] Use a direct, writable, little-endian `ByteBuffer` with position zero and limit equal to capacity. Check Kotlin preconditions, JNI address and capacity, overflow and application-level lengths. Pass bytes, borrow only during the synchronous call and never retain the Java address. One owner controls access.
- [ ] Add a Probe export that mutates a counter and writes a known pattern inside guard bytes. Exercise rejected heap, read-only, offset, truncated and oversized requests, a native trap, then recovery. Run 10,000 calls against the same allocation and check guards and memory trends.

**Exit when** no mutation escapes its declared range, failures are visible and a device trace shows no per-call buffer allocation or array copy at the boundary.

<a id="m5"></a>
### M5 · Port Mini Flux

- [ ] Follow the [simulation and renderer specification](mini-flux.md). First show a stationary, shaded drop in a Compose-hosted GLES view. Replace the test geometry with a mesh produced by Blood through the public generated binding.
- [ ] Port the particle update, surface construction, playback and safe output limits. Run the same reference inputs on the host and phone. Save fixed-tick captures for Pull, Flick and Splash.

**Exit when** all three replays meet the numerical and visual checks on the phone, including neck formation, separation, recovery and traveling reflections. Kotlin owns display and input. Blood computes the fluid.

<a id="m6"></a>
### M6 · Make it feel physical

- [ ] Add direct manipulation, tilt and shake in that order. Handle screen rotation, missing sensors, pause, process recreation and GL context loss. Preserve a sensor-free replay mode.
- [ ] Complete the [physical interaction and performance tests](device-runbook.md#perf). Measure simulation, mesh construction, uploads and GPU work separately. Optimize the measured bottleneck and repeat the visual tests.

**Exit when** the interaction checklist, sustained frame target and stability run pass on the named reference phone. Report slower devices and quality settings separately.

<a id="m7"></a>
### M7 · Prove adoption and prepare the release

- [ ] Run generator and build tests in CI with the pinned tools. Archive diagnostics, fixture diffs and APK inspection reports. Keep a hardware lane or a signed-off manual phone run for native execution, graphics and sensors.
- [ ] Resolve the plugin by ID and version from a temporary local Maven repository in a clean project without the included build. Verify Studio Run, debug, a signed minified release, ABI packaging and 16 KB compatibility. Document tested hosts, devices, setup and limitations.
- [ ] Record the phone responding to a tilt, reveal the generated call, change one Blood parameter, press Run and replay the same input. Keep a separate unedited run and trace. Prepare release notes and a versioned artifact for publication review.

**Exit when** a new consumer can reproduce the release test from the README and the evidence identifies the exact commit and tools. Publication and posting the demo are separate actions.
