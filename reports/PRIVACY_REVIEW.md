# Privacy review

| Data | Where it goes | Control |
|---|---|---|
| Gemini API keys | Keystore-encrypted prefs on the phone; sent only to `generativelanguage.googleapis.com` in a header | Change or remove in the app; never logged |
| Chat text, last 8 turns, bud state, memory | Google Gemini, **only when Cloud AI is on** and the user sends a message | Cloud AI toggle; the pill shows "☁ Gemini" while it is active |
| Memory facts | Local prefs; added to requests only while "Use memory" is on | View or delete each item |
| Smart ANC mic sampling | 1.5 s in RAM, reduced to one loudness number, **never stored or sent** | Toggle; Android's mic indicator shows while it samples |
| Mic Studio takes | RAM; WAV only when the user taps Save (app-private external dir) | User action |
| Step counter (walking rule) | Step events only, on the phone | Toggle + ACTIVITY_RECOGNITION permission |
| Location on connect/disconnect | Opt-in, last known fix per event, local only | Toggle + delete history |
| Protocol log | In memory; Bluetooth addresses and device names redacted | n/a |
| Usage counters | Per key per day ok/err counts; no content | n/a |

Not done:
- No notifications are read.
- No background location.
- No analytics or telemetry.
- Nothing is sent to Gemini automatically. Every request starts from a user message.
- The Windows app (Credential Manager) is not built yet.
