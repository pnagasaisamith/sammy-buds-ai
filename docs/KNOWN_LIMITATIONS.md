# Known Limitations

## Not built yet

| Item | Why | What it needs |
|---|---|---|
| Windows companion (Tauri + React + Rust) and `dist/Sammy-Buds-AI-Windows-Setup.exe` | No Rust toolchain or Visual Studio C++ Build Tools on this PC. The Build Tools need an administrator install of several GB | Install Rust (rustup) and VS Build Tools. The protocol port is straightforward from `shared/t310-protocol`. Meanwhile, `scripts/*.py` work on Windows today |
| Offline AI assistant, speech-to-text, TTS, translation (Telugu, Hindi, Tamil, Kannada, Malayalam, English) | Needs a model choice benchmarked on the actual phone (RAM, storage, speed) and large model downloads | Phone on USB for benchmarking. Candidates: whisper.cpp (tiny/base, multilingual) for speech, a 1–2 B on-device LLM, Android's built-in TTS voices (check Telugu per phone) |
| Notification reading and summaries | Depends on the AI layer | NotificationListenerService with per-app opt-in |
| Gesture editing | Write `0x0401` not authorized or tested on this unit | An approved test: change one action, read back, test by touch, restore |
| Find-my-earbuds sound `0x0400` | Loud; not authorized | Separate approval, with the buds out of the ears |
| Fit test `0x0405` | Needs both buds worn | Run the campaign with `--fit` while both buds are in |
| ANC light / medium levels | Only in the vendor table | Separate approved test |
| Hidden band sliders for dynamic sound `0x041B` | Not exercised on this unit | Approved write and read-back test |
| Home-screen widget | Not written yet; the Quick Settings tile exists | — |

## Hardware facts that limit software

- **ANC strength is fixed by the firmware.** ANC strong is the maximum. Software cannot raise attenuation; the seal from the ear tip matters most.
- **No attenuation has been measured.** It needs a calibrated microphone (`reports/ANC_OPTIMIZATION.md`).
- **The charging case has no USB data interface.** Firmware access through USB-C is not possible. The earbuds' Bluetooth stack reports Realtek (company id `0x005D`). The chip family named in the brief (Bluetrum) was not confirmed by any reading.
- **Firmware modification is not feasible.** None of these exist: a documented programming method, a lawful T310 firmware image, a full backup, or a recovery route. The `0x03xx` upgrade commands are blocked in all code.
- **Feature-switch presence is unreliable.** This firmware answers `0x010D` for any id asked, so the app offers only the five switches written and read back on this unit. Their audible effect is not yet confirmed by ear.
- **Host-made changes are not pushed.** The T310 pushes ANC and switch changes made on the buds, not ones made by the app, so the app reads back after every write.
- **The case battery is only reported with the lid open.** Level `0` is shown as "–", never as 0 %.
- **Sound Lab and Mic Lab process only Sammy's own audio.** Android does not let a normal app EQ other apps' audio or change the processing of cellular calls.
- **Mic Lab's "level above floor"** is a rough SNR estimate, not an intelligibility score.
- **Find my buds** records the phone's last known location at connect and disconnect. The earbuds have no GPS. It shows nothing about where they are now.

## On the phone

- **realme Link blocks Sammy.** Its background service (`com.realme.link:link.monitor`) holds the earbuds' single control link. While it is running, Sammy cannot connect. Force-stop realme Link (Settings → Apps → realme Link → Force stop), or uninstall it, then tap Connect. Opening realme Link again takes the link back.
- Reads work from the phone. Writes from the app (noise, EQ, switches, Quick Settings tile) have not been tried from Android yet.
