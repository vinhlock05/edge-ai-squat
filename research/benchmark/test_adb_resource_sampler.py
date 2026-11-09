import argparse
import csv
import io
import itertools
import sys
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import adb_resource_sampler as sampler


class ParserTest(unittest.TestCase):
    def test_supported_pss(self):
        self.assertEqual(sampler.parse_pss(" TOTAL PSS: 123,456 TOTAL RSS: 987654\n"), 123456)

    def test_pss_requires_unambiguous_supported_format(self):
        self.assertIsNone(sampler.parse_pss("TOTAL RSS: 999\n"))
        self.assertIsNone(sampler.parse_pss("TOTAL 888 1 2\n"))
        self.assertIsNone(sampler.parse_pss(" Pss  Total\n TOTAL 888 1 2\n"))
        self.assertIsNone(sampler.parse_pss("TOTAL PSS: 1\nTOTAL PSS: 2\n"))

    def test_thermal_only_reads_aggregate_status(self):
        self.assertEqual(sampler.parse_thermal("Thermal Status: 3\n"), 3)
        self.assertIsNone(sampler.parse_thermal("sensor Status: 3\n"))
        self.assertIsNone(sampler.parse_thermal("Thermal Status: 1\nThermal Status: 2\n"))

    def test_battery_preserves_raw_values_and_absence(self):
        fields = sampler.parse_battery("USB powered: true\nlevel: 53\ncharge counter: 1234\n")
        self.assertEqual(fields["usb powered"], "true")
        self.assertEqual(fields["charge counter"], "1234")
        self.assertNotIn("energy counter", fields)

    def test_redact_serial_from_raw_output(self):
        adb = sampler.Adb("adb", 1, "secret-serial")
        with patch.object(sampler.subprocess, "run", return_value=subprocess.CompletedProcess([], 0, "secret-serial hello", "")):
            output, error, _, _ = adb.call("shell", "whatever")
        self.assertEqual(output, "[REDACTED] hello")
        self.assertIsNone(error)

    def test_timeout_has_no_device_identifier(self):
        adb = sampler.Adb("adb", 1, "secret-serial")
        with patch.object(sampler.subprocess, "run", side_effect=subprocess.TimeoutExpired("secret-serial", 1)):
            output, error, _, _ = adb.call("shell", "whatever")
        self.assertIsNone(output)
        self.assertEqual(error, "timeout")

    def test_device_selection_and_unauthorized(self):
        adb = sampler.Adb("adb", 1)
        with patch.object(adb, "call", return_value=("List of devices attached\na\tdevice\nb\tdevice\n", None, 0, 1)):
            with self.assertRaises(sampler.AdbError):
                sampler.choose_device(adb, None)
            self.assertEqual(sampler.choose_device(adb, "b"), "b")
        with patch.object(adb, "call", return_value=("List of devices attached\na\tunauthorized\n", None, 0, 1)):
            with self.assertRaises(sampler.AdbError):
                sampler.choose_device(adb, "a")


