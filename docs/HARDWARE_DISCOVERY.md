# Hardware Discovery: realme Buds T310 (RMA2303)

| | |
|---|---|
| Date | 2026-12-14, 23:57 IST |
| Host | Windows 11 Home 10.0.26300, Realtek Bluetooth radio (USB `0BDA:B85C`), Intel USB 3.2 xHCI ×2, UCM-UCSI USB-C connector manager |
| Method | Read-only Windows PnP inventory (`Get-PnpDevice`, `Get-PnpDeviceProperty`), device history, System and Kernel-PnP event logs |
| Actions on hardware | None. No firmware read or write, no commands sent to the earbuds, no driver changes |

Bluetooth addresses are shortened to `88:0E:85:xx:xx:xx` in this document.

---

## 1. USB inspection

### 1.1 Present USB devices (case reported as connected by USB-C)

| VID:PID | Description | Interface | Class / driver | Device first seen | Last arrival |
|---|---|---|---|---|---|
| — | USB Root Hub (USB 3.0) ×2 | — | USB / `USBHUB3` | 2025-07-29 | 2026-12-13 14:00 (boot) |
| `05C8:0445` | HP True Vision FHD Camera (composite) | — | USB / `usbccgp` | 2025-07-29 | 2026-12-13 14:00 |
| `05C8:0445` | ↳ camera | MI_00, class `0E` (video) | Camera / `usbvideo` | | |
| `05C8:0445` | ↳ USB DFU | MI_02, class `FE/01/01` (DFU) | USBDevice / `WINUSB` | | |
| `0BDA:B85C` | Realtek Wireless Bluetooth Adapter | class `E0/01/01` | Bluetooth / `BTHUSB` | 2025-07-29 | 2026-12-13 14:00 |
| `32C2:0018` | 2.4G Wireless Receiver (composite) | MI_00 keyboard, MI_01 / MI_02 HID | HIDClass / `HidUsb` | 2026-01-11 | 2026-12-13 14:00 |

The DFU interface belongs to the laptop's own webcam, not to the earbuds.

### 1.2 Comparison

- An inventory taken earlier in this session and the one above list the **same devices**. Nothing was added or removed between them.
- Every present USB device last arrived at boot (2026-12-13 14:00) and is a known laptop component or the wireless keyboard receiver.
- No `Unknown USB Device`, descriptor failure or port-reset entry appeared in the last 36 hours. The only such entry in the device history is from 2026-06-19.
- No new COM port appeared. COM3–COM6 are all Bluetooth SPP ports (section 2).
- Device history shows the phone (iQOO Neo 10, `2D95:6002` then `2D95:6003` with an **Android Composite ADB Interface**) was on USB from 21:14 to 23:51 today. ADB was enabled on the phone at that time.

### 1.3 Conclusion

**The T310 charging case exposes no USB data interface to this PC.** With the case on the USB-C cable, Windows enumerated no new device, no failed device and no serial port. The case's USB-C port behaves as a charge-only connection (power through VBUS, no USB data function, or no data lines wired).

Limits of this test:

- No baseline was taken with the cable unplugged. The finding rests on there being no unexplained device at all, not on a before/after pair.
- That the case is drawing charge was not measured here. Confirm by the case LED.
- Some USB-C cables carry power only. If the cable has not been used for data before, repeat with a cable known to carry data (for example the one that connected the phone).
- A device that enumerates only when a button is held, or only with a vendor jig, would not show up. No public documentation describes such a mode for the T310, and none was tried.

**Decision:** the USB path is closed. Control goes over Bluetooth, as section 2 describes. Nothing on the case's USB port is to be probed further.

### 1.4 Optional confirmation (2 minutes, by you)

1. Unplug the case. Run the inventory command below and save the result.
2. Plug the case back in with a data-capable USB-C cable, wait 10 s, open the lid. Run it again.
3. Any line present only in step 2 is the case.

```powershell
Get-PnpDevice -PresentOnly | Where-Object InstanceId -like 'USB\*' | Select-Object FriendlyName,InstanceId | Sort-Object InstanceId
```

---

## 2. Bluetooth discovery

### 2.1 Pairing record on this PC

