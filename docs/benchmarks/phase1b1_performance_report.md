# Project Nova — Phase 1B.1 Performance Optimization Report

- **Date:** 2026-12-26
- **Phase:** 1B.1 — Evidence-Based Compose and Audio UI Optimization
- **Baseline Git Checkpoint:** `3d49bb7` (Phase 1B)
- **Pilot Device (Baseline):** `vivo V2538`, Android 16 (API 36), OriginOS 6, Qualcomm `SM7750`, 8 logical cores
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*

---

## 1. Measured Phase 1B Baseline (User-Captured on `vivo V2538`)

| Experiment | Samples | Average CPU | Median CPU | Peak CPU |
| --- | --- | --- | --- | --- |
| A — Dashboard idle | 10 | `0.00%` | — | — |
| B — Audio Diagnostics idle | 10 | `0.00%` | — | — |
| C — Microphone active (Phase 1B debug build) | 10 (`103, 101, 97, 101, 97.5, 101, 96, 96, 99.5, 98.5`) | **`99.05%`** | **`99.0%`** | **`103%`** |

### Thread-Level Breakdown During Active Capture (Phase 1B)

| Thread | Samples | Average CPU |
| --- | --- | --- |
| Main application thread | `70.3, 66.0, 69.5, 67.0, 69.0` | **`68.36%`** |
| Primary `RenderThread` | `22.2, 17.5, 17.0, 17.0, 17.0` | **`18.14%`** |
| Active coroutine worker | `3.7, 3.0, 3.5, 3.0, 3.0` | **`3.24%`** |
| `AudioRecord` thread | `0.00` × 5 | **`0.00%`** |

---

## 2. Code-Audit Root Causes (All 12 Checklist Items)

| # | Area | Finding in Phase 1B Code | Severity |
| --- | --- | --- | --- |
| 1 | Screen-level `StateFlow` collection | `MainActivity` collected monolithic `audioCaptureViewModel.uiState` at the root of the entire `AUDIO_DIAGNOSTICS` route. | **High** |
| 2 | Excessive recomposition scope | Every 40 ms (25 FPS), the whole `AudioDiagnosticsScreen` (`LazyColumn`, header, buttons, switch, badges, rows, privacy footer) recomposed. | **High** |
| 3 | Unnecessary layout recalculation | `UsageMeter` used `.fillMaxWidth(fractionUsed)` in the **measure/layout phase** (twice per frame at 25 FPS). | **High** |
| 4 | High-frequency state copying | `AudioCaptureViewModel` copied the full `AudioDiagnosticsUiState` 25 times/sec on the main thread. | **Medium** |
| 5 | Waveform array allocation | `snapshotWaveform()` allocated a new `ArrayList<Float>(64)` + **64 boxed `Float` objects** every 40 ms (~1,600 boxed Floats/sec). | **Medium** |
| 6 | Repeated numerical formatting | `String.format(Locale.US, ...)` ran on the main thread for RMS/peak, dBFS, peak hold, and duration 25 times/sec. | **Medium** |
| 7 | Canvas drawing allocations | `WaveformVisualizer` recreated `Brush.verticalGradient` every recomposition and submitted 64 `drawRoundRect` calls per frame with `.clip(...)`. | **High** |
| 8 | Repeated gradient creation | `AudioDiagnosticsScreen` root background and both `UsageMeter` bars allocated new `Brush` gradients every recomposition. | **Medium** |
| 9 | Unstable Compose parameters | `waveform: List<Float>` is unstable to the Compose compiler, blocking skipping. | **Medium** |
| 10 | Continuous animation loops | None found (no infinite animations). | Clean |
| 11 | Main-thread audio processing | None found (PCM reads and RMS math ran on `Dispatchers.IO`, worker CPU = `3.24%`). | Clean |
| 12 | Excessive UI update rate | Single unified 25 FPS stream updated static/slow values (duration, stats, buffer) identically to the waveform. | **High** |

*Note: Debug-build Compose runtime / ART overhead also amplifies main-thread cost; a non-debuggable `profileable` build type has been added for controlled `debug` vs `profileable` comparison.*

---

## 3. Changes Implemented

### A. Decoupled Multi-Rate State Architecture (`speech/audio/`)
Audio capture & processing remain **completely unchanged at 50 frames/sec** (`16 kHz`, `MONO`, `PCM 16-bit`, `20 ms` / `320` samples / `640` bytes, `5 s` / `80,000`-sample bounded circular buffer, active zeroing on clear).

