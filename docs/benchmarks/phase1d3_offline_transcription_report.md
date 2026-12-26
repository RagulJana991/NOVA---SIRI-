# Project Nova — Phase 1D.3 Engineering Report
## Offline Speech-to-Text Recognition

- **Date:** 2026-12-26
- **Workspace:** `C:\Nova`
- **Baseline Git checkpoint:** `7884cf4` (Phase 1D.2)
- **App version:** `0.6.0-phase1d3` (`versionCode = 7`, `com.nova.assistant`)
- **Test device:** `vivo V2538` (Android 16 / API 36, OriginOS 6, Qualcomm `SM7750`, Adreno `722`, `arm64-v8a`, 8 logical CPU cores, `7.14 GiB` kernel-visible RAM, `4096`-byte kernel page size) — device serial intentionally omitted.
- **Scope boundary:** Real user-initiated offline microphone-to-text through locally installed `ggml-base.bin` (`whisper.cpp v1.9.6`). Display only — no command execution, wake-word detection, background recording, Qwen3 inference, contacts, calling, or SMS.

---

## 1. Architecture & Retention Design

See [ADR-004-offline-transcription.md](../architecture/ADR-004-offline-transcription.md).

- **Single microphone owner:** Reused `AndroidAudioCaptureEngine` (`sharedAudioEngine` in `MainActivity.kt`) via an optional `setUtteranceFrameConsumer` hook — zero second `AudioRecord` instance. Mutual exclusion with offline TTS enforced by shared `AudioCoordinator`.
- **Linear `UtteranceBuffer` (`speech/asr/UtteranceBuffer.kt`):** Separate from the 5-second diagnostic circular buffer (`AudioRingBuffer`). Fixed capacity **`240,000` signed 16-bit samples** (`480,000 B` / `468.75 KiB`, **15 s max @ 16 kHz mono**). Preserves the beginning of every utterance, never silently overwrites early samples, stops capture cleanly at the 15 s cap, discloses partial/truncated status, and zeroes memory on clear/cancel/error/lock.
- **Preprocessing (`speech/asr/PcmConverter.kt`):** Off-main-thread `floatSample = (pcmSample / 32768.0f).coerceIn(-1.0f, 1.0f)`, exact valid sample count only, conservative silence (`RMS < 0.004f`) and short-audio (`< 300 ms`) guards, arrays zeroed immediately after use.
- **Native Whisper inference (`app/src/main/cpp/`):**
  - Pinned `whisper.cpp v1.9.6` (`96ec4d9823e9d0211944172da35f9f29134af990`), CPU-only portable `arm64-v8a`, `4` threads.
  - Confirmed APIs: `whisper_full_default_params(WHISPER_SAMPLING_GREEDY)`, `whisper_full()`, `whisper_full_n_segments()`, `whisper_full_get_segment_text()`, `whisper_full_get_segment_no_speech_prob()`, `whisper_full_lang_id()`, `whisper_lang_str()`.
  - Params: `translate = false`, `no_context = true`, `no_timestamps = true`, `suppress_blank = true`, `suppress_nst = true`, all stdout/print flags disabled, internal `whisper_log_set` silenced.
  - Cooperative cancellation via `abort_callback`; real progress via `progress_callback` (never simulated).
  - Serialized with `transcribing_` guard + `std::shared_ptr<WhisperEngine>` preventing concurrent inference, concurrent unload, and use-after-release.
  - High `no_speech_prob >= 0.75f` or empty text mapped conservatively to `NO_SPEECH`. Never invents confidence values.
- **State machine (`speech/asr/SpeechRecognitionViewModel.kt`):** `IDLE`, `MODEL_LOADING`, `READY`, `LISTENING`, `PROCESSING`, `TRANSCRIBING`, `COMPLETED`, `NO_SPEECH`, `CANCELLED`, `ERROR`. Rejects duplicate starts, drops stale callbacks via generation counter, clears buffers/transcript on lock/background/Clear button, never auto-restarts recording, never auto-speaks transcripts.
- **UI (`ui/components/SpeechRecognitionSessionCard.kt`):** Embedded inside `SpeechRecognitionDiagnosticsScreen`, reusing Phase 1B.2 draw-phase `WaveformVisualizer` in its own leaf composable.

