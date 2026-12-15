# AI latency

| Path | Measured | Notes |
|---|---|---|
| On-device intent parser | not timed (instant, no network) | Keyword rules, then a typed action |
| Bud command round-trip | logged per command in Diagnostics → `latencySummary()` | RFCOMM write → ACK |
| Gemini request | **not yet measured** | The per-key Test button records request latency; run it with the phone unlocked |
| Speech in | Google RecognizerIntent | System UI, not timed |
| Speech out | Android TTS | Interruptible ("Stop voice") |

Voice is **turn-based**: speech recognition, then Gemini, then TTS. It is not live, two-way, streaming voice. The UI states this.
