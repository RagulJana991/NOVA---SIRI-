# Phase 1 — Physical Device Feasibility Benchmarks

**Authoritative Pilot Record:** [Pilot_checks.md](../Pilot_checks.md) *(record official pass/fail measurements and build/Git revisions there; keep all checks honest and untested until measured).*  
**Requirements:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md)  
**Development Rules:** [AGENTS.md](../../AGENTS.md)

## Rules

- **100% offline runtime:** Run inference benchmarks in Airplane Mode (confirm zero network requests).
- **Zero real calls/SMS:** All dev/automated benchmarks use synthetic fixtures and a recording/simulated executor.
- **No sensitive data or identifiers:** Never store real contacts, phone numbers, IMEIs, device serials, raw audio, message bodies, signing keys, or model weights in this directory or source control.
- **Physical RAM only:** Measure physical RAM (`MemTotal`) separately from OEM extended RAM / zRAM / swap.
- **Model governance:** Verify and record origin, licence, pinned revision, and SHA-256 checksum for every local model (`sherpa-onnx`, `openai/whisper-base`, `Qwen/Qwen3-1.7B-GGUF`, `Qwen/Qwen3-0.6B-GGUF`) and offline Android TTS voice.

## Benchmark Log Files

| File | Scope | Status |
| --- | --- | --- |
| `E0_device_baseline.md` | Read-only `adb` hardware/OS/page-size/CPU-flags/RAM/storage probe (`scripts/e0_device_probe.ps1`) | Pending device connection |
| `engine_whisper_base.md` | Multilingual `openai/whisper-base` via `whisper.cpp` (Indian-accent English, noise, Tamil/Tanglish pilot) | Pending |
| `engine_qwen3_1_7b.md` | `Qwen/Qwen3-1.7B-GGUF` (thinking disabled) vs `Qwen3-0.6B-GGUF` via `llama.cpp` | Pending |
| `engine_kws_sherpa.md` | Local `"Hey Nova"` detector via `sherpa-onnx` (separate from service survival) | Pending |
| `engine_android_tts.md` | Android `TextToSpeech` offline English & Tamil voices (`isNetworkConnectionRequired() == false`) | Pending |
| `service_survival.md` | `VoiceInteractionService` vs user-started `microphone` FGS on vivo V70 (OriginOS 6) | Pending |
| `sms_eligibility.md` | Permission-only `SEND_SMS` installer eligibility check (**no sending**) | Pending |
