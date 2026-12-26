# Project Nova — Phase 1D.1 Engineering Report
## Whisper.cpp Native Inference Foundation

- **Date:** 2026-12-26
- **Workspace:** `C:\Nova`
- **Baseline Git checkpoint:** `8ad6793` (Phase 1C)
- **App version:** `0.4.0-phase1d1` (`versionCode = 5`, `com.nova.assistant`)
- **Test device:** `vivo V2538` (Android 16 / API 36, OriginOS 6, Qualcomm `SM7750`, Adreno `722`, `arm64-v8a`, 8 logical CPU cores, `7.14 GiB` kernel-visible RAM, `4096`-byte kernel page size) — device serial intentionally omitted.
- **Scope boundary:** Native `whisper.cpp` compilation, 16 KB alignment, JNI lifecycle & diagnostics, R8 survival, and `SpeechRecognitionDiagnosticsScreen`. No model import, live transcription, wake-word detection, background recording, Qwen3, contacts, calling, or SMS.

---

## 1. Upstream Dependency & Licence

| Field | Value |
| --- | --- |
| Upstream repository | `https://github.com/ggml-org/whisper.cpp` |
| Integration strategy | Pinned Git submodule at `third_party/whisper.cpp` |
| Release tag | **`v1.9.6`** |
| Dereferenced commit SHA | **`96ec4d9823e9d0211944172da35f9f29134af990`** (`96ec4d9`) |
| Annotated tag object | `00c1630c14fc8fc187aa4c5ae3975d81ac2e6517` |
| Licence | **MIT License** (`Copyright (c) 2023-2026 The ggml authors`) |
| Reported runtime version | **`1.9.6`** (`-DWHISPER_BUILD_IS_DEV=OFF`) |
| Precompiled binaries | None (compiled from pinned source via NDK/CMake) |

Architecture rationale is recorded in [ADR-002-whisper-native-integration.md](../architecture/ADR-002-whisper-native-integration.md).

---

## 2. Native Build & JNI Architecture

- **Toolchain:** Android NDK `30.0.16248370`, CMake `4.4.5`, AGP `9.5.3`, Gradle `9.6.0`, Kotlin `2.2.10`, `compileSdk = 37`, `targetSdk = 37`, `minSdk = 28`.
- **Single `:app` module layout:**
  - `app/src/main/cpp/CMakeLists.txt`
  - `app/src/main/cpp/whisper_engine.h`
  - `app/src/main/cpp/whisper_engine.cpp`
  - `app/src/main/cpp/nova_whisper_jni.cpp`
  - `app/src/main/keepRules/rules.keep` (preserves `WhisperNativeBridge` native methods under R8)
