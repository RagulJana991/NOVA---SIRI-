# ADR-004: Offline Utterance Retention and Whisper Transcription Architecture

- **Date:** 2026-12-26
- **Status:** Accepted for Phase 1D.3 (display-only offline STT; no command execution)
- **Phase:** Phase 1D.3 (Offline Speech-to-Text Recognition)
- **Related Documents:** [ADR-001-inference-memory-strategy.md](ADR-001-inference-memory-strategy.md), [ADR-002-whisper-native-integration.md](ADR-002-whisper-native-integration.md), [ADR-003-offline-model-management.md](ADR-003-offline-model-management.md), [Nova_Requirements_v1.md](../Nova_Requirements_v1.md)

## Context

Phase 1B established a foreground single-owner `AudioRecord` engine with a **5-second circular buffer** (`80,000` PCM16 samples) designed for live level/waveform diagnostics. A circular buffer silently overwrites early samples when full — unsafe for speech transcription, where losing the start of a command (e.g., *"Send a message..."* or *"Call..."*) silently alters user intent.

## Decision

1. **Single `AudioRecord` owner (`sharedAudioEngine`):**
   - Reuse the existing `AndroidAudioCaptureEngine` via an optional `setUtteranceFrameConsumer` hook. Never open a second `AudioRecord`.
   - Enforce mutual exclusion between microphone capture and offline TTS via the shared `AudioCoordinator`.

2. **Separate bounded linear `UtteranceBuffer` (15 seconds max):**
   - Keep the existing **5-second circular buffer** untouched for Audio Diagnostics.
   - Introduce `UtteranceBuffer` with fixed capacity **`240,000` signed 16-bit samples** (`480,000` bytes / `468.75 KiB` @ `16 kHz` mono) — **15 seconds maximum**.
   - **Never overwrite early samples:** When full, stop accepting audio, stop capture, and explicitly mark the transcript as **PARTIAL / truncated at 15s limit** so truncated dictation is never treated as a complete command.
   - Zero retained audio memory immediately after transcription snapshot, cancellation, error, lock, or backgrounding.

3. **PCM preprocessing (`PcmConverter`):**
   - Off-main-thread conversion `floatSample = (pcmSample / 32768.0f).coerceIn(-1.0f, 1.0f)`.
   - Convert strictly valid sample count `[0..sizeSamples)`. Zero both raw PCM16 and Float32 arrays immediately after use.
   - Apply conservative silence gating (`RMS < 0.004f`) and minimum duration check (`< 300 ms`) before invoking native inference.

4. **Safe offline `whisper_full()` execution:**
   - CPU-only backend, `4` threads, greedy decoding (`WHISPER_SAMPLING_GREEDY`), `translate = false`, `no_context = true`, `no_timestamps = true`, `suppress_blank = true`, `suppress_nst = true`, all stdout/print flags disabled, internal `whisper_log_set` silenced.
   - Languages: English (`"en"`, default), Tamil (`"ta"`, experimental), Auto Detect (`nullptr`, experimental). Original script preserved; never translates.
   - Cooperative cancellation via `whisper_full_params.abort_callback` and real progress via `progress_callback` (never simulated percentages).
   - Strict serialization (`transcribing_` flag + `std::shared_ptr<WhisperEngine>`) prevents concurrent inference, concurrent model unload, and use-after-release.
   - Treat empty output or high `no_speech_prob` (`>= 0.75f`) as `NO_SPEECH`. Never invent confidence scores or fabricate transcripts.

5. **Display-only privacy boundary:**
   - Transcripts live strictly in temporary UI memory, are cleared on lock/background/Clear button, are never logged, never spoken automatically, and never routed to any command parser or phone executor.

## Consequences

- **Positive:** Zero risk of silently losing command prefixes, constant bounded audio memory (`< 0.5 MiB` PCM16 + `< 1.0 MiB` Float32), single microphone owner, and deterministic lock/cancel cleanup.
- **Trade-off / Limitations:** Fixed 15-second cap requires user retry for longer dictation; portable `armv8-a` CPU backend may show higher RTF than ISA-tuned `dotprod`/`i8mm` builds (to be benchmarked in future optimization passes).
