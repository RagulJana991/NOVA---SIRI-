# Project Nova — Phase 1B Audio Foundation Report

- **Date:** 2026-12-26
- **Phase:** 1B — Foreground Microphone and Audio Processing Foundation
- **Baseline Git Checkpoint:** `5aced6d` (Phase 1A)
- **Pilot Device:** `vivo V2538`, Android 16 (API 36), OriginOS 6, Qualcomm `SM7750`, `arm64-v8a` *(device serial omitted)*
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*
- **ADR:** [ADR-001-inference-memory-strategy.md](../architecture/ADR-001-inference-memory-strategy.md)

---

## 1. Architecture Summary

The single `:app` module and Phase 1A dashboard are preserved intact. `AudioCaptureEngine` directly extends the existing `MicrophoneInput` interface in `speech/SpeechContracts.kt`.

```text
com.nova.assistant
├── MainActivity.kt                              # Lifecycle, SCREEN_OFF, permission launcher, route host
├── speech/
│   ├── SpeechContracts.kt                       # Reused MicrophoneInput (+ WakeDetector, SpeechRecognizer, SpeechOutput)
│   └── audio/
│       ├── AudioCaptureConfig.kt                # 16 kHz / mono / PCM 16-bit / 20 ms / 5 s config
│       ├── AudioFrame.kt                        # Reusable frame container + AudioFrameMetrics
│       ├── AudioRingBuffer.kt                   # Bounded 5 s circular buffer with active zeroing on clear()
│       ├── AudioLevelCalculator.kt              # Zero-alloc RMS, peak, dBFS, normalized amp, clipping
│       ├── SilenceDetector.kt                   # Energy-based detector with calibration & hysteresis
│       ├── AudioCaptureState.kt                 # Immutable telemetry & UI state enums/data classes
│       ├── AudioCaptureEngine.kt                # AudioCaptureEngine (: MicrophoneInput) + PcmFrameSource seam
│       ├── AndroidAudioCaptureEngine.kt         # AudioRecord + AudioRecordingCallback + Dispatchers.IO loop
│       └── AudioCaptureViewModel.kt             # Permission state, global mic off, lifecycle/lock wipe
└── ui/
    ├── components/WaveformVisualizer.kt         # Real-data Compose Canvas waveform
    └── screens/
        ├── DiagnosticsScreen.kt                 # Added Audio Diagnostics navigation card + Phase 1B footer
        └── AudioDiagnosticsScreen.kt            # All 15 required live foreground mic controls & indicators
```

### Key Safety & Privacy Guards
- **Direct engine state check on cleanup:** `AudioCaptureViewModel` checks `engine.status.value` directly inside `syncPermissionState()`, `onScreenLeft()`, `onAppBackgrounded()`, and `onDeviceLocked()` so active capture is stopped and wiped immediately with no UI collector race window.
- **No duplicate instances / no auto-restart:** Atomic `isRunning.compareAndSet` guard prevents duplicate `AudioRecord` instances. Returning from background, unlocking, or re-enabling the global mic switch never auto-restarts recording.
- **OS silencing / interruption detection:** `AndroidAudioRecordSource` registers `AudioManager.AudioRecordingCallback` (API 29+) to detect `isClientSilenced`, immediately stops, releases `AudioRecord`, clears buffers, and reports `INTERRUPTED`.
- **Cooperative empty reads:** Calls `yield()` only when `readFrame` returns `0` to prevent busy-spinning without adding overhead on normal blocking PCM reads.
- **Zero persistence:** Raw audio is kept solely inside the bounded 5-second `AudioRingBuffer` (`80,000` `Short` samples = `160,000` bytes) and wiped via `buffer.fill(0)` on stop, cancel, backgrounding, lock, revocation, mic-off, error, and `onCleared()`. Zero disk writes, zero sample logging, zero network transmission.

---

## 2. Audio Configuration

| Parameter | Value |
| --- | --- |
| Audio source | `MediaRecorder.AudioSource.MIC` |
| Sample rate | `16,000 Hz` |
| Channel | `MONO` (`CHANNEL_IN_MONO`, 1 channel) |
| Encoding | `PCM 16-bit` (`ENCODING_PCM_16BIT`, 2 bytes/sample) |
| Frame duration | `20 ms` |
| Samples / frame | `320` |
| Bytes / frame | `640` |
| Native buffer size | `max(AudioRecord.getMinBufferSize(...), bytesPerFrame * 8)` (rejects `ERROR` / `ERROR_BAD_VALUE` / `<= 0`) |
| Ring buffer capacity | `5 s` = `80,000` samples (`160 KB` RAM) |
| UI telemetry rate | ~`25 FPS` (`40 ms` emit interval) |
| Silence detector | Energy-based only: `500 ms` ambient calibration, `8 dB` entry margin above floor (min `-48 dBFS`), `4 dB` hysteresis, `300 ms` min silence duration |
| Level units | Digital `dBFS` (floor `-96.0 dBFS`, NOT calibrated SPL) |

