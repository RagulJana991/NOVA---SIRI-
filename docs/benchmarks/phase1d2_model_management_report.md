# Project Nova — Phase 1D.2 Engineering Report
## Offline AI Model Management and Whisper Model Loading

- **Date:** 2026-12-26
- **Workspace:** `C:\Nova`
- **Baseline Git checkpoint:** `79fde26` (Phase 1D.1)
- **App version:** `0.5.0-phase1d2` (`versionCode = 6`, `com.nova.assistant`)
- **Test device:** `vivo V2538` (Android 16 / API 36, OriginOS 6, Qualcomm `SM7750`, Adreno `722`, `arm64-v8a`, 8 logical CPU cores, `7.14 GiB` kernel-visible RAM, `4096`-byte kernel page size) — device serial intentionally omitted.
- **Scope boundary:** Reusable offline model management, SAF import, SHA-256 verification, and real native loading/unloading of **Whisper Base Multilingual** (`ggml-base.bin`). No microphone transcription, wake-word detection, background recording, Qwen3 inference, contacts, calling, or SMS.

---

## 1. Model Provenance, Revision & Licence

| Field | Value |
| --- | --- |
| Model name | **Whisper Base Multilingual** |
| Variant / Format | `base (multilingual)` / `GGML` (`GGML_FILE_MAGIC = 0x67676d6c`) |
| Canonical filename | `ggml-base.bin` |
| Trusted repository | `https://huggingface.co/ggerganov/whisper.cpp` |
| Pinned repository revision | **`fb5ed9369c26eaf08392504d8446da431e0fffb9`** |
| Exact file size | **`147,951,465` bytes** (`141.1 MiB` / `~148 MB` decimal) |
| Trusted SHA-256 | **`60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe`** |
| Licence | **MIT License** (OpenAI Whisper weights / GGML format) |
| `whisper.cpp` submodule | Unchanged: **`v1.9.6`** (`96ec4d9823e9d0211944172da35f9f29134af990`) |
| Auto-download | **None** (user supplies file via Android Storage Access Framework) |

Architecture decisions are captured in [ADR-003-offline-model-management.md](../architecture/ADR-003-offline-model-management.md).

---

## 2. Architecture & Safeguards

### Reusable `models/` Package (`app/src/main/java/com/nova/assistant/models/`)
- `ModelType.kt` — `WHISPER`, `WAKE_WORD` (planned), `LOCAL_LLM` (planned)
- `ModelDescriptor.kt` & `ModelRegistry.kt` — pinned immutable metadata for `WHISPER_BASE_MULTILINGUAL`
- `ModelLifecycleState.kt` — separate `ModelInstallState` and `isLoadedInMemory`, unified `ModelLifecycleState` (`NOT_INSTALLED`, `IMPORTING`, `VERIFYING`, `INSTALLED`, `LOADING`, `READY`, `UNLOADING`, `ERROR`), `ModelMemorySnapshot`, `ModelCycleMetric`, and immutable `ModelManagementUiState`
- `ModelIntegrityVerifier.kt` — streaming **`64 KiB`** SHA-256 verifier, constant-time hex compare, GGML magic check (`0x67676d6c`), exact & bounded size enforcement
- `ModelStorage.kt` — app-private non-backed-up storage (`noBackupFilesDir/models/<modelId>/`), same-directory `.importing.tmp` atomic promotion, abandoned temp-file cleanup, minimal `model.meta` persistence (no weights, URIs, or user filenames)
- `ModelImporter.kt` — SAF stream importer with progress throttling, cancellation, storage headroom check (`+32 MiB` margin), duplicate/replacement preservation, revoked-access handling
- `ModelManagementViewModel.kt` — atomic busy guard, monotonic generation counter (drops stale async callbacks), `Dispatchers.IO`, never auto-loads model on startup, restores verified installed state on restart, 5-cycle benchmark, confirmation-gated removal, real `/proc/self/status` `VmRSS` reader

### Native C++ / JNI Updates (`app/src/main/cpp/`)
- Confirmed `whisper.h` APIs in pinned `v1.9.6`: `whisper_context_default_params()`, `whisper_init_from_file_with_params()`, `whisper_free()`, `whisper_is_multilingual()`, `whisper_model_type_readable()`, `whisper_model_n_vocab()`, `whisper_model_n_audio_ctx()`.
- Upgraded JNI lifetime management to **`std::shared_ptr<WhisperEngine>`** so concurrent `nativeRelease()` cannot cause use-after-free while `whisper_init_from_file_with_params()` runs off the main thread.
- CPU-only params enforced (`use_gpu = false`, `flash_attn = false`).
- Duplicate load prevention and concurrent unload protection implemented in both C++ and Kotlin.

