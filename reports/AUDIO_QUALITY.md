# Audio quality

## On the buds (applies to every app)
- **Hardware EQ presets** (0–3): Nature Balance, Bass Boost, Clear Vocals and Clear Bass. Select and readback were verified on the device.
- **Custom EQ:** 6 bands (50 / 250 / 1k / 4k / 8k / 16k Hz), −6..+6 dB, up to 3 slots (0x0418).
- **Sound ID** (Sound tab):
  - The user tunes the 6 bands by ear while a generated beat plays through the same 6-band filter in software.
  - Pressing Install calls `installOwnEq("Sammy ID", gains)`. This replaces only an existing "Sammy ID" profile, refuses if all 3 slots are full, selects the new profile, and verifies that both the gains and the selection read back.
  - **Not yet run on the device.**
- **Effects:** dynamic bass, 3D, game mode, wind reduction and voice enhance. All are firmware switches, read back after each write.

## Phone-only preview extras
- The Sound ID preview can add a compressor, crossfeed and stereo width. These shape **only the in-app preview**, because the buds store just the 6 EQ bands. The UI says so.

## Codec
- SBC (as reported). No codec change is attempted.

## Claims not made
- No measured frequency-response or THD improvements. The EQ changes tonal balance, not hardware fidelity.
