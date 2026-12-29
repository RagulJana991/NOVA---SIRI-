# Nova · Offline speech recognition on Android

Nova is a Kotlin and Jetpack Compose prototype for an on-device voice assistant. It records a short utterance, transcribes it locally with Whisper Base through a C++ bridge and displays the transcript. A separate screen tests speech playback with installed offline Android voices.

[Build and run](#build-and-run) · [Try a benchmark without a microphone](#try-a-benchmark-without-a-microphone) · [Engineering reports](docs/benchmarks/README.md) · [Release goals](docs/Nova_Requirements_v1.md)

## Why Nova uses four CPU threads

On a vivo V2538 running Android 16, six threads finished **175 ms sooner at the median**. Four threads finished **1,128 ms sooner at the 95th percentile** and used less CPU. Nova keeps four as the default on this eight-core phone to limit unusually long waits.

![Whisper Base inference on vivo V2538. Four threads measured 3,168 ms median and 3,209 ms P95. Six threads measured 2,993 ms median and 4,337 ms P95.](docs/benchmarks/whisper-latency.svg)

The [Phase 1D.4A experiment](docs/benchmarks/phase1d4a_thread_optimization.md) rotated both settings over the same short recording, excluding one warm-up per setting. The 60 measured runs timed native inference. They do not establish recognition accuracy across speakers or the time to a spoken response.

The encoder accounted for about **98% of four-thread inference time**. That finding motivated the current [ARM64 experiments](app/src/main/java/com/nova/assistant/speech/asr/ArmBackendPolicy.kt). The faster instruction sets still need a controlled comparison on a phone.

## What works today

| Feature | Implementation | Evidence |
| --- | --- | --- |
| Microphone input | [16 kHz mono capture](app/src/main/java/com/nova/assistant/speech/audio/AudioCaptureConfig.kt) with a [15-second in-memory utterance buffer](app/src/main/java/com/nova/assistant/speech/asr/UtteranceBuffer.kt) | [Audio diagnostics](docs/benchmarks/phase1b_audio_foundation_report.md) |
| Local model import | Android file picker, size and SHA-256 checks against the [model registry](app/src/main/java/com/nova/assistant/models/ModelRegistry.kt) | [Model loading and unloading](docs/benchmarks/phase1d2_model_management_report.md) |
| Speech to text | [Kotlin recognition session](app/src/main/java/com/nova/assistant/speech/asr/SpeechRecognitionViewModel.kt) and [native Whisper engine](app/src/main/cpp/whisper_engine.cpp) | [Airplane-mode transcription on a phone](docs/benchmarks/phase1d3_offline_transcription_report.md) |
| Spoken output | [Offline voice selection](app/src/main/java/com/nova/assistant/speech/tts/OfflineVoiceResolver.kt) and [microphone and speaker coordination](app/src/main/java/com/nova/assistant/speech/coordination/AudioCoordinator.kt) | [Voice playback checks](docs/benchmarks/phase1c_offline_tts_report.md) |

**Current scope** — The diagnostic screens use real audio and local inference. Transcripts stay in the display flow. Locked-screen wake detection, contact resolution, calling, SMS and conversational AI remain [Release 1 goals](docs/Nova_Requirements_v1.md). The [main manifest](app/src/main/AndroidManifest.xml) declares only microphone access.

## Build and run

The current [app configuration](app/build.gradle.kts) targets `arm64-v8a` and requires Android API 28 or later. Install Android SDK Platform 37, NDK `30.0.16248370` and CMake `4.4.5`. The [Gradle daemon](gradle/gradle-daemon-jvm.properties) requests JDK 25. Use the checked-in Gradle wrapper.

```sh
git clone --recurse-submodules https://github.com/RagulJana991/NOVA---SIRI-.git Nova
cd Nova
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

For an existing checkout, run `git submodule update --init --recursive` before building. The [native build](app/src/main/cpp/CMakeLists.txt) expects the pinned `whisper.cpp` submodule. In Windows PowerShell, replace `./gradlew` with `.\gradlew.bat`.

To install, connect an authorised ARM64 Android device. Run `adb devices` and check that the device state is `device`, then run `./gradlew :app:installDebug`. You can explore the diagnostics dashboard without speech weights.

## Try a benchmark without a microphone

1. Obtain the multilingual `ggml-base.bin` identified in the [model import guide](docs/benchmarks/phase1d2_model_management_report.md) and make it available in the phone's file picker. The APK contains no weights and the app does not download them.
2. Open **Speech Recognition Diagnostics**. Select **Initialize Native Engine**. Under **Offline Model Management**, select **Import Model**, choose the file, wait for verification and select **Load Model**.
3. Switch to airplane mode. In **CPU / ARM Benchmark**, choose **Fixture 4T (1w+5m)** and tap **Start Benchmark**. This generates a 4.5-second synthetic signal locally and uses four threads for one warm-up and five measured runs.
4. Check the run count, median, P95 and encoder time. The [synthetic signal](app/src/main/java/com/nova/assistant/speech/asr/ArmBackendPolicy.kt) is for comparing compute time across builds. It contains no spoken words, so a word error rate from this mode has no useful interpretation.

To test recognition separately, use **Start Listening**, grant microphone access when prompted and speak a short non-private phrase. Tap **Stop & Transcribe**. Use **Voice Diagnostics** separately to check an installed offline voice.

## Verification status

The current source is `0.8.0-phase1d4b` and includes experimental ARM64 builds. **68 JVM tests passed** in a standalone Kotlin/JUnit run on the [Phase 1D.4B source](https://github.com/RagulJana991/NOVA---SIRI-/commit/96f848d89164fe991866774e3f3fb0445ca4a860). The [benchmark index](docs/benchmarks/README.md) separates this host run from earlier Android builds and phone measurements.

For the next device check, run the portable fixture first and repeat it on a supported tuned build with the same model and thread count. Keep recordings, transcripts, model files and device identifiers out of the repository.