---

## 2. Build Outputs, Alignment & Privacy Audit

| APK | Size (bytes) | Size (MiB) | Model Weights Inside? |
| --- | ---: | ---: | --- |
| `app-debug.apk` | `34,999,927` | `33.38` | **None** |
| `app-profileable.apk` | `26,044,745` | `24.84` | **None** |
| `app-profileableR8.apk` | `5,120,686` | **`4.88`** | **None** |
| `app-debug-androidTest.apk` | `2,543,725` | `2.43` | **None** |

- **16 KB ELF alignment (`scripts/check_elf_alignment.ps1`):** `ALL CLEAR` (`0x4000` / `16384` B min `LOAD` align) for `libandroidx.graphics.path.so`, `libc++_shared.so`, and `libnova_whisper.so`.
- **16 KB APK zipalign (`zipalign -c -P 16 -v 4` on `app-profileableR8.apk`):** `Verification successful` (`extractNativeLibs="false"`).
- **Merged manifest audit (`profileableR8`):** `versionCode="7"`, `versionName="0.6.0-phase1d3"`, `allowBackup="false"`, `<queries>` only `TTS_SERVICE`. Permissions: **only** `RECORD_AUDIO` + signature `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Zero `INTERNET`, zero broad storage permissions, zero `READ_PHONE_STATE`, contacts, calls, or SMS.

---

## 3. Automated Test & Lint Results

| Suite | Environment | Result |
| --- | --- | --- |
| `:app:testDebugUnitTest` | Host JVM | **53 / 53 PASS** (`0` fail, `0` error, `0` skip) — includes 7 new `OfflineTranscriptionTest` cases (PCM16→Float boundaries, empty, silence, `UtteranceBuffer` 15 s cap + prefix preservation + zeroing, RTF zero/null guards, full pipeline & metrics, missing model, permission denial, duplicate start, TTS mutual exclusion, cancel, lock cleanup, native error). |
| `:app:lintDebug` | Host | **0 errors**, 3 expected warning categories (`GradleDependency`, `NewerVersionAvailable`, `ChromeOsAbiSupport` for `arm64-v8a`-only). |
| Device instrumentation (`vivo V2538`) | `V2538` | **5 / 5 PASS** in `11.579 s` (`RECORD_AUDIO` preserved `granted=true`). |

---

## 4. Physical Offline Verification (`vivo V2538`, `profileableR8`, Airplane Mode ON)

- **Model persistence after upgrade (Task 1):** Verified `ggml-base.bin` remained installed (`Imported (ggml-base.bin)`, `Verified (metadata matched)`, `SHA-256: 60ed5bc3dd14eea8… (PASS)`).
- **Offline Airplane Mode verification:** Confirmed `settings get global airplane_mode_on` = **`1`** (Wi-Fi, Bluetooth, and Mobile Data all OFF via quick-settings check) during all 3 live microphone transcriptions.
- **Zero commands executed:** All recognized sentences remained display-only text in temporary UI memory.

### Controlled Live Microphone Test Results (3 English Utterances)

| Test | Spoken Phrase | Recognized Text | Lang / No-Speech | Audio (ms) | Load (ms) | Preprocess (ms) | Inference (ms) | End→Text (ms) | RTF |
| --- | --- | --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **1** | *"Hello Nova, my name is Ragul."* | `"Hello Nova, My name is Raakul."` | `en` / `0.00` | `5,040` | `383` (cold) | `7` | **`3,306`** | **`3,315`** | **`0.66x`** |
| **2** | *"Explain the working of a GPU."* | `"Explain the working of a GPU."` | `en` / `0.00` | `3,580` | `383` | `5` | **`3,213`** | **`3,223`** | **`0.90x`** |
| **3** | *"Send a message to Kiran that I will reach home at six."* | `"Send a message to Kiran that I will reach Goma 6th tab."` | `en` / `0.00` | `5,700` | `383` | `1` | **`3,321`** | **`3,326`** | **`0.58x`** |

### Memory, CPU & Thermal Measurements (`u11 PID 31356`, `profileableR8`)

| State | TOTAL PSS | Native Heap PSS | Dalvik Heap PSS | TOTAL RSS | Swap PSS | System `MemAvailable` | Idle CPU | Thermal |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Pre-test loaded | `354.7 MiB` (`363,252 KB`) | `301.3 MiB` | `13.6 MiB` | `476.4 MiB` | `0.6 MiB` | `1.96 GiB` | `41.3% / 26.0%` (UI active) | `0` |
| After Test 1 | `354.6 MiB` (`363,161 KB`) | `293.5 MiB` | `10.5 MiB` | `471.4 MiB` | `8.7 MiB` | `1.85 GiB` | **`0.0%`** | `0` |
| After Test 2 | `352.9 MiB` (`361,353 KB`) | `293.5 MiB` | `10.7 MiB` | `469.6 MiB` | `8.6 MiB` | `1.94 GiB` | **`0.0%`** | `0` |
| After Test 3 | `356.3 MiB` (`364,877 KB`) | `293.8 MiB` | `11.7 MiB` | `472.9 MiB` | `8.5 MiB` | `2.01 GiB` | **`0.0%`** | `0` |

- **Thermal readings throughout:** `Thermal Status: 0` (NONE); battery `35.5 °C`, CPU0 `59.2 °C`, CPU5 `61.8 °C`.
- **Key memory & latency insights:**
  - **Flat memory footprint:** PSS stayed steady at **`352.9–356.3 MiB`** across all 3 real transcriptions (**no growing leak**). Note: `mallinfo` heap alloc hovered around `817–818 MiB` while `whisper_full()` state/buffers stayed allocated, whereas actual `Native Heap` PSS stayed `~293.5 MiB` (and Phase 1D.2 confirmed full release drops it back to `~10.6 MiB`).
  - **Near-constant inference latency (`3.21–3.32 s`):** Whisper's encoder runs over a fixed 30-second mel context window regardless of whether the utterance is `3.58 s` or `5.70 s` — explaining why RTF improves with longer speech (`0.90x` → `0.66x` → `0.58x`). Even on the **portable `armv8-a` CPU baseline**, inference is already **faster than real time (`< 1.0x` RTF)**, leaving clear headroom for future `armv8.2-a+dotprod+fp16` / `armv8.6-a+dotprod+fp16+i8mm` optimization.
  - **Accuracy observations (honest, `n = 3` small pilot only):**
    - Test 2 (*"Explain the working of a GPU."*) matched **100% verbatim**.
    - Test 1 misrecognized proper noun *"Ragul"* → *"Raakul"*.
    - Test 3 recognized *"Send a message to Kiran that I will reach"* cleanly, but misrecognized *"home at six"* → *"Goma 6th tab"*.
    - These real Indian-English errors reinforce Nova's core safety rule: **always read back exact recipient and message wording and require explicit confirmation before every call/SMS.**

---

## 5. Pending Checks & Known Limitations

- **Dedicated manual edge-case checks not yet timed on device:** Live mid-inference Cancel latency, exact 15 s truncation banner on device, silence / noisy room manual run, Tamil (`ta`) & Tanglish live mic pilot, and peak CPU % sampled *during* active `whisper_full()` (as opposed to post-inference idle `0.0%`).
- **Auto-clear on notification shade (`ON_PAUSE`):** Pulling down the notification shade during Test 3 triggered lifecycle pause/stop behavior (preserving privacy). Consider deciding later whether `ON_STOP` vs `ON_PAUSE` is preferable for non-sensitive diagnostics while keeping lock-screen clearing strict.
- **Portable ARM64 CPU baseline:** `3.2–3.3 s` inference exceeds the Release 1 median `2.0 s` action-prompt target (before TTS onset). Next optimization levers: ISA-tuned `dotprod`/`i8mm` kernels (`GGML_CPU_ARM_ARCH`), thread-count sweep (`4` vs `6` vs `8`), and comparing `whisper-small` / quantized Whisper weights for Indian-English accuracy.
- **Temp screenshot hygiene:** All 3 temporary ADB screenshots were deleted immediately after transcribing Nova's metrics.
