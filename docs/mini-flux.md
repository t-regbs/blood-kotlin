# Mini Flux · Suspended Blood on Android

The demo should make the language integration visible through one interaction. Pull the larger lobe into a thread and watch it pinch off and rejoin. Repeat the path quickly and the tip breaks away sooner, then splits in two. As the fluid recoils, tilt the phone and watch the beads move toward the lowered edge. A moving white reflection should travel over the swelling surface and split when the drop separates.

The [Blood site](https://blood-lang.org/#wasm) and [launch clip](https://x.com/kitlangton/status/2135472599459320165) set the visual bar. Our Suspended Blood browser study provides a repeatable starting point for the Android port. It uses a guided particle model and artistic lighting. Its parameters describe the scene and make no claim to model biological measurements.

## Build in three passes

1. **Alongside M2–M4** — Draw one test drop in a Compose `AndroidView` hosting a [GLSurfaceView](https://developer.android.com/reference/android/opengl/GLSurfaceView). Prove depth, lighting, surface resize and context recreation on the phone.
2. **M5** — Replace the test drop with Blood output. Match the resting mesh first, then run Pull, Flick and Splash without sensors. Save paired browser and device stills at the ticks below and an uninterrupted real-time recording. Keep pause, reset and replay accessible outside the liquid.
3. **M6** — Add live touch, gravity and shake. Expose a clean full-screen mode for capture. Repeat the [phone tests](device-runbook.md#perf) after every change to rendering quality.

## One call per rendered frame

Compose owns controls and lifecycle. A [display callback](https://developer.android.com/games/develop/gameloops) schedules rendering on demand. Coalesce pending render requests. The GL thread owns the simulation buffer, consumes timestamped input, calls the generated Kotlin API, uploads geometry and draws. Keep particles and per-frame state out of Compose.

The [Blood entry point](../samples/mini-flux/src/main/blood/src/lib.blood) takes a signed tick count and one mutable byte slice. The generated binding is called from [FluxFrame](../samples/mini-flux/src/main/java/com/timilehinaregbesola/blood/miniflux/FluxFrame.kt).

```blood
@export("advance_frame")
pub fn advance_frame(ticks: i32, mut frame: [u8]) -> i32 { /* step and mesh */ }
```

```kotlin
val status = Flux.advanceFrame(ticks, frame)
```

The 32 MiB direct, writable, little-endian buffer uses a fixed v1 layout. Both the host and Android replay tests check its outputs.

| Region | Contract |
| --- | --- |
| Header | Magic and version at bytes 0 and 4, playback mode and reset at 8 and 12. Counts and tick at 48–60. Solver and meshing nanoseconds at 72 and 76. Capacity comes from JNI and the function returns status. |
| Input | One queued event per update at byte 16, XY, velocity and tilt floats at 20–40. The seed is fixed in Blood. |
| Persistent state and scratch | Blood owns particle arrays, random state, grid, neighbor pairs, density field and mesh lookup tables. Store offsets only. |
| Output | Vertices start at byte 256 with six floats each. Unsigned 32-bit indices start at 4 MiB, bead centers and radii at 8 MiB. State starts at 9 MiB. |

Advance zero to three fixed 1/60 s ticks, then build one surface. Clamp accumulated elapsed time to 50 ms and count missed ticks. The study plays the first 1.84 simulated seconds at 0.74× speed. Compare by tick independent of wall time. Reset the clock on resume.

Validate version, bounds, alignment, non-overlap and byte arithmetic before writing. Start with the study's limits of 1,800 particles, 72,000 neighbor pairs, 160,000 vertices and 960,000 indices. Test each overflow deliberately. Publish counts only after a successful call. Check indices and finite values in test builds. Upload valid prefixes using reusable buffer views. On failure, keep the previous complete frame on the GPU, surface the error and reset invalid state before retrying.

## What Blood computes

- **Initial shape.** Use a 184 × 114 world with positive y down and positive z toward the camera. Seed 7265 produces 973 particles along 33 samples of a curved spine at spacing 3.58, plus 38 interacting particles in nine clusters. Keep the 217 decorative mist beads separate. After 24 warm-up ticks, snapshot the state including the random stream. Every test begins here.
- **Motion.** Predict positions with damping, local grip and weak attraction to the moving spine. A splash weakens that attraction temporarily. Bin particles into a 28 × 20 × 15 grid and visit each pair within radius 7.8 once using neighboring cells. Accumulate density and near-density with `q²` and `q³`, where `q = 1 − distance / 7.8`. Apply symmetric pressure and viscosity corrections, bound positions and recover velocities. Preserve iteration order while matching the study.
- **Continuous surface.** Accumulate a density field on a 144 × 94 × 58 grid at spacing 1.39. Extract the 4.12 isosurface with surface nets, interpolate edge crossings and estimate normals from the field gradient. Draw particles below density 0.215 and the mist as instanced spheres. Keep the small droplets round under magnification.

## What GLES draws

Use OpenGL ES 3.0 with high precision in the fragment shader. First draw the farthest depth to a 24-bit depth texture with clear depth 0 and `GREATER`. Draw the front surface with clear depth 1 and `LESS`. Reconstruct both depths in the same coordinate system. Their difference approximates thickness. Inspect overlapping drops for dark bands where this approximation includes empty space.

Use the thickness to attenuate transmitted red light. Aim for a near-black garnet core, translucent scarlet at thin necks, broad softbox reflections and a sharp secondary glint against a dark, subtly textured background. Keep the lights in scene space as the surface moves. Check framebuffer completeness, matching pass dimensions and shader logs. Recreate GL resources from retained CPU state after context loss.

## Touch and motion

Use one aspect-preserving world-to-screen transform and its inverse for picking. After rotation or resizing, verify a grab under the finger at the edges and center. Coalesce move samples while preserving down, up and cancel. A tap applies a local impulse. A drag pulls neighboring material. Cancel clears the grip.

Remap [sensor coordinates](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview) for display rotation and the scene transform. Use [gravity and linear acceleration](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion) where present, with filtered accelerometer fallback. Clamp tilt and debounce shake. Unregister on pause, discard stale samples and keep touch and replay usable without sensors.

<a id="comparison"></a>
## Comparison

The [33 reference checkpoints and transition logs](fixtures/mini-flux-v1.json) come from the browser study's CPU simulation and surface extraction. They contain no Android measurements. The [standalone reference](fixtures/verify-mini-flux.mjs) preserves the exact initialization, update order and meshing math. Run `node docs/fixtures/verify-mini-flux.mjs` from the repository root to check all 151 states per gesture. Node is only used for this comparison and stays outside the Android build.

Run each scenario from a fresh snapshot with sensors off. Pull and Flick use the same material and path. Only the duration changes.

For both strokes, pick near (−30, −5) using squared XY distance plus `0.42 × (15 − z)²`. Weight the grip by `exp(−d² / 37)`, where `d` is 3D distance from the picked particle. Set `u = elapsed / duration`, `a = u²(3 − 2u)` and move from the picked XY to (−69, −21) by fraction `a`, adding `(34, −28) × sin(πa)`. Release at `u ≥ 1`. Splash applies one burst at the main particle nearest the origin in XY.

| Replay | Main particle connectivity | Visual check on the phone |
| --- | --- | --- |
| Pull · 1.30 s | 36 particles detach at tick 65 and rejoin at 77 | A narrowing neck, rounded tip and brief separation. Capture ticks 48, 70 and 78. |
| Flick · 0.46 s | 36 detach at tick 36, split into 19 and 17 at 52, all reunite at 81 | An earlier break, smaller free drops and a smooth reunion. Capture ticks 36, 60 and 90. |
| Splash | Two large groups of 610 and 357 plus small fragments at tick 12, one group at 97 | Unequal lobes and fine spray, followed by recovery. Capture ticks 12, 78 and 120. |

Compute `groups` after position correction using connected components at distance strictly below 7.8 among the original 973 particles. Report their XYZ centroid and min/max per axis. `surface` counts vertices and indices before adding spheres. At tick zero expect 7,796 vertices and 46,740 indices. Treat mesh counts as diagnostics because small floating-point differences can change topology.

Read each `transitions.body` row as the tick followed by the new group sizes, largest first. Each `transitions.mesh` row gives the tick and number of connected triangle-mesh components with at least 150 vertices. This cutoff excludes the small background drops in the reference. Pull's surface already separates at tick 60, before its particle graph splits at 65. Flick has a one-tick mesh reversal at tick 27. Review that moment for flicker and prefer a clean break on the phone.

Start with a maximum centroid difference of one world unit per axis through tick 36. Require the major particle breakup and reunion events in the table within three ticks. Compare at the same aspect ratio and review slow motion for holes, flickering normals, popping beads, clipping and reflections that stick to the screen. Record deviations before tuning tolerances. Both the motion and the visual review must pass.

For the launch recording, replay Flick, change one viscosity coefficient in Blood, press **Run** and repeat Flick from reset. Keep camera, input and lighting fixed so the difference comes from the edited code. Finish with live touch and tilt on the phone.
