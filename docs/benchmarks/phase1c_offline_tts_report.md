# Project Nova — Phase 1C Engineering Report
## Offline Text-to-Speech and Audio Coordination

- **Date:** 2026-12-26
- **Workspace:** `C:\Nova`
- **Baseline Git checkpoint:** `63f741e` (Phase 1B.2)
- **App version:** `0.3.0-phase1c` (`versionCode = 4`, `com.nova.assistant`)
- **Test device:** `vivo V2538` (Android 16 / API 36, OriginOS 6, Qualcomm SM7750, Adreno 722, 8 logical CPU cores, `7.14 GiB` kernel-visible RAM) — device serial intentionally omitted.
- **Scope boundary:** Offline Android `TextToSpeech` and mutual-exclusion audio coordination only. No Whisper, wake-word detection, LLM inference, calling, or SMS.

---

## 1. Architecture Decisions

Phase 1C extends the existing `SpeechOutput` contract in `app/src/main/java/com/nova/assistant/speech/SpeechContracts.kt` without duplicating interfaces or introducing cloud/network dependencies.

| Component | Path | Responsibility |
| --- | --- | --- |
| `AudioCoordinator` | `speech/coordination/AudioCoordinator.kt` | Thread-safe plain-Kotlin mutual-exclusion state machine (`IDLE`, `LISTENING`, `SPEAKING`, `STOPPING`, `INTERRUPTED`, `ERROR`). Blocks mic acquisition while speaking/stopping; stops mic and clears buffers before speaking; requests/releases transient audio focus; never auto-restarts mic. |
| `SpeechOutputEngine` / `SpeechCallbackListener` / `AudioFocusController` | `speech/tts/SpeechOutputEngine.kt` | Contracts extending `SpeechOutput` with lifecycle, voice/rate/pitch return-value checks, callbacks, and permission-free audio focus control. |
| `AndroidTextToSpeechEngine` & `AndroidAudioFocusController` | `speech/tts/AndroidTextToSpeechEngine.kt` | Native `android.speech.tts.TextToSpeech` wrapper (`USAGE_ASSISTANT`, `CONTENT_TYPE_SPEECH`, `UtteranceProgressListener`, init timeout, return-value verification including `instance.voice?.name`, safe shutdown) plus `AUDIOFOCUS_GAIN_TRANSIENT` and `ACTION_AUDIO_BECOMING_NOISY` (no `READ_PHONE_STATE` or Bluetooth permissions). |
| `OfflineVoiceResolver` | `speech/tts/OfflineVoiceResolver.kt` | Strict offline filter (`isNetworkConnectionRequired == false && isInstalled`). Default English order: `en-IN` → other `en-*` → text-only mode with setup instructions. Sorts `en-IN`, `en-*`, `ta-*` first for UI visibility. Separate Tamil helper never falls back to English. |
| `VoiceDescriptor` | `speech/tts/VoiceDescriptor.kt` | Immutable voice metadata (`isOfflineEligible`, `qualityLabel`). Never infers gender from voice names. |
| `SpeechOutputConfig` | `speech/tts/SpeechOutputConfig.kt` | Defaults (`rate = 0.95f` clamped `0.50..1.50`, `pitch = 1.00f` clamped `0.70..1.30`, NaN-safe), init timeout (`8_000 ms`), 30-run benchmark config, 8 predefined playback-only utterances (5 EN, 2 TA pilot, 1 Tanglish pilot). |
| `SpeechLatencyTracker` | `speech/tts/SpeechLatencyTracker.kt` | Tracks cold init, `request → onStart`, completion duration, `stop → callback`, and warm benchmark median/P95. Distinguishes Android callbacks from acoustic/audible onset. |
| `SpeechOutputState` | `speech/tts/SpeechOutputState.kt` | Immutable UI state (`TtsInitState`, `SpeechPlaybackState`, `AirplaneModeVerification`, `SpeechLatencyMetrics`, `SpeechOutputUiState`). |
| `SpeechOutputViewModel` | `speech/tts/SpeechOutputViewModel.kt` | Coordinates `AudioCoordinator`, `AudioFocusController`, `stopMicrophoneAndClear`, unique `nova-<UUID>` utterance IDs, stale-callback drop, 30-run benchmark, and clears temporary custom text on `onCleared()`. |
| `VoiceDiagnosticsScreen` | `ui/screens/VoiceDiagnosticsScreen.kt` | Dark-themed Compose screen exposing all 20 Phase 1C controls/indicators, coordination event detail, offline policy counts, airplane-mode check toggle, non-persisted custom input, and playback-only privacy notice. |
| `MainActivity` | `MainActivity.kt` | Adds `NovaRoute.VOICE_DIAGNOSTICS`, shares one `AudioCoordinator` across mic & TTS, stops both on background/pause/screen-off/lock, and fixes `permissionLauncher` edge case to avoid misreporting granted permission as denied when mic acquisition is blocked. |
| `DiagnosticsScreen` | `ui/screens/DiagnosticsScreen.kt` | Adds `Voice Diagnostics` navigation card and updates Phase 1C privacy footer text. |

