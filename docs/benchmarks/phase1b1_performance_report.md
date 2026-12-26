# Project Nova — Phase 1B.1 Performance Report (`debug` vs `profileable`)

- **Date:** 2026-12-26
- **Phase:** 1B.1 — Evidence-Based Compose & Audio UI Optimization
- **Device:** `vivo V2538`, Android 16 (API 36), OriginOS 6, Qualcomm `SM7750`, 8 logical CPU cores *(serial omitted)*
- **App Version:** `0.2.1-phase1b1` (`versionCode = 3`, `applicationId = com.nova.assistant`)
- **Signing Cert (SHA-256, identical for both builds):** `ffc5dd2b92dabb3c5a5107cc4f65009b39f70d6a887aaf402a61fa129c66f7ad`
- **Build Flags:**
  - `debug`: `debuggable = true`, R8 `enable = false`, `DebugTelemetryModeCard` (**A/B/C/D**) visible
  - `profileable`: `debuggable = false`, `<profileable android:shell="true" />`, **R8 `enable = false`**, `DebugTelemetryModeCard` hidden (`BuildConfig.DEBUG == false`)
- **Install Method:** `adb install -r` (in-place, no uninstall; `RECORD_AUDIO: granted=true` preserved)
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*

---

## 1. Consolidated Results (`debug` vs `profileable`)

*(All spikes are retained in raw calculations.)*