### UI & Bug Fixes Caught During Real-Device Verification
- Added `ui/components/ModelManagementSectionCard.kt` embedded inside `SpeechRecognitionDiagnosticsScreen.kt` with stacked value boxes for long identifiers/checksums and an explicit `AlertDialog` before removing Nova's private copy.
- **`.gitignore` catch:** Changed unanchored `models/` to `/models/` (plus `/third_party/**/models/`) so `com.nova.assistant.models` Kotlin source files are tracked in Git while `C:\Nova\models\` and `*.bin` remain excluded.
- **Live-device `isBusy` bug catch:** `applyLoadOutcome()` in `ModelManagementViewModel.kt` initially omitted `isBusy = false`, leaving `Unload Model`, `5x Load/Unload`, and `Remove Installed Model` disabled after loading completed. Fixed `isBusy = false` on both success and failure branches and added regression assertions in `ModelManagementTest.kt`.

---

## 3. Build Outputs, Alignment & Privacy Audit

| APK | Size (bytes) | Size (MiB) | Model Weights Inside? |
| --- | ---: | ---: | --- |
| `app-debug.apk` | `34,217,111` | `32.63` | **None** |
| `app-profileable.apk` | `25,741,729` | `24.55` | **None** |
| `app-profileableR8.apk` | `4,866,822` | **`4.64`** | **None** |
| `app-debug-androidTest.apk` | `2,542,817` | `2.43` | **None** |

- **16 KB ELF alignment (`scripts/check_elf_alignment.ps1`):** `ALL CLEAR` (`0x4000` / `16384` B min `LOAD` align) for `libandroidx.graphics.path.so`, `libc++_shared.so`, and `libnova_whisper.so`.
- **16 KB APK zipalign (`zipalign -c -P 16 -v 4` on `app-profileableR8.apk`):** `Verification successful` (`extractNativeLibs="false"`).
- **Merged manifest audit (`profileableR8`):** `versionCode="6"`, `versionName="0.5.0-phase1d2"`, `allowBackup="false"`, `<queries>` only `TTS_SERVICE`. Permissions: **only** `RECORD_AUDIO` + signature `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Zero `INTERNET`, zero broad storage permissions, zero `READ_PHONE_STATE`, contacts, calls, or SMS.

---

## 4. Automated Test & Lint Results

| Suite | Environment | Result |
| --- | --- | --- |
| `:app:testDebugUnitTest` | Host JVM | **46 / 46 PASS** (`0` fail, `0` error, `0` skip) — includes 5 comprehensive `ModelManagementTest` cases covering valid import, invalid checksum/magic/truncated/empty/unsupported rejection, insufficient storage, cancel/I/O error, existing model preservation, temp cleanup, lifecycle transitions (`!isBusy`, `canUnload`, `canRemove`), duplicate/concurrent guards, 5-cycle test, restart restore (no auto-load), confirmation removal, and failed native init. |
| `:app:lintDebug` | Host | **0 errors**, 3 expected warning categories (`GradleDependency`, `NewerVersionAvailable`, `ChromeOsAbiSupport` for `arm64-v8a`-only). |
| Device instrumentation (`vivo V2538`) | `V2538` | **5 / 5 PASS** in `10.398 s` (`ExampleInstrumentedTest`, `DiagnosticsDashboardTest`, `SpeechRecognitionDiagnosticsUiTest`, `AudioDiagnosticsUiTest`, `VoiceDiagnosticsUiTest`). |

---

## 5. Physical Device Verification (`vivo V2538`, `profileableR8`)

### Model Import, Integrity & Capability Verification
- **Transfer:** Verified local `ggml-base.bin` (`147,951,465` bytes, SHA-256 `60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe`) and staged via `adb push` to `/sdcard/Download/ggml-base.bin` (`4.455 s`, `31.7 MB/s`). Original PC copy untouched.
- **SAF Import & SHA-256:** Imported via `OpenDocument` picker into app-private `noBackupFilesDir`.
  - Reported private storage usage: **`141.1 MiB (147,951,755 B)`** (`147,951,465 B` model + `290 B` `model.meta`)
  - Reported SHA-256 status: **`60ed5bc3dd14eea8… (PASS)`**
  - Available storage: **`124.1 GB`**
- **Loaded Model Metadata:**
  - Native engine status: **`Model ready`**
  - Model loading status: **`Loaded (base)`**
  - Multilingual capability: **`Yes (vocab 51865)`**
  - Configured inference threads: **`4`**
  - Post-fix button states: `Verify Model`, `Unload Model`, `5x Load/Unload`, and `Remove Installed Model` all **enabled** and verified working.

### Memory, Latency, CPU & Thermal Measurements