---

## 3. Changed & Added Files

### Gradle / Manifest
- `gradle/libs.versions.toml` *(added `kotlinx-coroutines-test`, Compose UI test deps)*
- `app/build.gradle.kts` *(version bumped to `0.2.0-phase1b` / `versionCode = 2`, added test deps)*
- `app/src/main/AndroidManifest.xml` *(added `android.permission.RECORD_AUDIO` only)*

### Production Kotlin
- `app/src/main/java/com/nova/assistant/MainActivity.kt`
- `app/src/main/java/com/nova/assistant/speech/SpeechContracts.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioCaptureConfig.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioFrame.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioRingBuffer.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioLevelCalculator.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/SilenceDetector.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioCaptureState.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioCaptureEngine.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AndroidAudioCaptureEngine.kt`
- `app/src/main/java/com/nova/assistant/speech/audio/AudioCaptureViewModel.kt`
- `app/src/main/java/com/nova/assistant/ui/components/WaveformVisualizer.kt`
- `app/src/main/java/com/nova/assistant/ui/screens/DiagnosticsScreen.kt`
- `app/src/main/java/com/nova/assistant/ui/screens/AudioDiagnosticsScreen.kt`

### Tests & Report
- `app/src/test/java/com/nova/assistant/speech/audio/AudioProcessingTest.kt` *(6 tests)*
- `app/src/test/java/com/nova/assistant/speech/audio/AudioCaptureViewModelTest.kt` *(5 tests)*
- `app/src/androidTest/java/com/nova/assistant/diagnostics/DiagnosticsDashboardTest.kt` *(1 Compose end-to-end scroll & interaction test)*
- `docs/benchmarks/phase1b_audio_foundation_report.md` *(this report)*

---

## 4. Permission & Merged Manifest Audit

Inspected `app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml`:

- **App-declared permissions:** ONLY `android.permission.RECORD_AUDIO`.
- **Auto-merged AndroidX permission:** `com.nova.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature` protection level).
- **Absent sensitive permissions:** No `INTERNET`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `READ_SMS`, `READ_CALL_LOG`, `FOREGROUND_SERVICE_MICROPHONE`, or `POST_NOTIFICATIONS`.
- **Backup policy:** `android:allowBackup="false"`, all domains excluded in `backup_rules.xml` and `data_extraction_rules.xml`.
- **Device grant check via `adb`:** `android.permission.RECORD_AUDIO: granted=false` (never auto-granted via `adb`).

*(Debug builds also include `androidx.compose.ui.tooling.PreviewActivity` and `androidx.activity.ComponentActivity` from `debugImplementation` Compose tooling/test-manifest artifacts.)*

---

## 5. Automated Verification Results & APK Size

| Check | Result | Details |
| --- | --- | --- |
| `.\gradlew.bat :app:assembleDebug` | **PASS** (exit 0) | `app-debug.apk`: **`29,998,236` bytes** (≈ `28.61 MiB`) |
| `.\gradlew.bat :app:testDebugUnitTest` | **PASS** (exit 0) | **18/18 passed** in `3 s` (`ExampleUnitTest`: 1, `DiagnosticsLogicTest`: 6, `AudioProcessingTest`: 6, `AudioCaptureViewModelTest`: 5) |
| `.\gradlew.bat :app:lintDebug` | **PASS** (exit 0) | **0 errors**, **0 code/resource warnings** (7 intentional dependency version hints) |
| `.\gradlew.bat :app:assembleDebugAndroidTest` | **PASS** (exit 0) | Test APK built cleanly |
| `adb shell am instrument` (`DiagnosticsDashboardTest`, `ExampleInstrumentedTest`) | **PASS** (exit 0) | **2/2 passed** in **`2.616 s`** on `vivo V2538` (API 36) |

### Unit Test Bug Caught & Fixed During Verification
- `AudioCaptureViewModelTest` caught a real lifecycle race condition where `onAppBackgrounded()` / `onDeviceLocked()` / `onScreenLeft()` / `syncPermissionState()` checked the mirrored `_uiState.value.isBusy` instead of `engine.status.value` directly. Fixed so cleanup always stops an active engine immediately.
- Added cooperative `yield()` on transient empty reads (`readCount == 0`) inside `AndroidAudioCaptureEngine` to avoid busy-spinning.

---

## 6. Physical Device Observations (`vivo V2538`, Android 16 / API 36)