### Key Safeguards
- **No silent network fallback or auto-download:** Voices with `isNetworkConnectionRequired == true` or `KEY_FEATURE_NOT_INSTALLED` are rejected unconditionally.
- **Stale callback & race protection:** Both `AndroidTextToSpeechEngine` and `SpeechOutputViewModel` match `utteranceId` against `activeUtteranceId`. Duplicate `Speak` requests while speaking/preparing are rejected.
- **Zero persistence of user text:** Custom text lives strictly in memory and is cleared on `onCleared()`. Test utterances are playback-only and never routed to any command parser or phone executor.
- **No `READ_PHONE_STATE`:** Interruption handling relies on `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT`) and `AudioManager.ACTION_AUDIO_BECOMING_NOISY`.

---

## 2. Installed Speech Engine & Device Voice Status

Queried via `adb shell cmd package query-services -a android.intent.action.TTS_SERVICE` on the `vivo V2538` (**hardware-verified**):

- **Services found:** `1`
- **Default engine:** `com.google.android.tts` (`com.google.android.apps.speech.tts.googletts.service.GoogleTtsService`, `isDefault=true`, `enabled=true`, `directBootAware=true`)
- **Version:** `googletts.google-speech-apk_20261123.02_p0.1028560934` (`versionCode=210704080`, `minSdkVersion=32`, `targetSdkVersion=36`)
- **Installed splits:** `split_config.arm64_v8a.apk`, `split_config.en.apk`, `split_config.xxhdpi.apk`

### Voice & Language Availability
- **Online & offline (airplane mode) English playback:** Confirmed working by user on `V2538` (**hardware-verified manual qualitative**).
- **Exact voice counts & Tamil (`ta-IN`) pilot:** Exact UI counts (`Selected Voice`, `en-IN / en / ta-IN`, `Offline / Network Rejected / Missing`) and Tamil/Tanglish pronunciation observations were not recorded numerically during the manual session and remain **pending numeric capture**.

---

## 3. Build Outputs & APK Sizes

All variants built cleanly with `AGP 9.5.3` built-in Kotlin (`2.2.10`), Compose BOM `2026.08.00`, `compileSdk = 37`, `targetSdk = 37`, `minSdk = 28` (**host-verified**):

| APK | Size (bytes) | Size (MiB) | Notes |
| --- | ---: | ---: | --- |
| `app-debug.apk` | `30,503,524` | `29.09` | Debuggable, `ENABLE_PROFILING_CONTROLS = true` |
| `app-profileable.apk` | `23,154,492` | `22.08` | Non-debuggable, profileable, unminified |
| `app-profileableR8.apk` | `2,374,517` | `2.26` | Non-debuggable, profileable, R8 enabled (`+0.47 MiB` vs Phase 1B.2 `1.79 MiB`) |
| `app-debug-androidTest.apk` | `2,540,099` | `2.42` | Instrumentation tests |

- **Signing certificate SHA-256 (verified identical across `debug` and `profileableR8`):** `ffc5dd2b92dabb3c5a5107cc4f65009b39f70d6a887aaf402a61fa129c66f7ad`

---

## 4. Permission & Privacy Audit

Merged manifests inspected for `debug`, `profileable`, and `profileableR8` (**host-verified**):

- **Declared permissions:**
  - `android.permission.RECORD_AUDIO` (foreground mic test only; preserved `granted=true`, `USER_SET` across in-place installs)
  - `com.nova.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature` level)
- **Manifest `<queries>`:**
  - `android.intent.action.TTS_SERVICE` only
