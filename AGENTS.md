# Nova development rules

Read docs/Nova_Requirements_v1.md first. It defines Release 1. Use the current task to limit scope. Flag conflicts and leave the requirements unchanged unless asked to revise them.

- Build a native Kotlin and Jetpack Compose app. Keep decision logic testable in plain Kotlin. Provide interfaces for microphone input, speech recognition, contacts, lock state, time, SIMs, phone actions, chat and speech output. Introduce each when needed.
- Keep runtime inference local. No cloud fallback, remote telemetry, accessibility automation or API keys. Keep real contacts, phone numbers, recordings, prompts, messages, signing keys and local model files out of source control, agent context and logs. Use synthetic fixtures. Check the merged manifest for unexpected permissions.
- Default to simulation. Label simulated results on screen. Never make a real call or send a real SMS as part of an agent run or automated test. Use device checks only within the requested task. Never bypass Android permissions.
- Require Android authentication before revealing private information or performing private actions. On relock, clear pending actions and hide private UI. Keep locked questions in a fresh session.
- Only explicit commands enter the action flow. Generated replies, read-back audio and dictated content cannot issue commands. Resolve contact, number and SIM before review. Ask when ambiguous. Never guess.
- Bind confirmation to one current review. Invalidate on edit, lock, cancellation, session loss, unclear reply or 15 seconds of silence. Require a fresh review after changes. Consume confirmation once and recheck device state, permissions and SIM before execution. Never auto-retry. No emergency or premium calls.
- Separate draft, handoff, requested, sent, delivered, failed, partial and unknown outcomes. SMS sent requires all parts to report success.
- For each change, run applicable tests and a debug build when available. Report changed files, commands, observed results, limitations and the next manual test. Distinguish simulated, hardware-verified and untested behavior. Keep unrelated files intact.