| Metric | Observed Value | Context |
| --- | --- | --- |
| Install (`app-debug.apk` & test APK) | `Success` | No OEM restriction encountered |
| Cold launch (`am start -W`) | `1064 ms` | `LaunchState: COLD`, `Status: ok` |
| Crash logs (`AndroidRuntime:E`, `System.err:W`) | None | Zero errors |
| Live `MemAvailable` (diagnostics UI) | `1.75 GiB` | `75%` RAM used (`Normal`, threshold `216 MiB`) |
| Idle app `TOTAL PSS` | `104,123 kB` (≈ `101.7 MiB`) | `dumpsys meminfo com.nova.assistant` |
| Idle app `TOTAL RSS` | `240,726 kB` (≈ `235.1 MiB`) | Includes shared Compose/ART pages |
| Idle app `TOTAL SWAP PSS` | `491 kB` | Negligible |
| Heap / Graphics PSS | Java `15,772 kB`, Native `11,228 kB`, Graphics `26,374 kB` | Idle on diagnostics screen |
| Transient startup CPU (`top -n 1 -b`) | `20.6%` | Single snapshot 3 s after cold launch (not sustained active-capture CPU) |

*Note: Active-capture CPU and active-capture RAM measurements require the user to approve the `RECORD_AUDIO` permission dialog and run live capture on the physical device.*

---

## 7. Distinction Summary & Known Limitations

- **Host-verified:** Audio config/math/ring-buffer/silence-detector/lifecycle/interruption/error-recovery unit tests (18/18), `assembleDebug`, `lintDebug`, `assembleDebugAndroidTest`, merged manifest audit.
- **Hardware-verified:** APK install, cold launch (`1064 ms`), `DiagnosticsDashboardTest` Compose UI scroll & interaction test (including `Power & Thermal`, `Permissions & Assistant Engines`, and privacy footer), idle memory snapshot, `RECORD_AUDIO` confirmed ungranted until user approves.
- **Untested / pending manual approval:** Real acoustic microphone capture, permission dialog UX, repeated denial / one-time permission / Settings return, OriginOS 6 privacy toggle, incoming-call interruption, active-capture CPU/RAM, and 10× repeated capture sessions.
- **Known limitations:**
  1. Energy-based silence detection only measures digital signal level (dBFS) — it cannot distinguish speech from loud ambient noise.
  2. `dBFS` is uncalibrated digital level, not environmental SPL.
  3. Foreground-only capture while `Audio Diagnostics` is visible (no background service, wake word, STT, LLM, TTS, calling, or SMS by design).
  4. `top -n 1 -b` snapshot was taken 3 s after cold launch rather than steady-state idle or active capture.

---

## 8. Manual Physical Device Test Checklist (`vivo V2538`)

Open **Nova → Audio Diagnostics** on the phone and approve the microphone permission prompt manually when prompted. Do **not** record private speech; note only behavior/levels.

- [ ] **Permission denial:** Tap `Start Mic Test`, tap **Deny** → verify status shows `Denied`, dashboard remains usable, no crash.
- [ ] **Repeated denial / Settings:** Deny again → verify `Open Android App Settings` button appears; return without granting → still disabled.
- [ ] **Grant & one-time permission:** Approve (`While using the app` or `Only this time`) → verify live capture starts, `LISTENING — MICROPHONE ACTIVE` banner shows.
- [ ] **Quiet room / Silence:** Verify waveform stays near baseline, energy indicator reads `Calibrating...` (~0.5 s) then `Silence`, silence duration increments.
- [ ] **Normal speech:** Count `1–5` softly → verify waveform moves in sync with real voice, dBFS rises, energy indicator switches to `Audio Activity`.
- [ ] **Loud speech / Clipping:** Speak loudly or clap near mic → verify peak hold updates and `CLIPPING` alert triggers if signal hits full scale.
- [ ] **Background noise:** Test near fan/traffic → verify calibration adapts threshold and note false activity (expected with energy-based detection).
- [ ] **Start and Stop:** Press `Stop` → verify waveform flattens, buffer drops to `0/80000`, status returns to `Stopped`, duration freezes/resets cleanly.
- [ ] **Screen lock:** While listening, press power button to lock → unlock → verify capture stopped automatically and did **not** auto-restart.
- [ ] **App backgrounding:** While listening, swipe Home / switch apps → return → verify capture stopped automatically and buffer wiped (`0/80000`).
- [ ] **Microphone privacy toggle:** Pull down Quick Settings and turn **Mic access** off while listening → verify capture reports interrupted/silenced or reads zero/error safely without crashing.
- [ ] **Audio interruption:** Trigger another mic-using app or incoming call while listening → verify Nova stops and does not auto-restart.
- [ ] **10× repeated sessions:** Start → wait 3 s → Stop ten times in a row → verify `Sessions Started` reaches `10`, `Read Errors` stays `0`, zero freezes or crashes.