| Stream | Rate | Interval | Type | Formatting / Stability |
| --- | --- | --- | --- | --- |
| Audio capture & ring buffer | **50 fps** | `20 ms` | Internal `ShortArray` | Zero-alloc loop, `Dispatchers.IO` |
| `waveformState` | **~15 FPS** | `66 ms` | `@Immutable WaveformState` | Unboxed `FloatArray(64)` snapshot, zero Float boxing |
| `levelMeterState` | **10 FPS** | `100 ms` | `@Immutable LevelMeterState` | `dbfsLabel` pre-formatted off main thread |
| `statsState` | **2 FPS** | `500 ms` | `@Immutable AudioStatsState` | All strings, `fps`, `droppedSamples`, `stopLatencyMs` pre-formatted off main thread |
| `durationSeconds` | **1 FPS** | `1000 ms` | `StateFlow<Long>` | Integer seconds only (`StateFlow` equality fused) |
| `controlState` | **On change** | Event | `@Immutable AudioControlState` | Permission, capture status, mic-off switch, session count |

Removed redundant `.distinctUntilChanged()` calls on `StateFlow` (Kotlin `2.2.10` compile error due to operator fusion). Preserved `lastFramesProcessed` / `lastDroppedSamples` across `stop()` so finished-session diagnostics remain accurate while immediately wiping all audio buffers, waveform, and level meter.

### B. Draw-Phase Compose Optimizations (`ui/`)
- **`WaveformVisualizer.kt`:** Reads `waveformProvider()` inside `drawWithCache` / `onDrawBehind` (**draw phase only — zero recomposition at 15 FPS**), caches all `Brush` gradients and geometry once per size change, removes `.clip(...)` layer pass, and draws vertical rounded bars via `drawLine(..., cap = StrokeCap.Round)` instead of 64 `drawRoundRect` shader submissions.
- **`MemoryUsageBar.kt`:** Replaced layout-phase `.fillMaxWidth(fractionUsed)` with draw-phase `DeferredLevelMeterBar` using `drawWithCache` (zero measure/layout invalidation on 10 FPS updates).
- **`AudioDiagnosticsScreen.kt`:** Root collects zero changing flows; background `Brush` is `remember`ed; every section (`AudioHeaderSection`, `ListeningBannerSection`, `DurationLeafText`, `WaveformLeaf`, `LevelMeterLeaf`, `AudioStatsLeaf`, `ActionButtonsSection`, `ControlsSection`, `StreamBufferSection`, `PrivacyFooterCard`) collects only its own `StateFlow`.
- **`DebugTelemetryModeCard` (`if (BuildConfig.DEBUG)` only):** Adds **A / B / C / D** buttons (`FULL`, `NO_WAVEFORM`, `NO_METRICS`, `FROZEN_ALL`) without altering real 50 fps audio capture.

### C. `profileable` Build Type
- Added `profileable` build type in `app/build.gradle.kts` (`isDebuggable = false`, signed with debug key for local testing, R8 off for readable traces) + `app/src/profileable/AndroidManifest.xml` (`<profileable android:shell="true" />`).

### D. Regression & Instrumentation Tests
- **`AudioCaptureViewModelTest.kt`:** Updated to use decoupled `controlState`/`displayMode`; added:
  - `telemetryThrottling_decouplesUiRatesWhileProcessingAll50FramesPerSecond` (confirms 50 frames processed while waveform ≈ 12–16/s, level ≈ 8–11/s, stats ≈ 1–3/s, duration = 1/s)
  - `shortReads_trackDroppedSamplesAndDebugDisplayModeDoesNotStopCapture` (confirms short-read `droppedSamples` tracking & continuous capture across A/B/C/D toggles)
- **`AudioDiagnosticsUiTest.kt`:** Compose instrumentation test verifying independent telemetry updates, debug isolation toggle `D` keeping the active listening banner & `Stop` button interactive.

---

## 4. Automated Verification Results & APK Sizes