| Property | Value |
|---|---|
| Name | `realme Buds T310` |
| Address | `88:0E:85:xx:xx:xx` |
| Class of device | `0x240404`: Audio/Video, wearable headset; services rendering + audio |
| Manufacturer tag | `LOCALMFG&005D`: Bluetooth SIG company id `0x005D`, **Realtek Semiconductor** (Bluetooth stack/chip vendor reported by the device) |
| Paired | Yes |
| Connected to this PC now | **No** (`DEVPKEY` connected flag = False) |

### 2.2 Services the earbuds advertise (from the SDP record Windows cached)

| UUID | Service | Windows node | Use for Sammy Buds |
|---|---|---|---|
| `0000110B` | A2DP audio sink | `BthA2dp` | Music; codec readable from the driver (AAC / SBC per references) |
| `0000110C`, `0000110E` | AVRCP target / controller | `AvrcpTransport` | Media keys, absolute volume |
| `0000111E` | Hands-Free | `BthHFEnum` | Calls, microphone route |
| `00001101` | Serial Port Profile | **COM3** (`BTHMODEM`) | **Control channel.** realme Link and the MIT `realme-buds-control` app speak the T310 protocol here |
| `0000079A-D102-11E1-9B23-00025B00A5A5` | OPPO/HeyMelody vendor control service | SPP node | Second candidate control channel; QuickBuds tries it first on OPPO/OnePlus models |
| `DF21FE2C-2515-4FDB-8886-F12C4D67927C` | Google Fast Pair Message Stream | SPP node | Battery broadcast (model id, battery) without the control link |

### 2.3 Other Bluetooth devices on this PC

`NOISE BUDS VS102 ELITE` (COM5) and an `iQOO Neo 10` LE record are also paired. COM4 and COM6 are SPP ports with no device address (`000000000000`) and are not the T310. **Use COM3 only.**

### 2.4 Event log notes

- `BTHUSB` event 5 ("expected an HCI event with a certain size") repeats every few hours. It is a known harmless Realtek driver message and does not block RFCOMM.
- `BTHUSB` event 29 (SMP timeout) at 18:50 refers to the phone's LE address, not the earbuds.

---

## 3. Protocol: what the references establish for the T310

Evidence tags: **SOURCE_IMPLEMENTED** = in reference code; **HARDWARE_CAPTURED** = byte capture from a real T310 recorded by a reference project; **HARDWARE_TESTED** = confirmed on a real T310 by a reference project's owner. Nothing here is yet **REAL_DEVICE_TESTED** on *your* earbuds.

Sources: `madesh-ops/realme-buds-control` (MIT, Windows, written against a T310 on firmware 1.1.0.45) and `spizganed/QuickBuds` (GPL-3.0-or-later; its protocol notes were read as documentation; no GPL code is copied into this project).

```
frame:  AA <LEB128 len> 00 00 <cmd u16 LE> <seq u8> <payload len u16 LE> <payload>    len = 7 + payload len
reply:  cmd | 0x8000, same seq, payload[0] = status (00 = accepted; accepted is not proof: read back)
```

| Function | Command | Evidence |
|---|---|---|
| Firmware | `0x0105` | HARDWARE_CAPTURED (1.1.0.45) |
| Battery L / R / case + charging | `0x0106` | HARDWARE_TESTED |
| Noise control read / set | `0x010C 01 01` / `0x0404 01 01 <mask>`: Off `01`, Transparency `02`, ANC `08` | HARDWARE_TESTED |
| ANC levels | light `04`, medium `10` in the T310's mode tree | SOURCE_IMPLEMENTED (vendor table); not confirmed on a T310 |
| EQ presets | `0x0406 <0-3>`, read `0x010F` | HARDWARE_TESTED |
| Custom EQ (3 slots, 6 bands 50/250/1k/4k/8k/16k Hz, ±6 dB) | `0x0418`, list `0x0122` | HARDWARE_CAPTURED |
| Dynamic sound (3 bands, ±5) | `0x041B FB 05 <level> <band>`, read `0x012C` | HARDWARE_CAPTURED |
| Voice enhance | switch `0x0403 09` | HARDWARE_CAPTURED |
| Game mode / low latency, 3D audio, dual connection, wind noise | switches `06`, `1B`, `11`, `1A` | HARDWARE_TESTED by the QuickBuds T310 owner (wind: vendor table) |
| Gestures | `0x0108` read / `0x0401` write | HARDWARE_TESTED by the QuickBuds T310 owner |
| Find my earbuds | `0x0400 01/00` | HARDWARE_TESTED by the QuickBuds T310 owner |
| Not present on T310 | switch ids `04` (wear auto-pause), `0B` (hearing profile), `18` (Hi-Res), `27`, `35` answer status `01` | HARDWARE_CAPTURED |
| Not answered | `0x0124` | HARDWARE_CAPTURED |

