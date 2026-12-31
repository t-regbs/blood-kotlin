# How a Blood export becomes a Kotlin call

Each module owns one Blood package. The Android plugin reads `main` or `androidMain`. The multiplatform plugin reads `commonMain`. Both use the [same compiler lookup](../tooling/src/main/kotlin/com/timiaregbesola/blood/android/BloodCompiler.kt).

## Binding generation

The compiler writes a binary and a C header for each target. [Bindings.kt](../tooling/src/main/kotlin/com/timiaregbesola/blood/android/Bindings.kt) reads the exported signatures from the header. A function needs one `@export` annotation. Removing it removes the Kotlin method on the next build.

For example, `probe.blood` with `@export("checked_divide")` generates `Probe.checkedDivide`. If the function traps, the Kotlin call throws `IllegalStateException` with the export name.

## Packaging

| Target | How Kotlin calls Blood |
| --- | --- |
| Android | Kotlin loads a JNI bridge. The bridge links to the module's ARM64 shared library. The AAR carries both libraries and R8 rules. |
| Desktop JVM | The JAR contains a JNI library linked against the host archive. |
| macOS and iOS | Kotlin/Native uses C interop and links a static archive for each target. |
| Wasm JS | The generated Kotlin code embeds the Wasm module and calls its exports through JavaScript. |

The multiplatform plugin generates shared Kotlin declarations from the host header. Each target supplies its own implementation. The desktop JVM and macOS targets share the host archive.

On Wasm JS, a trap retires the Blood instance. The bindings copy back any buffer writes made before the trap. The next call starts a fresh instance of the compiled module, so instance state resets after a trap.

On Android, two modules can each export `probe.add`. The plugin derives the native filenames from the Kotlin namespace and Blood package. The loader and linker use those same names. Each generated Kotlin object still needs a distinct fully qualified name.

## Incremental builds

A change to a function body can leave the header unchanged. Gradle can then reuse the Kotlin bindings while it repackages the new binary. Wasm embeds the binary in Kotlin source, so a binary change also regenerates that source.

Android builds read the final NDK settings after Gradle configures the module. Desktop builds track the JNI headers, Clang, linker, SDK metadata, and deployment target. If a linker input changes, Gradle can relink the JNI library without recompiling Blood.
