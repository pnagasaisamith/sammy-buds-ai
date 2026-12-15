# realme Link reverse engineering: T310 findings

Source: realme Link 5.8.811.2814, `base.apk` pulled from the user's phone (SHA-256 `88325841…E431E7`). Static reading only: nothing was executed. Decompiled with JADX 1.5.7 (`classes37.dex`, `classes40.dex`).

The decompiled sources stay in `re-work/` for local reference only. They are realme's code and are **not** part of Sammy or its distribution. Sammy re-implements only interoperability facts: command numbers, byte layouts and allowed values.

## T310 capability config (`assets/headsetRusConfig/…`, `modelId: 063C12`, `sdkVendor: VENDOR_TL`)

| Item | Meaning |
|---|---|
| `ITEM_NOISE_REDUCTION` / `CLOSE` / `TRANSPARENT` | ANC, Off, Transparency |
| `ITEM_DEEP_REDUCTION`, `ITEM_MEDIUM_REDUCTION`, `ITEM_LIGHT_REDUCTION` | Three ANC strengths. No "smart" or adaptive level for this model |
| `ITEM_NOISE_CONTROL_STRENGTHEN_VOICE`, `ITEM_NOISE_CONTROL_WIND_NOISE` | Voice enhancement (`0x09`), wind (`0x1A`) |
| `ITEM_DYNAMIC_SOUND_EFFECT`, `ITEM_SOUND_EFFECT_CONFIG`, `ITEM_3D_SOUND_EFFECT` | Dynamic bass, EQ, 3D |
| `ITEM_SOUND_ENHANCE` | Only in region 3 |
| `ITEM_DOLBY_ATMOS`, `ITEM_OREALITY_AUDIO` | Phone-side features, not earbud commands |
| `ITEM_GAME_MODE`, `ITEM_COMPACTNESS_DETECT` (fit test), `ITEM_WHITE_NOISE` (phone-generated), `ITEM_KEY_SETTING`, `ITEM_TAKE_PHOTO`, `ITEM_SEARCH_HEADSET`, `ITEM_FIND_PHONE` | Other features |

Gesture options realme offers on the T310, per bud:

| Gesture | Options |
|---|---|
| Double tap | Play/pause, next, assistant, off |
| Triple tap | Previous, next, volume up, volume down, assistant, game mode, off |
| Hold | Noise-control cycle, assistant, game mode, off |

## Protocol facts (TL SDK, `com.realme.iot.headset.tl`)

- **Noise level** `0x0404 01 01 <v>`. realme's mapping (`TLHeadsetConnectionImp.O5`):
  - deep → `0x08`
  - medium → `0x10`
  - light → `0x04`
  - off → `0x01`
  - transparency → `0x02`
  - smart → `0x20` (not offered on the T310)
- **Hold cycle** `0x0404 02 01 <mask>` for standard-protocol models (the T310 is `PROTOCOL_STANDARD`). The mask is a bit set of the noise values:
  - `0x03` Off + Aware
  - `0x09` Off + ANC
  - `0x0A` Aware + ANC
  - `0x0B` all three
- **Gestures** `0x0401`: `<count>` then 4-byte entries `<bud> <b1> <action> <function>`, the same layout `0x0108` returns (`SetCommandManager.s`, `KeyFunctionInfo`).
- **Find buds** `0x0400 <1|0>`.
- **Feature bitmap → commands** (`Protocol.b2`):
  - bit 3 → `0x0108`/`0x0401`
  - bit 5 → `0x0400`
  - bit 7 → `0x010D`/`0x0403`
  - bit 8 → `0x010C`/`0x0404`
  - bit 9 → `0x0405`
  - bit 10 → `0x0406`/`0x010F`
  - bit 34 → `0x0122`/`0x0418`
  - bit 38 → `0x0124`/`0x041B`
  - bit 54 → `0x012C`

## What this means for "more ANC"

**Deep (`0x08`) is the maximum.** realme's own app offers nothing stronger for this model, and there is no adaptive or smart mode for it. The remaining gain is acoustic: ear-tip seal (fit test) and the right tip size.

## Verified on the user's T310 (2026-12-15, from the phone app, each read back and then restored)

| Write | Result |
|---|---|
| ANC Medium `0x10` | Read back Medium |
| ANC Light `0x04` | Read back Light |
| ANC Deep `0x08` | Read back Deep |
| Hold cycle `0x09` (Off ↔ ANC) | Read back, then restored `0x0A` |
| Gesture: left triple tap → Volume up (`0x0B`) | Read back, then restored Next track |

Not yet run:
- Fit test (needs both buds worn).
- Find buds (loud: needs the user present and the buds out of the ears).
