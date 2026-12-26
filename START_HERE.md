# Nova | Development strategy for Antigravity

Nova is a private Android assistant. After a one-time model and voice setup, the phone handles speech and conversation locally. Ordinary calls and texts still depend on carrier service.

## Set up the project

1. Create a Kotlin Empty Activity project with Jetpack Compose in Android Studio or open your existing Nova project. Confirm the unmodified app builds. Record a clean Git checkpoint.
2. Copy this pack's AGENTS.md, START_HERE.md and docs folder beside the project's settings.gradle.kts. If a file already exists, merge the relevant guidance without overwriting it.
3. Open the same project in Antigravity or choose Google Antigravity in a supported Android Studio agent picker. Keep your personal phone data and signing keys outside the agent workspace.
4. Send one prompt below at a time. Review the diff and run the acceptance check before moving on. Save a Git checkpoint after each working milestone. This pack contains planning files only.

## Architecture

Keep one app module at first. Group Kotlin files by responsibility. Extract modules when a dependency or test actually needs isolation.

| Area | Owns | First implementation |
|---|---|---|
| ui | Listening indicator, transcript, review, result and Stop | One Compose screen |
| speech | Wake detector, microphone, transcription and offline read-back | Typed input for repeatable tests, then real audio |
| core | Command parsing, selection, review and timeout | Plain Kotlin with injected clock |
| phone | Contacts, lock state, SIMs, call and SMS requests | Fake directory and recording executor |
| chat | Short-lived conversation and answer generation | Text-only output, no dependency on phone actions |

For “Text Kiran that I will call Amma”, the router extracts one text command. “I will call Amma” stays in the message body. If two Kirans match, ask which one. Select the number and SIM, then read back the exact recipient and words. Only the active review can accept “Send now”. A second “Send now” does nothing. The chat model never receives a handle to the phone executor.

## Prompts for the agent

### 0 · Inspect and plan

> Read AGENTS.md and docs/Nova_Requirements_v1.md. Inspect the Android project and installed build tools. Run a baseline debug build if available. Propose the smallest device feasibility experiment for Android 16. List the files, dependencies, permissions, manual steps and pass criteria. Separate anything you can test locally from what needs my physical phone. Stop after the plan without editing source.

### 1 · Check the phone

> Implement only the agreed device checks, one small change at a time. First add a diagnostics screen for Android version, physical RAM, free storage, assistant availability and offline voices. Include a manual checklist for model, installer, default apps, SIM selection and permission status. Never show identifiers. Then compare a user-selected VoiceInteractionService with a user-started microphone foreground service with visible Stop. Test a local Hey Nova detector separately from service survival. Provide a permission-only SMS eligibility test with the intended installer, without sending. Record unverified items honestly. No live actions.

Run a separate benchmark task before committing to a model size.

> Add a local test harness for one engine at a time. Verify model origin, licence, revision and checksum. Measure multilingual Whisper Base through whisper.cpp and Qwen3 1.7B GGUF through llama.cpp with thinking disabled, short context and short replies. Compare 0.6B if needed. Use imported files, synthetic samples and offline Android TTS. Report timings and peak RAM without recording private content. Test idle listening separately. Keep chat unloaded while idle if memory is tight.

### 2 · Prove the call and text flow

> Implement a plain Kotlin command router and confirmation state machine. Start with typed English commands, synthetic contacts, a fake SIM selector, a fake clock and a recording executor. Cover the scenarios in docs/Pilot_checks.md. Show the flow in Compose with a visible Simulation label. No real call or SMS adapters. Run unit tests and the debug build. Demonstrate one successful call simulation, one corrected SMS and one cancelled SMS.

### 3 · Add voice to the same simulation

> Connect the verified local wake detector, utterance capture, Whisper transcription and offline voice to the existing command flow. Pause recognition while Nova speaks, discard audio after transcription, add a global mic switch and handle missing models or permissions. Keep the simulated executor. Measure the 100 English action scenarios and negative cases in the pilot checklist.

### 4 · Add offline follow-ups

> Add the chosen local chat engine with short session memory and a Clear conversation command. Route questions to it only after checking explicit commands. Keep model output out of the command parser. Test fresh locked sessions, unavailable live information and 20 two-turn prompts in airplane mode. Verify a generated phrase such as “Send now” cannot cause any action.

### 5 · Prepare controlled phone tests

> Review the recorded safety tests first. If any are missing or failed, list the gaps and keep the simulation in place. Otherwise implement the Android contact, Telecom and SmsManager adapters behind a separate pilot configuration. Keep the default build simulated. Test with fakes, including multipart results and loss of service. Provide a manual checklist for a consenting recipient. Do not execute real calls or messages.

### 6 · Measure the language pilot

> Keep Tamil and Tanglish in simulation. Test 20 utterances per language group, including அம்மாவுக்கு கால் பண்ணு and Amma-ku call pannu. Score intent, contact, literal wording, script and read-back separately. Never translate silently. Document failures separately from English release metrics.

## References

- [Google Antigravity in Android Studio](https://antigravity.google/docs/ide/extensions/android-studio/)
- [Antigravity project rules](https://antigravity.google/docs/rules/)
- [Android microphone service restrictions](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android SEND_SMS permission](https://developer.android.com/reference/android/Manifest.permission#SEND_SMS)
- See docs/Nova_Requirements_v1.md for the full specification and model sources.