- **Backup & extraction:** `android:allowBackup="false"`, `dataExtractionRules`, and `fullBackupContent` configured.
- **Profileable variants:** `<profileable android:shell="true" />`, non-debuggable (`android:debuggable` absent).
- **Absent sensitive permissions:** Zero `INTERNET`, `READ_PHONE_STATE`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, Bluetooth, or location permissions.
- **Logging & storage:** No speech content logged, no raw audio persisted, no analytics/cloud SDKs, no persistent custom text.

---

## 5. Automated Test & Lint Results

| Suite | Environment | Result | Notes |
| --- | --- | --- | --- |
| `:app:testDebugUnitTest` | Host JVM | **33 / 33 PASS** (`0` fail, `0` error, `0` skip) | Includes new `SpeechOutputTest` (13 tests covering init success/failure/timeout, offline filter & network/missing-data rejection, `en-*` fallback, Tamil no-English fallback, empty input rejection, mutual exclusion & no auto-mic restart, duplicate Speak drop, stale callbacks, audio focus rejection, interruption + `stop → callback` latency, rate/pitch clamping & NaN reset, `onCleared()` shutdown & custom text wipe, warm benchmark median/P95, tracker edge cases) plus all prior Phase 1A/1B/1B.1/1B.2 tests. |
| `:app:lintDebug` | Host | **0 errors, 2 warning categories** | Routine `GradleDependency` and `NewerVersionAvailable` notices only. |
| `lintVitalProfileable` / `lintVitalProfileableR8` | Host | **PASS** | Ran cleanly after final `VoiceDiagnosticsScreen` edit. |
| `ExampleInstrumentedTest` | `vivo V2538` | **PASS** | Total suite `7.218 s` (`OK (4 tests)`). |
| `DiagnosticsDashboardTest` | `vivo V2538` | **PASS** | Verified header, `SIMULATION`, Refresh, Audio Diagnostics, Voice Diagnostics, Power & Thermal, Permissions & Engines, and Privacy footer. |
| `AudioDiagnosticsUiTest` | `vivo V2538` | **PASS** | Verified independent waveform update, mode `D` telemetry freeze, and active Stop control. |
| `VoiceDiagnosticsUiTest` | `vivo V2538` | **PASS** | Verified Speak, Engine/Offline policy, `Coordination Event` (`Audio idle`), Reset Voice Settings, EN/Tanglish utterances, `310 ms` cold init display, `Run 30x Benchmark`, and Privacy footer. |

> **Test-caught fix:** During initial `VoiceDiagnosticsUiTest` execution on `V2538`, scrolling to `ENGINE & OFFLINE POLICY` left `Audio idle` below the viewport fold, and re-inspection revealed `DiagnosticRow("Coordination Event", uiState.coordinationDetail)` had not persisted on disk in `VoiceDiagnosticsScreen.kt`. Adding the row and scrolling directly to each target node fixed both and passed `4/4`.

---

## 6. Device Verification & Measurements (`vivo V2538`, `profileableR8`)

### Hardware-Verified Measurements (ADB)
| Metric | Measured Value | Status |
| --- | --- | --- |
| In-place install (`adb install -r`) | `Success` (no uninstall, no data clear; `RECORD_AUDIO` stayed `granted=true`) | Hardware-verified |
| Cold launch (`LaunchState: COLD`) | **`270 ms`** (`WaitTime: 274 ms`), zero R8 crash | Hardware-verified |
| Nova PSS (pre-TTS cold baseline) | **`57.6 MiB`** (`59,018 KB` PSS, `171,598 KB` RSS, `1,887 KB` Swap PSS) | Hardware-verified |
| Nova PSS (post-audio/TTS session) | **`70.4 MiB`** (`72,116 KB` PSS, `211,830 KB` RSS, `2,570 KB` Swap PSS) | Hardware-verified |
| `com.google.android.tts` PSS (active) | **`240.0 MiB`** (`245,735 KB` PSS, `272,408 KB` RSS, **`92,067 KB` / `89.9 MiB` Swap PSS**) | Hardware-verified |
| Thermal status (post-test) | `Thermal Status: 0` (NONE); battery `35.5 °C`, CPU0–7 `58.2–61.8 °C` (`mStatus=0`) | Hardware-verified |

> **Memory finding for ADR-001 / Phase 2:** On the `7.14 GiB` RAM `V2538`, `com.google.android.tts` consumes **`~240 MiB` PSS** (plus `~90 MiB` swapped) alongside Nova's **`~70 MiB` PSS** (**`~310 MiB` combined** before loading any ASR or LLM weights). Factor this resident TTS overhead into future memory budgets.