- **Key CMake flags:**
  - `BUILD_SHARED_LIBS=OFF` (static `whisper` + `ggml` linked into one `libnova_whisper.so`)
  - `EXCLUDE_FROM_ALL` (avoids compiling unused `parakeet` target)
  - `WHISPER_BUILD_IS_DEV=OFF`, `WHISPER_BUILD_TESTS=OFF`, `WHISPER_BUILD_EXAMPLES=OFF`, `WHISPER_BUILD_SERVER=OFF`, `WHISPER_CURL=OFF`, `WHISPER_SDL2=OFF`, `WHISPER_COREML=OFF`, `WHISPER_OPENVINO=OFF`, `WHISPER_VITISAI=OFF`
  - `GGML_CPU=ON`, `GGML_NATIVE=OFF` (portable `arm64-v8a` baseline), `GGML_OPENMP=OFF`, `GGML_CPU_REPACK=ON`, `GGML_CPU_KLEIDIAI=OFF`, `GGML_LLAMAFILE=OFF`
  - Disabled backends: Vulkan, CUDA, OpenCL, Hexagon, Metal, BLAS, RPC, SYCL, WebGPU
  - `-DANDROID_STL=c++_shared`, `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, `-Wl,-z,max-page-size=16384`, `-Wl,-z,common-page-size=16384`, `-fvisibility=hidden`, `-Wl,--gc-sections`, `-Wl,--exclude-libs,ALL`
- **Privacy & safety safeguards:**
  - Internal `whisper.cpp` / `ggml` log callback silenced (`whisper_log_set`) so future audio/transcript content cannot leak into logcat.
  - Mutex-guarded lifecycle, idempotent `initialize()` and `release()`, zero fabricated transcripts, prepared hooks for `loadModel`, `unloadModel`, `requestCancel`, and `setThreadCount` (`1..16`).
  - Explicitly differentiates **native library loading** (`.so` remains mapped until process exit), **engine initialization**, and **model loading/unloading** (`whisper_free`).
- **Kotlin ASR package (`speech/asr/`):**
  - `WhisperConfig.kt`, `WhisperEngineState.kt`, `WhisperNativeBridge.kt`, `WhisperDiagnosticsProvider.kt`, `WhisperSpeechRecognizer.kt` (implements `SpeechRecognizer` in `SpeechContracts.kt`).
  - UI: `ui/screens/SpeechRecognitionDiagnosticsScreen.kt` (wired via `NovaRoute.ASR_DIAGNOSTICS`).

---

## 3. APK Sizes & Native Library Breakdown

| APK | Phase 1C (MiB) | Phase 1D.1 (bytes) | Phase 1D.1 (MiB) | Delta |
| --- | ---: | ---: | ---: | ---: |
| `app-debug.apk` | `29.09` | `33,627,795` | **`32.07`** | `+2.98 MiB` |
| `app-profileable.apk` | `22.08` | `25,483,537` | **`24.30`** | `+2.22 MiB` |
| `app-profileableR8.apk` | `2.26` | `4,654,406` | **`4.44`** | `+2.18 MiB` |
| `app-debug-androidTest.apk` | `2.42` | `2,529,980` | **`2.41`** | `-0.01 MiB` |

*(Sizes above are from the full Phase 1D.1 native build prior to the minor `StackedDiagnosticRow` layout polish.)*

### Embedded Native Libraries (`arm64-v8a`, `extractNativeLibs="false"`)

| Library | Debug Size | `profileable` / `profileableR8` Size | Compression |
| --- | ---: | ---: | --- |
| `libnova_whisper.so` | `1,913,096 B` (`1.82 MiB`) | **`881,728 B` (`0.84 MiB`)** | Uncompressed (stored) |
| `libc++_shared.so` | `1,423,696 B` (`1.36 MiB`) | **`1,423,696 B` (`1.36 MiB`)** | Uncompressed (stored) |
| `libandroidx.graphics.path.so` | `10,096 B` (`0.01 MiB`) | **`10,096 B` (`0.01 MiB`)** | Uncompressed (stored) |

---

## 4. 16 KB Alignment Verification

Executed `scripts/check_elf_alignment.ps1` across all 3 APKs and `zipalign -c -P 16 -v 4` on `app-profileableR8.apk` (**host-verified**):

- **`app-debug.apk`:** `ALL CLEAR` — all 3 `.so` files have `min LOAD align = 0x4000` (`16384` bytes).
- **`app-profileable.apk`:** `ALL CLEAR` — all 3 `.so` files have `min LOAD align = 0x4000` (`16384` bytes).
- **`app-profileableR8.apk`:** `ALL CLEAR` — all 3 `.so` files have `min LOAD align = 0x4000` (`16384` bytes).
- **`zipalign -c -P 16 -v 4` (`app-profileableR8.apk`):** `Verification successful`:
  - `libandroidx.graphics.path.so`: offset `2,146,304` (`131 × 16,384`) — OK
  - `libc++_shared.so`: offset `2,162,688` (`132 × 16,384`) — OK
  - `libnova_whisper.so`: offset `3,588,096` (`219 × 16,384`) — OK

---

## 5. Permission & Privacy Audit

Inspected merged manifests for `debug`, `profileable`, and `profileableR8` (**host-verified**):

- `versionCode="5"`, `versionName="0.4.0-phase1d1"`, `android:allowBackup="false"`, `android:extractNativeLibs="false"`.
- `<queries>`: `android.intent.action.TTS_SERVICE` only.
- Permissions: **only** `android.permission.RECORD_AUDIO` + signature-level `com.nova.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
- **Absent:** `INTERNET`, `READ_PHONE_STATE`, contacts, call, SMS, Bluetooth, location, accessibility automation.
- No model weights committed (`.gitignore` excludes `models/`, `*.bin`, `*.gguf`, `*.ggml`, etc.).

---

## 6. Physical Device Measurements (`vivo V2538`, `profileableR8`)

### Hardware-Verified (ADB & On-Device Screenshots)

