import io
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import pull_pose_trace as pull


class ExportTest(unittest.TestCase):
    def test_exports_bytes_and_never_overwrites(self):
        with tempfile.TemporaryDirectory() as folder:
            dest = Path(folder) / "trace"
            with patch.object(pull.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, b"hello\n", b"")) as run:
                pull.export_run("run_123", dest, "serial-private")
                self.assertEqual((dest / "events.csv").read_bytes(), b"hello\n")
                self.assertEqual(run.call_count, 3)
                self.assertEqual(run.call_args.args[0][:3], ["adb", "-s", "serial-private"])
                with self.assertRaises(FileExistsError):
                    pull.export_run("run_123", dest)
                self.assertEqual((dest / "events.csv").read_bytes(), b"hello\n")

    def test_cli_reports_unicode_path_on_ascii_console(self):
        output = io.TextIOWrapper(io.BytesIO(), encoding="ascii", errors="strict")
        argv = ["pull_pose_trace.py", "--run-id", "ok", "--destination", "năm 4/log"]
        with patch.object(sys, "argv", argv), patch.object(sys, "stdout", output), patch.object(pull, "export_run"):
            self.assertEqual(pull.main(), 0)

    def test_cli_reports_unicode_error_on_ascii_console(self):
        output = io.TextIOWrapper(io.BytesIO(), encoding="ascii", errors="strict")
        argv = ["pull_pose_trace.py", "--run-id", "ok", "--destination", "năm 4/log"]
        with patch.object(sys, "argv", argv), patch.object(sys, "stderr", output), patch.object(pull, "export_run", side_effect=FileExistsError("năm 4/log")):
            self.assertEqual(pull.main(), 1)
    def test_missing_summary_creates_no_destination_and_bad_id_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            dest = Path(folder) / "trace"
            responses = [subprocess.CompletedProcess([], 0, b"ok", b"")] * 2 + [subprocess.CompletedProcess([], 1, b"", b"")]
            with patch.object(pull.subprocess, "run", side_effect=responses):
                with self.assertRaises(RuntimeError):
                    pull.export_run("valid", dest)
            self.assertFalse(dest.exists())
            with self.assertRaises(ValueError):
                pull.export_run("../bad", dest)


if __name__ == "__main__":
    unittest.main()