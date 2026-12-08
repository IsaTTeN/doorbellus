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

import csv
import gzip
import json
import os
import re
import socket
import sys
import time
import urllib.error
import urllib.request
from collections import deque
from datetime import datetime, timezone

FULL_LOG = os.environ.get("ASTERISK_FULL_LOG", "/var/log/asterisk/full.log")
CDR_CSV = os.environ.get("ASTERISK_CDR_CSV", "/var/log/asterisk/cdr-csv/Master.csv")
STATE_FILE = os.environ.get("STATE_FILE", "/var/lib/doorbellus-asterisk-logs/state.json")
SEND_EVERY_S = 2.0
MAX_PENDING_LINES = 50_000
MAX_BATCH_LINES = 2_000
MAX_BACKOFF_S = 300
HOST = socket.gethostname()

REDACTED = "<redacted>"
# Same rules as the app's Redactor (app/.../log/LogFormat.kt): keep them in step.
RULES = [
    # SIP Authorization / Proxy-Authorization, with folded continuation lines
    (re.compile(r"(?im)^([ \t]*(?:Proxy-)?Authorization[ \t]*:)[^\n]*(?:\n[ \t][^\n]*)*"), r"\1 " + REDACTED),
    # rtsp://user:pass@host
    (re.compile(r"(?i)\b([a-z][a-z0-9+.-]*://)[^/@\s:]+:[^/@\s]*@"), r"\1" + REDACTED + "@"),
    # sip:user:pass@host
    (re.compile(r"(?i)\b(sips?:)[^@\s:;>]+:[^@\s;>]*@"), r"\1" + REDACTED + "@"),
    # SDP: ICE password and SRTP keys
    (re.compile(r"(?im)^(a=ice-pwd:).*$"), r"\1" + REDACTED),
    (re.compile(r"(?i)(inline:)[^\s|]+"), r"\1" + REDACTED),
    # SIP INFO with a DTMF body: drop the body
    (re.compile(r"(?is)(Content-Type:[ \t]*application/dtmf[^\n]*\n.*?\n\r?\n).*"), r"\1" + REDACTED),
    (re.compile(r"(?i)\b(pass(?:word)?|passwd|pwd|secret)=[^&\s;,]+"), r"\1=" + REDACTED),
    # "DTMF end passthrough '5'"
    (re.compile(r"((?i:dtmf)\D{0,40}?[\s'\"])[0-9*#A-Da-d][0-9*#A-Da-d,]*(?=['\"]|\s|$)"), r"\1" + REDACTED),
    (re.compile(r"(?i)\b(digits?[ \t]*[=:][ \t]*)[0-9*#A-D,]+"), r"\1" + REDACTED),
    (re.compile(r"(?im)^(\s*Signal\s*=).*$"), r"\1" + REDACTED),
    # Dialplan: SendDTMF(digits) and SendDTMF("channel", "digits"): all arguments
    (re.compile(r"(?i)(SendDTMF\()[^)]*"), r"\1" + REDACTED),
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


def parse_time(ts, utc_input=False):
    """Asterisk time (local unless utc_input) to UTC ISO 8601 with milliseconds; None if unreadable."""
    try:
        return _parse_time(ts, utc_input)
    except ValueError:
        return None


def _parse_time(ts, utc_input):
    for fmt in ("%Y-%m-%d %H:%M:%S.%f", "%Y-%m-%d %H:%M:%S"):
        try:
            local = datetime.strptime(ts, fmt)
            break
        except ValueError:
            pass
    else:
        # Default format without year: "Dec  8 12:58:37".
        local = datetime.strptime(f"{datetime.now().year} {ts}", "%Y %b %d %H:%M:%S")
    utc = local.replace(tzinfo=timezone.utc) if utc_input else local.astimezone(timezone.utc)
    return utc.strftime("%Y-%m-%dT%H:%M:%S.") + f"{utc.microsecond // 1000:03d}Z"


def full_log_record(entry_lines):
    m = ENTRY.match(entry_lines[0])
    if not m:
        return None
    msg = redact("\n".join([m.group("msg")] + entry_lines[1:]).rstrip("\n"))
    record = {
        "_time": parse_time(m.group("ts")) or now_iso(),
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


def now_iso():
    utc = datetime.now(timezone.utc)
    return utc.strftime("%Y-%m-%dT%H:%M:%S.") + f"{utc.microsecond // 1000:03d}Z"


def cdr_times_are_utc(path="/etc/asterisk/cdr.conf"):
    """True when cdr.conf's [csv] section has usegmtime=yes."""
    section = None
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            for raw in f:
                line = raw.split(";", 1)[0].strip()
                if line.startswith("[") and line.endswith("]"):
                    section = line[1:-1].strip().lower()
                elif section == "csv" and "=" in line:
                    key, value = (x.strip().lower() for x in line.split("=", 1))
                    if key == "usegmtime":
                        return value in ("yes", "true", "1", "on")
    except OSError:
        pass
    return False


CDR_UTC = cdr_times_are_utc()


def cdr_record(line, utc_times=None):
    utc_times = CDR_UTC if utc_times is None else utc_times
    values = next(csv.reader([line]))
    fields = dict(zip(CDR_FIELDS, values))
    if fields.get("lastapp", "").lower() == "senddtmf":
        fields["lastdata"] = REDACTED
    when = fields.get("end") or fields.get("start")
    record = {
        "_time": (parse_time(when, utc_times) if when else None) or now_iso(),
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
        # Rotated (renamed, new file created) or truncated: finish the old file,
        # then read the new one from its start.
        try:
            st = os.stat(self.path)
            rotated = st.st_ino != self.inode
            if rotated or st.st_size < self.file.tell():
                if rotated:
                    rest = self.partial + self.file.read()
                    lines += [l for l in rest.split("\n") if l]
                self.file.close()
                self.file, self.offset, self.partial = None, 0, ""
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
    backoff = SEND_EVERY_S
    retry_at = 0.0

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
                entry_since = time.monotonic()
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
                except (csv.Error, ValueError, StopIteration) as e:
                    print(f"Skipping CDR line: {e}", file=sys.stderr)

        if pending and time.monotonic() >= retry_at:
            batch = list(pending)[:MAX_BATCH_LINES]
            try:
                send(url, batch)
                outcome = "sent"
            except urllib.error.HTTPError as e:
                outcome = "drop" if e.code in (400, 413) else "retry"
                problem = f"HTTP {e.code}"
            except Exception as e:  # noqa: BLE001 - network errors: keep and retry
                outcome, problem = "retry", str(e)
            if outcome == "retry":
                if not failing:
                    print(f"Log server not reachable ({problem}); keeping lines", file=sys.stderr)
                failing = True
                backoff = min(backoff * 2, MAX_BACKOFF_S)
                retry_at = time.monotonic() + backoff
            else:
                if outcome == "drop":
                    print(f"Server refused a batch ({problem}), dropping it", file=sys.stderr)
                for _ in batch:
                    pending.popleft()
                if failing:
                    print("Log server reachable again", file=sys.stderr)
                failing, backoff = False, SEND_EVERY_S
        if not pending and not entry:
            save_state([full, cdr])
        time.sleep(SEND_EVERY_S)


if __name__ == "__main__":
    main()
