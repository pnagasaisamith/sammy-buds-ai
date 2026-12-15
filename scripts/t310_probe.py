"""SAMMY BUDS AI - read-only T310 protocol probe (Windows).

Opens the T310's Serial Port Profile link (the Windows "Standard Serial over
Bluetooth link" COM port) and sends ONLY the read queries in READ_ONLY_QUERIES.
It never sends a write (0x04xx), firmware (0x03xx) or private (0x0Fxx) command.

Frame format (realme "TL" / OPPO protocol, see docs/HARDWARE_DISCOVERY.md):
    AA <LEB128 len> 00 00 <cmd u16 LE> <seq u8> <payload len u16 LE> <payload>
    len = 7 + payload length. Reply cmd = request cmd | 0x8000, payload[0] = status.

Usage:
    python t310_probe.py --selftest            offline frame tests, no Bluetooth
    python t310_probe.py --port COM3           run the read-only queries
    python t310_probe.py --port COM3 --json out.json

Before a live run: connect the T310 to this PC (Settings > Bluetooth), close the
realme Link app on the phone (the buds take one control link at a time), and
take one bud out of the case.
"""
from __future__ import annotations

import argparse
import ctypes
import json
import sys
import time
from ctypes import wintypes
from datetime import datetime, timezone

# ---- frame codec ----------------------------------------------------------------

RESPONSE_BIT = 0x8000


