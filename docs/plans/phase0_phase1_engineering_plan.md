# Project Nova — Phase 0 & Phase 1 Engineering Plan (Reconciled)

**Status:** Reconciled with `AGENTS.md`, `docs/Nova_Requirements_v1.md`, `START_HERE.md`, and `docs/Pilot_checks.md`  
**Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*  
**Pilot Record:** [Pilot_checks.md](../Pilot_checks.md) *(all checks currently untested)*  
**Rules:** [AGENTS.md](../../AGENTS.md)  
**Workflow Strategy:** [START_HERE.md](../../START_HERE.md)

---

## 1. Conflicts Found & Resolved Against Earlier Draft Plan

The earlier pre-requirements draft plan was written before `AGENTS.md` and `docs/Nova_Requirements_v1.md` were added. Per `AGENTS.md`, the requirements documents remain **unchanged** and the plan is updated as follows:

| Topic | Earlier Draft Plan | Authoritative Release 1 Docs | Resolution |
| --- | --- | --- | --- |
| **Module structure** | Multi-module (`:app`, `:core:*`, `:feature:*`, `:benchmark`) | **Single `:app` module at first**; group Kotlin files by responsibility (`ui`, `speech`, `core`, `phone`, `chat`). Extract modules only when isolation is needed. | Follow `START_HERE.md`: single `:app` module initially. |
| **Locked-screen wake (“Hey Nova”)** | Push-to-talk / QS tile primary; wake-word optional | **Required Release 1 experience** (≥ 45/50 detections incl. after 30 min idle, ≤ 1 false wake in 8 h). Shortcut / tap-to-talk is a recovery option and **cannot** pass the locked-screen wake test. | Test both `VoiceInteractionService` (`ROLE_ASSISTANT`) and user-started `microphone` FGS separately in Phase 1. |
| **Call & SMS execution** | `ACTION_DIAL` / `ACTION_SENDTO` as MVP default | Release 1 targets direct **`CALL_PHONE`** (Telecom) and **`SEND_SMS`** (`SmsManager`) on a **private, signed APK** (no Google Play release planned). Dialer/composer handoff is a fallback requiring a tap and does not pass hands-free tests. | **Default to simulation** (`Simulation` label, fake directory, recording executor). Never make real calls/SMS in agent runs or automated tests. Real adapters live in a separate pilot config after safety tests pass. |
| **Candidate AI engines** | Generic Whisper/SLM/Piper candidates | Specific first candidates: **`sherpa-onnx`** (“Hey Nova” KWS), multilingual **`openai/whisper-base`** via **`whisper.cpp`**, **`Qwen/Qwen3-1.7B-GGUF`** (thinking disabled; compare **`Qwen3-0.6B-GGUF`** if needed) via **`llama.cpp`**, **Android `TextToSpeech`** verified offline voice. | Benchmark the exact pinned candidates specified in `Nova_Requirements_v1.md`. |
| **Responsiveness targets** | Warm P50 ≤ 2.5–3.0 s | 30 warm runs: **median ≤ 2 s** to first spoken action prompt; **median ≤ 5 s** to first spoken chat response (plus P95, cold start, peak RAM, heat, battery). | Adopt exact thresholds from `Nova_Requirements_v1.md` and `Pilot_checks.md`. |
| **Permission scope** | Listed `READ_PHONE_STATE` / optional boot / inbox unstated | **Explicitly exclude** inbox (`READ_SMS`/`RECEIVE_SMS`) and call-log (`READ_CALL_LOG`) access. No emergency or premium calls. No `INTERNET` / cloud fallback / accessibility automation / telemetry / API keys. | Enforce merged-manifest check. |
| **Outcome states** | General confirmation gate | Explicit **8 distinct outcomes**: `draft`, `handoff`, `requested`, `sent`, `delivered`, `failed`, `partial`, `unknown`. SMS `sent` requires **all parts** to report success. | Model all 8 states explicitly in plain Kotlin. |
| **Lock-screen & session policy** | General lock note | Allow fresh-session general questions while locked; **require Android authentication** before private info/actions; relock clears pending actions & hides private UI; chat output **never** enters command parser or receives phone executor handle. | Enforced by typed Kotlin interfaces and state machine. |
| **Language scope** | Unspecified | **English** is release language. **Tamil & Tanglish** (`அம்மாவுக்கு கால் பண்ணு`, `Amma-ku call pannu`) are a measured pilot kept in simulation and scored separately (≥ 20 each). | Never silently translate dictated messages. |

### Open Technical Tension Flagged (Requirements Unchanged)

