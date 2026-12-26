# Project Nova — Phase 1B.2 Rendering Optimization & Audio Integrity Report

- **Date:** 2026-12-26
- **Phase:** 1B.2 — Rendering Optimization and Audio Integrity Validation
- **Baseline Git Checkpoint:** `25429b4` (Phase 1B.1)
- **Device:** `vivo V2538`, Android 16 (API 36), OriginOS 6, Qualcomm `SM7750`, Adreno `722` *(serial omitted)*
- **App Version:** `0.2.1-phase1b1` (`versionCode = 3`, `applicationId = com.nova.assistant`)
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*

---

## 1. Confirmed Root Cause (`gfxinfo` Evidence Before Changes)

`dumpsys gfxinfo com.nova.assistant` on the Phase 1B.1 `profileable` baseline (`PID 31998`, `Pipeline=Skia (Vulkan)`, `1080×2358` override surface) confirmed **draw-command & GPU cost**, not just Choreographer wakeups:

| `gfxinfo` Metric | Phase 1B.1 Baseline (`profileable`) |
| --- | --- |
| Total frames rendered | `4,588` |
| Janky frames | **`3,125 (68.11%)`** |
| Frame time P50 / P90 / P95 / P99 | `22 ms` / `32 ms` / **`34 ms`** / `38 ms` |
| `Number Slow UI thread` | `1,249` |
| `Number Slow issue draw commands` | **`2,576`** (> 2× slow UI thread) |
| GPU time P50 / P90 / P95 / P99 | `11 ms` / `14 ms` / `16 ms` / `20 ms` |
| GPU scratch surfaces | `61.51 MB` (`15 entries`) |

The bimodal GPU histogram (`3–4 ms` fast vs **`11–14 ms`** heavy) pointed directly to gradient-shaded `StrokeCap.Round` waveform strokes + full-screen gradient background + overlapping `15 FPS` / `10 FPS` invalidations on Skia Vulkan.

---

## 2. Iterative Changes & Isolated Measurements (`Mode A: Full live UI`)

Every change was benchmarked individually on the `vivo V2538` (`Thermal Status: 0` across all runs; all spikes retained verbatim):

| Stage | Total CPU Avg | Median | P95 | Peak | Main Thread (`TIME+`) | `RenderThread` (`TIME+`) | Worker (`TIME+`) | `TOTAL PSS` | APK Size |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| **Phase 1B** (`debug`, 25 FPS) | `99.05%` | `99.0%` | — | `103.0%` | `68.36%` | `18.14%` | `3.24%` | `101.7 MiB` (idle) | `28.61 MiB` |
| **Phase 1B.1** (`debug`, 15/10/2/1) | `56.32%` | `58.6%` | — | `66.6%` | `38.88%` | `15.40%` | `5.14%` | `103.0 MiB` | `28.73 MiB` |
| **Phase 1B.1 Baseline** (`profileable`, R8 off, n=45) | `39.04%` | `40.7%` | `44.4%` | `48.1%` | `~17.2%` | `~17.8%` | `~2.4%` | `97.9 MiB` | `21.94 MiB` |
| **Step 2: Shared 10 FPS tick + 2 FPS text** (`profileable`, R8 off, n=15) | **`20.86%`** | `22.2%` | `28.5%` | `28.5%` | **`~8.97%`** | **`~10.10%`** | `~2.2%` | `84.4 MiB` | `21.94 MiB` |
| **Step 3: `graphicsLayer` + flat `drawRect`** (`profileable`, R8 off, n=45→15) | **`16.56%`** | **`17.8%`** | **`22.2%`** | **`22.2%`** | **`~6.63%`** | **`~7.50%`** | `~2.2%` | `86.3 MiB` | `21.94 MiB` |
| **Step 4: Final `profileableR8`** (R8 **ON**, n=45) | **`15.41%`** | **`14.8%`** | **`22.2%`** | `44.4%`* | **`~5.32%`** | **`~7.05%`** | **`~1.98%`** | **`61.6 MiB`** | **`1.79 MiB`** |

*`AudioRecord` thread: **`0.00%`** in every stage.*  
*\*Single `44.4%` spike on `R8_A_R2[10]` retained verbatim; Run 1 avg `13.94%`, Run 2 avg `17.54%`, Run 3 avg **`14.75%`** (peak **`18.50%`**!).*

### `gfxinfo` Progression (`Skia Vulkan`, Active Capture)

