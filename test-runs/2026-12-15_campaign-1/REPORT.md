# Hardware Campaign 1: realme Buds T310

| | |
|---|---|
| Result | **COMPLETED.** Every authorized write was acknowledged and confirmed by read-back. **Final state = baseline** (checked field by field) |
| Time | 2026-12-15 00:10:12–00:10:56 IST (44 s), 93 frames sent |
| Device | `063C12`, firmware 1.1.0.45 (right bud). Right bud in the ear; left bud in the closed case |
| Link | Windows PC, COM3 (SPP `1101`); the phone stayed connected through dual connection |
| Script | `scripts/t310_campaign.py`. Allowlist checked offline first: 8 allowed frames passed, 13 forbidden frames refused |
| Raw data | `campaign.json` (bytes, latencies, pushes; addresses and names redacted) |

## Baseline (saved before any write) and final state

| | Baseline | Final |
|---|---|---|
| Noise control | `0x08` ANC strong | `0x08` ANC strong |
| EQ | 3 Clear Bass | 3 Clear Bass |
| Switches `06 09 1A 1B 1D` | 0 0 1 0 1 | 0 0 1 0 1 |
| Custom EQ profiles | none | none |

**Rollback:** nothing to roll back. If the earbuds ever need to be put back to this baseline by hand, the frames are `0x0404 01 01 08`, `0x0406 03`, `0x0403 06 00`, `0x0403 09 00`, `0x0403 1A 01`, `0x0403 1B 00` and `0x0403 1D 01`.

## Read-only discovery

| Query | Reply | Finding |
|---|---|---|
| `0x0107` upgrade capability | `00 01 01 03` | One entry: `01 03`. Recorded only; the firmware-upgrade class is out of scope |
| `0x0108` gesture table | 6 entries | Both buds: **double tap = play/pause, triple tap = next track, hold = noise-control cycle**. No single-tap or slide entry exists in the table |
| `0x0114` codec | `00 01` | **SBC** on the PC link. The codec is per link; the phone link may differ |
| `0x0115` Golden Sound record | **no reply** (2 s timeout) | Although bitmap bit 19 claims it. Golden Sound = NOT_SUPPORTED |
| `0x010D`, 20 ids | all 20 returned a value | See the caveat below |
| `0x0205` subscribe `01-06` | `00 06 01 00 02 00 03 00 04 00 05 00 06 00` | Every requested event accepted |

**Caveat on feature switches.** The T310 returned a value for every one of the 20 ids asked: `04 05 06 07 08 09 0B 0C 11 16 18 1A 1B 1C 1D 21 26 27 28 36`. A reference capture shows the same firmware refusing writes to `04 0B 18 27 35` with status `01`. **On this firmware, an id in the `0x010D` reply does not prove the feature exists.** The read-back proves the value is stored, not that the earbuds act on it. Only the five ids below were written.

## Test A: noise control

| Mode | Status | Ack | Read back | Match |
|---|---|---|---|---|
| Off `0x01` | `00` | 79.1 ms | `0x01` | Yes |
| Transparency `0x02` | `00` | 32.4 ms | `0x02` | Yes |
| ANC strong `0x08` | `00` | 37.2 ms | `0x08` | Yes |

No ANC push (`03`) arrived although event `03` was subscribed. The T310 pushes ANC only for changes made on the buds, not for changes this host makes. **The app must read back after its own writes.**

## Test B: built-in EQ

| Preset | Status | Ack | Read back | Match | Dynamic bands L/M/H |
|---|---|---|---|---|---|
| 0 Nature Balance | `00` | 47.6 ms | 0 | Yes | 0 0 0 |
| 1 Bass Boost | `00` | 39.8 ms | 1 | Yes | 0 0 0 |
| 2 Clear Vocals | `00` | 56.1 ms | 2 | Yes | 0 0 0 |
| 3 Clear Bass | `00` | 117.5 ms | 3 | Yes | 0 0 0 |

The dynamic-sound bands stayed at 0 for every preset. In the reference capture, Bass Boost set them to +3, −2, +2. On this unit, the presets and the dynamic-sound sliders are independent.

## Test C: temporary custom EQ

| Step | Result |
|---|---|
| List before | 0 profiles |
| Create `SammyTest`, 6 bands at 0 dB (`0x0418 01 FA 06 00 …`) | `00`, **id 4 assigned**. Listed with bands 50/250/1k/4k/8k/16k Hz at 0 dB and range −6..+6. **The earbuds selected it on creation** |
| Select id 4 | read back 4, match |
| Restore Clear Bass | read back 3 |
| Delete id 4 (`0x0418 03 …`) | `00`; list has 0 SammyTest profiles; EQ still 3 (the delete did not change the selection) |

## Test D: feature switches (one at a time: on, read, off, read, restore)

| Id | Feature | Original | On → read | Off → read | Final | Restored |
|---|---|---|---|---|---|---|
| `06` | Game mode / low latency | 0 | 1 ✓ (79.8 ms) | 0 ✓ | 0 | Yes |
| `09` | Voice enhancement | 0 | 1 ✓ | 0 ✓ | 0 | Yes |
| `1A` | Wind-noise reduction | 1 | 1 ✓ | 0 ✓ | 1 | Yes |
| `1B` | 3D (spatial) audio | 0 | 1 ✓ | 0 ✓ | 0 | Yes |
| `1D` | Dynamic bass | 1 | 1 ✓ | 0 ✓ | 1 | Yes |

Not written, by rule: `11` dual connection (phone and PC connected), `17` power saving (reboots the buds), `18` Hi-Res (restarts the link).
No `0x0503` or `05` push arrived for these changes.
Because of the caveat above, these switches are **WRITE_READBACK_VERIFIED**, not PHYSICALLY_TESTED. Whether each one changes the sound must be checked by ear.

## Fit test

**Skipped.** Wear before the test: right = in ear, left = in the closed case. The test needs both buds worn. Run `python -I scripts\t310_campaign.py --port COM3 --out test-runs\<new dir> --skip discovery,A,B,C,D --fit` with both buds in, in a quiet room.

## Events observed

One push: `0x0204 01 02 02 64 03 00`, battery: right 100 %, case level not known. It arrived after the subscription, with sequence byte `13`, not `FF`. **The parser must not rely on `FF` to recognize a push.**

## Latency (92 replies)

min 23.6 ms · median 56.1 ms · p95 105.3 ms · max 314 ms (one EQ read during Test B).
