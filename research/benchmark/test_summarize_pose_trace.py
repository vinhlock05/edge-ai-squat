"""Unit tests use invented timestamps only; they are not experimental results."""
from __future__ import annotations

import csv
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import summarize_pose_trace as trace

FIELDS = ["instance_id", "frame_id", "lifecycle_epoch", "stage", "app_elapsed_realtime_ns", "source_timestamp_ns", "source_timebase", "width_px", "height_px", "rotation_degrees", "reason"]
SUMMARY_FIELDS = ["offered", "written", "dropped_full", "failed_writes", "pending", "writer_failed"]


def event(frame: int, stage: str, app_ns: int, *, epoch: int = 1, reason: str = "NONE", instance: int = 1) -> dict:
    return dict(instance_id=instance, frame_id=frame, lifecycle_epoch=epoch, stage=stage,
                app_elapsed_realtime_ns=app_ns, source_timestamp_ns=9000000000000,
                source_timebase="CAMERAX_IMAGE_INFO_NS", width_px=640, height_px=480,
                rotation_degrees=90, reason=reason)


def make_run(root: Path, events: list[dict], summary: dict | None = None) -> None:
    with (root / "events.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows(events)
    if summary is not None:
        with (root / "summary.csv").open("w", newline="", encoding="utf-8") as file:
            writer = csv.DictWriter(file, fieldnames=SUMMARY_FIELDS)
            writer.writeheader()
            writer.writerow(summary)


def healthy(n: int) -> dict:
    return dict(offered=n, written=n, dropped_full=0, failed_writes=0, pending=0, writer_failed="false")


class TraceSummaryTest(unittest.TestCase):
    def test_pairs_use_only_app_clock_and_nearest_rank(self):
        events = []
        for frame, duration in enumerate([10, 20, 30, 40], start=1):
            events += [event(frame, "CAMERA_INGRESS", 1000000), event(frame, "POSE_START", 2000000),
                       event(frame, "POSE_END", 3000000), event(frame, "UI_APPLIED", 1000000 + duration * 1000000)]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, events, healthy(len(events)))
            result = trace.summarize(path)
            ui = result["metrics"]["camera_ingress_to_ui_state"]
            pose = result["metrics"]["pose_detect_wall_time"]
            self.assertEqual([], result["warnings"])
            self.assertEqual((4, 20, 40), (ui["complete_pairs"], ui["p50_ms"], ui["p95_ms"]))
            self.assertEqual((4, 1, 1), (pose["complete_pairs"], pose["p50_ms"], pose["p95_ms"]))

    def test_duplicate_conflict_invalid_order_error_and_missing_are_excluded(self):
        events = [event(1, "POSE_START", 1), event(1, "POSE_END", 2), event(1, "POSE_END", 2),
                  event(2, "POSE_START", 1), event(2, "POSE_END", 2, epoch=2),
                  event(3, "POSE_START", 3), event(3, "POSE_END", 2),
                  event(4, "POSE_START", 1), event(4, "POSE_END", 2, reason="ERROR"),
                  event(5, "POSE_START", 1), event(6, "POSE_END", 2),
                  event(7, "CAMERA_INGRESS", 1),
                  event(8, "POSE_START", 1), event(8, "POSE_END", 2)]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, events, healthy(len(events)))
            metric = trace.summarize(path)["metrics"]["pose_detect_wall_time"]
            self.assertEqual(1, metric["complete_pairs"])
            self.assertEqual({"conflicting_epoch": 1, "duplicate_stage": 1, "endpoint_error_or_drop": 1,
                              "missing_both": 1, "missing_end_including_right_censored": 1,
                              "missing_start": 1, "non_monotonic_app_clock": 1}, metric["excluded"])

    def test_instance_id_is_part_of_join_and_epoch_checked(self):
        events = [event(1, "CAMERA_INGRESS", 10, instance=1), event(1, "UI_APPLIED", 20, instance=2)]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, events)
            result = trace.summarize(path)
            self.assertIn("summary_missing_run_may_be_incomplete", result["warnings"])
            ui = result["metrics"]["camera_ingress_to_ui_state"]
            self.assertEqual(0, ui["complete_pairs"])
            self.assertIsNone(ui["p95_ms"])
            self.assertEqual({"missing_end_including_right_censored": 1, "missing_start": 1}, ui["excluded"])

    def test_writer_loss_and_inconsistent_counts_warn(self):
        events = [event(1, "POSE_START", 1), event(1, "POSE_END", 2)]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, events, dict(offered=9, written=3, dropped_full=1, failed_writes=1, pending=1, writer_failed="true"))
            warnings = trace.summarize(path)["warnings"]
            self.assertIn("writer_failed_or_pending_events", warnings)
            self.assertIn("trace_queue_dropped_events", warnings)
            self.assertIn("written_count_does_not_match_event_rows", warnings)
            self.assertIn("summary_counts_inconsistent", warnings)

    def test_truncated_invalid_rows_warn_and_invalid_header_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, [event(1, "CAMERA_INGRESS", 1)], healthy(1))
            with (path / "events.csv").open("a", encoding="utf-8") as file:
                file.write("1,2\n")
            result = trace.summarize(path)
            self.assertEqual(1, result["malformed_rows"])
            self.assertIn("malformed_event_rows", result["warnings"])
            (path / "events.csv").write_text("wrong,header\n1,2\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                trace.summarize(path)

    def test_malformed_record_poisons_same_frame(self):
        events = [event(1, "POSE_START", 1), event(1, "POSE_END", 2), event(1, "UNKNOWN_STAGE", 3)]
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, events, healthy(len(events)))
            result = trace.summarize(path)
            self.assertEqual(1, result["malformed_rows"])
            metric = result["metrics"]["pose_detect_wall_time"]
            self.assertEqual(0, metric["complete_pairs"])
            self.assertEqual({"invalid_event_row": 1}, metric["excluded"])

    def test_unicode_missing_path_on_ascii_console(self):
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "năm 4"
            process = subprocess.run([sys.executable, str(Path(trace.__file__)), str(missing)],
                                     env=dict(os.environ, PYTHONIOENCODING="ascii"),
                                     text=True, capture_output=True, check=False)
            self.assertEqual(2, process.returncode)
            self.assertIn("Trace could not be summarized", process.stderr)
    def test_cli_prints_json_without_writing_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            make_run(path, [event(1, "CAMERA_INGRESS", 1)], healthy(1))
            before = sorted(item.name for item in path.iterdir())
            process = subprocess.run([sys.executable, str(Path(trace.__file__)), str(path)], text=True,
                                     capture_output=True, check=True)
            self.assertEqual("pose-trace-summary-v1", json.loads(process.stdout)["schema"])
            self.assertEqual(before, sorted(item.name for item in path.iterdir()))


if __name__ == "__main__":
    unittest.main()