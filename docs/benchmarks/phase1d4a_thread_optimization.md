# Project Nova — Phase 1D.4A Engineering Report
## Whisper Inference Profiling and CPU Thread Optimization

- **Date:** 2026-12-26
- **Workspace:** `C:\Nova`
- **Baseline Git checkpoint:** `41611f1` (Phase 1D.3)
- **App version:** `0.7.0-phase1d4a` (`versionCode = 8`, `com.nova.assistant`, `profileableR8`)
- **Test device:** `vivo V2538` (Android 16 / API 36, OriginOS 6, Qualcomm `SM7750`, Adreno `722`, `arm64-v8a`, 8 logical CPU cores, `7.14 GiB` kernel-visible RAM, `4096`-byte kernel page size) — device serial intentionally omitted.
- **Model & backend (held strictly constant):**
  - `whisper.cpp v1.9.6` (`96ec4d9823e9d0211944172da35f9f29134af990`)
  - Whisper Base Multilingual (`ggml-base.bin`, `147,951,465 B`, SHA-256 `60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe`)
  - Portable `arm64-v8a` CPU backend (`GGML_NATIVE=OFF`, `GGML_OPENMP=OFF`)
  - Greedy decoding, `translate = false`, `no_context = true`, `no_timestamps = true`, `suppress_blank = true`, `suppress_nst = true`
- **Scope boundary:** Controlled native stage profiling and CPU thread-count experiment only. No model weight changes, quantization changes, ARM compiler flag changes, audio-context changes, GPU offload, auto-correction, wake-word detection, Qwen3, or command execution.

---

## 1. Upstream `whisper.cpp` Stage Profiling & Padding Findings

Direct inspection of `third_party/whisper.cpp/src/whisper.cpp` (`v1.9.6`):

1. **Fixed 30-second padding in `log_mel_spectrogram()` (lines 3253–3260):**
   - `stage_1_pad = WHISPER_SAMPLE_RATE * 30` (**`480,000` zeros**) is unconditionally appended to every input utterance, plus `stage_2_pad = frame_size / 2` (`200` samples) on each side.
   - As a result, a `~4–5.5 s` voice command computes STFT/mel over `~34–35.5 s` and runs the Whisper encoder over the full `1500` audio-context frames (`30 s`), explaining why Phase 1D.3 saw nearly constant inference latency (`3.21–3.32 s`) across `3.58–5.70 s` utterances.
2. **Timing API behavior (lines 4401–4448):**
   - `whisper_get_timings(ctx)` allocates via C++ `new whisper_timings` and returns *per-run averages* without exposing `mel` time.
   - `whisper_reset_timings(ctx)` zeroes all cumulative timers and run counters (`t_mel_us`, `t_sample_us`, `t_encode_us`, `t_decode_us`, `t_batchd_us`, `t_prompt_us`).
   - **Exact total stage capture:** Calling `whisper_reset_timings(ctx)` before `whisper_full()` and using a scoped `whisper_log_set` callback during `whisper_print_timings(ctx)` parses *only* the 6 numeric timing lines (`mel`, `sample`, `encode`, `decode`, `batchd`, `prompt`) — zero transcript text or tokens retained — plus `extractMs` measured in `std::chrono::steady_clock` around segment extraction.

---

## 2. Benchmark Implementation & Methodology

- **Pure Kotlin stats & WER (`speech/asr/BenchmarkStats.kt`):**
  - Thread configs: `{1, 2, 4, 6, 8}` (default `4`).
  - Round-by-round rotation (`rotateOrder`) to cancel thermal drift bias.
  - Warm-up exclusion (`excludeWarmups`) before mean/median/P95/speedup/efficiency calculations.
  - Normalized WER calculator (`WerCalculator`) with exact Levenshtein backtrace (`S/D/I`). Never alters displayed transcripts.
- **Volatile benchmark runner (`speech/asr/ThreadBenchmarkRunner.kt`):**
  - Reuses one user-captured non-private RAM-only utterance across all configurations within a single session.
  - Clears temporary samples immediately on completion, cancellation, navigation away, lock, or backgrounding (`Sample Buffer: Empty` verified after both runs).
  - Samples **live inference process CPU %** from `/proc/self/stat` deltas (NOT idle CPU), `Debug.MemoryInfo` PSS, `/proc/self/status` `VmRSS`/`VmSwap`, `PowerManager.currentThermalStatus` before/after, and output consistency via SHA-256 digest of normalized output (zero transcript logging).
