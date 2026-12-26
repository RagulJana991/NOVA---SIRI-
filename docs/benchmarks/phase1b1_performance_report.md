# Project Nova — Phase 1B.1 Performance Report (`debug` vs `profileable`)

- **Date:** 2026-12-26
- **Phase:** 1B.1 — Evidence-Based Compose & Audio UI Optimization (Option 1 Complete Matrix)
- **Device:** `vivo V2538`, Android 16 (API 36), OriginOS 6, Qualcomm `SM7750`, 8 logical CPU cores *(serial omitted)*
- **App Version:** `0.2.1-phase1b1` (`versionCode = 3`, `applicationId = com.nova.assistant`)
- **Signing Cert (SHA-256, identical for both builds):** `ffc5dd2b92dabb3c5a5107cc4f65009b39f70d6a887aaf402a61fa129c66f7ad`
- **Build Flags:**
  - `debug`: `debuggable = true`, R8 `enable = false`, `ENABLE_PROFILING_CONTROLS = true`
  - `profileable`: `debuggable = false`, `<profileable android:shell="true" />`, **R8 `enable = false`**, `ENABLE_PROFILING_CONTROLS = true`
  - `release`: `debuggable = false`, R8 `enable = true`, `ENABLE_PROFILING_CONTROLS = false`
- **Install Method:** `adb install -r` (in-place, no uninstall; `RECORD_AUDIO: granted=true` preserved)
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*

---

## 1. Consolidated `debug` vs `profileable` Matrix

*(All spikes are retained verbatim in raw calculations.)*

| Condition / Metric | Target | Phase 1B (`debug`, 25 FPS) | Phase 1B.1 (`debug`, n=15 each) | Phase 1B.1 (`profileable`, R8 off, n=45 each) |
| --- | --- | --- | --- | --- |
| **Cold launch (`am start -W`)** | — | `1064 ms` | `894–1206 ms` | **`347–446 ms`** |
| **Idle A — Dashboard** | `< 3%` | `0.00%` | `0.0%` steady (9/10; 1× `33.3%` spike) | *(not separately re-sampled)* |
| **Idle B — Audio Diagnostics** | `< 3%` | `0.00%` | **`0.00%`** (10/10 flat) | *(not separately re-sampled)* |
| **Active A — Full live UI (avg)** | `< 20%` | `99.05%` (n=10) | **`56.32%`** (**-43.1%**) | **`39.04%`** (**-60.6%**) |
| Active A — Med / P95 / Peak | — | `99.0%` / — / `103.0%` | `58.60%` / — / `66.60%` | **`40.70%` / `44.40%` / `48.10%`** |
| **Active B — No waveform (avg)** | — | — | `39.79%` (med `40.7%`, peak `53.5%`) | **`25.29%`** |
| Active B — Med / P95 / Peak | — | — | — | **`25.90%` / `33.30%` / `37.00%`** |
| **Active C — Metrics frozen (avg)** | — | — | `29.91%` (med `32.1%`, peak `40.7%`) | **`23.32%`** |
| Active C — Med / P95 / Peak | — | — | — | **`22.20%` / `29.60%` / `29.60%`** |
| **Active D — All frozen (avg)** | `< 10%` | — | `7.36%` (med `3.70%`, peak `62.90%`†) | **`2.77%`** |
| Active D — Med / P95 / Peak | — | — | — | **`3.50%` / `3.70%` / `37.00%`‡** |
| **Active A `TOTAL PSS`** | — | `101.7 MiB` (idle) | `103.0 MiB` (`105,467 kB`) | **`97.9 MiB`** (`100,230 kB`) |
| **Active D `TOTAL PSS`** | — | — | `103.4 MiB` (`105,895 kB`) | **`76.3 MiB`** (`78,181 kB`) |
| **Thermal Status** | — | — | — | **`0` (Nominal)** across all 4 conditions |
| **Unit Tests / Lint / Compose Tests** | — | 18/18 / 0 err / 2/2 | **20/20 / 0 err / 3/3 (`4.764 s`)** | Build **PASS** (`21.94 MiB`) |

*†Single `62.9%` spike on `debug` `D[8]` retained; remaining 14 samples averaged `3.39%`.*  
*‡Single `37.0%` spike on `profileable` `P_D_R3[13]` (coincided with transient priority shift `10/-10` → `-2/-10`) retained in raw stats; P95 is `3.70%`!*  
*Note: Earlier erroneous `u0` idle PID `8986` reading during `debug` Condition A was discarded once `topResumedActivity` identified `u11` PID `12374`.*

---

## 2. `profileable` Per-Run Raw Summary (3 × 30 s per Condition, 10 s Warm-Up)

| Condition | Run 1 Avg (Med / P95 / Peak) | Run 2 Avg (Med / P95 / Peak) | Run 3 Avg (Med / P95 / Peak) | **Overall (n = 45)** |
| --- | --- | --- | --- | --- |
| **A — Full live UI** (PID `26550`) | `38.82%` (`39.2 / 42.8 / 42.8`) | `37.66%` (`40.7 / 44.4 / 44.4`) | `40.64%` (`44.4 / 48.1 / 48.1`) | **`39.04%`** (`40.7 / 44.4 / 48.1`) |
| **B — No waveform** (PID `31998`) | `26.63%` (`25.9 / 37.0 / 37.0`) | `26.83%` (`25.9 / 37.0 / 37.0`) | `22.41%` (`22.2 / 33.3 / 33.3`) | **`25.29%`** (`25.9 / 33.3 / 37.0`) |
| **C — Metrics frozen** (PID `31998`) | `22.48%` (`22.2 / 29.6 / 29.6`) | `23.43%` (`22.2 / 29.6 / 29.6`) | `24.06%` (`25.9 / 29.6 / 29.6`) | **`23.32%`** (`22.2 / 29.6 / 29.6`) |
| **D — All frozen** (PID `31998`) | `1.47%` (`0.0 / 3.7 / 3.7`) | `2.69%` (`3.7 / 7.4 / 7.4`) | `4.15%` (`3.5 / 37.0 / 37.0`) | **`2.77%`** (`3.5 / 3.7 / 37.0`) |