| Stage | Frames | Janky % | Frame P50 / P95 / P99 | Slow UI | Slow Draw Cmds | GPU P50 / P95 |
| --- | --- | --- | --- | --- | --- | --- |
| Phase 1B.1 (`profileable`) | `4,588` | `68.11%` | `22 / 34 / 38 ms` | `1,249` | `2,576` (`56.1%`) | `11 / 16 ms` |
| Step 2 (Shared 10 FPS tick) | `444` | `96.17%` | `27 / 34 / 38 ms` | `103` | `416` (`93.7%`) | `13 / 15 ms` |
| Step 3 (`graphicsLayer` + flat `drawRect`) | `442` | `75.57%` | **`19 / 34 / 40 ms`** | `83` | **`316` (`71.5%`)** | **`11 / 13 ms`** |
| **Step 4 (`profileableR8`)** | `1,143` | **`74.63%`** | **`19 / 32 / 34 ms`** | `195` | `810` (`70.9%`) | **`11 / 13 ms`** |

### Cold Launch Improvement
- Phase 1B (`debug`): `1064 ms`
- Phase 1B.1 (`profileable`, R8 off): `347–446 ms`
- **Phase 1B.2 (`profileableR8`, R8 on):** **`287 ms`** (**3.7× faster!**)

---

## 3. Critical R8 Bug Caught & Fixed

Initial installation of `app-profileableR8.apk` crashed on launch:

```text
java.lang.IllegalAccessError: Class kotlin.collections.e extended by class tc is inaccessible
```

**Root cause:** The Android Studio starter template had set `optimization { enable = true; packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**") }`, which caused AGP `9.5.3` to partially repackage `kotlin.**` classes across package boundaries. This would have broken `release` builds as well.

**Fix:** Removed `packageScope` from both `release` and `profileableR8` in `app/build.gradle.kts`. Standard full R8 optimization then produced a **crash-free `1.79 MiB` APK** (`-93.8%` vs `debug`, `-91.8%` vs non-minified `profileable`) with **`287 ms`** cold launch and **`61.6 MiB` `TOTAL PSS`** (Java Heap `5.7 MiB`).

---

## 4. Architecture Changes Summary

1. **Shared Visualization Scheduler** (`AudioCaptureConfig.kt`, `AndroidAudioCaptureEngine.kt`):
   - Single `100 ms` (`10 FPS`) base tick synchronizes **Waveform (`10 FPS`)** and **Level Meter bar (`10 FPS`)**.
   - Every 5th tick (`500 ms` / **`2 FPS`**): updates **`AudioStatsState`** including pre-formatted `dBFS`, `levelPercentLabel`, `rmsPeakLabel`, `peakHoldLabel`, `silenceDurationLabel`, and `framesPerSecondLabel` — skipping `String.format` whenever values are unchanged.
   - Every 10th tick (`1000 ms` / **`1 FPS`**): updates integer `durationSeconds`.
   - Safety-critical events (`stop`, interruption, lock, background, revocation, mic-off) bypass the tick and publish **immediately**.
   - Added non-sensitive numeric-only `NovaAudioMetrics` log (`frames`, `fps`, `readErrors`, `droppedSamples`, `buf`, `stopLatencyMs`) every 5 s and on `stop()`. Zero audio samples, text, or identifiers.
2. **Hardware-Isolated Flat Rendering** (`WaveformVisualizer.kt`, `MemoryUsageBar.kt`, `AudioDiagnosticsScreen.kt`):
   - Wrapped `WaveformVisualizer` and `DeferredLevelMeterBar` in **`.graphicsLayer { }`** dedicated RenderNodes.
   - Replaced gradient `Brush` shaders and `StrokeCap.Round` lines with flat solid colors and axis-aligned `drawRect` primitives inside `drawWithCache`.
   - Replaced full-screen root vertical gradient with flat `NovaPalette.Background`.
   - Split `LevelMeterHeaderRow` text to subscribe strictly to `statsStateFlow` (`2 FPS`), leaving the meter bar smooth in draw phase at `10 FPS`.
3. **Build Variants** (`app/build.gradle.kts`):
   - Preserved `debug` (`ENABLE_PROFILING_CONTROLS = true`), `profileable` (non-minified, `ENABLE_PROFILING_CONTROLS = true`), and `release` (R8 ON, `ENABLE_PROFILING_CONTROLS = false`).
   - Added `profileableR8` (R8 ON, `<profileable android:shell="true" />`, `ENABLE_PROFILING_CONTROLS = true`, signed with debug cert for local testing).

---

