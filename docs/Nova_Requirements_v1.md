# Nova | Android voice assistant

**Release 1 requirements • 26 December 2026 • Project Nova**

## 1. Product decision

Nova should let someone use their voice to reach a saved contact, compose a message and ask a follow-up question without sending any speech or prompts to a cloud service. English is the release language. Tamil and mixed Tamil–English (Tanglish) are a measured pilot.

**What offline means.** After the one-time installation of model files and speech voices, recognition, contact lookup, message dictation, conversation and spoken replies must run locally. The user can import model files from storage. No account, API token, hosted inference endpoint or paid subscription is required for runtime use.

A regular call or SMS still requires working carrier service. With no service, Nova can prepare text and explain the problem. It must never claim that an unsent message went through, queue an automatic retry or pretend a call connected. AI answers use local knowledge and the current session. Nova must say when it cannot check live information.

**Design reference.** Apple's public App Intents pattern describes each action and its parameters. Nova will use typed Kotlin actions, Android services and Android intents. This is an independent implementation of a similar interaction experience. It makes no assumptions about Apple's internal Siri code.

**Pilot device.** Private, signed APK for Android 16. Interpret “vivo70” as the vivo V70 pending a device check. Budget for 8 GB of physical RAM. The extra 8 GB of extended RAM is excluded from the performance budget. No Google Play release is planned for this pilot.

## 2. Required experiences

### Wake with the screen locked

After setup and activation, say “Hey Nova” with the display off and the phone locked. Nova gives an audible cue and accepts the next sentence. The user can stop listening by voice or from the visible service controls. Keep only the lightweight keyword detector active while idle. Pause listening during a phone call and check recovery afterwards.

**Proposed lock-screen policy.** Allow activation and general questions in a fresh session while locked. Ask the user to authenticate through Android before reading private information aloud, placing a call or sending an SMS. Avoid revealing previous conversation context. If the phone relocks while confirming, discard the pending action. Voice control resumes after unlock. This can require a physical unlock even when the wake word works.

**Device check.** Test Nova as the user-selected Android assistant through VoiceInteractionService. Also test a user-enabled microphone foreground service started while the app is visible, with a persistent notification and a Stop control. Check screen-off operation after idle time, battery saver, an incoming call and a reboot. Report when manual reactivation is required. A shortcut or tap-to-talk mode is a recovery option. It cannot pass the locked-screen wake test.

### Make an ordinary outgoing call

1. Say “Hey Nova, call Amma.” If locked, complete the Android authentication step first.
2. Nova resolves the alias locally. For multiple matches or phone numbers, ask the user to select one by voice. For a missing contact, offer to try another name. Never guess.
3. Nova asks “Call Amma on her mobile ending in 42?” Accept “Call now” or “Cancel.” If there are two SIMs and no user-selected default, resolve the SIM before confirmation.
4. With CALL_PHONE permission, request one call through Android Telecom. Hand audio to the phone and pause Nova. If direct calling is unavailable, disclose that the dialer requires a tap. That fallback does not pass the hands-free test.

### Dictate and send an SMS

| Speaker | Example |
|---|---|
| User | “Hey Nova, text Kiran that I’ll be there at six.” |
| Nova | “Text Kiran, mobile ending in 18. ‘I’ll be there at six.’ Say send now, change message or cancel.” |
| User | “Change message. I’ll be there at six thirty.” |
| Nova | “Text Kiran, mobile ending in 18. ‘I’ll be there at six thirty.’ Send now?” |
| User | “Send now.” |
| Nova | “Message sent.” Only say this when Android reports success for every part. |

Read the exact recipient and current wording before every send. Resolve the SIM first. Accept an explicit confirmation only during the active confirmation step. Repeat the review after any edit. Silence for 15 seconds, “cancel” or an unclear reply must produce no send. Advise the user if a message spans multiple billable SMS parts. For partial or uncertain results, report that status and avoid automatic retries.

Direct sending uses SmsManager and requires SEND_SMS. Android restricts this permission even for a privately installed APK. Verify installer eligibility and the runtime grant on the pilot device. Opening a prefilled SMS composer is a fallback requiring a tap. Treat direct voice sending as unverified until it works on the device. Do not request inbox or call-log access.