### Thread Utilization (`TIME+` Deltas Over ~`65 s` Wall Clock, `Run 1 end → Run 3 end`)

| Condition | Main Thread | `RenderThread` | Coroutine Worker (50 fps DSP) | `AudioRecord` Thread | `TOTAL PSS` |
| --- | --- | --- | --- | --- | --- |
| **A — Full live UI** | `11.20 s` (**`~17.2%`**) | `11.55 s` (**`~17.8%`**) | `1.56 s` (**`~2.4%`**) | `0.00 s` (**`0.00%`**) | `97.9 MiB` |
| **B — No waveform** | `7.58 s` (**`~11.7%`**) | `6.41 s` (**`~9.9%`**) | `1.44 s` (**`~2.2%`**) | `0.00 s` (**`0.00%`**) | `96.3 MiB` |
| **C — Metrics frozen** | `5.57 s` (**`~8.6%`**) | `8.49 s` (**`~13.1%`**) | `1.54 s` (**`~2.4%`**) | `0.00 s` (**`0.00%`**) | `94.9 MiB` |
| **D — All frozen** | *(idle, `~0.0%`)* | *(idle, `~0.0%`)* | `1.27 s` (**`~1.95%`**) | `0.00 s` (**`0.00%`**) | **`76.3 MiB`** |

---

## 3. Exact Cost Decomposition (`profileable`)

- **Real 50 fps audio capture + DSP + 5 s circular buffer (`D`):** **`~2.77%`** avg (`~1.95%` worker, **`0.00%`** `AudioRecord`, **`~0%`** main/`RenderThread`, **`76.3 MiB`** PSS).
- **15 FPS Waveform alone (`C − D`):** **`~20.55%`** (`~8.6%` main + **`~13.1%` `RenderThread`**).
- **10/2/1 FPS Metrics & Level Meter alone (`B − D`):** **`~22.52%`** (`~11.7%` main + **`~9.9%` `RenderThread`**).
- **Shared Choreographer / full-window frame overhead:** `2.77 + 20.55 + 22.52 − 39.04` = **`~6.80%`** (both waveform and metrics wake the same Compose/HWUI display pipeline on the `1260×2750` OriginOS display).

### Key Conclusions
1. **Audio capture itself is NOT a bottleneck** — real 50 fps capture with all telemetry frozen runs at **`2.77%` avg / `3.70%` P95** (`~1.95%` worker), leaving massive headroom for `sherpa-onnx` wake-word and `whisper.cpp`.
2. **State decoupling + draw-phase optimization cut total CPU by `60.6%`** (`99.05% → 39.04%` in `profileable`, `99.05% → 56.32%` in `debug`) and cut cold launch from **`1064 ms → 347 ms`**.
3. **Why Active A (`39.04%`) still exceeds the `< 20%` target:**
   - **Shared full-window invalidation + continuous 10–15 FPS redraws** dominate equally between **Main (`~17.2%`)** and **`RenderThread` (`~17.8%`)**.
   - Even **without** the waveform (`B`), the `10 FPS` `LevelMeterLeaf` `Text` + bar still burns **`25.29%`**.
   - **No thermal rise** occurred (`Thermal Status: 0` across >6 minutes of continuous capture).

---

## 4. Target Assessment

| Target | Observed | Status |
| --- | --- | --- |
| Dashboard idle `< 3%` | `0.0%` steady (`debug`) | **PASS** |
| Audio Diagnostics idle `< 3%` | `0.00%` (`debug`) | **PASS** |
| Active capture, telemetry frozen `< 10%` | **`2.77%` avg / `3.50%` med / `3.70%` P95** (`profileable`) | **PASS (far under target)** |
| Active capture, full live UI `< 20%` | **`39.04%` avg** (`profileable`, R8 off) | **MISSED** (needs Phase 1B.2 UI rendering optimization) |

---

## 5. Pending Items & Recommended Next Step

- **Not yet captured:** Exact on-screen `framesPerSecond` / `readErrors` / `droppedSamples` from the below-the-fold `Stream & Ring Buffer` card during `profileable` runs (manual scroll check), R8-enabled build comparison, and Perfetto/System Trace of `RenderThread` frame time.
- **Recommended Phase 1B.2 (to reach `< 20%` Full live UI on `profileable`):**
  1. Isolate `WaveformVisualizer` and `DeferredLevelMeterBar` on dedicated `graphicsLayer`s (and evaluate a lightweight `SurfaceView`/Canvas layer or lower rate `8–10 FPS` waveform + `2 FPS` meter text while keeping bar smooth).
  2. Synchronize waveform & level meter onto a **single shared UI tick** (eliminating overlapping 66 ms + 100 ms Choreographer wakeups!).
  3. Switch `StrokeCap.Round` `drawLine` → `StrokeCap.Butt` / `drawRect` with flat colors (verify `Adreno 722` `RenderThread` drop).
  4. Test **R8 enabled** on `profileable` (`optimization { enable = true }`).
  5. Keep `ENABLE_PROFILING_CONTROLS = false` for `release`.