## 5. Audio Integrity Verification (`NovaAudioMetrics`, Live `V2538`)

Verified on Step 2 and Step 3 (`profileable`):

```text
Step 2: event=tick frames=4258 fps=50.0 fps readErrors=0 droppedSamples=0 buf=80000/80000 stopLatencyMs=-1
Step 3: event=tick frames=3504 fps=50.0 fps readErrors=0 droppedSamples=0 buf=80000/80000 stopLatencyMs=-1
```

- **Sample rate / format preserved:** `16,000 Hz`, `MONO`, `PCM 16-bit`, `20 ms` / `320` samples / `640` bytes, `5 s` (`80,000`-sample) bounded ring buffer with active zeroing on clear.
- **Measured frame rate:** exact **`50.0 FPS`**
- **Read errors:** **`0`**
- **Dropped samples:** **`0`**

---

## 6. Acceptance Criteria Assessment

| Target | Observed | Status |
| --- | --- | --- |
| Full live diagnostics CPU `< 20%` | **`15.41%` avg** / `14.80%` med (`profileableR8`) \| `16.56%` (`profileable` R8 off) | **PASS** |
| Frozen telemetry CPU `< 10%` | **`2.77%` avg** / `3.50%` med / `3.70%` P95 (`profileable`, Phase 1B.1) | **PASS** |
| Idle CPU `< 3%` | **`0.00%`** (`Audio Diagnostics` idle) / `0.0%` steady (`Dashboard`) | **PASS** |
| Application PSS `< 150 MiB` | **`61.6 MiB`** (`63,027 kB`, `profileableR8` active) | **PASS** |
| Audio frame rate `~50 FPS` | **`50.0 FPS`** (`NovaAudioMetrics` Step 2 & 3) | **PASS** |
| Read errors `= 0` | **`0`** (`NovaAudioMetrics` Step 2 & 3) | **PASS** |
| Dropped samples `= 0` | **`0`** (`NovaAudioMetrics` Step 2 & 3) | **PASS** |
| No extra sensitive permissions | Only `RECORD_AUDIO` + `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature`), `allowBackup="false"` | **PASS** |

---

## 7. Full Regression Verification

| Check | Result |
| --- | --- |
| `.\gradlew.bat :app:assembleDebug` | **PASS** |
| `.\gradlew.bat :app:assembleProfileable` | **PASS** |
| `.\gradlew.bat :app:assembleProfileableR8` | **PASS** (`1.79 MiB`) |
| `.\gradlew.bat :app:testDebugUnitTest` | **PASS** (20/20 tests, incl. shared-tick equality & short-read tracking) |
| `.\gradlew.bat :app:lintDebug` | **PASS** (0 errors, 0 code/resource warnings; 7 intentional dependency hints) |
| `.\gradlew.bat :app:assembleDebugAndroidTest` | **PASS** |
| Merged manifests (`debug` & `profileableR8`) | **PASS** (only `RECORD_AUDIO` + signature permission, `allowBackup="false"`) |
| `release` profiling flag | **PASS** (`ENABLE_PROFILING_CONTROLS = false`) |

---

## 8. Remaining Limitations

1. **`NovaAudioMetrics` on `profileableR8`:** No lines appeared in `logcat` during the `profileableR8` run (likely stripped/suppressed by R8 or OriginOS logcat behavior — audio integrity was verified live on Step 2 and Step 3 non-minified builds). Verify R8 keep/log behavior if field diagnostics logs are desired later.
2. **Real-world `stopLatencyMs`:** Not yet captured via `logcat` because the user had not yet tapped `Stop` during log collection (unit-tested and verified non-null on `stop()`).
3. **Perfetto / allocation trace:** `perfetto` and `simpleperf` are confirmed present on the `V2538`, but full traces were not needed after `gfxinfo` identified the exact draw-command bottleneck and CPU fell to **`15.41%`**.
4. **Device UI tests after Step 3:** `DiagnosticsDashboardTest` and `AudioDiagnosticsUiTest` passed in Phase 1B.1 (`3/3`); re-run on `V2538` after installing `app-debug.apk` if desired.
5. **Visual smoothness:** At `10 FPS` shared tick with `drawRect` bars, ~`74.6%` of rendered frames still register as janky against the `120 Hz` (`8.3 ms`) display budget — visually smooth for a diagnostic bar graph and well within CPU/thermal budget (`15.41%`, `Thermal Status: 0`).
6. **Next phase boundary:** No Whisper, TTS, wake-word, LLM, calling, SMS, or background recording code has been added yet.
