# Project Nova — Phase 1A Foundation Report

- **Date:** 2026-12-26
- **Phase:** 1A — Hardware-Aware Application Foundation
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*
- **Pilot Record:** [Pilot_checks.md](../Pilot_checks.md) *(device E1–E6 checks remain untested)*
- **Baseline Data:** [E0_device_baseline.md](E0_device_baseline.md) *(preserved unmodified)*
- **E0 Analysis:** [E0_engineering_analysis.md](E0_engineering_analysis.md)
- **ADR:** [ADR-001-inference-memory-strategy.md](../architecture/ADR-001-inference-memory-strategy.md) *(provisional)*

---

## 1. Files Created & Modified

### Documentation & Tooling
- `docs/benchmarks/E0_engineering_analysis.md` *(created)*
- `docs/architecture/ADR-001-inference-memory-strategy.md` *(created)*
- `scripts/e0_device_probe.ps1` *(modified — UTF-8/BOM-less output and single-quoted template fix without changing collected measurements)*
- `docs/benchmarks/phase1a_foundation_report.md` *(created — this report)*

### Gradle, Manifest, Resources
- `gradle/libs.versions.toml` *(modified — Compose BOM, Material 3, Lifecycle, Activity Compose, Kotlin Compose plugin)*
- `build.gradle.kts` *(modified — register `kotlin-compose` plugin alias)*
- `app/build.gradle.kts` *(modified — enable Compose & BuildConfig, set `versionName = "0.1.0-phase1a"`, keep single `:app` module, `compileSdk = 37`, `targetSdk = 37`, `minSdk = 28`, AGP built-in Kotlin)*
- `app/src/main/AndroidManifest.xml` *(modified — `allowBackup="false"`, add `MainActivity` `MAIN`/`LAUNCHER`)*
- `app/src/main/res/xml/backup_rules.xml` *(modified — exclude all domains)*
- `app/src/main/res/xml/data_extraction_rules.xml` *(modified — exclude all cloud-backup & device-transfer domains)*
- `app/src/main/res/values/themes.xml` & `values-night/themes.xml` *(modified — `android:Theme.Material.NoActionBar`)*
- `app/src/main/res/values/colors.xml` *(modified — dark background color only)*

### Kotlin Source (`com.nova.assistant`)
- `MainActivity.kt`
- `core/Clock.kt`
- `core/EngineContracts.kt`
- `core/DiagnosticsFormatting.kt`
- `diagnostics/DiagnosticsModels.kt`
- `diagnostics/DiagnosticsProvider.kt`
- `diagnostics/AndroidDiagnosticsProvider.kt`
- `diagnostics/DiagnosticsViewModel.kt`
- `speech/SpeechContracts.kt`
- `phone/PhoneContracts.kt`
- `chat/ChatContracts.kt`
- `ui/theme/NovaColors.kt`
- `ui/theme/NovaType.kt`
- `ui/theme/NovaTheme.kt`
- `ui/components/DiagnosticBadge.kt`
- `ui/components/DiagnosticSectionCard.kt`
- `ui/components/MemoryUsageBar.kt`
- `ui/screens/DiagnosticsScreen.kt`

### Unit Tests
- `app/src/test/java/com/nova/assistant/diagnostics/DiagnosticsLogicTest.kt` *(created — 6 tests)*

---

## 2. Dependency & Toolchain Versions

| Component | Version | Note |
| --- | --- | --- |
| Gradle Wrapper | `9.6.0` | Existing baseline |
| Android Gradle Plugin | `9.5.3` | Built-in Kotlin (no `org.jetbrains.kotlin.android` plugin) |
| Bundled Kotlin Plugin (`kotlin-gradle-plugin`) | `2.2.10` | Resolved via `:buildEnvironment` |
| Compose Compiler Plugin (`org.jetbrains.kotlin.plugin.compose`) | `2.2.10` | Matched exactly to AGP `9.5.3` bundled Kotlin |
| Compose BOM (`androidx.compose:compose-bom`) | `2026.08.00` | Matches `compileSdk 37` cleanly |
| `androidx.activity:activity-compose` | `1.12.2` | Compose host activity + `enableEdgeToEdge` |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | `2.10.0` | ViewModel integration |
| `androidx.lifecycle:lifecycle-runtime-compose` | `2.10.0` | `collectAsStateWithLifecycle` |
| `androidx.core:core-ktx` | `1.17.0` | `ContextCompat.checkSelfPermission` |
| `junit:junit` | `4.13.2` | Host unit tests |
| `androidx.test.ext:junit` | `1.3.0` | Instrumented test runner dep |
| `androidx.test.espresso:espresso-core` | `3.7.0` | Instrumented test dep |
| `compileSdk` / `targetSdk` / `minSdk` | `37` / `37` / `28` | Retained from Phase 0C |
| `applicationId` / `namespace` | `com.nova.assistant` | `versionCode = 1`, `versionName = "0.1.0-phase1a"` |