The firmware upgrade class `0x03xx` and private class `0x0Fxx` are out of scope and blocked in Sammy Buds code.

---

## 4. Prepared: read-only protocol probe

`scripts/t310_probe.py` (Python 3, standard library only) opens COM3 and sends only these queries:

`0x0100` command bitmap · `0x0103` product id · `0x0105` firmware · `0x0106` battery · `0x0109` wear · `0x010C 01 01` ANC mode · `0x010C 02 01` hold cycle · `0x010D` switches `05 06 09 11 1A 1B 1D` · `0x010F` EQ · `0x0112` dual-connection list · `0x0122` custom EQ list · `0x012C` dynamic sound · `0x0200` event codes

A hard allowlist refuses anything outside `0x0100`–`0x01FF` and `0x0200`. It records request bytes, reply bytes, latency and any unsolicited pushes.

| Test | Result | Class |
|---|---|---|
| `--selftest`: frame encoding against the published T310 capture `AA 0A 00 00 04 04 05 03 00 01 01 08`, LEB128 lengths 131 / 257, split-frame reassembly, battery and dynamic-sound decoding of captured bytes, allowlist rejects `0x0404 0x0400 0x0302 0x0F00` | **Pass** | UNIT_TESTED |
| Live run on your T310 | **Pass**, 13/13 queries answered (section 5) | REAL_DEVICE_TESTED |

### To run the live probe

1. Close **realme Link** on the phone, or turn the phone's Bluetooth off. The earbuds take one control link at a time.
2. Open the case lid, take one bud out, and connect **realme Buds T310** in Windows *Settings → Bluetooth & devices*.
3. Run:

```powershell
python -I scripts\t310_probe.py --port COM3 --json docs\probe-run-1.json
```

Expected: a reply to each query within about 100 ms. Product id `063C12` confirms the T310 model entry. A timeout on every query means another device holds the control link, or the earbuds use the `079A` service on this host. The next step is then an RFCOMM socket to that UUID.

---

## 5. Live probe results: REAL_DEVICE_TESTED

Two runs on 2026-12-15 over COM3 (SPP `1101`), with the earbuds connected to this PC and also to the phone. Logs: `docs/probe-run-1.json`, `docs/probe-run-2.json`. In those logs, device addresses and names are redacted. **13 of 13 read queries answered, with status `00`, in both runs. No unsolicited pushes** (none expected: the probe does not subscribe to events). Only read queries were sent. The earbuds' state was not changed.

State at test time: right bud in the ear, left bud in the closed case.