- **Bug caught & fixed during physical screening:**
  - Screening #1 executed all 5 thread counts cleanly (scaling live CPU `102% → 198% → 395% → 581% → 741%`), but `nativeBridge.clearLastTranscript()` was called before reading `getLastInferenceDurationMs()` and stage getters, zeroing out `med/mel/enc/dec`. Fixed the ordering in `ThreadBenchmarkRunner.kt` and added a regression assertion in `ThreadBenchmarkTest.kt` before running Screening #2 and the `n = 30` comparison.

---

## 3. Screening Benchmark (`1 / 2 / 4 / 6 / 8` Threads, 1 Warm-Up + 5 Rotated Measured Runs Each)

- **Utterance duration:** `~5.53 s` (inferred from RTF across configs; Reference: *"Explain the working of a GPU."*)
- **Thermal Before / After:** `0 (None) / 0 (None)`
- **Output consistency:** **`uniq = 1`** across **all 5 thread counts** (bit-equivalent normalized transcripts)
- **Memory across all configs:** flat **`359–360 MiB` PSS**, **`441–442 MiB` RSS**, **`45 MiB` Swap**
- **Normalized WER (S/D/I):** `16.7% (0/1/0 of 6)` *(1 deletion; identical across every thread count)*

| Threads | Median (ms) | Mean (ms) | P95 (ms) | RTF | Speedup vs 1T | Parallel Eff. | vs 4T | `mel` (ms) | **`enc` (ms)** | **`dec` (ms)** | **`bat` (ms)** | `prm` | `smp` | `ext` | CPU avg / peak |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **1T** | `11,438` | `11,442` | `11,460` | `2.07x` | `1.00x` | `100%` | `-260.9%` | `16` | `11,284` (`98.6%`) | `82` | `54` | `0` | `5` | `0.0` | `99% / 100%` |
| **2T** | `6,108` | `6,106` | `6,108` | `1.10x` | `1.87x` | `94%` | `-92.7%` | `11` | `6,008` (`98.4%`) | `51` | `30` | `0` | `5` | `0.0` | `198% / 199%` |
| **4T** | **`3,169`** | **`3,174`** | **`3,187`** | **`0.57x`** | **`3.61x`** | **`90%`** | **`+0.0%`** | **`7`** | **`3,104` (`97.8%`)** | **`41`** | **`17`** | `0` | `5` | `0.0` | **`395% / 395%`** |
| **6T** | `2,984` | `3,017` | `3,218` | `0.54x` | `3.83x` | `64%` | `+5.8%` | `11` | `2,711` (`89.9%`) | **`255`** (6.2×) | `34` | `0` | `5` | `0.0` | `581% / 583%` |
| **8T** | `2,982` | `3,523` | **`5,493`** | `0.64x` | `3.84x` | `48%` | `+5.9%` | `12` | `2,697` (`76.6%`) | **`512`** (12.5×) | **`296`** (17.4×) | `0` | `5` | `0.0` | `717% / 742%` |

### Screening Analysis
- **Confirmed primary bottleneck:** At `4T`, the **audio encoder (`3,104 ms`) is `97.8%` of total inference** (`mel = 7 ms`, `dec = 41 ms`, `bat = 17 ms`, `smp = 5 ms`, `ext = 0.0 ms`).
- **Clear scaling knee at `4T`:** `1T → 2T → 4T` achieves **`3.61x` speedup (`90%` parallel efficiency)** with only `+18 ms` spread between median and P95.
- **Diminishing returns at `6T`:** Only `+5.8%` median gain (`-185 ms`), efficiency falls to **`64%`**, decoder slows **6.2×**, and P95 worsens (`3,187 → 3,218 ms`).
- **Classic oversubscription at `8T`:** Decoder slows **12.5×** (`41 → 512 ms`), batch decode slows **17.4×** (`17 → 296 ms`), mean worsens by `+349 ms`, and **P95 spikes to `5,493 ms` (`+72%` worse than `4T`)** while burning `717%` CPU.

---

## 4. Final Head-to-Head Comparison (`4T vs 6T`, 1 Warm-Up + 30 Rotated Measured Runs Each = 60 Runs)

- **Utterance duration:** `~4.24 s` (inferred from RTF; Reference: *"Explain the working of a GPU."*)
- **Thermal Before / After:** **`0 (None) / 1 (Light)`** (light thermal throttling observed during sustained 60-run load)
- **Output consistency:** **`uniq = 1`** across all 60 runs
- **Memory:** identical **`355 MiB` PSS / `420 MiB` RSS / `66 MiB` Swap** for both `4T` and `6T`
- **Normalized WER (S/D/I):** `16.7% (0/1/0 of 6)`
- **Post-run buffer:** `Sample Buffer: Empty` (cleared automatically on completion)