| Check | Result | Details |
| --- | --- | --- |
| `.\gradlew.bat :app:assembleDebug` | **PASS** | `app-debug.apk`: **`30,126,584` bytes** (≈ `28.73 MiB`) |
| `.\gradlew.bat :app:assembleProfileable` | **PASS** | `app-profileable.apk`: **`23,006,964` bytes** (≈ `21.94 MiB`, non-debuggable) |
| `.\gradlew.bat :app:testDebugUnitTest` | **PASS** | **20/20 passed** (`AudioCaptureViewModelTest`: 7, `AudioProcessingTest`: 6, `DiagnosticsLogicTest`: 6, `ExampleUnitTest`: 1) |
| `.\gradlew.bat :app:lintDebug` | **PASS** | **0 errors**, **0 code/resource warnings** (7 intentional dependency version hints) |
| `.\gradlew.bat :app:assembleDebugAndroidTest` | **PASS** | `app-debug-androidTest.apk`: **`2,493,569` bytes** (≈ `2.38 MiB`) |
| Merged `debug` manifest audit | **PASS** | ONLY `RECORD_AUDIO` (app-declared) + `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature`); `allowBackup="false"`; zero `INTERNET` / contacts / call / SMS |

---

## 5. Before / After Performance Table & Pending Device Verification

**Status:** Re-measurement on the `vivo V2538` was **skipped because `adb devices` reported 0 authorized devices attached** at the end of this run. No post-optimization hardware numbers are fabricated or assumed.

| Metric | Target | Phase 1B Baseline (`debug`) | Phase 1B.1 (`debug`) | Phase 1B.1 (`profileable`) |
| --- | --- | --- | --- | --- |
| A — Dashboard idle CPU | `< 3%` | `0.00%` | `0.0%` steady-state (9/10 samples; one `33.3%` startup spike on sample 2, CPU time flat at `0:03.33` for 16 s) | Pending device |
| B — Audio Diagnostics idle CPU | `< 3%` | `0.00%` | Pending manual nav | Pending device |
| C — Active capture, A: Full live UI | `< 20%` | `99.05%` (med `99.0%`, peak `103%`) | Pending manual mic start | Pending device |
| C — Active capture, B: Waveform disabled | — | *(not measured)* | Pending manual mic start | Pending device |
| C — Active capture, C: Metrics frozen | — | *(not measured)* | Pending manual mic start | Pending device |
| C — Active capture, D: All telemetry frozen | `< 10%` | *(not measured)* | Pending manual mic start | Pending device |
| Main-thread CPU (active) | — | `68.36%` | Pending manual mic start | Pending device |
| `RenderThread` CPU (active) | — | `18.14%` | Pending manual mic start | Pending device |
| Coroutine worker CPU (active) | — | `3.24%` | Pending manual mic start | Pending device |
| `AudioRecord` thread CPU (active) | — | `0.00%` | Pending manual mic start | Pending device |
| Idle / Active `TOTAL PSS` | — | `101.7 MiB` (idle) | `103.6 MiB` (`106,073 kB` idle) | Pending device |
| Compose instrumentation tests | 3/3 | 2/2 (Phase 1B) | **3/3 PASS (`4.764 s`)** | N/A |

---

## 6. Pending Physical Device Measurement Procedure (When `V2538` Reconnects)

1. **Install & run all Compose instrumentation tests:**
   ```powershell
   adb install -r C:\Nova\app\build\outputs\apk\debug\app-debug.apk
   adb install -r C:\Nova\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
   adb shell am instrument -w com.nova.assistant.test/androidx.test.runner.AndroidJUnitRunner
   ```
2. **Debug A/B/C/D isolation (30 s each after 5 s warm-up, tap Start manually):**
   - Switch between **A**, **B**, **C**, and **D** in the `DEBUG ONLY` card inside Audio Diagnostics.
   - Sample CPU & thread breakdown every 2 s (`15` samples = `30 s`):
     ```powershell
     adb shell top -H -n 1 -b -p $(adb shell pidof com.nova.assistant)
     adb shell dumpsys meminfo com.nova.assistant | Select-String 'TOTAL PSS:|TOTAL RSS:|SWAP PSS:'
     ```
3. **Compare against `profileable` build (removes debug ART & Compose slot-table overhead):**
   ```powershell
   adb install -r C:\Nova\app\build\outputs\apk\profileable\app-profileable.apk
   ```
   *(Use Android Studio Profiler / Perfetto / `simpleperf` or `top -H` for 30 s active capture.)*
4. Update Section 5 of this report with actual measured numbers before declaring the `< 20%` / `< 10%` targets met or missed.

---

## 7. Known Limitations

- Post-optimization physical device measurements (Experiments A, B, C/A–D, `debug` vs `profileable`, allocation rate, recomposition count, and real-world stop latency) could not run because no device was attached during verification.
- On `AudioDiagnosticsUiTest`, `createComposeRule` emits a minor deprecation hint pointing to `v2.createComposeRule`.
- No TTS, Whisper, wake-word, LLM, calling, SMS, or background recording is implemented (by design).
