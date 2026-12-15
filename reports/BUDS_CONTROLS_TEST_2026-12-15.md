# Buds controls test: 2026-12-15

Device: realme Buds T310 (063C12, firmware 1.1.0.45) on the user's phone, both buds in ear.
Method: every control tapped in the Sammy app; the app writes the command, then reads the setting back from the buds and shows only what the buds report. Settings were restored afterwards.

| Control | Command | Result |
|---|---|---|
| Noise: Off, Aware, Light, Medium, Deep | 0x0404 | PASS, all 5 read back |
| Scenes: Beast, then Daily | noise + EQ + switches | PASS, scene matched on readback |
| EQ presets: Bass Boost, Nature Balance, Clear Vocals, Clear Bass | 0x0406 | PASS |
| Dynamic sound bands Low/Mid/High (new) | 0x041B, read 0x012C | PASS: Low +1, Mid +1, High −1 read back; reset to 0 confirmed. First write ever on this unit |
| Dynamic bass, 3D audio, Game mode, Wind shield, Voice boost | 0x0403 | PASS, each on and off |
| Touch gesture (right triple tap → Previous track → Next track) | 0x0401 | PASS |
| Hold cycle (Off↔ANC, then back to Aware↔ANC) | 0x0404 02 | PASS |

Not tested: fit test and find buds (need the user present; ringing is loud), Sound ID install, routines (calls, walking, night), AI chat, auto translate.

## Bugs found and fixed
1. A tap made while the previous change was still running was silently ignored (seen once on 3D audio). Writes are now queued and run in order.
2. The gesture menu opened at the left edge. It now opens at the right, under the current value.
3. The 3D buds were too big, clipped at the top and overlapping. Scaled down and spaced apart.

The fixes are built and installed but not yet checked on screen (the phone was locked).

## Final state (restored)
Daily: Deep ANC, Clear Bass, dynamic bass on, wind shield on, 3D/game/voice off; dynamic sound 0/0/0; gestures and the Aware↔ANC hold cycle as before. Smart ANC (the user's choice) resumes on its own.