| Threads | `n` | Median (ms) | Mean (ms) | **P95 (ms)** | RTF | vs 4T (med) | `mel` | `enc` | **`dec`** | **`bat`** | `smp` | `ext` | CPU avg / peak |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **4T (RECOMMENDED)** | **`30`** | **`3,168`** | `3,176` | **`3,209`** | `0.75x` | **`+0.0%`** | **`6`** | `3,106` | **`41`** | **`17`** | `5` | `0.0` | **`395% / 399%`** |
| **6T** | **`30`** | `2,993` | `3,143` | **`4,337`** | `0.74x` | `+5.5%` | `8` | `2,768` | **`291`** (**7.1×**) | **`71`** (**4.2×**) | `5` | `0.0` | **`576% / 585%`** (**+46%**) |

### Recommendation
**Retain `4 threads` (`WhisperConfig.DEFAULT_THREAD_COUNT = 4`) as Nova's optimal CPU thread configuration on `vivo V2538` (`SM7750`).**
- **Most efficient:** `90%` parallel efficiency (`3.61x` speedup over `1T`).
- **Best tail latency (`n = 30`):** P95 **`3,209 ms`** — **`1,128 ms` faster than `6T` (`4,337 ms`, `+35.2%` tail spike)** and **`2,306 ms` faster than `8T` (`5,493 ms` in screening)**.
- **Mean difference is negligible:** `3,176 ms` (`4T`) vs `3,143 ms` (`6T`) — only `33 ms` (`1.0%`).
- **Average process CPU** was `395%` at four threads and `576%` at six. Relative to six threads, four used about 31% less CPU. The thermal status changed from 0 to 1 during the combined run. This experiment did not measure battery life.

---

## 5. Build, Alignment, Tests & Privacy Verification

| Check | Result |
| --- | --- |
| APK sizes (`v0.7.0-phase1d4a`, `versionCode = 8`, ZERO model weights) | `debug` `33.51 MiB`, `profileable` `24.94 MiB`, **`profileableR8` `4.92 MiB`**, `androidTest` `2.43 MiB` |
| 16 KB ELF alignment (`check_elf_alignment.ps1`) | **`ALL CLEAR`** (`0x4000`) for all 3 `.so` files |
| 16 KB APK zipalign (`zipalign -c -P 16 -v 4`) | **`Verification successful`** |
| Host unit tests (`:app:testDebugUnitTest`) | **58 / 58 PASS** (`0` fail, `0` error, `0` skip) — includes new `ThreadBenchmarkTest` (thread validation, rotation, warm-up exclusion, speedup, efficiency, vs-4T reduction, WER S/D/I, clearing, concurrency guard, regression check ensuring timings read before `clearLastTranscript()`) |
| Lint (`:app:lintDebug`) | **0 errors** (3 expected warning categories) |
| Device instrumentation (`vivo V2538`, unlocked) | **5 / 5 PASS** in `11.172 s` (`ExampleInstrumentedTest`, `DiagnosticsDashboardTest`, `SpeechRecognitionDiagnosticsUiTest`, `AudioDiagnosticsUiTest`, `VoiceDiagnosticsUiTest`) |
| Privacy & buffer hygiene | Zero audio/transcript persistence, zero disk writes, volatile sample wiped immediately (`Sample Buffer: Empty`), all temporary ADB screenshots deleted |

---

## 6. Remaining Limitations & Next Step (Phase 1D.4B)

- **Why `4T` is still `3.17 s` (above the `2.0 s` Release 1 target):** The **portable `armv8-a` encoder (`3,106 ms`, `97.8%` of total time)** does **not** yet use `SM7750`'s `ASIMDDP` (`dotprod`), `FPHP`/`ASIMDHP` (`fp16`), or `I8MM` instructions, and still computes over Whisper's fixed 30-second padded mel context.
- **Next controlled experiment (Phase 1D.4B):** Benchmark ARM64 ISA-tuned `ggml` builds (`armv8.2-a+dotprod+fp16` / `armv8.6-a+dotprod+fp16+i8mm`) at `4T`, keeping model weights and decoding identical.
- **Pending dedicated manual edge-case timings:** Live mid-inference cancel latency, exact 15 s truncation banner on device, silence/noise manual check, and multi-utterance (`n = 30`) `4T` accuracy evaluation across Indian-English phrases.
