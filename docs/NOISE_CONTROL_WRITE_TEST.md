# Noise-Control Write Test: realme Buds T310

| | |
|---|---|
| Result | **PASS**: 3 of 3 modes set, acknowledged and confirmed by read-back; original mode restored |
| Date | 2026-12-15, 00:05:21–00:05:25 IST (18:35 UTC on 2026-12-14) |
| Device | realme Buds T310, product id `063C12`, firmware 1.1.0.45 (right bud) |
| Host / link | Windows 11 PC, SPP `1101` over COM3; earbuds also connected to the phone (dual connection) |
| State | Right bud in the ear, left bud in the closed case. Stationary, indoors |
| Approved by | User, in chat, for this sequence only |
| Script | `scripts/t310_anc_write_test.py` |
| Raw log | `docs/anc-write-test-1.json` |

## Scope and safeguards

The script can send only two commands, enforced by assertions before each write:

- `0x010C 01 01`: read the noise-control mode
- `0x0404 01 01 <mask>`, with `<mask>` limited to `01` Off, `02` Transparency, `08` ANC strong

It stops on any non-`00` status, a malformed reply, a 2 s timeout, or a read-back that differs from the request. Whether it passes or stops, it then restores the saved mode. No firmware, experimental, ANC-level (`04`, `10`, `20`), hold-cycle or other command was sent.

After each acknowledgement, the script waited 1.0 s before reading the mode back.

## Results

| # | Step | Request (TX) | Reply (RX) | Status | Requested | Reported | Match | Latency |
|---|---|---|---|---|---|---|---|---|
| 1 | Save original | `AA 09 00 00 0C 01 41 02 00 01 01` | `00 01 01 08` | `00` | — | `0x08` ANC strong | — | 58.1 ms |
| 2 | Set Off | `AA 0A 00 00 04 04 42 03 00 01 01 01` | `00` | `00` accepted | `0x01` | | | 85.0 ms |
| 3 | Read back | `AA 09 00 00 0C 01 43 02 00 01 01` | `00 01 01 01` | `00` | `0x01` | `0x01` Off | **Yes** | 91.2 ms |
| 4 | Set Transparency | `AA 0A 00 00 04 04 44 03 00 01 01 02` | `00` | `00` accepted | `0x02` | | | 42.9 ms |
| 5 | Read back | `AA 09 00 00 0C 01 45 02 00 01 01` | `00 01 01 02` | `00` | `0x02` | `0x02` Transparency | **Yes** | 50.5 ms |
| 6 | Set ANC strong | `AA 0A 00 00 04 04 46 03 00 01 01 08` | `00` | `00` accepted | `0x08` | | | 35.2 ms |
| 7 | Read back | `AA 09 00 00 0C 01 47 02 00 01 01` | `00 01 01 08` | `00` | `0x08` | `0x08` ANC strong | **Yes** | 146.4 ms |
| 8 | Restore check | read | `0x08` | `00` | `0x08` (original) | `0x08` | **Yes** | — |

- Failures: **none**.
- Restore: the last step of the sequence already set the original mode (ANC strong). The restore check read `0x08`, so no extra write was needed. **Final state: ANC strong (`0x08`), the same as before the test.**
- Write acknowledgement latency: 35–85 ms (mean 54 ms). Read latency: 50–146 ms (median 75 ms, n = 4).
- Every reply echoed the request's sequence byte (`41`–`47`).
- No push frames arrived. This is expected: the test did not subscribe to events (`0x0205`), and an ANC change is silent without that subscription.

## Findings

1. **The T310 uses the same bit values for setting and reporting the mode.** Each read-back returned exactly the mask that was written (`01`, `02`, `08`). This matches the realme rule in the OPPO protocol notes and differs from OnePlus Buds 4, whose report table differs from its write table.
2. **One bud in the ear is enough** to accept a noise-control write. The "no bud in ear" refusal (status `0E`) did not occur, with the left bud in the closed case.
3. **The control link from a second host works while the phone is also connected.** All writes from the PC were accepted with the phone connected over dual connection.

## Capability status after this test

| Mode | Wire value | Status |
|---|---|---|
| Off (Normal) | `0x01` | **REAL_DEVICE_TESTED**: write acknowledged, device reports `0x01` |
| Transparency | `0x02` | **REAL_DEVICE_TESTED**: write acknowledged, device reports `0x02` |
| ANC strong | `0x08` | **REAL_DEVICE_TESTED**: write acknowledged, device reports `0x08`. Highest-strength ANC setting the T310 is known to offer |
| ANC light | `0x04` | EXPERIMENTAL: listed in the vendor mode table for this model; not sent |
| ANC medium | `0x10` | EXPERIMENTAL: listed in the vendor mode table for this model; not sent |
| ANC smart | `0x20` | UNSUPPORTED on the T310: not in its mode tree |

"REAL_DEVICE_TESTED" here means the firmware accepted the mode and reports it as active. It does not measure how much noise is cancelled. The acoustic effect was not measured, and no attenuation figure can be claimed from this test.

## Not covered

- Persistence across a case-close / reconnect cycle.
- Behaviour with both buds in the ears, and with no bud in an ear (expected status `0E`).
- The ANC light and medium levels (`0x04`, `0x10`): candidates for a separate approved test.
- Mode-change pushes after subscribing to event `03`, which the Android engine will rely on.
- Acoustic attenuation (needs a measurement microphone and a repeatable noise source).
