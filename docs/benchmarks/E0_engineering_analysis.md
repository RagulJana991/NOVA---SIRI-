# Experiment E0 — Engineering Analysis

- **Source Measurements:** [E0_device_baseline.md](E0_device_baseline.md) *(preserved unmodified)*
- **Captured:** `2026-12-26 09:07:28 +05:30`
- **Architecture Decision:** [ADR-001-inference-memory-strategy.md](../architecture/ADR-001-inference-memory-strategy.md)
- **Authoritative Spec:** [Nova_Requirements_v1.md](../Nova_Requirements_v1.md) *(unchanged)*

---

## 1. Verified Hardware Summary

| Domain | Observed Value | Engineering Implication |
| --- | --- | --- |
| Device / OS | `vivo V2538`, Android `16` (API `36`), security patch `2026-11-01` | Matches Release 1 Android 16 pilot target |
| OEM Layer | `OriginOS 6` (`ro.vivo.os.name=vos`, `ro.vivo.os.version=7.0`, build `PD2529F_EX_A_16.0.23.1.W30`) | Aggressive OEM background management must be empirically tested (E6) |
| SoC / Platform | Qualcomm `SM7750` (`ro.board.platform=sun`, `ro.soc.manufacturer=QTI`) | Modern mid-upper tier ARM64 SoC |
| GPU | Qualcomm `Adreno (TM) 722` (OpenGL ES 3.2 `V@0800.73.1`) | Vulkan/OpenCL acceleration potential to evaluate separately after CPU baseline |
| CPU Topology | `arm64-v8a`, 8 logical cores: 3× `1.843 GHz` + 4× `2.400 GHz` + 1× `2.803 GHz` | Tri-cluster big.LITTLE; thread pinning must avoid oversubscribing efficiency cores during LLM decode |
| CPU SIMD Features | `asimd`, `asimddp`, `i8mm`, `fphp`, `asimdhp`, `bf16`, `asimdrdm`, `fcma`, `asimdfhm` | Strong quantized matmul acceleration (`dotprod`, `i8mm`, FP16, BF16) for `llama.cpp` / `whisper.cpp` / `sherpa-onnx` |
| Kernel & Page Size | Linux `6.6.127` (`aarch64`), `PAGE_SIZE = 4096` bytes | Device currently uses 4 KB pages; continue building native `.so` libraries with **16 KB page alignment** for forward compatibility |
| Physical RAM (`MemTotal`) | `7,487,348 kB` (`7.14 GiB`) | Confirms 8 GB class hardware (with ~0.86 GiB reserved by firmware/modem/display/carveouts) |
| Baseline Available RAM (`MemAvailable`) | `1,736,972 kB` (`1.66 GiB`) | **Critical constraint** — see Section 2 |
| Swap / zRAM (`SwapTotal` / `SwapFree`) | `8,388,604 kB` (`~8.00 GiB`) total / `3,709,588 kB` (`~3.54 GiB`) free | **Excluded from performance RAM budget** per `Nova_Requirements_v1.md` |
| Internal Storage (`/data/user/0`) | `218G` total, `104G` used, `114G` available (`48%` used) | Ample room for local test models (~0.8–2.0 GB) and synthetic fixtures |
| Thermal Zones | 45+ zones reported (incl. `cpuss-*`, `gpuss-*`, `nsphvx-*`, `nsphmx-*`, `ddr`, `vbat`, `sys-therm-0`) | NPU/DSP thermal zones present (`nsphvx`, `nsphmx`), though CPU baseline comes first |
| Low Power Mode | `0` (disabled at baseline capture) | Re-test with battery saver enabled in Phase 1 |

---

## 2. Critical Finding: Memory Headroom Constraint

At idle baseline capture on Android 16 / OriginOS 6:

- **Kernel-visible physical RAM:** `7,487,348 kB` ≈ **7.14 GiB**
- **Free RAM (`MemFree`):** `247,016 kB` ≈ **0.24 GiB**
- **Reclaimable page cache (`Cached` + `Buffers`):** `1,532,284 kB` ≈ **1.46 GiB**
- **Available RAM (`MemAvailable`):** `1,736,972 kB` ≈ **1.66 GiB**
- **Swap already in use:** `4,679,016 kB` ≈ **4.46 GiB** of `~8.00 GiB` total zRAM/swap

> **Key constraint:** Even though `MemTotal` is `7.14 GiB`, only **`~1.66 GiB` was immediately available** without reclaiming memory from running system/OEM services or pushing pages to zRAM/swap. Swap is **never** counted as physical RAM for Nova's performance budget because paging LLM weights causes severe latency spikes and thermal throttling.

### Model Size vs Observed Headroom