| State / Metric | Measured Value | Notes |
| --- | --- | --- |
| Cold launch (`v0.5.0-phase1d2`, R8) | **`397 ms`** (initial `475 ms`) | Zero R8 crash, zero auto-load |
| Startup baseline (`u0` pre-init, ADB `meminfo`) | **`45.6 MiB` PSS** (`46,646 KB`), `152.4 MiB` RSS, `12.5 MiB` native heap alloc | `Swap PSS: 683 KB` |
| Single loaded check (`u11 PID 27197`, ADB `meminfo`) | **`242.8 MiB` PSS** (`248,649 KB`), **`353.9 MiB` RSS**, **`4.0 MiB` Swap PSS** | `+197.2 MiB` PSS vs startup baseline |
| Loaded Native Heap PSS / `mallinfo` Alloc | **`189.5 MiB`** (`194,088 KB`, Private Dirty `189.1 MiB`) / `805.1 MiB` (`824,399 KB`) | `Dalvik Heap`: `5.2 MiB` PSS / `3.9 MiB` alloc |
| Post-unload / release (`u11 PID 27197`, ADB `meminfo`) | **`67.2 MiB` PSS** (`68,795 KB`), **`185.9 MiB` RSS**, **`3.9 MiB` Swap PSS** | Native Heap PSS dropped **`189.5 → 10.6 MiB`**, `mallinfo` Alloc **`805.1 → 14.5 MiB`** |
| Loaded in-app snapshot (after 5 cycles) | **`242.3 MiB` PSS / `329.5 MiB` RSS**, Native/Java heap **`806 MiB / 6 MiB`** | Single load/unload: **`194 ms / 31 ms`** |
| System `MemAvailable` (loaded) | **`1.86 GiB`** (`1,947,892 kB` / `7.14 GiB` `MemTotal`) | Swap excluded; `1.70 GiB` reported in-app during later multi-app snapshot |
| Background zRAM compression (`u11 PID 386`, Recents) | `231.8 MiB` PSS (`237,391 KB`), `149.3 MiB` RSS, **`196.3 MiB` Swap PSS** (`200,967 KB`) | OriginOS paged idle model into zRAM — reinforces unloading idle models |
| Idle CPU (loaded foreground, 5 × 1s) | **`0.0%`** (all 5 samples) | Zero background spin |
| Thermal status | **`0` (NONE)** | Battery `35.5–36.6 °C`, CPU0 `59.2 °C`, CPU5 `61.8 °C` |

### 5-Cycle Load / Unload Benchmark (`V2538`, `profileableR8`)

| Cycle | Load Duration | Unload Duration | In-App PSS (Loaded) | In-App PSS (Unloaded) |
| ---: | ---: | ---: | ---: | ---: |
| **#1** | `228 ms` | `32 ms` | `242.1 MiB` | `83.3 MiB` |
| **#2** | `185 ms` | `31 ms` | `257.4 MiB` | `98.8 MiB` |
| **#3** | `175 ms` | `31 ms` | `257.4 MiB` | `98.9 MiB` |
| **#4** | `173 ms` | `30 ms` | `257.5 MiB` | `98.9 MiB` |
| **#5** | `172 ms` | `31 ms` | `257.5 MiB` | `98.7 MiB` |

- **Interpretation:** Load time stabilizes at **`172–175 ms`** warm (`228 ms` cold cycle #1); unload holds steady at **`30–32 ms`**. After allocator warm-up in cycle #1 (`+15.4 MiB` arena cache), **PSS loaded (`257.4 → 257.5 MiB`) and PSS unloaded (`98.8 → 98.7 MiB`) are completely flat across cycles #2–#5 — zero growing leak.**

> **Privacy & RAM budget note (ADR-001):** Combined resident memory of **Nova + loaded `ggml-base.bin` (`~243–258 MiB` PSS)** plus **`com.google.android.tts` (`~240 MiB` PSS measured in Phase 1C)** is **`~483–498 MiB` PSS**, leaving substantial headroom inside `1.66–1.86 GiB` baseline `MemAvailable` before considering Qwen3.

---

## 6. Pending Checks & Known Limitations

- **Airplane-mode physical model loading:** Not yet explicitly confirmed by user with Airplane Mode enabled (app has zero `INTERNET` permission and reads strictly from local `noBackupFilesDir`, so code path is 100% offline — mark physical toggle test as **pending manual confirmation**).
- **No transcription yet:** Audio-to-text inference (`whisper_full`) is intentionally deferred to Phase 1D.3.
- **No Qwen3 / wake-word models:** Excluded from Phase 1D.2.
- **Multi-user observation:** Nova was active on both `u0` and `u11` (Work space) on `V2538`; ensure manual tests use the intended user profile where `ggml-base.bin` was imported.
- **Allocator reporting note:** Android `Debug.getNativeHeapAllocatedSize()` / `mallinfo` reports `~806 MiB` while `ggml-base.bin` is loaded, whereas actual `Native Heap` PSS / Private Dirty is **`~189.5 MiB`** (`TOTAL PSS` **`242.8 MiB`**). Both drop cleanly (`14.5 MiB` `mallinfo` alloc / `10.6 MiB` Native Heap PSS) after unloading/releasing.
- **Temp screenshot cleanup:** Temporary recents capture used to read the on-screen 5-cycle card was deleted immediately after metric transcription and never committed to Git.
