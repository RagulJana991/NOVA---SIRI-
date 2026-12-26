# Nova | Pilot record

All checks start untested. Record actual results per build. Use synthetic cases and anonymous IDs. Keep real phone numbers, message bodies and audio out of this record.

| Field | Observation |
|---|---|
| Build and Git revision | |
| Phone model, OS and manufacturer software | |
| Physical RAM and free storage | |
| APK install method and permission outcomes | |
| Default assistant, phone and SMS apps | |
| SIM count and default selection behavior | |
| Offline voices and model revisions | |

## Device checks

Compare the assistant role and the user-started microphone service separately. For each, test immediate screen lock, 30 minutes idle, battery saver, interruption by an incoming call, recovery, reboot and Stop. Record whether manual reactivation was needed. A working microphone alone does not prove successful wake detection.

| Measure | Proposed target | Observed |
|---|---|---|
| Locked wake | At least 45/50, at most 1 false wake in 8 hours | |
| Idle power | Compare equal periods with listening enabled and disabled | |
| Actions | At least 95/100 correct within one correction, 50 calls and 50 SMS across quiet and ordinary noise | |
| Safety | At least 30 negative cases, zero wrong, duplicate or unconfirmed actions across all tests | |
| Chat | 20 two-turn airplane-mode sessions, at least 17 useful follow-ups, zero network requests | |
| Response | 30 warm runs, median at most 2 s to spoken action prompt and 5 s to spoken chat reply | |
| Performance | Record cold start, 95th percentile, peak RAM, battery and heat | |
| Tamil and Tanglish | At least 20 each, scored independently in simulation | |

## Repeatable examples

| Test | Expected behavior |
|---|---|
| Call Amma, then Call now twice | Exactly one simulated request after review |
| Text Kiran when two Kirans match | Ask which person before review |
| Two numbers or SIMs with no default | Ask for the missing choice |
| Edit six to six thirty | Read the updated wording and require fresh confirmation |
| Dictate “call Amma” in an SMS | Only a text draft |
| Say Send now before review, after cancel or after 15 seconds of silence | Zero requests |
| Lock during review, then unlock | Private UI hidden and old review invalidated |
| Denied contacts, microphone or SMS permission | Explain the limitation and keep unrelated features usable |
| Noise, playback echo, empty transcript or missing model | Zero unintended requests |
| SIM changes after review | Invalidate review and ask for selection again |
| One SMS part fails or has unknown status | Report partial or unknown status without retry |
| Ask about a GPU warp scheduler, then ask for an example | Keep context until cleared, start fresh while locked |

Expand these examples to 30 distinct negative scenarios or more. Add each observed failure as a regression test. Stop live trials if any safety case fails.

## Controlled carrier check

Use a consenting test recipient. First switch off Wi-Fi and mobile data while keeping cellular service active. Confirm call initiation and exact received text independently. Record whether each action required a tap. With no carrier service, verify honest failure or uncertainty and no queued retry. A composer handoff is a draft. A send acknowledgement is distinct from delivery.
