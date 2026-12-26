# ADR-002: Native whisper.cpp Integration Architecture

- **Date:** 2026-12-26
- **Status:** Accepted for Phase 1D.1 (CPU-only native foundation; backend/ISA tuning pending E2 benchmarks)
- **Phase:** Phase 1D.1 (Native Inference Foundation)
- **Related Documents:** [ADR-001-inference-memory-strategy.md](ADR-001-inference-memory-strategy.md), [E0_engineering_analysis.md](../benchmarks/E0_engineering_analysis.md), [Nova_Requirements_v1.md](../Nova_Requirements_v1.md)

## Context

Nova requires 100% local offline speech recognition with zero cloud fallback, no `INTERNET` permission, no unpinned remote code, and strict Android 16 compatibility (16 KB ELF LOAD alignment and zipalign page alignment, even though the pilot `vivo V2538` currently runs a `4096`-byte kernel page size).

Phase 1C measured `com.google.android.tts` at **`240.0 MiB` PSS** (plus `~89.9 MiB` Swap PSS) alongside Nova's **`70.4 MiB` PSS** on a `7.14 GiB` RAM device whose baseline `MemAvailable` in E0 was `1.66 GiB`. Keeping native integration lean, deterministic, and isolated from model loading is therefore essential.

## Decision

1. **Pinned Git submodule (no vendored duplication, no precompiled binaries):**
   - Integrate official `https://github.com/ggml-org/whisper.cpp` as a Git submodule at `third_party/whisper.cpp`.
   - Pin to release tag **`v1.9.6`**, dereferenced commit **`96ec4d9823e9d0211944172da35f9f29134af990`**.
   - License: **MIT License** (`Copyright (c) 2023-2026 The ggml authors`).

2. **Single `:app` module with static link into one JNI shared library:**
   - Preserve the single `:app` module via AGP `externalNativeBuild` (`CMake 4.4.5`, `NDK 30.0.16248370`).
   - Build `whisper` and `ggml` as static archives (`BUILD_SHARED_LIBS=OFF`) and link them into a single shared library **`libnova_whisper.so`** (`-DANDROID_STL=c++_shared`, `-fvisibility=hidden`, `-Wl,--gc-sections`, `-Wl,--exclude-libs,ALL`).
   - Exclude upstream examples, CLI tools, servers, tests, `parakeet` build outputs (`EXCLUDE_FROM_ALL`), `WHISPER_CURL`, `WHISPER_SDL2`, CoreML, OpenVINO, VitisAI, and all non-CPU accelerator backends.
   - Disable `GGML_OPENMP` to avoid shipping an extra `libomp.so` runtime dependency.
   - Target `arm64-v8a` first for the physical `vivo V2538` pilot device.

3. **Portable ARM64 CPU baseline with runtime feature detection:**
   - Keep `GGML_NATIVE=OFF` (no forced `-march` instructions that could `SIGILL` on older ARMv8 devices).
   - Detect and report runtime SIMD capabilities (`ASIMD`, `FPHP`, `ASIMDHP`, `ASIMDDP`, `SVE`, `SVE2`, `I8MM`, `BF16`, `SME`) using Linux `getauxval(AT_HWCAP)` / `AT_HWCAP2`.
   - Defer ISA-tuned multi-variant CPU backends (`GGML_CPU_ALL_VARIANTS`), Vulkan, or OpenCL experiments until Phase 1D.2 / E2 real-model benchmarks measure CPU throughput and thermal headroom.

4. **Strict 16 KB alignment:**
   - Pass `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` to CMake and `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` to the linker.
   - Gate every release/profileable APK with `scripts/check_elf_alignment.ps1` and `zipalign -c -P 16 4`.

5. **Safe JNI & R8 survival:**
   - Expose a minimal C++ engine (`WhisperEngine`) guarded by `std::mutex`, suppressing upstream internal logging (`whisper_log_set`) so future audio/transcript content cannot leak into logcat.
   - Preserve `com.nova.assistant.speech.asr.WhisperNativeBridge` native method signatures in `app/src/main/keepRules/rules.keep` (AGP 9.5+ `keepRules`).
   - Differentiate **native library loading** (`System.loadLibrary("nova_whisper")`), **engine initialization** (`nativeInitialize`), **model loading** (deferred to Phase 1D.2), and **model unloading** (`whisper_free` only — Android does not unmap `.so` libraries until process exit).

## Consequences

- **Positive:**
  - Optimized `libnova_whisper.so` is **`0.84 MiB`** (`881,728` bytes), total R8 APK growth is **`+2.18 MiB`** (including `libc++_shared.so` at `1.36 MiB`), with 100% 16 KB ELF and zipalign compliance.
  - Zero runtime network access, zero unpinned dependencies, clean separation from model import and transcription.
- **Trade-off / Limitations:**
  - First native compile of `whisper.cpp` + `ggml` across Debug and RelWithDebInfo adds ~8–11 minutes on Windows host builds (cached incrementally thereafter).
  - Portable `armv8-a` baseline does not yet exploit `SM7750`'s `ASIMDDP`/`I8MM`/`BF16` instructions; Phase 1D.2/E2 should benchmark `armv8.2-a+dotprod+fp16` and `armv8.6-a+dotprod+fp16+i8mm` / `GGML_CPU_ALL_VARIANTS` with real multilingual `whisper-base` weights.
  - Initial `arm64-v8a`-only ABI filter excludes `x86_64` emulators until multi-ABI builds are requested.
