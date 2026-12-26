# Project Nova — Phase 0C Completion Report

- **Date:** 2026-12-26
- **Phase:** 0C — Workspace Integration and Baseline Build
- **Primary Workspace:** `C:\Nova`
- **Source Project Preserved Untouched:** `C:\Users\zakhi\AndroidStudioProjects\Nova`
- **Baseline Git Commit:** `7ab4cf99265f2fc37aa6271e9fed6c0f2245f448` (`main` branch, 46 files)
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*
- **Pilot Record:** [Pilot_checks.md](../Pilot_checks.md) *(all device checks remain untested)*

---

## 1. Installed Environment Versions

Phase 0 environment verification previously reported **14 PASS, 2 WARN, 0 FAIL**. Host toolchain versions confirmed during Phase 0C:

| Component | Version / Path | Verification |
| --- | --- | --- |
| OS | Windows 11 10.0 amd64 | Verified (`gradlew.bat --version`) |
| Android Studio | `2026.2.3` (`AI-262.10968.63.2623.17261753`) | Verified (`build.txt`) |
| JDK / Launcher JVM | OpenJDK `25.0.4.1` (JetBrains Runtime `C:\Program Files\Android\Android Studio\jbr`) | Verified (`java -version`, `gradlew.bat --version`) |
| Android SDK Platforms | `android-36`, `android-37.0` (`C:\Users\zakhi\AppData\Local\Android\Sdk`) | Verified (SDK directory inspection) |
| Build-Tools | `36.0.0` | Verified (SDK directory inspection) |
| Android NDK | `30.0.16248370` | Verified (SDK directory inspection) |
| CMake | `4.4.5` | Verified (SDK directory inspection) |
| Git | `2.56.1.windows.2` (`C:\Program Files\Git\cmd\git.exe`) | Verified (`git --version`) |
| ADB | `1.0.41` | Reported by prior Phase 0 audit |
| `JAVA_HOME` / `ANDROID_HOME` | Configured in Windows User environment variables | Verified (`[Environment]::GetEnvironmentVariable`) |

> Note: The Antigravity shell session started before the User environment variables were refreshed, so commands passed `JAVA_HOME`, `ANDROID_HOME`, and the explicit `git.exe` path inline. Restarting the IDE/terminal will allow shells to inherit them automatically.

---

## 2. Workspace Integration & Project Structure

The existing Android Studio project was copied into `C:\Nova` with **zero filename conflicts**, **no overwritten files**, and **no deletions** in the original project directory. Excluded directories: `.gradle`, `.idea`, `build`, `captures`, `.externalNativeBuild`, `.cxx`. `local.properties` was copied for local builds and is excluded from Git.

Single `:app` module architecture is preserved:

```text
C:\Nova\
├── AGENTS.md
├── START_HERE.md
├── .gitignore                        # Enhanced for Nova (models, keys, data, builds)
├── build.gradle.kts                  # Top-level Gradle build file
├── settings.gradle.kts               # rootProject.name = "Nova", include(":app")
├── gradle.properties                 # Parallel, config cache, build cache enabled
├── gradlew / gradlew.bat
├── local.properties                  # Local only (gitignored)
├── gradle/
│   ├── gradle-daemon-jvm.properties  # toolchainVersion = 25
│   ├── libs.versions.toml
│   └── wrapper/
│       ├── gradle-wrapper.jar
│       └── gradle-wrapper.properties # Gradle 9.6.0
├── app/
│   ├── .gitignore
│   ├── build.gradle.kts              # Single :app module
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── java/com/nova/assistant/   # Empty (no Activity yet)
│       │   ├── keepRules/rules.keep
│       │   └── res/
│       ├── test/java/com/nova/assistant/ExampleUnitTest.kt
│       └── androidTest/java/com/nova/assistant/ExampleInstrumentedTest.kt
├── docs/
│   ├── Nova_Requirements_v1.md
│   ├── Pilot_checks.md
│   ├── architecture/ADR-000-template.md
│   ├── benchmarks/
│   │   ├── README.md
│   │   └── phase0_completion_report.md
│   └── plans/phase0_phase1_engineering_plan.md
└── scripts/
    ├── check_elf_alignment.ps1
    ├── e0_device_probe.ps1
    └── verify_env.ps1
```

---

## 3. Compatibility Validation