| Query | Raw reply | Meaning |
|---|---|---|
| `0x0100` bitmap | `00 BF 1F 5A 20 45 04 40 00` | Bits 0-5 7-12 17 19 20 22 29 32 34 38 42 54 (below) |
| `0x0103` product id | `00 12 3C 06` | **`063C12`**: matches the realme Buds T310 entry in the vendor model table. Model confirmed |
| `0x0105` firmware | `00 01` `2,2,1.1.0.45` | Right bud **1.1.0.45** (the same build the MIT reference app was written against). The left bud was in the closed case, so it did not report |
| `0x0106` battery | `00 02 02 64 03 00` | Right **100 %**, not charging. Case level `0` = not known (lid closed). Left not reported |
| `0x0109` wear | `00 02 02 03 01 00` | Right `03` in ear, left `00` in case with the lid closed. **The T310 has a working in-ear signal** (some realme models always report "out") |
| `0x010C 01 01` ANC | `00 01 01 08` | **ANC (strong, `0x08`)** |
| `0x010C 02 01` hold cycle | `00 02 01 0A` | Holding a bud cycles **Transparency ↔ ANC** (`0x02 + 0x08`); Off is not in the cycle |
| `0x010D` switches | `00 07 05 00 06 00 09 00 11 01 1A 01 1B 00 1D 01` | All 7 ids exist. Dual connection **on**, wind-noise reduction **on**, dynamic bass **on**; game mode, voice enhance, 3D audio **off** |
| `0x010F` EQ | `00 03` | Preset 3, **Clear Bass** |
| `0x0112` dual list | 2 entries | **Two hosts connected at once**: the phone and this PC (`flags` bit 0 marks this PC). Addresses are stored in display order, not reversed as the OPPO notes describe for other models: relevant to `0x040B` |
| `0x0122` custom EQ | `00 00` | No custom EQ profiles stored |
| `0x012C` dynamic sound | `00 03 FB 05 00 01 FB 05 00 02 FB 05 00 03` | Low / mid / high bands all **0** (range −5..+5) |
| `0x0200` event codes | `00 09 01 02 03 04 05 06 0D F1 F4` | Pushes offered: battery, wear, ANC, **fit test**, game mode, dual connection, related device, gesture fired, diagnostic JSON |

### Command bitmap: what the firmware claims

A claim is not proof. Each claimed function still needs a read-back test before it is offered as working.

| Bit | Commands | Function | Status for Sammy Buds |
|---|---|---|---|
| 0-4 | `0105 0106 0107 0108/0401 0109` | Firmware, battery, upgrade capability, gestures, wear | Read ones confirmed above |
| 5 | `0400` | Find my earbuds | Claimed; tested by a reference project's T310 owner |
| 7 | `0403` | Feature switches | Read confirmed |
| 8 | `010C/0404` | ANC | Read confirmed |
| 9 | `0405` | **Fit test** | **Claimed, and event `04` is offered.** Not listed by either reference project for the T310. EXPERIMENTAL: test with both buds in the ears |
| 10 | `0406/010F` | EQ preset | Read confirmed |
| 11 | `0407` | Volume enhancer | Claimed; payload `01/00` known only from another model. EXPERIMENTAL |
| 17 | `0114` | Current codec | Claimed, not queried yet |
| 19 | `040D 040E 0115 0116` | Hearing test / Golden Sound | Claimed, but switch `0B` is absent on the T310 (reference capture). Treat as UNSUPPORTED until shown otherwise |
| 20 | `040F` | Camera state | Not used |
| 22 | `0205` | Event subscription | Needed for live pushes |
| 29 | `0112/040B` | Dual-connection list / device action | List confirmed |
| 34 | `0122/0418` | Custom EQ | List confirmed |
| 38 | `0124/041B` | Dynamic sound level write | Write tested by reference; `0x0124` read not answered on the T310 (use `0x012C`) |
| 42 | `EF02` | Unknown | Never sent |
| 54 | `012C` | Dynamic sound bands | Read confirmed |

Not in the bitmap: `0x0123` codec list, `0x012A` spatial type, `0x0429` device manager, `0x012F` batch query, `0x0130` alert volume, `0x0133` tap sensitivity. Sammy Buds will not send these to the T310.

### Measured performance

| | Run 2 (first-byte reads) |
|---|---|
| Reply latency, 13 queries | min 44 ms, median 59 ms, max 95 ms |
| Port open to first reply | about 0.4 s |

Run 1 shows ~200 ms for every query because each read waited out its full 200 ms timeout. The probe was fixed to return on the first byte. Run 2's figures are the real ones.

---

## 6. Next steps

1. Write test, one control at a time, each with read → set → read back → restore: ANC (Off / Transparency / ANC), EQ preset, then the switches. Only commands with HARDWARE_TESTED evidence.
2. Fit test (`0x0405`), with both buds in the ears, after the writes above pass. It is claimed by the bitmap but unproven.
3. Android: a JDK and the Android SDK are needed to build the APK, and neither is installed. Reconnect the phone by USB with USB debugging on for installation.
