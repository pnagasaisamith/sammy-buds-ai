# ANC before / after: realme Buds T310 (fw 1.1.0.45)

## What was measured
No acoustic measurement rig (ear simulator, calibrated mic) was available. **No dB attenuation numbers are claimed.**
Every result below is a firmware readback: the value was written, then read back from the buds.

| Setting | Wire value | Write + readback | Restored |
|---|---|---|---|
| ANC Deep | 0x0404 01 01 08 | OK, real device | n/a (baseline) |
| ANC Medium | … 10 | OK, real device | Deep |
| ANC Light | … 04 | OK, real device | Deep |
| Transparency | … 02 | OK (earlier session) | Deep |
| Off | … 01 | OK (earlier session) | Deep |
| "Smart"/adaptive 0x20 | n/a | **Not offered by T310 firmware** (realme Link config) | n/a |

## Findings
- **Deep is the firmware maximum.** No software can make the hardware cancel more than Deep. The real-world upgrade is ear-tip seal: the in-app fit test (0x0405) runs only with both buds in your ears and you present.
- **New in the app: Smart ANC.** This is app-side, and the T310 cannot do it itself. The app samples ambient loudness through the phone mic for 1.5 s every 20 s, takes the median of 3 readings, applies hysteresis (up 55/67 dB, down 50/62 dB, ± sensitivity), and holds each level for at least 60 s. It then writes Light, Medium or Deep through the same read-back command. Unit tests: `shared/audio-dsp/src/test/.../AncPolicyTest.kt` (6 passing).
- The dB values Smart ANC shows are **uncalibrated, relative phone-mic levels**. They are not SPL.

## Not yet done
- Smart ANC switching has not been run on the device in real environments (quiet room, street, metro).
- A subjective A/B log per environment is still to come. Use the app's Live timeline, which records every automatic change.
