<div align="center">

# 🎧 Sammy Buds AI

**An independent, open-source Android companion for the realme Buds T310.**
Noise control, EQ, gestures and a built-in sound lab, driven by a protocol decoded from the real earbuds.

![Platform](https://img.shields.io/badge/platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Tested](https://img.shields.io/badge/tested%20on-real%20T310%20hardware-0EA5E9?style=for-the-badge)
![CI](https://img.shields.io/github/actions/workflow/status/pnagasaisamith/sammy-buds-ai/ci.yml?branch=main&style=for-the-badge&label=CI)
![License](https://img.shields.io/badge/license-MIT-22C55E?style=for-the-badge)

</div>

> Not affiliated with realme. Product id `063C12`, firmware 1.1.0.45.

## Why it's different

- **Verified writes.** Every control change is read back from the earbuds before the app reports success, so a toggle never lies.
- **Protocol from real bytes.** The frame codec and decoders are unit-tested against bytes captured from a physical T310.
- **No cloud, no account.** Nothing leaves your phone. No API keys live in this repo.
- **Independent code.** The repo contains no realme app code, binaries or assets. The protocol notes in [docs/REALME_LINK_FINDINGS.md](docs/REALME_LINK_FINDINGS.md) describe interoperability findings only.

```mermaid
flowchart LR
    T310["realme Buds T310"] <-->|Bluetooth SPP| P["t310-protocol<br/>codec + commands"]
    P --> A["Android app<br/>Kotlin + Compose"]
    D["audio-dsp<br/>EQ, compressor, limiter"] --> A
    A --> UI["ANC, EQ, gestures,<br/>Sound Lab, Mic Lab"]
```

Every earbud control in the app was tested on a real T310, and each write is read back before the app reports success. See [docs/T310_CAPABILITY_MATRIX.md](docs/T310_CAPABILITY_MATRIX.md).

Every earbud control in the app was tested on a real T310 (firmware 1.1.0.45), and each write is read back before the app reports success. See [docs/T310_CAPABILITY_MATRIX.md](docs/T310_CAPABILITY_MATRIX.md).

## What is built

| Part | State |
|---|---|
| `shared/t310-protocol` | Frame codec, stream parser, typed T310 commands, decoders, push events. 13 unit tests, using bytes captured from the earbuds |
| `shared/audio-dsp` | Biquad EQ (10/20-band, parametric, shelves), preamp, compressor, limiter, balance, width, crossfeed, 13 presets. 6 unit tests that process real signals |
| `apps/android` | Kotlin + Compose app: connection, battery and wear, noise control with read-back, 7 ANC profiles, earbud EQ presets and custom EQ, feature switches, gesture table, dual-connection list, Sound Lab, Microphone Lab, Find-my-buds log, diagnostics, Quick Settings tile |
| `scripts/` | Python tools for Windows: read-only probe, noise-control write test, supervised campaign |
| Windows app (Tauri) | **Not built**, see [docs/KNOWN_LIMITATIONS.md](docs/KNOWN_LIMITATIONS.md) |
| Offline AI, speech, translation | **Not built**, see [docs/KNOWN_LIMITATIONS.md](docs/KNOWN_LIMITATIONS.md) |

## Install on Android

1. On the phone: *Settings → About phone*, tap *Software version* 7 times, then turn on *Developer options → USB debugging*.
2. Connect the phone to the PC by USB and accept the debugging prompt.
3. Run:

```powershell
& "$env:USERPROFILE\dev\android-sdk\platform-tools\adb.exe" install -r "dist\Sammy-Buds-AI-Android-debug.apk"
```

Or copy the APK to the phone and open it (allow *Install unknown apps* for your file manager).

4. Pair the T310 in Android Bluetooth settings. Open **Sammy Buds AI** and allow *Nearby devices*.
5. If it cannot connect, close realme Link. On the phone, the earbuds take one control link at a time.

The Quick Settings tile: pull down Quick Settings, tap the pencil icon, and drag **Noise control** in.

## Build

Requirements: JDK 17 and the Android SDK (platform 35). `local.properties` points to the SDK.

```powershell
$env:JAVA_HOME = "$env:USERPROFILE\dev\jdk\jdk-17.0.21.1+2"
.\gradlew.bat :shared:t310-protocol:test :shared:audio-dsp:test :apps:android:assembleDebug
```

## Hardware tests (Windows)

```powershell
python -I scripts\t310_probe.py --port COM3                          # read-only
python -I scripts\t310_campaign.py --port COM3 --out test-runs\<dir>  # supervised writes, restores baseline
```

## Documents

[Hardware discovery](docs/HARDWARE_DISCOVERY.md) · [Capability matrix](docs/T310_CAPABILITY_MATRIX.md) · [Noise-control test](docs/NOISE_CONTROL_WRITE_TEST.md) · [Campaign 1](test-runs/2026-12-15_campaign-1/REPORT.md) · [ANC optimization](reports/ANC_OPTIMIZATION.md) · [Test results](docs/TEST_RESULTS.md) · [Known limitations](docs/KNOWN_LIMITATIONS.md) · [Third-party notices](THIRD_PARTY_NOTICES.md)

## Fetching the large files (not in git)
- **Wake word model:** download `vosk-model-small-en-us-0.15` (alphacephei.com/vosk/models) and unzip it to `apps/android/src/main/assets/model-en-us/`, then add a text file named `uuid` there containing `sammy-vosk-small-en-us-0.15`.
- **Voice library:** download `sherpa-onnx-static-link-onnxruntime-1.12.40.aar` from the k2-fsa/sherpa-onnx releases and save it as `apps/android/libs/sherpa-onnx.aar`.
- **Voice model (optional, on the phone):** `kokoro-int8-en-v0_19` from the same project, copied into the app's private `files/kokoro` folder. Without it Sammy uses Android's built-in voice.
- No API keys are stored in this repository. Keys are entered in the app and kept in Android's encrypted storage.