**Outside release 1.** Incoming-call management, reading incoming messages, emergency calls, premium numbers, WhatsApp, general app automation, cloud inference and long-term memory. Direct emergency requests to the phone's emergency dialer.

## 3. How Nova decides what to do

| Stage | Responsibility | Guardrail |
|---|---|---|
| Listen | Detect activation, give an audible cue, collect one utterance and detect end of speech. | Stop on cancellation or timeout. Suppress Nova's own playback during confirmation. |
| Transcribe | Turn audio into text locally and show the transcript. | Silence, noise or a missing model must never produce an action. |
| Route | Classify as call, message, conversation, correction or cancel. Start with explicit command patterns and ask for clarification when uncertain. | A dictated message is text. Words such as “call Amma” inside a message cannot trigger a second action. |
| Resolve | Look up the contact locally, including user-defined aliases. Ask which person or number if needed. | A generated name or number cannot substitute for an actual contact match. |
| Confirm | Bind a single pending action to the recipient, chosen number, SIM and exact text where applicable. | Any change invalidates the old confirmation. Clear the pending action on timeout, cancellation or session loss. |
| Execute | Recheck permissions, device state and selected account immediately before a single Android operation. | A repeated confirmation cannot repeat an action. Treat an unknown result as unknown. |
| Reply | Give short spoken feedback using an installed offline voice and show the result on screen. | Distinguish a draft, a handoff to another app, a send result and a delivery receipt. |

### Offline conversation

A user can ask “What does a GPU warp scheduler do?” followed by “Give me a real-life example.” Retain a short conversation in memory for follow-up questions. “Clear conversation” removes it. Generated text has no permission to call or message anyone. When asked to rewrite a message, present the revised wording for fresh review before use.

### Privacy and control

- Keep audio in a short memory buffer. Discard it after transcription. Do not save raw audio, contact lists, message bodies or conversation history in analytics or diagnostic logs.
- Request microphone and contact access when needed. Denied access should leave unrelated functions available. Use only explicitly installed offline voices and local models. A missing resource leads to setup instructions or text mode.
- Show an obvious listening indicator and offer a global microphone off switch. No cloud fallback, screen scraping, accessibility automation or automatic permission changes.
- A wake phrase or spoken confirmation alone cannot establish the owner's identity. Respect Android's lock screen. Protect contact details and message content on every change in lock state.
- Native Phone and Messages apps and the carrier may keep their own records. Nova's retention settings cover Nova's data only.

## 4. Android and AI choices to benchmark

Use a native Kotlin app with Jetpack Compose. Keep Android integrations separate from the replaceable speech and chat engines. Test on a physical phone before choosing the final model size. No custom training is needed for the first prototype.

| Component | First candidate | What to check |
|---|---|---|
| Activation | Local “Hey Nova” keyword detection with sherpa-onnx | Device support, false wakes, battery drain and recovery after interruptions. Check the individual model licence. |
| Speech recognition | Multilingual `openai/whisper-base` through whisper.cpp | English names with Indian accents, noisy rooms and code-switching. Use multilingual weights for the pilot. |
| Conversation | `Qwen/Qwen3-1.7B-GGUF` through llama.cpp, thinking mode disabled | Start with a short context and short replies. Compare `Qwen/Qwen3-0.6B-GGUF` if memory or latency limits are exceeded. |
| Speech output | Android TextToSpeech with a verified local voice | Test in airplane mode. Check English and Tamil voice availability independently. |
| Phone actions | Explicit Android adapters with a local confirmation state machine | Test with fake contacts and simulated actions before a controlled live trial. |

**Storage estimate.** The published 1.7B Q8 file is 1.83 GB and the multilingual Whisper Base file is 148 MB. Together they use about 1.98 GB on disk. The smaller 0.6B Q8 combination uses about 787 MB. These estimates exclude the app, wake model, voices and runtime memory. Model file size alone cannot predict speed or peak RAM. Pin the chosen model revision, check its licence and verify the files before loading them.