Unused AppCompat and MDC XML libraries were removed for a lean pure-Compose Material 3 dependency graph.

---

## 3. Architecture Decisions

- **Single `:app` module preserved** with clear package separation (`core`, `diagnostics`, `speech`, `phone`, `chat`, `ui/theme`, `ui/components`, `ui/screens`).
- **Hardware isolation:** `AndroidDiagnosticsProvider` implements `DiagnosticsProvider`; `DiagnosticsViewModel` exposes immutable `StateFlow<DiagnosticsUiState>` with zero Android framework imports in formatting/presentation logic (`DiagnosticsFormatting`, `DiagnosticsUiState.fromSnapshot`).
- **API-level guards:**
  - `Build.SOC_MANUFACTURER` / `Build.SOC_MODEL` guarded at API 31 (`Build.VERSION_CODES.S`).
  - `ActivityManager.MemoryInfo.advertisedMem` guarded at API 34 (`Build.VERSION_CODES.UPSIDE_DOWN_CAKE`).
  - `PowerManager.currentThermalStatus` guarded at API 29 (`Build.VERSION_CODES.Q`).
- **No fabricated values:** Missing/unknown metrics render as `Unavailable`; unimplemented engines (Wake-Word, STT, Local LLM, Offline TTS) render as `Not configured`.
- **Chat isolation:** `chat/ChatContracts.kt` holds zero dependency on `phone/`.
- **Provisional inference & memory policy:** Documented in [ADR-001](../architecture/ADR-001-inference-memory-strategy.md); model selection remains provisional until E1–E3 complete.

---

## 4. Build, Test, Lint & APK Results

Executed from `C:\Nova` (`JAVA_HOME` = JBR 25.0.4.1, `ANDROID_HOME` = Android SDK):

| Check | Result | Details |
| --- | --- | --- |
| `.\gradlew.bat :app:assembleDebug` | **PASS** (exit 0) | Initial clean Compose build `4m 8s`; incremental rebuild `1m 5s` |
| `.\gradlew.bat :app:testDebugUnitTest` | **PASS** (exit 0) | **7/7 passed** (`DiagnosticsLogicTest`: 6/6, `ExampleUnitTest`: 1/1; 0 failed, 0 skipped) |
| `.\gradlew.bat :app:lintDebug` | **PASS** (exit 0) | **0 errors**, 6 dependency version hints (`GradleDependency`: 5, `NewerVersionAvailable`: 1); **0 code/resource warnings** after fixing `ModifierParameter` and removing 3 unused colors |
| **Debug APK path** | `app/build/outputs/apk/debug/app-debug.apk` | **`30,185,790` bytes** (≈ `28.79 MiB` / `30.19 MB`, includes Compose debug tooling) |

### Unit Test Coverage (`DiagnosticsLogicTest`)
1. `memoryUnitConversion_formatsGiBMiBAndStorageAccurately`
2. `missingDiagnosticValues_renderAsUnavailable`
3. `batteryPercentageCalculation_handlesValidAndInvalidInputs`
4. `lowMemoryStatePresentation_andUsedFractionCalculation`
5. `diagnosticRefresh_updatesValuesAndIncrementsCount`
6. `initialAssistantEngineStatus_allNotConfiguredAndSimulationMode`

---

## 5. Privacy & Merged Manifest Audit

Inspected `app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml`:

- **Permissions present:** ONLY `com.nova.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature` protection level, added by AndroidX Core).
- **Sensitive permissions absent:** No `INTERNET`, `RECORD_AUDIO`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `READ_SMS`, or `READ_CALL_LOG`.
- **Backup & extraction:** `android:allowBackup="false"`, `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude all domains (`root`, `file`, `database`, `sharedpref`, `external`).
- **Identifiers:** Zero calls to serial number, IMEI, Android ID, MAC address, or account APIs.
- **Activities:** `com.nova.assistant.MainActivity` (`exported="true"`, `MAIN` + `LAUNCHER`). Debug builds also include AndroidX `PreviewActivity` from `debugImplementation("androidx.compose.ui:ui-tooling")`.
- **No analytics, telemetry, cloud SDKs, or AI/audio runtime code.**

---

## 6. Physical Device Verification (`vivo V2538`, Android 16 / API 36)

*(Device serial intentionally omitted per `AGENTS.md` privacy rules.)*

| Check | Status | Observed Output |
| --- | --- | --- |
| `adb devices` count | **PASS** | 1 authorized physical device (`V2538`, API `36`) |
| `adb install -r app-debug.apk` | **PASS** | `Performing Streamed Install` → `Success` (no OEM block) |
| Cold launch (`am start -W`) | **PASS** | `Status: ok`, `LaunchState: COLD`, `TotalTime: 1158 ms`, `topResumedActivity`: `com.nova.assistant/.MainActivity` |
| Fatal / crash log check | **PASS** | Zero entries in `AndroidRuntime:E` / `System.err:W` |
| Refresh behavior | **PASS** | Refresh counter incremented live (`#1` → `#2` → `#4`) with updated timestamps (`09:22:30` → `09:22:38` → `09:22:54`) and live RAM changes |

### Live Device Values vs E0 Baseline

| Metric | E0 Baseline (`adb`) | Live App (UI Dump) | Notes |
| --- | --- | --- | --- |
| Manufacturer / Model | `vivo` / `V2538` | `vivo` / `V2538` | Exact match |
| Android / API | `16` / `36` | `Android 16 (API 36)` | Exact match |
| CPU Arch / Cores | `arm64-v8a` / `8` | `arm64-v8a` / `8 logical cores` | Exact match |
| SoC Manufacturer / Model | `QTI` / `SM7750` | `QTI` / `SM7750` | Exact match |
| Advertised Memory | *(not in E0)* | `7.45 GiB` | `8,000,000,000` decimal bytes (`8 GB`) formatted as GiB |
| Kernel Total Memory | `7,487,348 kB` (`7.14 GiB`) | `7.14 GiB` | Exact match |
| Available Memory | `1.66 GiB` | `1.40–1.53 GiB` (across refreshes) | Expected dynamic variance with app & background services |
| Low-Memory Status / Threshold | *(not in E0)* | `Normal` / `216 MiB` | Live `ActivityManager.MemoryInfo` |
| Available Internal Storage | `114G` (`df -h`, binary GiB) | `124.1 GB` (decimal GB) | Expected unit difference (`114 GiB ≈ 122.4 GB` decimal) |

---

## 7. Distinction Summary & Remaining Limitations

- **Host-verified:** Compose + Material 3 integration, Kotlin `2.2.10` / AGP `9.5.3` compatibility, `assembleDebug`, 7/7 unit tests, `lintDebug` (0 errors, 0 code/resource warnings), merged manifest audit, `e0_device_probe.ps1` PowerShell syntax fix.
- **Hardware-verified:** Streamed APK install, cold launch (`1158 ms`), `Device & Compute` and `Memory & Storage` cards rendered live values matching E0, refresh counter and live RAM updated without crashes.
- **Untested / limitations:**
  1. Lower cards (`Power & Thermal`, `Permissions & Assistant Engines`, `Privacy & Safety Boundary`) were not scrolled into view via `adb shell input` (OriginOS 6 ignores injected input events without OEM security debugging enabled; **manual swipe check needed on device**).
  2. Instrumented tests (`:app:connectedDebugAndroidTest`) were not run.
  3. No real runtime permissions, microphone capture, wake-word (`sherpa-onnx`), STT (`whisper.cpp`), LLM (`llama.cpp`), TTS check, calling, or SMS exist yet (by design in Phase 1A).
  4. 6 dependency-version lint hints remain intentionally pinned to avoid breaking `compileSdk 37` / AGP `9.5.3` Kotlin `2.2.10` compatibility.
  5. Debug APK is `28.79 MiB` due to Compose debug tooling (`ui-tooling`); release APK size is not yet measured.
  6. Note on `build.gradle.kts` `targetSdk`: currently `37`, while pilot device runs API `36`.

### Next Manual Test

1. Visually scroll down on the `V2538` inside Nova to verify **Power & Thermal** (battery %, charging state, thermal status), **Permissions & Assistant Engines** (`Microphone: Not granted`, all 4 engines: `Not configured`), and the privacy footer render cleanly.
2. Confirm `Refresh Diagnostics` updates the timestamp, counter, and live memory/battery values after backgrounding/reopening the app.
3. Proceed to Phase 1B (one isolated engine/feasibility check at a time: offline TTS voices, `SEND_SMS` eligibility without sending, `VoiceInteractionService` vs FGS on OriginOS 6, then E1–E3 benchmarks).