class RunTest(unittest.TestCase):
    def args(self, output, **updates):
        data = dict(run_id="sample", config_id="full_cpu", duration_s=0.005,
                    interval_s=0.002, timeout_s=1, output_dir=output, adb="adb",
                    serial=None, model_profile=None, model_sha256=None, notes=None)
        data.update(updates)
        return argparse.Namespace(**data)

    def test_sampling_records_raw_values_and_missing_as_blank(self):
        class FakeAdb:
            def call(self, *args):
                command = args[-1]
                outputs = {
                    sampler.PACKAGE: "TOTAL PSS: 123 TOTAL RSS: 456\n",
                    "thermalservice": "No thermal status\n",
                    "battery": "USB powered: true\nlevel: 70\n",
                }
                return outputs[command], None, 100, 200
        with tempfile.TemporaryDirectory() as directory:
            row = sampler.collect_sample(FakeAdb(), Path(directory), 1, 0, 0)
            self.assertEqual(row["pss_kib"], 123)
            self.assertIsNone(row["thermal_status"])
            self.assertEqual(row["thermal_error"], "unavailable_or_unrecognized")
            self.assertIsNone(row["charge_counter_raw"])
            self.assertIsNone(row["battery_energy_counter_raw"])
            self.assertEqual(row["usb_powered"], "true")
            self.assertEqual(len(list(Path(directory).iterdir())), 3)

    @patch.object(sampler, "read_metadata", return_value={})
    @patch.object(sampler, "choose_device", return_value="device-id")
    def test_completed_partial_and_all_failed_are_distinct(self, _device, _metadata):
        cases = (
            ("completed", 0, {"pss_kib": 123, "thermal_status": 0, "battery_level": "50"}, (1, 1, 1)),
            ("completed_with_errors", 3, {"pss_kib": 123, "thermal_error": "timeout", "battery_level": "50"}, (1, 0, 1)),
            ("failed", 1, {"mem_error": "timeout", "thermal_error": "timeout", "battery_error": "timeout"}, (0, 0, 0)),
        )
        for status, exit_code, values, expected_valid in cases:
            with self.subTest(status=status), tempfile.TemporaryDirectory() as directory:
                row = {field: None for field in sampler.FIELDS}
                row.update(values)
                clock = itertools.count(0, 1_000_000)
                with patch.object(sampler, "collect_sample", return_value=row), \
                     patch.object(sampler.time, "monotonic_ns", side_effect=lambda: next(clock)), \
                     patch.object(sampler.time, "sleep"):
                    actual = sampler.run(self.args(directory))
                self.assertEqual(actual, exit_code)
                manifest = json.loads((Path(directory) / "sample" / "manifest.json").read_text(encoding="utf-8"))
                self.assertEqual(manifest["status"], status)
                self.assertEqual(manifest["samples"], 1)
                for name, valid in zip(sampler.METRICS, expected_valid):
                    self.assertEqual(manifest["metric_counts"][name], {
                        "attempted": 1, "valid": valid, "failed": 1 - valid,
                    })

    def test_multiple_sample_counts_accumulate_failures(self):
        counts = sampler.metric_counts()
        valid = {field: None for field in sampler.FIELDS}
        valid.update(pss_kib=10, thermal_status=0, battery_level="50")
        partial = dict(valid, thermal_status=None, thermal_error="timeout")
        sampler.update_metric_counts(counts, valid)
        sampler.update_metric_counts(counts, partial)
        self.assertEqual(counts["thermal"], {"attempted": 2, "valid": 1, "failed": 1})
        self.assertEqual(sampler.completed_status(counts), "completed_with_errors")

    @patch.object(sampler, "read_metadata", return_value={})
    @patch.object(sampler, "choose_device", return_value="device-id")
    def test_interrupt_after_flush_reconciles_csv_and_manifest(self, _device, _metadata):
        row = {field: None for field in sampler.FIELDS}
        row.update(pss_kib=123, thermal_status=0, battery_level="50")
        with tempfile.TemporaryDirectory() as directory:
            original_update = sampler.update_metric_counts
            calls = []
            def interrupted_then_update(counts, sample):
                calls.append(True)
                if len(calls) == 1:
                    raise KeyboardInterrupt
                return original_update(counts, sample)
            with patch.object(sampler, "collect_sample", return_value=row), \
                 patch.object(sampler, "update_metric_counts", side_effect=interrupted_then_update):
                self.assertEqual(sampler.run(self.args(directory)), 130)
            manifest = json.loads((Path(directory) / "sample" / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["status"], "interrupted")
            self.assertEqual(manifest["samples"], 1)
            self.assertEqual(manifest["metric_counts"]["pss"]["valid"], 1)

    def test_incomplete_csv_record_is_not_counted(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "samples.csv"
            with path.open("w", newline="", encoding="utf-8") as file:
                csv.DictWriter(file, fieldnames=sampler.FIELDS).writeheader()
                file.write("1,incomplete")
            samples, counts, invalid = sampler.summarize_samples(path)
            self.assertEqual(samples, 0)
            self.assertEqual(invalid, 1)
            self.assertEqual(sampler.completed_status(counts), "failed")

    @patch.object(sampler, "read_metadata", return_value={})
    @patch.object(sampler, "choose_device", return_value="sensitive-serial")
    def test_interrupt_finalizes_manifest_without_overwrite(self, _device, _metadata):
        with tempfile.TemporaryDirectory() as directory:
            args = self.args(directory)
            with patch.object(sampler, "collect_sample", side_effect=KeyboardInterrupt):
                self.assertEqual(sampler.run(args), 130)
            manifest = json.loads((Path(directory) / "sample" / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["status"], "interrupted")
            self.assertEqual(manifest["samples"], 0)
            self.assertIsNotNone(manifest["end_utc"])
            self.assertNotIn("sensitive-serial", json.dumps(manifest))
            with self.assertRaises(FileExistsError):
                sampler.run(args)

    @patch.object(sampler, "read_metadata", return_value={})
    @patch.object(sampler, "choose_device", return_value="serial")
    def test_manifest_finalized_when_sampling_errors(self, _device, _metadata):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(sampler, "collect_sample", side_effect=RuntimeError("test")):
                self.assertEqual(sampler.run(self.args(directory)), 1)
            manifest = json.loads((Path(directory) / "sample" / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["status"], "failed")
            self.assertEqual(manifest["error_type"], "RuntimeError")

    @patch.object(sampler, "choose_device", return_value="secret-serial")
    def test_disallow_serial_in_user_metadata(self, _device):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                sampler.run(self.args(directory, notes="secret-serial"))
            self.assertFalse((Path(directory) / "sample").exists())

    @patch.object(sampler, "read_metadata", return_value={})
    @patch.object(sampler, "choose_device", return_value="device-id")
    def test_unicode_run_directory_prints_on_ascii_console(self, _device, _metadata):
        output = io.TextIOWrapper(io.BytesIO(), encoding="ascii", errors="strict")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory) / "năm 4"
            with patch.object(sys, "stdout", output), patch.object(sampler, "collect_sample", side_effect=KeyboardInterrupt):
                self.assertEqual(sampler.run(self.args(root)), 130)
            self.assertTrue((root / "sample" / "manifest.json").exists())

    def test_unicode_error_prints_on_ascii_console(self):
        output = io.TextIOWrapper(io.BytesIO(), encoding="ascii", errors="strict")
        with patch.object(sys, "stderr", output), patch.object(sampler, "run", side_effect=FileExistsError("năm 4")):
            self.assertEqual(sampler.main(["--run-id", "x", "--config-id", "x"]), 2)
    def test_reject_bad_parameters_before_any_device_call(self):
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(ValueError):
                sampler.run(self.args(directory, run_id="../unsafe"))
            with self.assertRaises(ValueError):
                sampler.run(self.args(directory, interval_s=1e-15))


if __name__ == "__main__":
    unittest.main()
