# ANC Optimization: realme Buds T310

## Original state

ANC strong (`0x08`). Wind-noise reduction on. The hold gesture cycles Transparency ↔ ANC. Read on 2026-12-15 and unchanged after both test sessions.

## Modes the firmware exposes

| Mode | Wire | Status |
|---|---|---|
| Off | `01` | WRITE_READBACK_VERIFIED |
| Transparency | `02` | WRITE_READBACK_VERIFIED |
| **ANC strong** | `08` | **WRITE_READBACK_VERIFIED: the maximum ANC setting the T310 accepts** |
| ANC light / medium | `04` / `10` | EXPERIMENTAL (vendor table only, never sent) |
| Wind-noise reduction | switch `1A` | WRITE_READBACK_VERIFIED |

No adaptive or personalised ANC exists: personalised ANC is not in the bitmap, and Smart is not in the mode tree. The microphone layout (feedforward and feedback) and the ANC filter coefficients are inside the firmware. No command exposes them. **Software cannot raise attenuation beyond what ANC strong gives.** What software can influence is fit (seal) and the choice of mode.

## Applied commands (all restored afterwards)

`0x0404 01 01 01` → `02` → `08`, each with read-back, in two sessions (`docs/NOISE_CONTROL_WRITE_TEST.md`, `test-runs/2026-12-15_campaign-1/`). Wind `0x0403 1A 01/00/01`.

## Confirmed results

- The firmware accepts all three modes and reports each one exactly (write ack 32–85 ms, read-back 50–146 ms).
- No mode-change push for host writes: the app must read back.
- **No attenuation was measured.** No calibrated microphone or head-and-torso setup was available.

## Measurement method (to run, not run)

1. A steady noise source: a recorded cabin or train noise loop through a speaker at a fixed position and volume, about 70 dB SPL at the ear position, checked with a sound-level meter.
2. A measurement microphone inside an ear simulator, or a coupler with the bud sealed on it. A phone microphone held near the ear is not valid for dB claims.
3. 30 s recordings in Off, Transparency and ANC strong, repeated 3 times, with the bud re-seated between repeats.
4. Report attenuation per third-octave band, as Off minus ANC. Expect most of the effect below about 1 kHz; passive sealing dominates above.
5. Repeat with each ear-tip size. The best seal usually matters more than any setting.

## Software profiles (in the app; each applies only verified commands)

| Profile | Noise control | Other | Note |
|---|---|---|---|
| TRAVEL MAX | ANC strong | wind reduction as the user set it | Seated travel |
| TRAIN | ANC strong | user's chosen EQ preset | |
| STUDY | ANC strong | Nature Balance | |
| OFFICE | user's choice (default Transparency) | | |
| AMBIENT | Transparency | | |
| CALL | Transparency | | So the wearer hears their own voice. The T310 has no call-specific mic setting |
| RIDE SAFETY | Transparency, ANC locked out | | The app warns that earbuds are no substitute for road awareness, and recommends one bud or none while riding |

## Recommendation

For maximum noise reduction, use **ANC strong** with the ear tip that seals best: the largest size that stays comfortable, with no leak felt while chewing or talking. Leave wind reduction on outdoors. Indoors, compare it on and off by ear.

## Limitations

The ANC strength numbers on the manufacturer's spec sheet were not verified here. No acoustic measurement exists yet. ANC light and medium were not tested.
