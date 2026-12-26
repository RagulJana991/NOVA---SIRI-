# ADR-001: Provisional Local Inference and Memory Management Strategy

- **Date:** 2026-12-26
- **Status:** Proposed (Provisional — pending E1–E3 on-device benchmarks)
- **Phase:** Phase 1 (Feasibility & Foundation)
- **Related Experiments:** [E0_device_baseline.md](../benchmarks/E0_device_baseline.md), [E0_engineering_analysis.md](../benchmarks/E0_engineering_analysis.md)

## Context

Experiment E0 measured the pilot `vivo V2538` (Android 16, OriginOS 6, Qualcomm `SM7750`, Adreno `722`, `arm64-v8a`, `PAGE_SIZE=4096`):

- **Physical RAM (`MemTotal`):** `7,487,348 kB` (`7.14 GiB`).
- **Baseline `MemAvailable`:** `1,736,972 kB` (`1.66 GiB`), with `~4.46 GiB` of `~8.00 GiB` swap/zRAM already occupied.
- **CPU SIMD:** `asimd`, `asimddp`, `i8mm`, `fphp`, `asimdhp`, `bf16` (no `sve`).
- **Storage:** `114 GB` free on `/data`.

Per [Nova_Requirements_v1.md](../Nova_Requirements_v1.md), swap/extended RAM is **excluded** from the performance budget, runtime inference must stay **100% local**, and Release 1 aims for a median of **≤ 2 s** to first spoken action prompt and **≤ 5 s** to first spoken chat reply.

Keeping `sherpa-onnx` + `whisper-base` (~148 MB) + `Qwen3-1.7B-GGUF` Q8 (~1.83 GB) resident simultaneously exceeds baseline `MemAvailable` (`1.66 GiB`) before counting KV cache, audio buffers, TTS, and UI overhead.

## Options Considered

1. **Option A — All engines permanently resident (`KWS + Whisper + Qwen3-1.7B Q8`)**
   - Pros: Zero cold-load latency between turns.
   - Cons: Exceeds baseline `MemAvailable`, risks severe zRAM thrashing, thermal spikes, and Android/OriginOS LMK termination of Nova or foreground apps.

2. **Option B — Tiered residency with on-demand chat loading (CPU-first baseline)**
   - Keep **only** the lightweight wake-word detector resident while idle.
   - Load STT (`whisper-base`) on wake or keep it warm only during an active session; discard audio buffer immediately after transcription.
   - Keep the **chat LLM unloaded while idle** (and during pure call/SMS commands). Load it on demand only when a query routes to `chat`, enforce short context and short replies with thinking disabled, and unload after idle timeout or on `onTrimMemory`.
   - Start benchmarking CPU inference using `asimddp`/`i8mm`/`fphp`/`asimdhp` before evaluating GPU (`Adreno 722`) offload.
   - Pros: Respects the `1.66 GiB` baseline headroom; isolates command latency from LLM RAM; degrades gracefully under memory pressure.
   - Cons: Adds cold-load delay on the first chat turn (must be measured in E3).

3. **Option C — Smaller LLM default (`Qwen3-0.6B-GGUF`) vs higher quantization compression**
   - Compare `Qwen3-0.6B-GGUF` (~787 MB combined with `whisper-base` at Q8) against `Qwen3-1.7B-GGUF` (Q8 and potentially a smaller pinned quant such as Q4_K_M if evaluated).
   - Pros: Lower RSS, faster TTFT, reduced swap pressure.
   - Cons: Lower answer quality must be verified with the 20 two-turn offline chat rubric in `Pilot_checks.md`.

## Decision (Provisional)

Adopt **Option B (tiered engine residency with idle chat unloading and CPU-first baseline)** as the architectural policy for Phase 1.

**Model selection remains strictly provisional** until Experiments E1–E3 complete on the physical `V2538`:

1. Keep `sherpa-onnx`, `whisper.cpp`, `llama.cpp`, and Android TTS behind replaceable plain Kotlin interfaces (`WakeDetector`, `SpeechRecognizer`, `ChatEngine`, `SpeechOutput`).
2. Never assume swap/zRAM is usable working memory. Check live `ActivityManager.MemoryInfo` (`availMem`, `lowMemory`, `threshold`) before loading heavy models.
3. Explicitly evaluate `Qwen3-0.6B-GGUF` alongside `Qwen3-1.7B-GGUF` (thinking disabled, short context) and record cold load, TTFT, tok/s, peak RSS, swap delta, and thermal behavior before committing to a Release 1 model.
4. Continue building all native libraries with **16 KB ELF alignment** despite the current `4096`-byte kernel page size.

## Consequences & Risks

- **Positive:** Protects system stability on OriginOS 6, prevents call/SMS confirmation flows from competing with LLM RAM, and keeps model replacement decoupled from app logic.
- **Trade-off:** First conversational turn after idle incurs model load latency; E3 will measure whether `memmap`/OS page cache or warm retention during active chat sessions stays within the 5 s median target.
- **Risk:** Even `Qwen3-0.6B` may compete with heavy foreground apps on `1.66 GiB` available RAM; Nova must fail safely with a clear message instead of crashing or invoking any cloud fallback.
- **Verification check:** Record E1–E3 results in `docs/benchmarks/` and update [Pilot_checks.md](../Pilot_checks.md) before marking this ADR `Accepted`.