def leb128(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def build_frame(cmd: int, seq: int, payload: bytes = b"") -> bytes:
    packet = cmd.to_bytes(2, "little") + bytes([seq & 0xFF]) + len(payload).to_bytes(2, "little") + payload
    return b"\xAA" + leb128(len(packet) + 2) + b"\x00\x00" + packet


class FrameParser:
    """Reassembles whole (unsliced) frames from a byte stream."""

    def __init__(self) -> None:
        self.buf = bytearray()

    def push(self, data: bytes) -> list[tuple[int, int, bytes]]:
        self.buf += data
        out = []
        while True:
            start = self.buf.find(0xAA)
            if start < 0:
                self.buf.clear()
                return out
            del self.buf[:start]
            length, shift, i = 0, 0, 1
            while True:
                if i >= len(self.buf):
                    return out
                b = self.buf[i]
                length |= (b & 0x7F) << shift
                i += 1
                if not b & 0x80:
                    break
                shift += 7
            if length < 7 or length > 4096:  # noise: drop the AA and search on
                del self.buf[:1]
                continue
            if len(self.buf) < i + length:
                return out
            body = bytes(self.buf[i:i + length])
            del self.buf[:i + length]
            if body[0] & 0x03:  # sliced message: the T310 is not known to send these
                out.append((-1, -1, body))
                continue
            pkt = body[2:]
            plen = int.from_bytes(pkt[3:5], "little")
            out.append((int.from_bytes(pkt[0:2], "little"), pkt[2], pkt[5:5 + plen]))


# ---- read-only allowlist -----------------------------------------------------------

# (name, command, payload). Every entry is a 0x01xx query or the 0x0200 code list.
READ_ONLY_QUERIES = [
    ("command_bitmap", 0x0100, b""),
    ("product_id", 0x0103, b""),
    ("firmware", 0x0105, b""),
    ("battery", 0x0106, b""),
    ("wear", 0x0109, b""),
    ("anc_mode", 0x010C, b"\x01\x01"),
    ("anc_hold_cycle", 0x010C, b"\x02\x01"),
    ("feature_switches", 0x010D, bytes([7, 0x05, 0x06, 0x09, 0x11, 0x1A, 0x1B, 0x1D])),
    ("current_eq", 0x010F, b""),
    ("dual_connection_list", 0x0112, b""),
    ("custom_eq_list", 0x0122, b""),
    ("dynamic_sound_bands", 0x012C, b""),
    ("event_codes_offered", 0x0200, b""),
]


def assert_read_only(cmd: int) -> None:
    if not (0x0100 <= cmd <= 0x01FF or cmd == 0x0200):
        raise ValueError(f"0x{cmd:04X} is not a read-only query; refusing to send it")


# ---- decoders ------------------------------------------------------------------------

ANC = {0x01: "Off", 0x02: "Transparency", 0x04: "ANC light", 0x08: "ANC strong", 0x10: "ANC medium", 0x20: "ANC smart"}
EQ_PRESETS = {0: "Nature Balance", 1: "Bass Boost", 2: "Clear Vocals", 3: "Clear Bass"}
PART = {1: "left", 2: "right", 3: "case"}
WEAR = {0: "in case, lid closed", 1: "out of ear", 3: "in ear", 4: "in case, lid open", 5: "out of ear (lid open)", 7: "in ear (lid open)"}
FEATURE = {0x05: "unknown_05", 0x06: "game_mode", 0x09: "voice_enhance", 0x11: "dual_connection",
           0x1A: "wind_noise_reduction", 0x1B: "spatial_3d", 0x1D: "dynamic_bass"}


def decode(name: str, p: bytes):
    if not p:
        return None
    if p[0] != 0:
        return {"status": p[0]}
    d = p[1:]
    try:
        if name == "command_bitmap":
            bits = [i for i in range(len(d) * 8) if d[i // 8] >> (i % 8) & 1]
            return {"bits": bits}
        if name == "product_id":
            return {"product_id": f"{d[2]:02X}{d[1]:02X}{d[0]:02X}"}
        if name == "firmware":
            return {"raw": d[1:].decode("utf-8", "replace")}
        if name == "battery":
            return {PART.get(d[1 + 2 * i], d[1 + 2 * i]): {"percent": d[2 + 2 * i] & 0x7F, "charging": bool(d[2 + 2 * i] & 0x80)}
                    for i in range(d[0])}
        if name == "wear":
            return {PART.get(d[1 + 2 * i], d[1 + 2 * i]): WEAR.get(d[2 + 2 * i] & 0x07, d[2 + 2 * i]) for i in range(d[0])}
        if name == "anc_mode":
            v = int.from_bytes(d[2:], "little")
            return {"mask": v, "mode": ANC.get(v, "unknown")}
        if name == "anc_hold_cycle":
            return {"mask": int.from_bytes(d[2:], "little")}
        if name == "feature_switches":
            return {FEATURE.get(d[1 + 2 * i], hex(d[1 + 2 * i])): d[2 + 2 * i] for i in range(d[0])}
        if name == "current_eq":
            return {"id": d[0], "name": EQ_PRESETS.get(d[0], "custom")}
        if name == "dual_connection_list":
            # entry: <addr 6> <len> <state> <flags> <nameLen> <name>; addresses and names are not logged
            out, i = [], 1
            for _ in range(d[0]):
                state, flags, nlen = d[i + 7], d[i + 8], d[i + 9]
                out.append({"connected": state == 2, "this_host": bool(flags & 1), "name_len": nlen})
                i += 7 + d[i + 6]
            return out
        if name == "custom_eq_list":
            return {"custom_profiles": d[0]}
        if name == "event_codes_offered":
            return {"codes": [f"{c:02X}" for c in d[1:1 + d[0]]]}
        if name == "dynamic_sound_bands":
            return [{"band": d[1 + 4 * i + 3], "level": int.from_bytes(d[1 + 4 * i + 2:1 + 4 * i + 3], "little", signed=True)}
                    for i in range(d[0])]
    except IndexError:
        return {"decode_error": "short payload"}
    return None


# ---- Win32 serial port ------------------------------------------------------------------

class COMMTIMEOUTS(ctypes.Structure):
    _fields_ = [(n, wintypes.DWORD) for n in ("ReadIntervalTimeout", "ReadTotalTimeoutMultiplier",
                                               "ReadTotalTimeoutConstant", "WriteTotalTimeoutMultiplier",
                                               "WriteTotalTimeoutConstant")]


class ComPort:
    def __init__(self, port: str):
        k = ctypes.WinDLL("kernel32", use_last_error=True)
        k.CreateFileW.restype = wintypes.HANDLE
        self.k = k
        self.h = k.CreateFileW(f"\\\\.\\{port}", 0xC0000000, 0, None, 3, 0, None)
        if self.h in (None, wintypes.HANDLE(-1).value):
            raise OSError(ctypes.get_last_error(), f"cannot open {port} (buds not connected, or another app holds the link)")
        # MAXDWORD/MAXDWORD/200: a read returns as soon as any byte arrives, or after 200 ms with none
        t = COMMTIMEOUTS(0xFFFFFFFF, 0xFFFFFFFF, 200, 0, 2000)
        k.SetCommTimeouts(self.h, ctypes.byref(t))

    def write(self, data: bytes) -> None:
        n = wintypes.DWORD()
        if not self.k.WriteFile(self.h, data, len(data), ctypes.byref(n), None):
            raise OSError(ctypes.get_last_error(), "write failed")

    def read(self) -> bytes:
        buf = ctypes.create_string_buffer(2048)
        n = wintypes.DWORD()
        if not self.k.ReadFile(self.h, buf, 2048, ctypes.byref(n), None):
            raise OSError(ctypes.get_last_error(), "read failed")
        return buf.raw[:n.value]

    def close(self) -> None:
        self.k.CloseHandle(self.h)


# ---- run ----------------------------------------------------------------------------------

def run(port: str, timeout: float = 2.0) -> dict:
    report = {"started": datetime.now(timezone.utc).isoformat(), "port": port, "classification": "REAL_DEVICE_TESTED",
              "queries": [], "unsolicited": []}
    com = ComPort(port)
    parser = FrameParser()
    try:
        time.sleep(0.3)
        for seq, (name, cmd, payload) in enumerate(READ_ONLY_QUERIES, start=1):
            assert_read_only(cmd)
            sent = build_frame(cmd, seq, payload)
            t0 = time.perf_counter()
            com.write(sent)
            entry = {"name": name, "cmd": f"0x{cmd:04X}", "tx": sent.hex(" "), "rx": None, "latency_ms": None}
            while time.perf_counter() - t0 < timeout and entry["rx"] is None:
                for rcmd, rseq, data in parser.push(com.read()):
                    if rcmd == cmd | RESPONSE_BIT:
                        entry["latency_ms"] = round((time.perf_counter() - t0) * 1000, 1)
                        entry["decoded"] = decode(name, data)
                        entry["rx"] = "<redacted: contains device addresses and names>" if name == "dual_connection_list" else data.hex(" ")
                    else:
                        report["unsolicited"].append({"cmd": f"0x{rcmd:04X}", "seq": rseq, "data": data.hex(" ")})
            if entry["rx"] is None:
                entry["result"] = "no reply (timeout)"
            report["queries"].append(entry)
            print(f"{name:22s} {entry['cmd']}  {entry.get('latency_ms')} ms  {entry.get('decoded', entry.get('result'))}")
            time.sleep(0.2)
    finally:
        com.close()
    report["finished"] = datetime.now(timezone.utc).isoformat()
    return report


def selftest() -> None:
    # vectors from realme-buds-control (MIT) T310 captures and the OPPO protocol notes
    assert build_frame(0x0404, 5, bytes([1, 1, 8])) == bytes([0xAA, 0x0A, 0, 0, 0x04, 0x04, 5, 3, 0, 1, 1, 8])
    assert build_frame(0x0100, 0) == bytes.fromhex("AA 07 00 00 00 01 00 00 00")
    assert leb128(131) == b"\x83\x01" and leb128(257) == b"\x81\x02"
    f = build_frame(0x8106, 9, bytes([0, 3, 2, 0x64, 1, 0xE2, 3, 0]))
    p = FrameParser()
    assert p.push(b"\x13\x37" + f[:4]) == []
    (cmd, seq, data), = p.push(f[4:])
    assert (cmd, seq) == (0x8106, 9)
    b = decode("battery", data)
    assert b["left"] == {"percent": 98, "charging": True} and b["right"]["percent"] == 100
    assert decode("dynamic_sound_bands", bytes.fromhex("00 03 FB 05 03 01 FB 05 FD 02 FB 05 02 03")) == [
        {"band": 1, "level": 3}, {"band": 2, "level": -3}, {"band": 3, "level": 2}]
    assert decode("anc_mode", bytes([0, 1, 1, 0x08]))["mode"] == "ANC strong"
    for _, cmd, _ in READ_ONLY_QUERIES:
        assert_read_only(cmd)
    for bad in (0x0404, 0x0400, 0x0302, 0x0F00):
        try:
            assert_read_only(bad)
            raise AssertionError(f"0x{bad:04X} passed the allowlist")
        except ValueError:
            pass
    print("selftest: all frame/decoder/allowlist checks passed (classification: UNIT_TESTED)")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", help="COM port of the T310 SPP link, e.g. COM3")
    ap.add_argument("--json", help="write the full report to this file")
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args()
    if a.selftest or not a.port:
        selftest()
        sys.exit(0)
    r = run(a.port)
    if a.json:
        with open(a.json, "w", encoding="utf-8") as fh:
            json.dump(r, fh, indent=2)
