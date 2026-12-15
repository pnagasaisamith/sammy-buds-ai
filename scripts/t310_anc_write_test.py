"""SAMMY BUDS AI - T310 noise-control write test (Windows, COM port).

Sends ONLY:
    0x010C 01 01          read the current noise-control mode
    0x0404 01 01 <mask>   set the mode, mask in {0x01 Off, 0x02 Transparency, 0x08 ANC strong}

Sequence: save the current mode -> Off -> Transparency -> ANC strong, each write
followed by an ack check and a read-back. Any unexpected reply stops the sequence.
The saved mode is restored at the end, and also after a failure.

    python t310_anc_write_test.py --port COM3 --json result.json
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from t310_probe import RESPONSE_BIT, ComPort, FrameParser, build_frame  # noqa: E402

CMD_GET_NOISE = 0x010C
CMD_SET_NOISE = 0x0404
MODES = {0x01: "Off", 0x02: "Transparency", 0x08: "ANC strong"}
SEQUENCE = [0x01, 0x02, 0x08]
SETTLE_S = 1.0          # wait after an ack before reading back
TIMEOUT_S = 2.0


class Unexpected(Exception):
    pass


class Link:
    def __init__(self, port: str):
        self.com = ComPort(port)
        self.parser = FrameParser()
        self.seq = 0x40
        self.pushes: list[dict] = []

    def request(self, cmd: int, payload: bytes) -> tuple[bytes, float, str]:
        assert (cmd, payload[:2]) in ((CMD_GET_NOISE, b"\x01\x01"), (CMD_SET_NOISE, b"\x01\x01"))
        if cmd == CMD_SET_NOISE:
            assert len(payload) == 3 and payload[2] in MODES, "mask outside the approved set"
        else:
            assert len(payload) == 2
        self.seq = (self.seq + 1) & 0xFF
        frame = build_frame(cmd, self.seq, payload)
        t0 = time.perf_counter()
        self.com.write(frame)
        while time.perf_counter() - t0 < TIMEOUT_S:
            for rcmd, rseq, data in self.parser.push(self.com.read()):
                if rcmd == cmd | RESPONSE_BIT:
                    return data, round((time.perf_counter() - t0) * 1000, 1), frame.hex(" ")
                self.pushes.append({"t": datetime.now(timezone.utc).isoformat(), "cmd": f"0x{rcmd:04X}",
                                    "seq": rseq, "data": data.hex(" ")})
        raise Unexpected(f"no reply to 0x{cmd:04X} within {TIMEOUT_S} s")

    def read_mode(self) -> tuple[int, dict]:
        data, ms, tx = self.request(CMD_GET_NOISE, b"\x01\x01")
        rec = {"op": "read", "tx": tx, "rx": data.hex(" "), "latency_ms": ms}
        if len(data) < 4 or data[0] != 0 or data[1:3] != b"\x01\x01":
            raise Unexpected(f"unexpected read reply {data.hex(' ')}")
        return int.from_bytes(data[3:], "little"), rec

    def set_mode(self, mask: int) -> dict:
        data, ms, tx = self.request(CMD_SET_NOISE, bytes([1, 1, mask]))
        rec = {"op": "write", "tx": tx, "rx": data.hex(" "), "latency_ms": ms, "status": data[0] if data else None}
        if not data or data[0] != 0:
            hint = " (0E = no bud in an ear)" if data and data[0] == 0x0E else ""
            raise Unexpected(f"write refused, status {data.hex(' ')}{hint}")
        return rec


def run(port: str) -> dict:
    r = {"started": datetime.now(timezone.utc).isoformat(), "port": port, "steps": [], "result": None}
    link = Link(port)
    original = None
    try:
        time.sleep(0.3)
        original, rec = link.read_mode()
        rec.update(step="save original", reported=f"0x{original:02X} {MODES.get(original, 'unknown')}")
        r["steps"].append(rec)
        r["original"] = original
        print(f"original: 0x{original:02X} {MODES.get(original, 'unknown')}")
        if original not in MODES:
            raise Unexpected(f"original mode 0x{original:02X} is outside the approved set; not testing")
        for mask in SEQUENCE:
            w = link.set_mode(mask)
            w.update(step=f"set {MODES[mask]}", requested=f"0x{mask:02X}")
            r["steps"].append(w)
            time.sleep(SETTLE_S)
            got, rd = link.read_mode()
            ok = got == mask
            rd.update(step=f"read back {MODES[mask]}", requested=f"0x{mask:02X}",
                      reported=f"0x{got:02X} {MODES.get(got, 'unknown')}", match=ok)
            r["steps"].append(rd)
            print(f"set {MODES[mask]:13s} ack {w['latency_ms']:6.1f} ms status {w['status']:02X} | "
                  f"read back 0x{got:02X} {'MATCH' if ok else 'MISMATCH'} ({rd['latency_ms']} ms)")
            if not ok:
                raise Unexpected(f"requested 0x{mask:02X}, device reports 0x{got:02X}")
        r["result"] = "PASS"
    except Exception as e:  # stop on anything unexpected, then restore
        r["result"] = f"STOPPED: {e}"
        print(r["result"])
    finally:
        if original in MODES:
            try:
                cur, _ = link.read_mode()
                if cur != original:
                    w = link.set_mode(original)
                    time.sleep(SETTLE_S)
                    cur, _ = link.read_mode()
                    w.update(step="restore original")
                    r["steps"].append(w)
                r["restored"] = cur == original
                r["final_mode"] = f"0x{cur:02X} {MODES.get(cur, 'unknown')}"
            except Exception as e:
                r["restored"] = False
                r["restore_error"] = str(e)
        print(f"final: {r.get('final_mode')}  restored: {r.get('restored')}")
        link.com.close()
        r["pushes_seen"] = link.pushes
        r["finished"] = datetime.now(timezone.utc).isoformat()
    return r


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", required=True)
    ap.add_argument("--json")
    a = ap.parse_args()
    res = run(a.port)
    if a.json:
        with open(a.json, "w", encoding="utf-8") as fh:
            json.dump(res, fh, indent=2)
    sys.exit(0 if res["result"] == "PASS" and res.get("restored") else 1)