### Hardware-Verified Manual Checks (User Confirmation)
- **Task 1 — Audio Diagnostics R8 integrity (UI metrics, no logcat dependency):** Confirmed working by user on `V2538` `profileableR8`.
- **Voice Diagnostics — normal (online) playback:** Confirmed working by user on `V2538` `profileableR8`.
- **Voice Diagnostics — offline (airplane mode) playback:** Confirmed working by user on `V2538` `profileableR8`.

---

## 7. Verification Status Matrix & Remaining Limitations

| Item | Status |
| --- | --- |
| Builds (`debug`, `profileable`, `profileableR8`, `debugAndroidTest`) | **Host-verified (PASS)** |
| Unit tests (`33/33`) & lint (`0` errors) | **Host-verified (PASS)** |
| Merged manifests & signing cert match | **Host-verified (PASS)** |
| Device instrumentation (`4/4` on `V2538`) | **Hardware-verified (PASS)** |
| `profileableR8` in-place install, cold launch (`270 ms`), PSS & thermal | **Hardware-verified (PASS)** |
| Task 1 Audio Diagnostics R8 UI integrity | **Hardware-verified qualitative (user confirmed)** |
| Offline TTS playback in normal & airplane mode | **Hardware-verified qualitative (user confirmed)** |
| Numeric `Cold Init`, `request → onStart`, `Completion`, `stop → callback`, 30-run warm benchmark median/P95 | **Pending numeric capture** |
| Active Nova & `com.google.android.tts` CPU % during 30-run benchmark | **Pending measurement** |
| Exact offline voice inventory (`en-IN`, `en-*`, `ta-IN`, rejected network count, missing data count) | **Pending numeric capture** |
| Tamil (`ta-IN`) & Tanglish pronunciation quality assessment | **Pending manual observation** |
| Audible speaker onset latency (acoustic measurement, distinct from `UtteranceProgressListener` callbacks) | **Untested** |
| Dedicated interruption checks (incoming call, BT/headphone disconnect, screen lock mid-speech, rapid Speak/Stop spam) | **Pending dedicated manual test** |
| Prior Phase 1B.2 `NovaAudioMetrics` logcat silence in `profileableR8` | **Unchanged** (UI `Stream & Ring Buffer` metrics used instead of logcat) |

---

## 8. Changed Files in Phase 1C

- Modified:
  - `app/build.gradle.kts` (`versionCode = 4`, `versionName = "0.3.0-phase1c"`)
  - `app/src/main/AndroidManifest.xml` (`<queries>` for `android.intent.action.TTS_SERVICE`)
  - `app/src/main/java/com/nova/assistant/MainActivity.kt`
  - `app/src/main/java/com/nova/assistant/speech/SpeechContracts.kt`
  - `app/src/main/java/com/nova/assistant/ui/screens/DiagnosticsScreen.kt`
  - `app/src/androidTest/java/com/nova/assistant/diagnostics/DiagnosticsDashboardTest.kt`
- Added:
  - `app/src/main/java/com/nova/assistant/speech/coordination/AudioCoordinator.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/AndroidTextToSpeechEngine.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/OfflineVoiceResolver.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/SpeechLatencyTracker.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/SpeechOutputConfig.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/SpeechOutputEngine.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/SpeechOutputState.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/SpeechOutputViewModel.kt`
  - `app/src/main/java/com/nova/assistant/speech/tts/VoiceDescriptor.kt`
  - `app/src/main/java/com/nova/assistant/ui/screens/VoiceDiagnosticsScreen.kt`
  - `app/src/test/java/com/nova/assistant/speech/tts/SpeechOutputTest.kt`
  - `app/src/androidTest/java/com/nova/assistant/speech/tts/VoiceDiagnosticsUiTest.kt`
  - `docs/benchmarks/phase1c_offline_tts_report.md`

---

## 9. Readiness & Next Manual Test

Phase 1C offline Text-to-Speech and audio coordination foundation is complete and ready for the Git checkpoint. When ready for numeric benchmarking, run the **30x Benchmark** in **Voice Diagnostics** (both normal and airplane mode) and note the exact `Cold Init`, `Median / P95 Start`, `Stop → Callback`, voice counts (`en-IN / en / ta-IN`), and Tamil/Tanglish audio quality, plus run the dedicated interruption checks (incoming call, headset/BT disconnect, screen lock mid-speech).
