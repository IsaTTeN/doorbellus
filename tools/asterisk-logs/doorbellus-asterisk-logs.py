#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""
Sends Asterisk's log (full.log) and call records (cdr-csv/Master.csv) to the same
VictoriaLogs server as the DoorBellus app, so the phone's and the PBX's view of a
call can be read side by side. See docs/REMOTE-LOGS.md.

Python 3 standard library only. Follows the files like `tail -F` (also across log
rotation), joins the lines of multi-line entries (SIP messages), removes secrets
(SIP Authorization headers, DTMF digits, passwords) and uploads JSON lines in
batches. While the server is down, lines wait in memory (bounded).

Usage: doorbellus-asterisk-logs.py http://LOG-SERVER:9428
"""

import gzip
import json
import os
import re
import socket
import sys
import time
import urllib.request
from collections import deque
from datetime import datetime, timezone

FULL_LOG = os.environ.get("ASTERISK_FULL_LOG", "/var/log/asterisk/full.log")
CDR_CSV = os.environ.get("ASTERISK_CDR_CSV", "/var/log/asterisk/cdr-csv/Master.csv")
STATE_FILE = os.environ.get("STATE_FILE", "/var/lib/doorbellus-asterisk-logs/state.json")
SEND_EVERY_S = 2.0
MAX_PENDING_LINES = 50_000
HOST = socket.gethostname()

REDACTED = "<redacted>"
RULES = [
    (re.compile(r"(?im)^(\s*(?:Proxy-)?Authorization\s*:).*$"), r"\1 " + REDACTED),
    (re.compile(r"(?i)\b([a-z][a-z0-9+.-]*://)[^/@\s:]+:[^/@\s]*@"), r"\1" + REDACTED + "@"),
    (re.compile(r"(?i)\b(pass(?:word)?|passwd|pwd|secret)=[^&\s;,]+"), r"\1=" + REDACTED),
    (re.compile(r"((?i:dtmf)\D{0,40}?[\s'\"])[0-9*#A-D][0-9*#A-D,]*(?=['\"]|\s|$)"), r"\1" + REDACTED),
    (re.compile(r"(?im)^(\s*Signal\s*=).*$"), r"\1" + REDACTED),
    (re.compile(r"(?i)(SendDTMF\(\"?)[^\",)]*"), r"\1" + REDACTED),
]


def redact(text):
    for pattern, replacement in RULES:
        text = pattern.sub(replacement, text)
    return text


# "[2026-12-08 12:58:37.123] VERBOSE[304][C-0000000c] res_pjsip_logger.c: ..."
# "[Dec  8 12:58:37] DTMF[3967][C-0000000c] channel.c: ..."
ENTRY = re.compile(
    r"^\[(?P<ts>[^\]]+)\]\s+(?P<level>[A-Z]+)\[(?P<lwp>\d+)\](?:\[(?P<chan>C-[0-9a-f]+)\])?\s+(?P<src>[^:]+?):\s?(?P<msg>.*)$"
)
CALL_ID = re.compile(r"(?im)^\s*(?:Call-ID|i)\s*:\s*(\S+)")


def parse_time(ts):
    """Asterisk writes local time; returns UTC ISO 8601 with milliseconds."""
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S"):
        try:
            local = datetime.strptime(ts, fmt)
            break
        except ValueError:
            pass
    else:
        # Default format without year: "Dec  8 12:58:37".
        local = datetime.strptime(f"{datetime.now().year} {ts}", "%Y %b %d %H:%M:%S")
    utc = local.astimezone(timezone.utc)
    return utc.strftime("%Y-%m-%dT%H:%M:%S.") + f"{utc.microsecond // 1000:03d}Z"


def full_log_record(entry_lines):
    m = ENTRY.match(entry_lines[0])
    if not m:
        return None
    msg = redact("\n".join([m.group("msg")] + entry_lines[1:]).rstrip("\n"))
    record = {
        "_time": parse_time(m.group("ts")),
        "_msg": msg,
        "level": m.group("level").lower(),
        "tag": m.group("src").strip(),
        "app": "asterisk",
        "device": HOST,
        "lwp": int(m.group("lwp")),
    }
    if m.group("chan"):
        record["ast_call"] = m.group("chan")
    call_id = CALL_ID.search(msg)
    if call_id:
        record["sip_call_id"] = call_id.group(1)
    return record


CDR_FIELDS = [
    "accountcode", "src", "dst", "dcontext", "clid", "channel", "dstchannel", "lastapp",
    "lastdata", "start", "answer", "end", "duration", "billsec", "disposition", "amaflags",
    "uniqueid", "userfield",
]


def cdr_record(line):
    import csv
    values = next(csv.reader([line]))
    fields = dict(zip(CDR_FIELDS, values))
    record = {
        "_time": parse_time(fields.get("end") or fields.get("start")) if (fields.get("end") or fields.get("start")) else None,
        "_msg": redact(f"CDR {fields.get('src', '')} -> {fields.get('dstchannel') or fields.get('dst', '')}: "
                       f"{fields.get('disposition', '')}, {fields.get('billsec', '')} s answered of {fields.get('duration', '')} s"),
        "level": "info",
        "tag": "cdr",
        "app": "asterisk",
        "device": HOST,
    }
    for k, v in fields.items():
        if v:
            record["cdr_" + k] = redact(v)
    if record["_time"] is None:
        del record["_time"]
    return record


class Follower:
    """Reads new lines of a file, like `tail -F`, remembering where it was."""

    def __init__(self, path, state):
        self.path = path
        self.inode, self.offset = state.get(path, (None, None))
        self.file = None
        self.partial = ""

    def open(self):
        try:
            f = open(self.path, "r", encoding="utf-8", errors="replace")
        except FileNotFoundError:
            return False
        st = os.fstat(f.fileno())
        if self.inode == st.st_ino and self.offset is not None and self.offset <= st.st_size:
            f.seek(self.offset)
        elif self.inode is None:
            f.seek(0, os.SEEK_END)  # first run: only what happens from now on
        self.file, self.inode = f, st.st_ino
        return True

    def read_lines(self):
        if self.file is None and not self.open():
            return []
        chunk = self.file.read()
        lines = []
        if chunk:
            text = self.partial + chunk
            parts = text.split("\n")
            self.partial = parts.pop()
            lines = parts
        self.offset = self.file.tell() - len(self.partial.encode("utf-8"))
        # Rotated or truncated: start the new file from the beginning.
        try:
            st = os.stat(self.path)
            if st.st_ino != self.inode or st.st_size < self.file.tell():
                self.file.close()
                self.file, self.inode, self.offset, self.partial = None, None, 0, ""
                self.inode = -1  # not None: read the new file from its start
        except FileNotFoundError:
            pass
        return lines

    def state(self):
        return [self.inode, self.offset]


def load_state():
    try:
        with open(STATE_FILE) as f:
            return {k: tuple(v) for k, v in json.load(f).items()}
    except (FileNotFoundError, ValueError):
        return {}


def save_state(followers):
    os.makedirs(os.path.dirname(STATE_FILE), exist_ok=True)
    tmp = STATE_FILE + ".tmp"
    with open(tmp, "w") as f:
        json.dump({fo.path: fo.state() for fo in followers}, f)
    os.replace(tmp, STATE_FILE)


def send(url, records):
    body = gzip.compress("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in records).encode("utf-8"))
    req = urllib.request.Request(url, data=body, method="POST", headers={
        "Content-Type": "application/stream+json",
        "Content-Encoding": "gzip",
    })
    with urllib.request.urlopen(req, timeout=15) as resp:
        return resp.status


def main():
    if len(sys.argv) != 2:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        sys.exit(2)
    url = sys.argv[1].rstrip("/") + "/insert/jsonline?_stream_fields=app,device"
    state = load_state()
    full = Follower(FULL_LOG, state)
    cdr = Follower(CDR_CSV, state)
    pending = deque(maxlen=MAX_PENDING_LINES)
    entry = []  # lines of the full.log entry being read
    entry_since = 0.0
    failing = False

    while True:
        for line in full.read_lines():
            if ENTRY.match(line):
                if entry:
                    rec = full_log_record(entry)
                    if rec:
                        pending.append(rec)
                entry, entry_since = [line], time.monotonic()
            elif entry:
                entry.append(line)
        # An entry is complete once the next one starts, or after a quiet second.
        if entry and time.monotonic() - entry_since > 1.0:
            rec = full_log_record(entry)
            if rec:
                pending.append(rec)
            entry = []
        for line in cdr.read_lines():
            if line.strip():
                try:
                    pending.append(cdr_record(line))
                except (csv_error(), ValueError) as e:
                    print(f"Skipping CDR line: {e}", file=sys.stderr)

        if pending:
            batch = list(pending)
            try:
                status = send(url, batch)
                if 200 <= status < 300 or 400 <= status < 500:
                    if 400 <= status < 500:
                        print(f"Server refused a batch (HTTP {status}), dropping it", file=sys.stderr)
                    pending.clear()
                    if failing:
                        print("Log server reachable again", file=sys.stderr)
                    failing = False
            except Exception as e:  # noqa: BLE001 - any failure: keep and retry
                if not failing:
                    print(f"Log server not reachable ({e}); keeping lines", file=sys.stderr)
                failing = True
        if not pending and entry == []:
            save_state([full, cdr])
        time.sleep(SEND_EVERY_S)


def csv_error():
    import csv
    return csv.Error


if __name__ == "__main__":
    main()
