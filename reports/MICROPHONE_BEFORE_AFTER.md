# Microphone before / after

## Built (Buds tab → Mic Studio)
- **Inputs:**
  - The phone mic.
  - The **buds mic**: the app opens the Bluetooth SCO call link with `setCommunicationDevice` (API 31+) and records with `preferredDevice`. Music pauses while the link is open.
- **Modes:**
  - **Raw** records from the `MIC` source.
  - **Processed** records from the `VOICE_COMMUNICATION` source, plus Android NoiseSuppressor, AEC and AGC where available.
  - On the buds mic, the T310's own call DSP is always in the path and cannot be bypassed. The take's label says so.
- **Scene tags:** Quiet room, Fan, Wind, Traffic, Cafe, Vehicle.
- **Per-take metrics:** speech RMS, noise floor (quietest 10 % of windows), a speech-over-noise estimate, peak dBFS, and clipping %.
- **Output:** play back, and export to WAV.

## Results
**Not measured yet.** No recordings have been made on the device for this report. Fill in this table from real takes:

| Scene | Input | Raw SNR est. | Processed SNR est. | Clipping | Notes |
|---|---|---|---|---|---|
| | | | | | |

## Limits (honest)
- The SNR estimate compares loud windows with quiet windows in the same take. It is not an intelligibility score.
- Processing applies only to Sammy's own recordings. Calls in the phone dialer, WhatsApp and other apps use their own processing. No improvement to carrier or third-party calls is claimed.
- RNNoise, WebRTC APM and SpeexDSP are **not integrated** (that needs NDK native code; licence review is pending). The platform effects are used instead.
