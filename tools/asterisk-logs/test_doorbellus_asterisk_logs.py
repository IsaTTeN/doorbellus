# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for doorbellus-asterisk-logs.py. Run: python3 -m unittest discover tools/asterisk-logs"""

import importlib.util
import os
import tempfile
import unittest
from pathlib import Path

_spec = importlib.util.spec_from_file_location("shipper", Path(__file__).with_name("doorbellus-asterisk-logs.py"))
shipper = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(shipper)


class RedactTest(unittest.TestCase):
    def test_sip_authorization(self):
        self.assertEqual(
            "REGISTER sip:pbx SIP/2.0\nAuthorization: <redacted>\nCall-ID: 1",
            shipper.redact('REGISTER sip:pbx SIP/2.0\nAuthorization: Digest username="8001", response="x"\nCall-ID: 1'),
        )

    def test_dtmf(self):
        self.assertEqual(
            "DTMF end passthrough '<redacted>' on PJSIP/8001-0000001b",
            shipper.redact("DTMF end passthrough '5' on PJSIP/8001-0000001b"),
        )
        self.assertEqual("Executing [s@door:1] SendDTMF(<redacted>)", shipper.redact('Executing [s@door:1] SendDTMF("1234", 250)'))
        self.assertEqual(
            'Executing [s@door:1] SendDTMF(<redacted>) in new stack',
            shipper.redact('Executing [s@door:1] SendDTMF("PJSIP/8000-1", "1234") in new stack'),
        )
        self.assertEqual("DTMF begin '<redacted>'", shipper.redact("DTMF begin 'a'"))
        self.assertEqual("Signal=<redacted>", shipper.redact("Signal=7"))

    def test_url_credentials_and_secrets(self):
        self.assertEqual("rtsp://<redacted>@10.0.0.5/x", shipper.redact("rtsp://u:p@10.0.0.5/x"))
        self.assertEqual("secret=<redacted> ok", shipper.redact("secret=abc ok"))


class FullLogTest(unittest.TestCase):
    def test_multi_line_sip_message(self):
        rec = shipper.full_log_record([
            "[2026-12-08 12:58:37.123] VERBOSE[304][C-0000000c] res_pjsip_logger.c: <--- Received SIP response --->",
            "SIP/2.0 200 OK",
            "Call-ID: fc1abcaa-570d",
            "",
        ])
        self.assertEqual("verbose", rec["level"])
        self.assertEqual("res_pjsip_logger.c", rec["tag"])
        self.assertEqual("C-0000000c", rec["ast_call"])
        self.assertEqual("fc1abcaa-570d", rec["sip_call_id"])
        self.assertEqual("<--- Received SIP response --->\nSIP/2.0 200 OK\nCall-ID: fc1abcaa-570d", rec["_msg"])
        self.assertTrue(rec["_time"].endswith("Z"))

    def test_default_date_format(self):
        rec = shipper.full_log_record(["[Dec  8 12:58:37] NOTICE[1] chan.c: hello"])
        self.assertEqual("hello", rec["_msg"])
        self.assertNotIn("ast_call", rec)

    def test_not_an_entry(self):
        self.assertIsNone(shipper.full_log_record(["SIP/2.0 200 OK"]))


class TimeTest(unittest.TestCase):
    def test_utc_input(self):
        self.assertEqual("2026-12-08T11:21:30.000Z", shipper.parse_time("2026-12-08 11:21:30", utc_input=True))

    def test_unreadable_time_does_not_crash(self):
        self.assertIsNone(shipper.parse_time("not a time"))
        rec = shipper.full_log_record(["[whenever] NOTICE[1] chan.c: hello"])
        self.assertTrue(rec["_time"].endswith("Z"))


class CdrTest(unittest.TestCase):
    def test_cdr_line(self):
        line = ('"","8000","900","door","""Doorbell"" <8000>","PJSIP/8000-5b","PJSIP/8001-5c","Dial",'
                '"PJSIP/8001,30","2026-12-08 11:21:00","","2026-12-08 11:21:30","30","0","NO ANSWER","3","1765192860.91",""')
        rec = shipper.cdr_record(line)
        self.assertEqual("cdr", rec["tag"])
        self.assertEqual("NO ANSWER", rec["cdr_disposition"])
        self.assertIn("NO ANSWER, 0 s answered of 30 s", rec["_msg"])
        self.assertEqual("2026-12-08T11:21:30.000Z", shipper.cdr_record(line, utc_times=True)["_time"])

    def test_cdr_hides_door_code(self):
        line = ('"","8001","8000","door","","PJSIP/8001-1","PJSIP/8000-2","SendDTMF",'
                '"1234","2026-12-08 11:21:00","2026-12-08 11:21:02","2026-12-08 11:21:30","30","28","ANSWERED","3","1.1",""')
        rec = shipper.cdr_record(line)
        self.assertEqual("<redacted>", rec["cdr_lastdata"])


@unittest.skipIf(os.name == "nt", "Linux only: Windows locks open files")
class FollowerTest(unittest.TestCase):
    def test_follows_appends_and_rotation(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "full.log")
            Path(path).write_text("old\n")
            f = shipper.Follower(path, {})
            self.assertEqual([], f.read_lines())  # first run starts at the end
            with open(path, "a") as out:
                out.write("one\ntw")
            self.assertEqual(["one"], f.read_lines())
            with open(path, "a") as out:
                out.write("o\n")
            self.assertEqual(["two"], f.read_lines())
            os.rename(path, path + ".1")
            Path(path).write_text("after rotation\n")
            f.read_lines()  # notices the rotation
            self.assertEqual(["after rotation"], f.read_lines())

    def test_resumes_where_it_was(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "full.log")
            Path(path).write_text("a\n")
            f = shipper.Follower(path, {})
            f.read_lines()
            state = {path: tuple(f.state())}
            with open(path, "a") as out:
                out.write("b\n")
            self.assertEqual(["b"], shipper.Follower(path, state).read_lines())


if __name__ == "__main__":
    unittest.main()
