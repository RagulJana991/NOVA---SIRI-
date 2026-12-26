# ADR-003: Offline AI Model Management and Integrity Strategy

- **Date:** 2026-12-26
- **Status:** Accepted for Phase 1D.2 (Whisper Base Multilingual; reusable for future Wake-Word & LLM models)
- **Phase:** Phase 1D.2 (Offline Model Management & Native Model Loading)
- **Related Documents:** [ADR-001-inference-memory-strategy.md](ADR-001-inference-memory-strategy.md), [ADR-002-whisper-native-integration.md](ADR-002-whisper-native-integration.md), [Nova_Requirements_v1.md](../Nova_Requirements_v1.md)

## Context

Nova must run 100% locally with **zero `INTERNET` permission**, no cloud downloads, no API keys, and no bundled model weights inside APKs or Git. On Android 16 (`vivo V2538`, `7.14 GiB` RAM), users need a safe, permission-minimal way to import pinned model files from device storage, verify integrity before native loading, and unload model memory without losing the verified file on disk.

## Decision

1. **Pinned Registry (`ModelRegistry`):**
   - Represent each supported artifact with an immutable `ModelDescriptor` (`ModelType`: `WHISPER`, `WAKE_WORD`, `LOCAL_LLM`).
   - Phase 1D.2 enables **Whisper Base Multilingual** only:
     - Repo: `https://huggingface.co/ggerganov/whisper.cpp`
     - Pinned revision: `fb5ed9369c26eaf08392504d8446da431e0fffb9`
     - Canonical filename: `ggml-base.bin`
     - Format: GGML (`GGML_FILE_MAGIC = 0x67676d6c`)
     - Exact size: **`147,951,465` bytes** (`~148 MB` / `141.1 MiB`), max import bound `160,000,000` bytes
     - Trusted SHA-256: `60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe`
     - Licence: **MIT License** (OpenAI Whisper weights converted to GGML)

2. **Storage Access Framework (zero broad storage permissions):**
   - Import exclusively through `ActivityResultContracts.OpenDocument`.
   - Stream files in bounded **`64 KiB`** chunks (never load the full file into Kotlin heap memory).
   - Never delete or modify the user's original source file.

3. **Private, non-backed-up atomic storage (`FileModelStorage`):**
   - Store verified weights under `context.noBackupFilesDir/models/<modelId>/<canonicalFileName>`.
   - Ignore user-supplied filenames and extensions; enforce app-controlled paths.
   - Write into a same-directory temporary file (`.importing.tmp`), compute SHA-256 and check GGML magic + bounded size + exact byte count while streaming, then promote atomically (`ATOMIC_MOVE` with `REPLACE_EXISTING` fallback).
   - Preserve any previously verified model if a replacement import fails, is interrupted, or is cancelled.
   - Persist minimal metadata (`model.meta`: `modelId`, `revision`, `sizeBytes`, `verifiedSha256`, `verifiedAtEpochMs`) inside `noBackupFilesDir` without recording user URIs or private paths.
   - Clean abandoned `.tmp` files on startup and after cancellation/failure.

4. **Strict separation of disk state vs RAM residency:**
   - Track `ModelInstallState` (`NOT_INSTALLED`, `IMPORTING`, `VERIFYING`, `INSTALLED`, `ERROR`) separately from `isLoadedInMemory` and unified `ModelLifecycleState` (`NOT_INSTALLED`, `IMPORTING`, `VERIFYING`, `INSTALLED`, `LOADING`, `READY`, `UNLOADING`, `ERROR`).
   - Never auto-load a model on app startup or process recreation.
   - `unloadModel()` frees only `whisper_context*` via `whisper_free()` while retaining the verified file on disk and keeping `libnova_whisper.so` mapped.

5. **Thread-safe native loading & lifecycle safety:**
   - Guard JNI engine lifetime with `std::shared_ptr<WhisperEngine>` so concurrent `nativeRelease()` cannot cause use-after-free while `whisper_init_from_file_with_params()` runs off the main thread.
   - Run `whisper_context_default_params()` with `use_gpu = false`, `flash_attn = false` (CPU-only baseline).
   - Serialize UI/ViewModel operations with an atomic busy guard and monotonic generation counter so stale async callbacks cannot overwrite newer state.
   - Require explicit confirmation dialog before removing Nova's private copy.

## Consequences

- **Positive:**
  - Zero storage or network permissions required; impossible for unverified/corrupt files to reach native C++ code.
  - Constant low memory overhead during import (`64 KiB` buffer).
  - Ready to add `WAKE_WORD` and `LOCAL_LLM` descriptors later without re-architecting storage, verification, or lifecycle handling.
- **Trade-off / Limitations:**
  - Exact SHA-256 pinning rejects custom quantizations or newer model revisions until explicitly registered.
  - `OpenDocument` copies the ~148 MB file once into app-private storage (double disk usage briefly while the user keeps their original copy; original file is never touched).