- **`Qwen3-1.7B-GGUF` Q8 disk size (1.83 GB) vs 8 GB physical RAM:** Combined with `whisper-base` (148 MB), wake model, TTS voice, and Android 16 / OriginOS 6 baseline RAM, peak RSS may exceed safe headroom. `Nova_Requirements_v1.md` and `START_HERE.md` already account for comparing **`Qwen3-0.6B-GGUF`** (~787 MB combined with Whisper Base) and keeping chat unloaded while idle if memory is tight. Resolve strictly via Phase 1 on-device measurements.
- **No non-privileged DSP hotword on Android 16:** Always-on “Hey Nova” with screen off must be empirically verified on vivo V70 (OriginOS 6) comparing `VoiceInteractionService` vs user-started `microphone` FGS.

---

## 2. Plain Kotlin Interfaces Required (`AGENTS.md` / `START_HERE.md`)

Introduce each when needed inside the single `:app` module:

| Package | Responsibility | Required Abstractions |
| --- | --- | --- |
| `ui` | Listening indicator, transcript, review, result, visible `Simulation` label, Stop | Compose screen(s) + diagnostics screen |
| `speech` | Wake detector, mic buffer (short in-memory, discarded after STT), transcription, offline read-back | `MicrophoneInput`, `SpeechRecognizer`, `WakeDetector`, `SpeechOutput` |
| `core` | Explicit command parsing, alias/contact/number/SIM selection, single-use review bound to current state, **15 s silence timeout**, outcome states | `Clock` (injected), command router, confirmation state machine |
| `phone` | Contacts, lock state, SIM selection, call & SMS requests | `ContactDirectory`, `LockStateProvider`, `SimSelector`, `PhoneActions` (default: fake directory + recording executor) |
| `chat` | Short-lived session memory, `Clear conversation`, local Q&A, message rewrite proposals (always require fresh review) | `ChatEngine` (text-only output; **zero** dependency on `PhoneActions`) |

---

## 3. Current Status (Simulated vs Hardware-Verified vs Untested)

| Area | Status |
| --- | --- |
| Android Studio `2026.2.3` + bundled JBR `OpenJDK 25.0.4.1` | Host-verified |
| Android SDK (API 36), Build-Tools `36.0.0`, NDK r29, CMake, `adb`, Git | **Missing / not discoverable** on host |
| Android Compose Empty Activity project + Git baseline | **Not yet created** (`START_HERE.md` Step 1) |
| `AGENTS.md`, `START_HERE.md`, `Nova_Requirements_v1.md`, `Pilot_checks.md` | Present in `c:\Nova` |
| vivo V70 hardware, OS, RAM, page size, OriginOS 6 behavior | **Untested** (pending `adb` + `e0_device_probe.ps1`) |
| Simulation / call & SMS state machine | **Untested** (not yet implemented) |
| `VoiceInteractionService`, FGS survival, `sherpa-onnx` wake word, `SEND_SMS` eligibility | **Untested** |
| `whisper.cpp` (`openai/whisper-base`), `llama.cpp` (`Qwen3-1.7B` / `0.6B`), offline TTS | **Untested** |

---

## 4. Exact Next Steps (Following `START_HERE.md`)

1. **Finish Phase 0 host setup:** Install **Android 16 (API 36)**, **Build-Tools 36.0.0**, **Platform-Tools (`adb`)**, **NDK r29**, **CMake**, and **Git**; configure `ANDROID_HOME` / `JAVA_HOME` (or pass `-SdkPath`); run `.\scripts\verify_env.ps1`.
2. **Create baseline project & Git checkpoint (`START_HERE.md` Step 1):** Create the Kotlin Empty Activity (Jetpack Compose) project in `c:\Nova` (or share existing project path), confirm unmodified debug build passes, and commit a clean Git checkpoint.
3. **Run Step 1 — Device Checks (no live actions):**
   - Run `.\scripts\e0_device_probe.ps1` on the physical vivo V70 (never record device serials/IMEIs/real contacts/numbers).
   - Add the small **Diagnostics screen** (Android version, physical RAM, free storage, assistant availability, offline English & Tamil TTS voices, manual checklist for model/installer/default apps/SIM/permissions; **no identifiers**).
   - Compare user-selected `VoiceInteractionService` vs user-started `microphone` FGS with visible Stop button.
   - Test local `"Hey Nova"` (`sherpa-onnx`) separately from service survival.
   - Run permission-only `SEND_SMS` eligibility test with the intended installer (**without sending**).
4. **Run separate Engine Benchmark task:** One engine at a time (`whisper-base` via `whisper.cpp`, `Qwen3-1.7B-GGUF` thinking disabled via `llama.cpp`, compare `0.6B` if needed, offline Android TTS), verifying model origin, licence, revision, and checksum. Record results in `docs/Pilot_checks.md` / `docs/benchmarks/`.
5. **Proceed to `START_HERE.md` Steps 2 → 6** one milestone at a time, keeping simulation as default until every safety gate passes.
