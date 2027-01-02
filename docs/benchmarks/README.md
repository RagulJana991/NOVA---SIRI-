# Nova benchmark guide

[Build and run](../../README.md#build-and-run) · [Pilot record](../Pilot_checks.md) · [Release requirements](../Nova_Requirements_v1.md) · [Development rules](../../AGENTS.md)

The reports below describe individual experiments. Use [Pilot_checks.md](../Pilot_checks.md) for official acceptance results with build and Git revisions. A component benchmark alone cannot establish that the full assistant has met a release goal.

## What ran on the phone

| Phase | Evidence on the vivo V2538 | Report |
| --- | --- | --- |
| E0 and 1A | Android version, CPU features, physical memory, storage and the Compose diagnostics dashboard | [Device baseline](E0_device_baseline.md) · [App foundation](phase1a_foundation_report.md) |
| 1B | Foreground capture and audio diagnostics. The rendering experiment separated audio processing from screen updates and measured CPU use and frame timing. | [Capture](phase1b_audio_foundation_report.md) · [Performance](phase1b1_performance_report.md) · [Rendering](phase1b2_rendering_report.md) |
| 1C | Offline Android speech playback was confirmed in airplane mode. Numeric playback latency and Tamil pronunciation still need evaluation. | [Speech output](phase1c_offline_tts_report.md) |
| 1D.1 and 1D.2 | Native engine integration, 16 KB alignment checks, model verification and load/unload tests | [Native build](phase1d1_native_foundation_report.md) · [Model management](phase1d2_model_management_report.md) |
| 1D.3 | Three English utterances were transcribed offline. This was a small feasibility check. | [Transcription](phase1d3_offline_transcription_report.md) |
| 1D.4A | Five thread counts were screened. A second run compared four and six threads over 30 measured trials each. | [Thread profiling](phase1d4a_thread_optimization.md) |

## How to read the thread comparison

The [recorded experiment](phase1d4a_thread_optimization.md) used the portable ARM64 build, Whisper Base multilingual and one repeated input. Rotating the thread counts between trials reduced the effect of test order. The [statistics code](../../app/src/main/java/com/nova/assistant/speech/asr/BenchmarkStats.kt) excludes warm-ups and uses the nearest-rank 95th percentile. For 30 measurements, P95 is the 29th observation when sorted from fastest to slowest.

| Native inference | Four threads | Six threads |
| --- | ---: | ---: |
| Median | 3,168 ms | 2,993 ms |
| P95 | 3,209 ms | 4,337 ms |
| Average process CPU | 395% | 576% |
| Process memory (PSS) | 355 MiB | 355 MiB |

Process CPU adds utilisation across cores. Four threads used about 31% less CPU relative to six. Battery life was not measured in this comparison. The [release goal](../Nova_Requirements_v1.md) measures the time from the end of a command to the first spoken prompt. The four-thread median for inference alone already exceeds that two-second goal.

## Current source and verification

On 29 December 2026, a standalone JVM check of [Phase 1D.4B](https://github.com/RagulJana991/NOVA---SIRI-/commit/96f848d89164fe991866774e3f3fb0445ca4a860) passed **68 tests across 10 host test classes**, including 10 [ARM policy and fixture tests](../../app/src/test/java/com/nova/assistant/speech/asr/ArmBackendPolicyTest.kt). The check compiled the non-UI Kotlin sources and host tests with Kotlin 2.2.10, then ran JUnit 4.13.2 on Java 21. It did not build the APK, run native inference or exercise Android instrumentation.

The earlier [Phase 1D.4A report](phase1d4a_thread_optimization.md) records 58 host tests and five on-device tests on that revision. A fresh Android build and device run are still needed for Phase 1D.4B.

## Next experiment on ARM64

The [build configuration](../../app/build.gradle.kts) selects one backend per build. The [native engine](../../app/src/main/cpp/whisper_engine.cpp) checks runtime CPU capabilities. If it reports missing features, use the portable build.

| Build property | CPU features requested |
| --- | --- |
| `arm0` | Portable ARM64 baseline, selected by default |
| `arm1` | FP16 |
| `arm2` | FP16 and dot product |
| `arm3` | FP16, dot product and I8MM |

1. Start with `./gradlew :app:assembleProfileableR8 -PnovaArmVariant=arm0` from the project root. Use the same build type, phone and model for each supported variant.
2. Install the selected build and follow the [fixture walkthrough](../../README.md#try-a-benchmark-without-a-microphone). The [benchmark runner](../../app/src/main/java/com/nova/assistant/speech/asr/ThreadBenchmarkRunner.kt) offers a short check and a longer **Fixture 4T (1w+30m)** run.
3. Record the build, detected and compiled features, model type, median, P95, encoder time, process memory and thermal state. Check that the sample buffer is empty afterwards. Only compare runs that used the same input and settings.

The fixture measures timing. A separate speech evaluation is needed for English, noisy rooms, Tamil and mixed-language input. No performance gain has been established for the tuned builds.

## Test rules and open checks

- Run inference checks in airplane mode after local setup. Verify network activity separately. Use synthetic fixtures and simulated actions. Never make real calls or send messages during automated testing.
- Exclude real contacts, identifiers, device serials, prompts, messages, recordings, signing keys and model weights from the repository and logs. Report physical RAM separately from swap and extended RAM.
- Document model origin, licence, revision and SHA-256 before use. Record the installed offline voice and verify local playback.
- Wake detection and background service survival, Qwen conversation, language accuracy and SMS permission eligibility remain open. Keep those results separate from the speech and rendering measurements.

## Run the four-thread ARM comparison on Windows

Use a clean checkout, Python 3.10+, the Android build tools and one USB-authorized phone. This experiment builds a separate profileable R8 APK for each instruction set. Ordinary release builds use the portable target. The device retains the last installed test APK until you restore ARM-0.

1. In Nova, import the verified multilingual Whisper Base model once. Keep the phone on the same Android user. Enable airplane mode and turn Wi-Fi off.
2. In PowerShell at the repository root, run the following commands. The last command installs successive test builds in place. Add `--build-only` to prepare the APKs without using ADB.

```powershell
git submodule update --init --recursive
python scripts/test_arm_compare.py
python scripts/arm_compare.py arm0 arm1 arm2 arm3
```

3. At each prompt open Speech Recognition Diagnostics, initialize the native engine, load the model and press Enter on the computer. In CPU / ARM Benchmark select **Fixture 4T (1w+5m)**, tap **Start Benchmark** once, wait for Complete and press Enter again. Keep Nova visible. The test uses a synthetic signal and requires no microphone input.
4. Review the numeric JSON per variant under the printed build directory. Compare the median and encoder times at similar thermal states. For confirmation use `python scripts/arm_compare.py arm0 arm1 --runs 30`, replacing arm1 with the candidate, and select **Fixture 4T (1w+30m)**. Repeat after cooling to check order effects. P95 uses nearest rank and is omitted for five trials.
5. Restore the saved arm0.apk with the printed ADB command. If testing stops early, install the arm0.apk in that same output folder with `adb install -r`. Never uninstall to resolve a signing conflict.

The script checks CPU flags and the packaged native label. The compile-only probe checks the compiler features of the GGML CPU target. These checks do not identify the kernel used by a particular inference. Unsupported variants require installing the portable APK. No automatic runtime switch occurs.

Only completed synthetic comparisons on profileableR8 emit a NovaArm4T log entry. Its fields are protocol, variant, thermal readings before and after, and per-trial inference/encoder/decoder milliseconds, process CPU percent and sampled PSS/RSS/swap KiB. Missing CPU and memory observations become null in JSON. No audio, transcript or output digest is exported. A missing or ambiguous entry stops collection. Phone timings, speech accuracy and actual speedup remain unverified until device testing.