| Setting | Observed Value | Notes |
| --- | --- | --- |
| Gradle Wrapper | `9.6.0` (`gradle-9.6.0-bin.zip`, SHA-256 pinned) | Compatible with JDK 25 daemon JVM |
| Android Gradle Plugin (AGP) | `9.5.3` | Uses built-in Kotlin support (no separate `kotlin-android` plugin) |
| Kotlin (Gradle embedded) | `2.3.21` | Reported by `gradlew.bat --version` |
| Kotlin (`kotlin-stdlib` resolved) | `2.2.10` | Resolved in `:app:debugCompileClasspath` via AGP 9.5.3 |
| Compose configuration | **Not configured** | Imported project uses AppCompat/Material Components template (`androidx.appcompat:1.6.1`, `com.google.android.material:1.10.0`), no `buildFeatures.compose`, no Compose BOM/compiler plugin, no `MainActivity.kt` |
| `compileSdk` | `37` (`release(37)`) | `android-37.0` SDK platform is installed; `Nova_Requirements_v1.md` targets Android 16 (API 36) |
| `targetSdk` | `37` | Pilot device target is Android 16 (API 36); confirm target pinning in Phase 1 |
| `minSdk` | `28` | Android 9+ |
| Application ID / Namespace | `com.nova.assistant` | `versionCode = 1`, `versionName = "1.0"` |
| Java compatibility | `JavaVersion.VERSION_11` (source & target) | Daemon JVM configured for Java 25 (`gradle/gradle-daemon-jvm.properties`) |

No source or Gradle version changes were required to achieve a green baseline build.

---

## 4. Baseline Verification Results

All commands were executed from `C:\Nova` with `JAVA_HOME` and `ANDROID_HOME` configured:

| Command | Exit Code | Duration | Result |
| --- | --- | --- | --- |
| `.\gradlew.bat --version` | `0` | — | Passed (`Gradle 9.6.0`, `Kotlin 2.3.21`, `JVM 25.0.4.1`) |
| `.\gradlew.bat :app:assembleDebug` | `0` | `2m 6s` | `BUILD SUCCESSFUL` (32 actionable tasks) |
| `.\gradlew.bat :app:testDebugUnitTest` | `0` | `47s` | `BUILD SUCCESSFUL` (`ExampleUnitTest`: 1 test, 0 failures, 0 errors, 0 skipped) |
| `.\gradlew.bat :app:lintDebug` | `0` | `47s` | `BUILD SUCCESSFUL` (0 errors, 5 `GradleDependency` warnings) |

### Output Artifacts

- **Debug APK:** `C:\Nova\app\build\outputs\apk\debug\app-debug.apk` (`11,703,940` bytes ≈ 11.16 MB)
- **APK metadata:** `C:\Nova\app\build\outputs\apk\debug\output-metadata.json`
- **Unit test XML:** `C:\Nova\app\build\test-results\testDebugUnitTest\TEST-com.nova.assistant.ExampleUnitTest.xml`
- **Lint HTML report:** `C:\Nova\app\build\reports\lint-results-debug.html`
- **Lint SARIF report:** `C:\Nova\app\build\reports\lint-results-debug.sarif`

### Lint Summary (5 Warnings, 0 Errors)

All 5 warnings are `GradleDependency` notices in `gradle/libs.versions.toml`:

- `androidx.core:core-ktx`: `1.10.1` → `1.20.0`
- `androidx.test.ext:junit`: `1.1.5` → `1.3.0`
- `androidx.test.espresso:espresso-core`: `3.5.1` → `3.7.0`
- `androidx.appcompat:appcompat`: `1.6.1` → `1.8.0`
- `com.google.android.material:material`: `1.10.0` → `1.14.0`

### Merged Manifest Check (`AGENTS.md`)

Inspected `C:\Nova\app\build\intermediates\merged_manifest\debug\processDebugMainManifest\AndroidManifest.xml`:

- **Permissions:** Only `com.nova.assistant.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (`signature` protection level, added automatically by AndroidX Core).
- **Sensitive permissions:** None (`INTERNET`, `RECORD_AUDIO`, `READ_CONTACTS`, `CALL_PHONE`, `SEND_SMS`, `READ_SMS`, `READ_CALL_LOG`, etc. are all absent).
- **Components:** Only AndroidX `InitializationProvider` and `ProfileInstallReceiver`. No launcher `<activity>` is declared yet.
- **Note:** `android:allowBackup="true"` is present from the template default.

---

## 5. Version Control Checkpoint

- Initialized Git repository at `C:\Nova\.git` on branch `main`.
- Enhanced `.gitignore` to exclude:
  - Build outputs (`build/`, `**/build/`, `*.apk`, `*.aab`, `*.dex`, `*.hprof`, `.cxx/`, `.externalNativeBuild/`)
  - Local config (`local.properties`)
  - Gradle & IDE caches (`.gradle/`, `.idea/`, `*.iml`)
  - Signing keys & credentials (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.key`, `keystore.properties`, `signing.properties`, `credentials.json`, `google-services.json`, `.env*`, `*.secret`)
  - Model weights (`models/`, `*.gguf`, `*.ggml`, `*.onnx`, `*.ort`, `*.tflite`, `*.pt`, `*.pth`, `*.safetensors`, `*.task`, `*.bin`)
  - Private data/recordings/logs (`recordings/`, `private/`, `local-data/`, audio extensions, `*.vcf`, `*.log`)
- Verified `git status --short --ignored` excludes `.gradle/`, `app/build/`, `build/`, and `local.properties`.
- Created baseline commit: `7ab4cf99265f2fc37aa6271e9fed6c0f2245f448` (`chore: baseline Phase 0C workspace integration and verified build`).
- Author note: Global `user.name` and `user.email` were unset, so the commit used a commit-scoped placeholder (`Project Nova <nova@local.invalid>`) without modifying global Git config.

---

## 6. Unresolved Issues & Phase 1 Readiness

### Readiness Verdict: **READY FOR PHASE 1 (with 2 template alignment decisions)**

Host integration, toolchain compatibility, baseline Gradle build/test/lint, merged manifest safety, and Git checkpointing are complete.

### Open Items to Address Entering Phase 1

1. **Jetpack Compose setup & launcher Activity (required for Phase 1 UI):** The imported Android Studio project does not yet include Jetpack Compose configuration or a `MainActivity.kt`. Add Compose (`buildFeatures { compose = true }`, Compose compiler plugin, Compose BOM, Material 3, Activity Compose) and a minimal launchable Activity as the first small Phase 1 commit before building the Diagnostics screen.
2. **API level decision (`36` vs `37`):** `app/build.gradle.kts` currently sets `compileSdk = 37` and `targetSdk = 37`, while `Nova_Requirements_v1.md` targets Android 16 (API 36). Both SDK platforms (`android-36` and `android-37.0`) are installed. Confirm whether to pin `compileSdk` / `targetSdk` to `36` for pilot parity or keep `37`.
3. **Starter dependency versions:** Refresh outdated versions flagged by lint when adding Compose dependencies.
4. **Backup rules hardening:** Revisit `android:allowBackup="true"` and backup XML rules before storing any user data or preferences.
5. **Configure Git user identity:** Set `git config --global user.name` and `user.email` (or repo-local) before regular Phase 1 commits.
6. **Hardware & runtime checks still untested:**
   - Instrumented tests (`:app:connectedDebugAndroidTest`) — no device connected.
   - Physical vivo V70 (Android 16) probe via `scripts/e0_device_probe.ps1`.
   - Assistant role (`VoiceInteractionService`) vs `microphone` FGS survival.
   - Local wake-word (`sherpa-onnx`), STT (`whisper.cpp`), LLM (`llama.cpp`), and offline Android TTS benchmarks.
   - Permission-only `SEND_SMS` installer eligibility check (without sending).

### Distinction Summary

- **Host-verified:** Toolchain versions, workspace copy, Gradle `9.6.0` / AGP `9.5.3` / JDK `25` compatibility, `:app:assembleDebug`, `:app:testDebugUnitTest` (1/1), `:app:lintDebug` (0 errors, 5 warnings), merged manifest (zero sensitive permissions), Git baseline checkpoint.
- **Simulated:** None implemented yet (no assistant features added in Phase 0C).
- **Hardware-verified:** None yet.
- **Untested:** App launch on device, Compose UI, instrumented tests, all Phase 1 phone/AI/permission checks.

### Recommended Next Manual Step

1. Restart the terminal / Android Studio so `JAVA_HOME`, `ANDROID_HOME`, and `git` are inherited on `PATH`, and open `C:\Nova` directly in Android Studio to verify Gradle Sync succeeds there.
2. Connect the pilot Android 16 device (vivo V70) with USB debugging enabled and run `.\scripts\e0_device_probe.ps1` (read-only) before starting Phase 1 implementation.
