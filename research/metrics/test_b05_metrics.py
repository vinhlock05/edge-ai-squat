"""Tests for b05_metrics with a synthetic replay directory (no participant data).

Run from the repo root:  python -m unittest discover -s research/metrics
"""
from __future__ import annotations

import csv
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import b05_metrics  # noqa: E402

HEADER = "frame_id,source_ms,pose_status,session_state,phase,message,completed,interrupted"
ROWS = {
    "B0": ["0,0,SUCCESS,PREPARING,UNKNOWN,CALIBRATING,0,0",
           "1,33,SUCCESS,ACTIVE,STANDING,ACTIVE,0,0",
           "2,66,NO_POSE,ACTIVE,STANDING,SHORT_GAP,0,0",
           "3,99,SUCCESS,ACTIVE,STANDING,ACTIVE,2,0"],
    "P1_full": ["0,0,SUCCESS,PREPARING,UNKNOWN,CALIBRATING,0,0",
                "1,33,SUCCESS,PREPARING,UNKNOWN,CALIBRATING,0,0",
                "2,66,NO_POSE,RECOVERING,UNKNOWN,RECOVERING,0,1",
                "3,99,SUCCESS,ACTIVE,STANDING,ACTIVE,1,1"],
}


def read(path: Path) -> list[dict[str, str]]:
    with path.open(newline="", encoding="utf-8") as handle:
        return list(csv.DictReader(handle))


class B05MetricsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.run_dir = self.root / "b05_unit"
        self.run_dir.mkdir()
        summary = ["run_id,clip_id,method_key,method_id,frames,completed,interrupted,open_at_end_of_input,frames_sha256,model_sha256"]
        for key, lines in ROWS.items():
            d = self.run_dir / "clip_a" / key
            d.mkdir(parents=True)
            (d / "frames.csv").write_text("\n".join([HEADER, *lines]) + "\n", encoding="utf-8")
            last = lines[-1].split(",")
            summary.append(f"unit,clip_a,{key},{key}:cfg,4,{last[6]},{last[7]},0,h,m")
        (self.run_dir / "summary.csv").write_text("\n".join(summary) + "\n", encoding="utf-8")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def run_metrics(self, *extra: str) -> None:
        with redirect_stdout(io.StringIO()):
            self.assertEqual(0, b05_metrics.main([str(self.run_dir), *extra]))

    def labels(self, text: str) -> str:
        path = self.root / "labels.csv"
        path.write_text(text, encoding="utf-8")
        return str(path)

    def test_without_labels_accuracy_is_not_run(self) -> None:
        self.run_metrics()
        clip = {r["method_key"]: r for r in read(self.run_dir / "metrics_by_clip.csv")}
        self.assertEqual("NOT_RUN", clip["B0"]["count_abs_error"])
        self.assertEqual("-1", clip["P1_full"]["completed_minus_b0"])
        self.assertEqual("0.25", clip["B0"]["unknown_frame_ratio"])
        self.assertEqual("1", clip["P1_full"]["recovering_frames"])
        method = {r["method_key"]: r for r in read(self.run_dir / "metrics_by_method.csv")}
        self.assertEqual("NOT_RUN", method["B0"]["count_mae"])
        status = json.loads((self.run_dir / "metrics_status.json").read_text(encoding="utf-8"))
        self.assertEqual("NOT_RUN", status["count_mae"])
        self.assertIn("c1_c2_coverage", status["not_run"])

    def test_only_validated_labels_are_used(self) -> None:
        self.run_metrics("--labels", self.labels(
            "clip_id,reference_completed_reps,label_status\nclip_a,2,VALIDATED\nclip_b,5,DRAFT\n"))
        method = {r["method_key"]: r for r in read(self.run_dir / "metrics_by_method.csv")}
        self.assertEqual("0", method["B0"]["count_mae"])
        self.assertEqual("1", method["P1_full"]["count_mae"])
        self.assertEqual("1", method["P1_full"]["undercount_total"])
        clip = {r["method_key"]: r for r in read(self.run_dir / "metrics_by_clip.csv")}
        self.assertEqual("1", clip["P1_full"]["count_abs_error"])

    def test_draft_labels_do_not_produce_accuracy(self) -> None:
        self.run_metrics("--labels", self.labels("clip_id,reference_completed_reps,label_status\nclip_a,2,DRAFT\n"))
        method = {r["method_key"]: r for r in read(self.run_dir / "metrics_by_method.csv")}
        self.assertEqual("NOT_RUN", method["B0"]["count_mae"])

    def test_rejects_wrong_label_schema(self) -> None:
        with self.assertRaises(ValueError):
            self.run_metrics("--labels", self.labels("clip,reps\nclip_a,2\n"))

    def test_rejects_run_that_did_not_feed_all_frames(self) -> None:
        path = self.run_dir / "summary.csv"
        lines = path.read_text(encoding="utf-8").splitlines()
        lines[0] = lines[0].replace("open_at_end_of_input,", "open_at_end_of_input,frames_not_fed,")
        lines[1:] = [line.replace(",0,h,m", ",0,0,h,m") for line in lines[1:]]
        lines[1] = lines[1].replace(",0,0,h,m", ",0,3,h,m")
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "did not feed 3"):
            self.run_metrics()

    def test_accepts_new_summary_column_when_all_frames_fed(self) -> None:
        path = self.run_dir / "summary.csv"
        lines = path.read_text(encoding="utf-8").splitlines()
        lines[0] = lines[0].replace("open_at_end_of_input,", "open_at_end_of_input,frames_not_fed,")
        lines[1:] = [line.replace(",0,h,m", ",0,0,h,m") for line in lines[1:]]
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        self.run_metrics()

    def test_rejects_frame_count_mismatch(self) -> None:
        path = self.run_dir / "summary.csv"
        path.write_text(path.read_text(encoding="utf-8").replace(",4,", ",5,", 1), encoding="utf-8")
        with self.assertRaises(ValueError):
            self.run_metrics()


if __name__ == "__main__":
    unittest.main()
