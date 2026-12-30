import json
import pathlib
import sqlite3
from contextlib import closing
import tempfile
import unittest
from unittest.mock import patch, Mock

import command_center as cc


class ConsoleTests(unittest.TestCase):
    def test_archive_and_report(self):
        with tempfile.TemporaryDirectory() as d, patch.object(cc, "HOME", pathlib.Path(d)):
            with closing(sqlite3.connect(cc.HOME / "history.db")) as db:
                db.execute("create table runs(device,name,payload,primary key(device,name))")
                listing = Mock(stdout="run-12.json\n../secret\nrun-x.json\n")
                payload = Mock(stdout=json.dumps(dict(score=721)))
                with patch.object(cc.subprocess, "run", side_effect=[listing, payload, listing]) as adb:
                    cc.remote("test", "collect")
                    cc.remote("test", "collect")
                    self.assertEqual(3, adb.call_count)
                cc.report(db)
                self.assertIn("device-test,run-12.json,721", (cc.HOME/"comparison.csv").read_text())

    def test_watch_relay(self):
        import watch_relay
        with patch.object(cc.subprocess, "run") as adb:
            watch_relay.forward("wear", dict(temp=31.2, level=76, loop=3, id="private"))
            cmd = adb.call_args.args[0]
            self.assertEqual(["adb", "-s", "wear"], cmd[:3])
            self.assertIn("312", cmd)
            self.assertNotIn("private", cmd)
            self.assertEqual(4, cmd.count("--ei"))

    def test_explicit_target(self):
        with patch.object(cc.subprocess, "run") as adb:
            cc.remote("test", "precision")
            cmd = adb.call_args.args[0]
            self.assertEqual(["adb", "-s", "test"], cmd[:3])
            self.assertIn("startC", cmd)
            self.assertIn("STRESS", cmd)


if __name__ == "__main__":
    unittest.main()