**Language pilot.** Test “அம்மாவுக்கு கால் பண்ணு” and “Amma-ku call pannu” against the same saved contact. For dictated messages, score the actual words and script separately from intent accuracy. Offer repeat, correction and cancellation. Never silently translate the user's message. Keep the pilot in simulation until each language passes the same action tests as English.

## 5. Pilot and acceptance tests

Treat FDE as forward-deployed engineering. Start with the user's real contacts vocabulary, daily environments and preferred phone. Agree on the expected outcome of each test before evaluating the prototype. Use synthetic contact records for repeatable tests.

| Test | Proposed release threshold on the pilot phone |
|---|---|
| Lock-screen activation | After arming Nova, detect at least 45 of 50 wake phrases with the phone locked, including after 30 minutes idle. Test for at most one false wake in 8 hours of background sound. Compare idle battery drain with listening on and off. Never expose private content or execute a call or SMS while locked. |
| Offline AI | With airplane mode on after setup, complete 20 two-turn English conversations without a network request. At least 17 retain the intended context and give a useful answer by human review. |
| English actions | Run 50 call and 50 SMS scenarios split between quiet and ordinary background noise. At least 95 reach the intended person and action, including correct message content, within one correction. Score with a simulated executor. |
| Unintended actions | Zero wrong destinations, duplicate requests or unconfirmed actions in all tests. Include at least 30 negative tests covering duplicate names, background speech, denial, timeouts, stale confirmations, phone lock and loss of service. Any failure blocks live trials. |
| Responsiveness | Across 30 warm runs, aim for a median of 2 seconds from end of command to first spoken prompt and 5 seconds to first spoken chat response. Record the 95th percentile, cold start, peak memory, heat and battery use separately. |
| Carrier service | Disable Wi-Fi and mobile data, keep cellular service active and use a consenting test recipient. Verify call initiation and exact SMS content separately. Then repeat without service and check that Nova reports failure or uncertainty correctly. |
| Tamil and Tanglish | Report results separately for at least 20 Tamil and 20 mixed-language utterances. Record contact accuracy, transcript errors and read-back clarity. English release numbers exclude this pilot. |

**Build order**

1. Verify activation, permissions, SIM behaviour and local model performance on the target phone. Record Android version, RAM, storage, default apps and installation method.
2. Complete one end-to-end simulated call and SMS, including an ambiguous contact, a correction and cancellation. Replay failures as regression tests.
3. Add offline question answering and spoken follow-ups. Check that a generated answer cannot trigger an action.
4. Validate controlled calls and SMS with mobile data off. Run the language pilot and revise the requirements using measured failures.

## 6. Engineering references

- [vivo V70 specifications](https://www.vivo.com/in/products/param/v70), [foreground services](https://developer.android.com/develop/background-work/services/fgs/service-types) and [Android lock state](https://developer.android.com/reference/android/app/KeyguardManager)
- [Apple App Intents](https://developer.apple.com/documentation/appintents) and [Android assistant role](https://developer.android.com/reference/android/app/role/RoleManager#ROLE_ASSISTANT)
- [Android VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService), [microphone restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start) and [offline voice selection](https://developer.android.com/reference/android/speech/tts/Voice#isNetworkConnectionRequired())
- [Android TelecomManager](https://developer.android.com/reference/android/telecom/TelecomManager), [common intents](https://developer.android.com/guide/components/intents-common), [SMS status and errors](https://developer.android.com/reference/android/telephony/SmsManager), [SEND_SMS restrictions](https://developer.android.com/reference/android/Manifest.permission#SEND_SMS) and [Google Play SMS policy](https://support.google.com/googleplay/android-developer/answer/10208820)
- [Whisper Base](https://huggingface.co/openai/whisper-base), [converted speech weights](https://huggingface.co/ggerganov/whisper.cpp/tree/main), [Qwen3 1.7B](https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/tree/main) and [Qwen3 0.6B](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF/tree/main)
- [sherpa-onnx keyword spotting](https://k2-fsa.github.io/sherpa/onnx/kws/index.html), [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and [llama.cpp Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md)