| Metric | Observed Value | Notes |
| --- | --- | --- |
| In-place install (`adb install -r`) | `Success` | Data & `RECORD_AUDIO` (`granted=true`, `USER_SET`) preserved |
| Installed `base.apk` disk size | **`4.4M`** | `oat/` restricted from shell; `.so` mapped directly from APK |
| Cold launch (`LaunchState: COLD`) | **`310 ms`** initial (`330 ms` post-polish) | Phase 1C baseline was `270 ms` (`+40–60 ms`); zero auto-load of `.so` |
| R8 JNI loading (`WhisperNativeBridge`) | **PASS** | `Loaded` / `Native ready`, zero `UnsatisfiedLinkError` |
| Reported `whisper.cpp` version / revision | **`1.9.6`** / **`v1.9.6 (96ec4d9)`** | Matches pinned submodule tag & commit |
| CPU backend / ABI / processors / threads | `CPU (ggml portable arm64)` / `arm64-v8a` / `8` / `4` | Conservative default leaving headroom for UI/system |
| Runtime CPU features (`getauxval`) | **`ASIMD, FPHP, ASIMDHP, ASIMDDP, I8MM, BF16`** | Matches E0 hardware baseline |
| `ggml` system info | `WHISPER : VITISAI = 0 \| COREML = 0 \| OPENVINO = 0 \| CPU : NEON = 1 \| ARM_FMA = 1 \| REPACK = 1 \|` | CPU-only, repack enabled |
| Native initialization duration | **`15 ms`** | Library load + `WhisperEngine::initialize()` (no model) |
| Model availability | **`Not Installed`** | Honest baseline (model import deferred to Phase 1D.2) |
| Available / total system memory (in-app) | **`2.31 GiB` / `7.14 GiB`** | Dynamic headroom (swap excluded) |
| In-app PSS / Heap (pre-init → post-init) | **`53.3 MiB / 13 MiB` → `55.3 MiB / 13 MiB`** | **`+2.0 MiB` PSS delta**, `0 MiB` rounded heap delta |
| ADB `meminfo` PSS (cold dashboard → post-init) | `45.8 MiB` (`46,942 KB`) → **`51.4 MiB` (`52,679 KB`)** | `+5.6 MiB` total including opening screen + mapping `.so` |
| ADB `meminfo` Native Heap Alloc (cold → post-init) | `12.5 MiB` (`12,778 KB`) → **`13.3 MiB` (`13,618 KB`)** | `+0.8 MiB` native heap allocation |
| Idle CPU (pre-init, 2 × 1s) | **`0.0%`, `0.0%`** | `PID 20838` (`u0_a418`) |
| Idle CPU (post-init, 3 × 1s) | **`0.0%`, `0.0%`, `0.0%`** | Zero background spinning after init |

> **UI bug caught & fixed during device screenshot review:** Long monospace labels (`Runtime CPU Features`, `Model Loading Status`, `ggml System Info`) were squeezed vertically inside horizontal `DiagnosticRow`s. Fixed by adding `StackedDiagnosticRow` in `SpeechRecognitionDiagnosticsScreen.kt` and unifying bottom action button height to `50.dp`.

---

## 7. Automated Test & Lint Results

| Suite | Environment | Result |
| --- | --- | --- |
| `:app:testDebugUnitTest` | Host JVM | **41 / 41 PASS** (`0` fail, `0` error, `0` skip) — includes 8 new `WhisperSpeechRecognizerTest` cases + mic/TTS/diagnostics regression tests |
| `:app:lintDebug` | Host | **0 errors**, 3 warning categories (`GradleDependency`, `NewerVersionAvailable`, expected `ChromeOsAbiSupport` for `arm64-v8a`-only Phase 1D.1) |
| `ExampleInstrumentedTest` | `vivo V2538` | **PASS** |
| `DiagnosticsDashboardTest` | `vivo V2538` | **PASS** (includes Audio, Voice, and Speech Recognition cards) |
| `SpeechRecognitionDiagnosticsUiTest` | `vivo V2538` | **PASS** |
| `AudioDiagnosticsUiTest` | `vivo V2538` | **PASS** |
| `VoiceDiagnosticsUiTest` | `vivo V2538` | **PASS** |

---

## 8. Pending Items & Known Limitations

- **Task 8 (Pending Phase 1C numeric TTS measurements):** Offline voice counts (`en-IN / en / ta-IN`, rejected network count, missing data count), cold TTS init duration, warm 30-run `request → onStart` median/P95, Tamil/Tanglish audio quality, and dedicated interruption tests remain **pending manual capture** on `V2538`.
- **Release Resources button manual click:** Automated unit test verifies idempotent `releaseNative()` and re-initialization; manual on-screen tap check after UI polish is left to the user.
- **Portable ARM64 baseline:** Does not yet compile ISA-specific `armv8.2-a+dotprod+fp16` / `armv8.6-a+dotprod+fp16+i8mm` kernels (`SM7750` supports `ASIMDDP`, `I8MM`, `FPHP`, `ASIMDHP`, `BF16`). Benchmark in Phase 1D.2/E2 once real `whisper-base` weights are imported.
- **Single ABI (`arm64-v8a`):** `x86_64` emulator builds are intentionally excluded for now (explains the `ChromeOsAbiSupport` lint warning).
- **Library unmapping:** `release()` frees the `WhisperEngine` instance and any future `whisper_context`, while Android keeps `libnova_whisper.so` mapped until process exit.
- **Next manual step:** Confirm the polished `SpeechRecognitionDiagnosticsScreen` layout renders cleanly without wrapped labels, tap **Release Native Resources** to verify clean transition to `Released`, and optionally capture the pending **Voice Diagnostics** numeric readings.