| Candidate Combination | Approximate Weights on Disk | Risk Against `1.66 GiB` Baseline `MemAvailable` |
| --- | --- | --- |
| `Qwen/Qwen3-1.7B-GGUF` (Q8) + `whisper-base` (148 MB) | ~`1.98 GB` | **High risk** — weights alone exceed baseline `MemAvailable` before KV cache, runtime buffers, wake model, TTS, and Compose UI. Would force heavy eviction/swap unless smaller quant (e.g. Q4_K_M) or sequential loading is used. |
| `Qwen/Qwen3-0.6B-GGUF` (Q8) + `whisper-base` (148 MB) | ~`787 MB` | **Moderate / feasible candidate** — leaves headroom for KV cache, buffers, and OS reclaim, especially when chat is unloaded while idle. |
| `Qwen3-1.7B-GGUF` (Q4_K_M, if tested) + `whisper-base` | To be verified from pinned Hugging Face repo before testing | Potential middle ground — **provisional**, must be measured honestly on-device. |

---

## 3. Limitations & Reporting Fixes

1. **Snapshot caveat:** `E0_device_baseline.md` is a single point-in-time snapshot captured with background apps/OS services active. Live `MemAvailable` fluctuates dynamically and should also be sampled via the in-app Nova Diagnostics dashboard and across repeated cold/warm runs.
2. **UTF-8 / PowerShell 5.1 issue in `E0_device_baseline.md`:**
   - The original report contains mojibake (`â€”` instead of `—`) and PowerShell escape artifacts (` simddp`, `\fp16`, ` simdhp`) because `scripts/e0_device_probe.ps1` used a double-quoted here-string with non-ASCII UTF-8 bytes without a BOM under Windows PowerShell 5.1.
   - `docs/benchmarks/E0_device_baseline.md` is **preserved verbatim** to maintain the integrity of the captured baseline.
   - `scripts/e0_device_probe.ps1` has been fixed to use a single-quoted template with explicit `[char]0x2014` placeholder substitution and BOM-less UTF-8 file output (`System.Text.UTF8Encoding($false)`).
3. **Device naming note:** `Nova_Requirements_v1.md` referenced `"vivo70"` pending verification; the connected pilot device reports `ro.product.model=V2538` / `OriginOS 6` / `SM7750`.
4. **No `sve` flag observed:** `cpuinfo` reports `asimd`, `asimddp`, `i8mm`, `fphp`, `asimdhp`, and `bf16` (no `sve`). Native CMake builds should target ARMv8.2+ `dotprod` / `i8mm` / `fp16` flags (and verify runtime feature detection).
5. **Unmeasured capabilities:** This E0 probe does not measure sustained thermal throttling, inference tok/s, wake-word false wakes, OriginOS 6 process killing, `VoiceInteractionService` behavior, or `SEND_SMS` installer eligibility.

---

## 4. Proposed Benchmark Sequence (Phase 1)

Run one component at a time on the `V2538` in Airplane Mode (after one-time asset setup), keeping synthetic inputs and zero live calls/SMS:

| ID | Benchmark | Primary Metrics | Decision Gate |
| --- | --- | --- | --- |
| **E1** | `sherpa-onnx` `"Hey Nova"` KWS (CPU only, isolated) | RSS, CPU %, battery drain/hr, detection (≥ 45/50), false wakes (≤ 1/8 h) | Confirm always-on idle budget |
| **E2** | `whisper.cpp` multilingual `openai/whisper-base` (CPU w/ `dotprod`/`i8mm`/`fp16`) | Cold load, warm RTF & latency (30 runs), peak RSS, Indian-accent English + Tamil/Tanglish WER | Target median ≤ 2 s end-of-command to prompt |
| **E3** | `llama.cpp` `Qwen3-0.6B-GGUF` vs `Qwen3-1.7B-GGUF` (thinking disabled, short context) | Cold load, TTFT, decode tok/s, peak RSS, swap delta, thermal zone rise, battery, LMK kills | Target median ≤ 5 s to first spoken reply without swap thrashing |
| **E4** | Android `TextToSpeech` offline English & Tamil voices | `isNetworkConnectionRequired() == false`, init latency, synthesis latency, clarity | Confirm offline voice availability |
| **E5** | Permission-only `SEND_SMS` eligibility test | Installer identity behavior, runtime grant status (**zero sends**) | Verify direct SMS feasibility on private APK |
| **E6** | `VoiceInteractionService` vs user-started `microphone` FGS on OriginOS 6 | Screen-off survival (immediate, 30 min idle, battery saver, incoming call, reboot) | Document exact OriginOS 6 whitelist steps & manual recovery |
