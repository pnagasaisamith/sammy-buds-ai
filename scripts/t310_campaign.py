"""SAMMY BUDS AI - supervised T310 hardware campaign (Windows, COM port).

Phases (each can be skipped):
  discovery  read-only queries, limited to commands in the T310's command bitmap
  subscribe  0x0205 for event codes the buds offer, so pushes can be observed
  A          noise control: Off -> Transparency -> ANC strong, read back each, restore
  B          built-in EQ presets 0..3, read back each, restore
  C          temporary custom EQ "SammyTest" (6 bands at 0 dB): create, read, select, restore, delete
  D          feature switches 06 09 1A 1B 1D, one at a time: on, read, off, read, restore
  fit        fit test 0x0405 (only with --fit, and only if both buds report "in ear")

Every frame passes through allowed() before it is written. A baseline is saved
first; the finally-block restores ANC, EQ, switches and removes the temporary
profile even after a failure. Bluetooth addresses and device names are never logged.

    python t310_campaign.py --port COM3 --out <dir> [--fit] [--skip A,B,...]
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from t310_probe import RESPONSE_BIT, ComPort, FrameParser, build_frame, decode  # noqa: E402

ANC = {0x01: "Off", 0x02: "Transparency", 0x08: "ANC strong"}
EQ = {0: "Nature Balance", 1: "Bass Boost", 2: "Clear Vocals", 3: "Clear Bass"}
SWITCHES = {0x06: "game_mode", 0x09: "voice_enhance", 0x1A: "wind_noise_reduction", 0x1B: "spatial_3d",
            0x1D: "dynamic_bass"}
NEVER_WRITE_SWITCHES = {0x11, 0x17, 0x18}  # dual connection, power saving (reboot), Hi-Res (link restart)
EQ_FREQS = [50, 250, 1000, 4000, 8000, 16000]
TEST_NAME = b"SammyTest"
DISCOVERY_SWITCH_IDS = [[0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0B, 0x0C, 0x11, 0x16],
                        [0x18, 0x1A, 0x1B, 0x1C, 0x1D, 0x21, 0x26, 0x27, 0x28, 0x36]]


def now() -> str:
    return datetime.now(timezone.utc).isoformat()


def custom_eq_payload(action: int, pid: int, gains: list[int]) -> bytes:
    b = bytes([action, 0xFA, 0x06, pid, len(TEST_NAME)]) + TEST_NAME + bytes([len(EQ_FREQS)])
    for f, g in zip(EQ_FREQS, gains):
        b += f.to_bytes(2, "little") + (g & 0xFF).to_bytes(1, "little")
    return b


def allowed(cmd: int, p: bytes) -> bool:
    """The complete set of frames this campaign may send."""
    if 0x0100 <= cmd <= 0x01FF:
        return cmd in {0x0100, 0x0103, 0x0105, 0x0106, 0x0107, 0x0108, 0x0109, 0x010C, 0x010D, 0x010F,
                       0x0112, 0x0114, 0x0115, 0x0122, 0x012C}
    if cmd in (0x0200, 0x0205):
        return True
    if cmd == 0x0404:
        return len(p) == 3 and p[:2] == b"\x01\x01" and p[2] in ANC
    if cmd == 0x0406:
        return len(p) == 1 and (p[0] in EQ or 4 <= p[0] <= 6)
    if cmd == 0x0403:
        return len(p) == 2 and p[0] in SWITCHES and p[0] not in NEVER_WRITE_SWITCHES and p[1] in (0, 1)
    if cmd == 0x0418:  # only the temporary profile, neutral gains, create (id 0) or delete
        return p[0] in (1, 3) and p[5:5 + len(TEST_NAME)] == TEST_NAME and all(
            g == 0 for g in p[6 + len(TEST_NAME) + 2::3]) and (p[0] == 3 or p[3] == 0)
    if cmd == 0x0405:
        return p in (b"\x01", b"\x00")
    return False


class Stop(Exception):
    pass


class Link:
    def __init__(self, port: str, log: list):
        self.port, self.log = port, log
        self.open()
        self.seq = 0x60
        self.pushes: list[dict] = []

    def open(self):
        self.com = ComPort(self.port)
        self.parser = FrameParser()
        time.sleep(0.3)

    def _handle_unsolicited(self, cmd: int, seq: int, data: bytes):
        rec = {"t": now(), "cmd": f"0x{cmd:04X}", "seq": seq, "data": data.hex(" ")}
        if cmd == 0x0204 and data[:1] == b"\x06":
            rec["data"] = "06 <dual-connection list redacted>"
        self.pushes.append(rec)
        if cmd == 0x0500:  # time request from the buds: documented answer, 00 + unix seconds
            reply = build_frame(0x8500, seq, b"\x00" + int(time.time()).to_bytes(4, "little"))
            self.com.write(reply)
            rec["answered"] = reply.hex(" ")

    def drain(self, seconds: float):
        end = time.perf_counter() + seconds
        while time.perf_counter() < end:
            for c, s, d in self.parser.push(self.com.read()):
                self._handle_unsolicited(c, s, d)

    def req(self, cmd: int, payload: bytes = b"", label: str = "", timeout: float = 2.0) -> bytes:
        if not allowed(cmd, payload):
            raise Stop(f"refused by allowlist: 0x{cmd:04X} {payload.hex(' ')}")
        self.seq = (self.seq + 1) & 0x7F or 1
        frame = build_frame(cmd, self.seq, payload)
        t0 = time.perf_counter()
        self.com.write(frame)
        while time.perf_counter() - t0 < timeout:
            for c, s, d in self.parser.push(self.com.read()):
                if c == cmd | RESPONSE_BIT and s == self.seq:
                    ms = round((time.perf_counter() - t0) * 1000, 1)
                    rx = "<redacted>" if cmd == 0x0112 else d.hex(" ")
                    self.log.append({"t": now(), "label": label, "tx": frame.hex(" "), "rx": rx, "ms": ms})
                    return d
                self._handle_unsolicited(c, s, d)
        self.log.append({"t": now(), "label": label, "tx": frame.hex(" "), "rx": None, "ms": None})
        raise TimeoutError(f"no reply to 0x{cmd:04X} ({label})")

    # typed helpers
    def anc(self) -> int:
        d = self.req(0x010C, b"\x01\x01", "read ANC")
        return int.from_bytes(d[3:], "little")

    def eq(self) -> int:
        return self.req(0x010F, label="read EQ")[1]

    def switches(self, ids: list[int]) -> dict[int, int]:
        d = self.req(0x010D, bytes([len(ids)] + ids), "read switches")
        if d[0] != 0:
            return {}
        return {d[2 + 2 * i]: d[3 + 2 * i] for i in range(d[1])}

    def custom_list(self) -> list[dict]:
        d = self.req(0x0122, label="read custom EQ list")
        out, p = [], 2
        for _ in range(d[1]):
            sel, mn, mx, pid, nl = d[p:p + 5]
            name = d[p + 5:p + 5 + nl].decode("utf-8", "replace")
            p += 5 + nl
            n = d[p]
            p += 1
            bands = [(int.from_bytes(d[p + 3 * i:p + 3 * i + 2], "little"), int.from_bytes(d[p + 3 * i + 2:p + 3 * i + 3], "little", signed=True)) for i in range(n)]
            p += 3 * n
            out.append({"id": pid, "name": name, "selected": bool(sel), "min": mn - 256 if mn > 127 else mn, "max": mx, "bands": bands})
        return out

    def ok(self, d: bytes, what: str):
        if not d or d[0] != 0:
            raise Stop(f"{what}: status {d.hex(' ') if d else 'empty'}")


def gesture_table(d: bytes) -> list[dict]:
    names = {0x00: "none", 0x01: "play/pause", 0x03: "voice assistant", 0x05: "previous", 0x06: "next",
             0x07: "volume (slide)", 0x08: "noise-control cycle", 0x0B: "volume up", 0x0C: "volume down",
             0x0D: "switch device", 0x11: "game mode", 0x1C: "decline call", 0x1D: "answer/end call"}
    acts = {1: "single tap", 2: "double tap", 3: "triple tap", 4: "hold", 5: "slide", 6: "long hold"}
    side = {1: "left", 2: "right", 4: "both"}
    return [{"bud": side.get(d[2 + 4 * i], d[2 + 4 * i]), "button": d[3 + 4 * i], "action": acts.get(d[4 + 4 * i], d[4 + 4 * i]),
             "fn": f"0x{d[5 + 4 * i]:02X}", "function": names.get(d[5 + 4 * i], "unknown")} for i in range(d[1])]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--skip", default="")
    ap.add_argument("--fit", action="store_true")
    a = ap.parse_args()
    skip = set(filter(None, a.skip.split(",")))
    os.makedirs(a.out, exist_ok=True)
    log: list = []
    R: dict = {"started": now(), "port": a.port, "results": {}, "log": log}
    L = Link(a.port, log)
    base: dict = {}
    temp_ids: list[int] = []

    def res(test: str, item: str, **kw):
        R["results"].setdefault(test, {})[item] = kw
        print(f"[{test}] {item}: {kw}")

    try:
        # ---------------- discovery ----------------
        if "discovery" not in skip:
            disc = {}
            for name, cmd, p in [("command_bitmap", 0x0100, b""), ("product_id", 0x0103, b""), ("firmware", 0x0105, b""),
                                 ("battery", 0x0106, b""), ("upgrade_capability", 0x0107, b""), ("wear", 0x0109, b""),
                                 ("anc_mode", 0x010C, b"\x01\x01"), ("anc_hold_cycle", 0x010C, b"\x02\x01"),
                                 ("current_eq", 0x010F, b""), ("dual_connection_list", 0x0112, b""),
                                 ("codec", 0x0114, b""), ("golden_sound_record", 0x0115, b""),
                                 ("custom_eq_list", 0x0122, b""), ("dynamic_sound_bands", 0x012C, b""),
                                 ("event_codes_offered", 0x0200, b""), ("gesture_table", 0x0108, b"")]:
                try:
                    d = L.req(cmd, p, name)
                    disc[name] = {"rx": "<redacted>" if cmd == 0x0112 else d.hex(" "), "status": d[0] if d else None,
                                  "decoded": gesture_table(d) if name == "gesture_table" and d and d[0] == 0 else decode(name, d)}
                except TimeoutError as e:
                    disc[name] = {"rx": None, "result": str(e)}
                print(f"[discovery] {name}: {disc[name].get('decoded', disc[name].get('rx'))}")
                time.sleep(0.15)
            sw = {}
            for batch in DISCOVERY_SWITCH_IDS:
                sw.update(L.switches(batch))
                time.sleep(0.2)
            disc["switch_ids_present"] = {f"0x{k:02X}": v for k, v in sw.items()}
            disc["switch_ids_absent"] = [f"0x{i:02X}" for b in DISCOVERY_SWITCH_IDS for i in b if i not in sw]
            print(f"[discovery] switches present {disc['switch_ids_present']} absent {disc['switch_ids_absent']}")
            R["discovery"] = disc

        # baseline (always)
        base = {"anc": L.anc(), "eq": L.eq(), "switches": L.switches(sorted(SWITCHES)), "custom": L.custom_list()}
        R["baseline"] = {"anc": f"0x{base['anc']:02X}", "eq": base["eq"],
                         "switches": {f"0x{k:02X}": v for k, v in base["switches"].items()}, "custom_eq": base["custom"]}
        print(f"[baseline] {R['baseline']}")
        if base["anc"] not in ANC:
            raise Stop(f"baseline ANC 0x{base['anc']:02X} outside the tested set")

        # ---------------- subscribe ----------------
        if "subscribe" not in skip:
            offered = L.req(0x0200, label="event codes")
            codes = [c for c in offered[2:2 + offered[1]] if c in (0x01, 0x02, 0x03, 0x04, 0x05, 0x06)]
            d = L.req(0x0205, bytes([len(codes)] + codes), "subscribe")
            res("subscribe", "0x0205", codes=[f"{c:02X}" for c in codes], ack=d.hex(" "))
            L.drain(1.0)

        # ---------------- A: noise control ----------------
        if "A" not in skip:
            for m in (0x01, 0x02, 0x08):
                n0 = len(L.pushes)
                t0 = time.perf_counter()
                d = L.req(0x0404, bytes([1, 1, m]), f"set ANC {ANC[m]}")
                ack_ms = round((time.perf_counter() - t0) * 1000, 1)
                L.ok(d, f"set ANC {ANC[m]}")
                L.drain(1.0)
                got = L.anc()
                push = [p for p in L.pushes[n0:] if p["cmd"] == "0x0204" and p["data"].startswith("03 01 01")]
                res("A", ANC[m], requested=f"0x{m:02X}", status=d[0], ack_ms=ack_ms, read_back=f"0x{got:02X}",
                    match=got == m, push=[p["data"] for p in push])
                if got != m:
                    raise Stop(f"ANC read-back mismatch for 0x{m:02X}")

        # ---------------- B: built-in EQ ----------------
        if "B" not in skip:
            for i in (0, 1, 2, 3):
                t0 = time.perf_counter()
                d = L.req(0x0406, bytes([i]), f"select EQ {EQ[i]}")
                ack_ms = round((time.perf_counter() - t0) * 1000, 1)
                L.ok(d, f"select EQ {i}")
                L.drain(0.8)
                got = L.eq()
                bands = decode("dynamic_sound_bands", L.req(0x012C, label="read dynamic bands"))
                res("B", EQ[i], status=d[0], ack_ms=ack_ms, read_back=got, match=got == i,
                    dynamic_bands=[b["level"] for b in bands] if isinstance(bands, list) else bands)
                if got != i:
                    raise Stop(f"EQ read-back mismatch for {i}")

        # ---------------- C: temporary custom EQ ----------------
        if "C" not in skip:
            before = L.custom_list()
            if any(p["name"] == TEST_NAME.decode() for p in before):
                raise Stop("a profile named SammyTest already exists; not touching it")
            if len(before) >= 3:
                res("C", "skipped", reason="all 3 custom slots in use; nothing may be overwritten")
            else:
                d = L.req(0x0418, custom_eq_payload(1, 0, [0] * 6), "create SammyTest")
                L.ok(d, "create custom EQ")
                new_id = d[1] if len(d) > 1 else None
                L.drain(0.8)
                after = L.custom_list()
                mine = [p for p in after if p["name"] == TEST_NAME.decode()]
                if mine:
                    temp_ids.append(mine[0]["id"])
                res("C", "create", status=d[0], assigned_id=new_id, listed=mine,
                    bands_ok=bool(mine) and mine[0]["bands"] == [(f, 0) for f in EQ_FREQS])
                if not mine:
                    raise Stop("created profile not in the list")
                pid = mine[0]["id"]
                d = L.req(0x0406, bytes([pid]), "select SammyTest")
                L.ok(d, "select custom")
                L.drain(0.8)
                got = L.eq()
                res("C", "select", requested=pid, read_back=got, match=got == pid)
                d = L.req(0x0406, bytes([base["eq"]]), "restore EQ")
                L.ok(d, "restore EQ")
                L.drain(0.8)
                res("C", "restore_builtin", read_back=L.eq())
                d = L.req(0x0418, custom_eq_payload(3, pid, [0] * 6), "delete SammyTest")
                L.ok(d, "delete custom EQ")
                L.drain(0.8)
                left = [p for p in L.custom_list() if p["name"] == TEST_NAME.decode()]
                if not left:
                    temp_ids.clear()
                cur = L.eq()
                res("C", "delete", status=d[0], remaining_temp_profiles=len(left), eq_after_delete=cur)

        # ---------------- D: feature switches ----------------
        if "D" not in skip:
            for sid, name in SWITCHES.items():
                if sid not in base["switches"]:
                    res("D", name, result="NOT_SUPPORTED (absent from 0x010D)")
                    continue
                orig = base["switches"][sid]
                steps, failed = [], None
                for v in (1, 0):
                    n0 = len(L.pushes)
                    t0 = time.perf_counter()
                    d = L.req(0x0403, bytes([sid, v]), f"switch {name}={v}")
                    ack_ms = round((time.perf_counter() - t0) * 1000, 1)
                    if d[0] != 0:
                        failed = f"status {d[0]:02X} on write {v}"
                        steps.append({"write": v, "status": d[0], "ack_ms": ack_ms})
                        break
                    L.drain(1.5)
                    got = L.switches([sid]).get(sid)
                    push = [p["data"] for p in L.pushes[n0:] if p["cmd"] in ("0x0503", "0x0204")]
                    steps.append({"write": v, "status": 0, "ack_ms": ack_ms, "read_back": got, "match": got == v, "pushes": push})
                    if got != v:
                        failed = f"read-back {got} after writing {v}"
                        break
                if L.switches([sid]).get(sid) != orig:
                    L.req(0x0403, bytes([sid, orig]), f"restore {name}")
                    L.drain(1.5)
                final = L.switches([sid]).get(sid)
                res("D", name, original=orig, steps=steps, failed=failed, final=final, restored=final == orig)

        # ---------------- fit test ----------------
        if a.fit:
            w = decode("wear", L.req(0x0109, label="wear before fit test"))
            both = isinstance(w, dict) and all(w.get(s) in ("in ear", "in ear (lid open)") for s in ("left", "right"))
            if not both:
                res("fit", "skipped", reason=f"both buds must be in the ears; wear = {w}")
            else:
                n0 = len(L.pushes)
                d = L.req(0x0405, b"\x01", "fit test start")
                res("fit", "start", ack=d.hex(" "))
                end = time.perf_counter() + 15
                result = None
                while time.perf_counter() < end and result is None:
                    L.drain(0.5)
                    hits = [p for p in L.pushes[n0:] if p["cmd"] == "0x0204" and p["data"].startswith("04")]
                    result = hits[0]["data"] if hits else None
                L.req(0x0405, b"\x00", "fit test stop")
                meaning = {1: "good", 0: "average", 6: "poor"}
                dec = None
                if result:
                    b = bytes.fromhex(result)[1:]
                    dec = {{1: "left", 2: "right"}.get(b[i], b[i]): meaning.get(b[i + 1], f"code {b[i + 1]}") for i in range(0, len(b) - 1, 2)}
                res("fit", "result", raw=result, decoded=dec, timed_out=result is None)
        R["result"] = "COMPLETED"
    except Exception as e:
        R["result"] = f"STOPPED: {type(e).__name__}: {e}"
        print(R["result"])
    finally:
        # ---------------- restore baseline ----------------
        rest = {}
        try:
            try:
                L.anc()
            except Exception:
                L.com.close()
                L.open()
            if base:
                for tid in list(temp_ids):
                    d = L.req(0x0418, custom_eq_payload(3, tid, [0] * 6), "cleanup SammyTest")
                    rest["deleted_temp"] = d.hex(" ")
                if L.anc() != base["anc"]:
                    L.req(0x0404, bytes([1, 1, base["anc"]]), "restore ANC")
                    L.drain(1.0)
                if L.eq() != base["eq"]:
                    L.req(0x0406, bytes([base["eq"]]), "restore EQ")
                    L.drain(0.8)
                cur_sw = L.switches(sorted(SWITCHES))
                for sid, v in base["switches"].items():
                    if sid in SWITCHES and cur_sw.get(sid) != v:
                        L.req(0x0403, bytes([sid, v]), f"restore switch {sid:02X}")
                        L.drain(1.5)
                final = {"anc": f"0x{L.anc():02X}", "eq": L.eq(),
                         "switches": {f"0x{k:02X}": v for k, v in L.switches(sorted(SWITCHES)).items()},
                         "custom_eq": L.custom_list()}
                rest["final"] = final
                rest["matches_baseline"] = (final["anc"] == R["baseline"]["anc"] and final["eq"] == base["eq"]
                                            and final["switches"] == R["baseline"]["switches"]
                                            and final["custom_eq"] == base["custom"])
        except Exception as e:
            rest["error"] = f"{type(e).__name__}: {e}"
        R["restore"] = rest
        print(f"[restore] {rest}")
        L.com.close()
        R["pushes"] = L.pushes
        R["finished"] = now()
        with open(os.path.join(a.out, "campaign.json"), "w", encoding="utf-8") as fh:
            json.dump(R, fh, indent=2, default=str)


if __name__ == "__main__":
    main()