| Condition / Metric | Target | Phase 1B (`debug`, 25 FPS) | Phase 1B.1 (`debug`) | Phase 1B.1 (`profileable`, R8 off) |
| --- | --- | --- | --- | --- |
| **Cold launch (`am start -W`)** | — | `1064 ms` | `894–1206 ms` | **`446 ms`** |
| **A — Dashboard idle CPU** | `< 3%` | `0.00%` (10 s) | `0.0%` steady (9/10; 1× `33.3%` spike on #2) | Pending nav |
| **B — Audio Diagnostics idle CPU** | `< 3%` | `0.00%` (10 s) | **`0.00%`** (10/10 flat `0:04.84`) | Pending nav |
| **Active A — Full live UI (avg)** | `< 20%` | `99.05%` (n=10) | **`56.32%`** (n=15, **-43.1%**) | **`39.04%`** (n=45, **-60.6%**) |
| Active A — Median / P95 / Peak | — | `99.0%` / — / `103.0%` | `58.60%` / — / `66.60%` | **`40.70%` / `44.40%` / `48.10%`** |
| **Active B — No waveform (avg)** | — | — | **`39.79%`** (n=15, med `40.7%`, peak `53.5%`) | Pending flag* |
| **Active C — Metrics frozen (avg)** | — | — | **`29.91%`** (n=15, med `32.1%`, peak `40.7%`) | Pending flag* |
| **Active D — All frozen (avg)** | `< 10%` | — | **`7.36%`** (n=15, med **`3.70%`**, peak `62.90%`†) | Pending flag* |
| **Main thread (Active A)** | — | `68.36%` | `38.88%` (`top -H` avg) | **`~17.2%`** (`TIME+` delta over 65 s) |
| **`RenderThread` (Active A)** | — | `18.14%` | `15.40%` (`top -H` avg) | **`~17.8%`** (`TIME+` delta over 65 s) |
| **Coroutine worker (Active A)** | — | `3.24%` | `5.14%` (`top -H` avg) | **`~2.4%`** (`TIME+` delta over 65 s) |
| **`AudioRecord` thread (Active A)** | — | `0.00%` | **`0.00%`** | **`0.00%`** |
| **Active A `TOTAL PSS` / `RSS`** | — | `101.7 MiB` (idle) | `103.0 MiB` (`105,467 kB`) / `226.7 MiB` | **`97.9 MiB`** (`100,230 kB`) / `230.4 MiB` |
| **Thermal Status** | — | — | — | **`0` (Nominal)** start & end |
| **Compose Instrumentation Tests** | 3/3 | 2/2 | **3/3 PASS (`4.764 s`)** | N/A |
| **Unit Tests / Lint** | 20/20 / 0 err | 18/18 / 0 err | **20/20 PASS / 0 errors** | Build **PASS** (`21.94 MiB`) |

*\*B/C/D buttons are gated on `BuildConfig.DEBUG` (`false` in `profileable`), so B/C/D cannot be toggled on the currently installed `app-profileable.apk` without adding a dedicated `BuildConfig.ENABLE_PROFILING_CONTROLS` flag.*  
*†One transient `62.9%` spike on sample `D[8]` retained in raw stats; the other 14 samples of Mode D averaged **`3.39%`**. (Note: earlier erroneous `u0` idle PID `8986` sample was discarded once `topResumedActivity` identified `u11` PID `12374`.)*

---

## 2. `profileable` Condition A — Per-Run Raw Summary (3 × 30 s, PID `26550`)

After **10 s warm-up** (`-35.0 dBFS` → `-26.3 dBFS`, `LIVE MIC`, `Thermal Status: 0`):

| Run | n | Avg CPU | Median | P95 | Peak |
| --- | --- | --- | --- | --- | --- |
| Run 1 | 15 | `38.82%` | `39.20%` | `42.80%` | `42.80%` |
| Run 2 | 15 | `37.66%` | `40.70%` | `44.40%` | `44.40%` |
| Run 3 | 15 | `40.64%` | `44.40%` | `48.10%` | `48.10%` |
| **Overall** | **45** | **`39.04%`** | **`40.70%`** | **`44.40%`** | **`48.10%`** |

### Cumulative `TIME+` Delta (`Run 1 end` → `Run 3 end`, ~`65 s` wall clock)
- Main thread (`26550`): `13.10 s → 24.30 s` = `11.20 s` (**`~17.2%`**)
- `RenderThread` (`26591`): `12.87 s → 24.42 s` = `11.55 s` (**`~17.8%`**)
- Coroutine worker (`27313`): `1.77 s → 3.33 s` = `1.56 s` (**`~2.4%`**)
- `AudioRecord` (`27316`): `0.00 s → 0.00 s` (**`0.00%`**)

*Zero unexpected spikes occurred across all 45 `profileable` samples (`22.2%` to `48.1%`).*

---

## 3. Root-Cause Findings (Confirmed by Data)

1. **Phase 1B.1 state decoupling worked decisively:**
   - Total CPU fell **`99.05% → 56.32%`** in `debug` (**-43.1%**) and **`→ 39.04%`** in `profileable` (**-60.6%**).
   - Main thread fell **`68.36% → 38.88%`** (`debug`) and **`→ ~17.2%`** (`profileable`, **-74.8%**).
   - Real 50 fps audio capture + DSP + ring buffer costs only **`~2.4–4.3%`** CPU (`AudioRecord` = `0.00%`).
2. **Debug Compose/ART runtime penalty accounted for `~17.3%` total CPU** (`56.32% − 39.04%`), mostly on the main thread (`38.88% → ~17.2%`) and cold launch (`894–1206 ms → 446 ms`).
3. **Why `< 20%` target is NOT yet met for Condition A (`39.04%` vs `< 20%`):**
   - Now **`RenderThread` (`~17.8%`) equals the main thread (`~17.2%`)**!
   - Even with `WaveformVisualizer` in `drawWithCache`, the **whole Compose screen window** is re-composited/repainted at **15 FPS** (including full-screen gradient background, `LazyColumn`, borders, text AA, and `64` rounded `drawLine` strokes on a `1260×2750` display).
   - Meanwhile, **Mode D (`All telemetry frozen`)** already clears **`< 10%`** even in `debug` (median **`3.70%`**, avg `7.36%` with 1× spike).

---

## 4. Target Assessment

| Target | Observed | Status |
| --- | --- | --- |
| Dashboard idle `< 3%` | `0.0%` steady (`debug`) | **PASS** (pending `profileable` spot-check) |
| Audio Diagnostics idle `< 3%` | `0.00%` (`debug`) | **PASS** (pending `profileable` spot-check) |
| Active capture, telemetry frozen `< 10%` | `3.70%` median / `7.36%` avg (`debug` Mode D) | **PASS** (median well under `10%`) |
| Active capture, full live UI `< 20%` | `39.04%` avg (`profileable`, R8 off) | **MISSED** (needs Phase 1B.2 `RenderThread` & partial-invalidation work + R8 check) |

---

## 5. Pending Items & Next Options (No Further Optimizations Applied Yet)

1. **Missing `profileable` data for B/C/D, fps/read-errors/dropped-samples (lower card below fold):**
   - Add a tiny `BuildConfig.ENABLE_PROFILING_CONTROLS` flag (`true` on `debug`/`profileable`, `false` on `release`) if you want to measure **B / C / D** cleanly on `profileable` before optimizing further.
2. **R8 comparison:** Current `profileable` build has `optimization { enable = false }`; testing `release`/R8 impact separately will isolate ART/bytecode optimization.
3. **Phase 1B.2 optimization candidates (only after approval):**
   - Wrap `WaveformVisualizer` and `DeferredLevelMeterBar` in `graphicsLayer` (hardware layer isolation so redraws don't invalidate the parent `Surface`/gradient/card!).
   - Move `LevelMeterLeaf` `Text` update from `10 FPS` down to **`2–4 FPS`** (keep bar smooth at `10 FPS` in draw phase!).
   - Test `StrokeCap.Butt` or single cached `Path` vs 64 `StrokeCap.Round` `drawLine` calls on `Adreno 722`.
   - Profile with Perfetto / Android Studio System Trace to verify exact `RenderThread` GPU/HWUI hotspots (and check whether OriginOS 6 runs `120 Hz` refresh boosting during continuous `15 FPS` redraws!).
