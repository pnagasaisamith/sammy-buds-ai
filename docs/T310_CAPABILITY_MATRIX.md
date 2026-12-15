# T310 Capability Matrix

Unit: realme Buds T310, product id `063C12`, firmware 1.1.0.45. Evidence: `docs/HARDWARE_DISCOVERY.md`, `docs/NOISE_CONTROL_WRITE_TEST.md`, `test-runs/2026-12-15_campaign-1/`.

Each row has exactly one status:

| Status | Meaning |
|---|---|
| READ_ONLY_VERIFIED | This unit answered the query with status `00` |
| WRITE_ACKNOWLEDGED | This unit accepted the write (`00`); no read-back exists |
| WRITE_READBACK_VERIFIED | This unit accepted the write, and a read reported the requested value |
| PHYSICALLY_TESTED | The effect was observed (heard, felt, measured) by a person |
| NOT_SUPPORTED | This unit does not answer, refuses, or its firmware lacks it |
| EXPERIMENTAL | Claimed by the bitmap or a vendor table, never exercised on this unit |

| Capability | Command | Status | Notes |
|---|---|---|---|
| Product id | `0x0103` | READ_ONLY_VERIFIED | `063C12` |
| Firmware version | `0x0105` | READ_ONLY_VERIFIED | Only buds outside the case report |
| Command bitmap | `0x0100` | READ_ONLY_VERIFIED | `BF 1F 5A 20 45 04 40 00` |
| Battery L / R / case, charging | `0x0106`, push `01` | READ_ONLY_VERIFIED | Level `0` = unknown, never shown as 0 % |
| Wear state | `0x0109` | READ_ONLY_VERIFIED | In-ear (`03`) and in-case (`00`) observed |
| Noise control: Off | `0x0404 01 01 01` | WRITE_READBACK_VERIFIED | 2 sessions |
| Noise control: Transparency | `0x0404 01 01 02` | WRITE_READBACK_VERIFIED | 2 sessions |
| Noise control: ANC strong | `0x0404 01 01 08` | WRITE_READBACK_VERIFIED | Highest-strength ANC setting on the T310 |
| Noise control: ANC light / medium | `0x0404 01 01 04 / 10` | EXPERIMENTAL | Vendor mode table only; not authorized |
| Noise control: Smart / Adaptive | — | NOT_SUPPORTED | Not in the T310 mode tree |
| Hold-gesture noise-control cycle | `0x010C 02 01` | READ_ONLY_VERIFIED | Cycle = Transparency ↔ ANC (`0x0A`) |
| EQ presets 0–3 | `0x0406`, `0x010F` | WRITE_READBACK_VERIFIED | Nature Balance, Bass Boost, Clear Vocals, Clear Bass |
| Custom EQ: create / select / delete | `0x0418`, `0x0122` | WRITE_READBACK_VERIFIED | 6 bands 50 Hz–16 kHz, −6..+6 dB, ids from 4, 3 slots |
| Custom EQ: save/modify (action 2) | `0x0418 02` | EXPERIMENTAL | Used by the MIT reference; not run here |
| Dynamic sound bands read | `0x012C` | READ_ONLY_VERIFIED | 3 bands, −5..+5 |
| Dynamic sound band write | `0x041B FB 05 <lvl> <band>` | EXPERIMENTAL | Captured by a reference project on a T310; not run here |
| Dynamic bass switch | `0x0403 1D` | WRITE_READBACK_VERIFIED | |
| Game mode / low latency | `0x0403 06` | WRITE_READBACK_VERIFIED | Latency effect not measured |
| Voice enhancement | `0x0403 09` | WRITE_READBACK_VERIFIED | |
| Wind-noise reduction | `0x0403 1A` | WRITE_READBACK_VERIFIED | |
| 3D audio | `0x0403 1B` | WRITE_READBACK_VERIFIED | Fixed virtualizer; no head tracking (no `0x012A`) |
| Dual connection | `0x0403 11`, `0x0112` | READ_ONLY_VERIFIED | Write deliberately not tested |
| Dual-connection device action | `0x040B` | EXPERIMENTAL | Addresses are stored in display order on this unit |
| Gesture table read | `0x0108` | READ_ONLY_VERIFIED | Double = play/pause, triple = next, hold = noise cycle, both buds |
| Gesture write | `0x0401` | EXPERIMENTAL | Tested by a reference project's T310 owner; not authorized here |
| Find my earbuds | `0x0400` | EXPERIMENTAL | Bitmap bit 5; loud; needs separate approval |
| Fit test | `0x0405`, push `04` | EXPERIMENTAL | Bitmap bit 9, event `04` offered and subscribed; skipped (one bud in case) |
| Current codec | `0x0114` | READ_ONLY_VERIFIED | `01` = SBC on the PC link |
| Codec list / spatial type / batch / alert volume / tap sensitivity / head gestures | `0x0123 012A 012F 0130 0133 0134` | NOT_SUPPORTED | Not in the bitmap; never sent |
| Golden Sound / hearing profile | `0x0115` | NOT_SUPPORTED | No reply although bit 19 is set; switch `0B` write refused in the reference capture |
| Personalised ANC | `0x011A`, `0x0412` | NOT_SUPPORTED | Bitmap bit 26 not set |
| BassWave level read | `0x0124` | NOT_SUPPORTED | Not answered (reference capture); use `0x012C` |
| Volume enhancer | `0x0407` | EXPERIMENTAL | Bitmap bit 11; payload known only from another model |
| Event subscription | `0x0205` | WRITE_ACKNOWLEDGED | Ack lists all 6 codes. Battery push seen. No push for host-made ANC / switch changes |
| Feature-id presence via `0x010D` | — | — | Unreliable: this firmware answers any id asked |
| USB data from the charging case | — | NOT_SUPPORTED | No USB device enumerates |
| Firmware update / flashing | `0x03xx` | NOT_SUPPORTED | Out of scope by rule; never sent |

**Not one row is PHYSICALLY_TESTED.** You can promote a row by listening: ANC vs Off vs Transparency, the presets, 3D audio, and game mode.
