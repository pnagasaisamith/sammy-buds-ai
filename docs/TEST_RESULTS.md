# Test Results

| Suite | Classification | Result | Evidence |
|---|---|---|---|
| Protocol unit tests (`shared/t310-protocol`, 13 tests) | UNIT_TESTED | **13/13 pass** | Frame encoding against accepted T310 frames, split/noisy/back-to-back streams, LEB128, slices, decoders on captured replies, allowlist rules, push events |
| DSP unit tests (`shared/audio-dsp`, 6 tests) | UNIT_TESTED | **6/6 pass** | Measured gain of real sines matches coefficient response within 0.3 dB for all 13 presets; +12 dB into the limiter gives no clipping; shelves, balance, width |
| Probe self-test (`scripts/t310_probe.py --selftest`) | UNIT_TESTED | Pass | |
| Read-only probe, 2 runs | REAL_DEVICE_TESTED | 13/13 replies each run, median 59 ms | `docs/probe-run-*.json` |
| Noise-control write test | REAL_DEVICE_TESTED | 3/3 modes written and read back, restored | `docs/NOISE_CONTROL_WRITE_TEST.md` |
| Campaign 1 (discovery, subscribe, A–D) | REAL_DEVICE_TESTED | All writes read back; final state = baseline; fit test skipped (one bud in case) | `test-runs/2026-12-15_campaign-1/` |
| Android APK build (`assembleDebug`) | — | **Builds** (8.5 MB) | `dist/Sammy-Buds-AI-Android-debug.apk` |
| Android app on the phone (iQOO Neo 10, Android 17) | REAL_DEVICE_TESTED (reads) | Installs and launches (cold start 553 ms). First build crashed on connect (`cancelDiscovery()` needs BLUETOOTH_SCAN): fixed, and connect now never throws on a missing permission. Connects over SPP once realme Link is stopped, and reads model 063C12, firmware 1.1.0.45, codec SBC, battery, wear, noise mode, EQ, gesture table and dual list. Reads take 53–95 ms | Screenshots taken over ADB on 2026-12-15 |
| App writes from the phone: Vibes | REAL_DEVICE_TESTED | "Beast" (EQ Bass Boost, 3D on) applied from the phone and read back; then "Daily" restored the original state (ANC, Clear Bass, dynamic bass and wind on), also read back | Screenshots over ADB, 2026-12-15 |
| ANC levels Medium / Light / Deep, from the phone | REAL_DEVICE_TESTED | All three read back; left on Deep | `docs/REALME_LINK_FINDINGS.md` |
| Hold-gesture cycle (`0x0404 02 01`) | REAL_DEVICE_TESTED | Off ↔ ANC read back, then restored Aware ↔ ANC | same |
| Gesture edit (`0x0401`) | REAL_DEVICE_TESTED | Left triple tap → Volume up read back, then restored Next track | same |
| AI assistant (on-device commands) | REAL_DEVICE_TESTED | "battery status" answered from the buds. The Gemini path needs the user's own key: not run | — |
| Live translator, focus sounds | Built | Not run on the phone yet | — |
| Fit test, Find buds | Built | Not run: needs both buds worn / the user present | — |
| Sound packs (custom EQ with non-zero gains) | — | Not yet run. Custom EQ create/delete was verified only with flat gains | — |
| Windows companion, AI, speech, translation | — | Not built | `docs/KNOWN_LIMITATIONS.md` |

Run them again:

```powershell
.\gradlew.bat :shared:t310-protocol:test :shared:audio-dsp:test
python -I scripts\t310_probe.py --selftest
```
