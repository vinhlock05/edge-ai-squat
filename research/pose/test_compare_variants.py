import json
import math
import tempfile
import unittest
from pathlib import Path

import compare_variants as cv


def frame(i, knee=(0.5, 0.6), visibility=0.9, status="SUCCESS", w=1000, h=1000):
    if status != "SUCCESS":
        return cv.Frame(i, w, h, status, {})
    xy = {11: (0.5, 0.2), 23: (0.5, 0.4), 25: knee, 27: (0.5, 0.8)}
    return cv.Frame(i, w, h, status, {k: (x * w, y * h, visibility) for k, (x, y) in xy.items()})


def row(f):
    return {"frame_id": f.frame_id, "width_px": f.width, "height_px": f.height, "status": f.status,
            "landmarks": [{"index": k, "x": x / f.width, "y": y / f.height, "visibility": v}
                          for k, (x, y, v) in f.points.items()]}


class MetricsTest(unittest.TestCase):
    def test_usable_needs_all_side_joints_visible(self):
        self.assertTrue(cv.usable(frame(0)))
        self.assertFalse(cv.usable(frame(0, visibility=0.4)))
        self.assertFalse(cv.usable(frame(0, status="NO_POSE")))

    def test_straight_leg_angle_and_length(self):
        f = frame(0)
        self.assertAlmostEqual(180.0, cv.knee_angle(f), places=6)
        self.assertAlmostEqual(400.0, cv.leg_length(f), places=6)

    def test_still_pose_has_zero_jitter_and_full_coverage(self):
        m = cv.variant_metrics([frame(i) for i in range(5)])
        self.assertEqual(1.0, m["usable_rate"])
        self.assertEqual(0.0, m["joint_accel_leg_p50"])
        self.assertEqual(0.0, m["knee_angle_accel_deg_p95"])
        self.assertEqual(3, m["jitter_triplets"])

    def test_single_spike_shows_up_and_gaps_break_triplets(self):
        frames = [frame(0), frame(1, knee=(0.54, 0.6)), frame(2), frame(3, status="NO_POSE"), frame(4)]
        m = cv.variant_metrics(frames)
        self.assertEqual(1, m["jitter_triplets"])  # only 0-1-2 is fully usable
        self.assertGreater(m["knee_angle_accel_deg_p50"], 0)
        self.assertEqual(0.8, m["usable_rate"])

    def test_agreement_counts_only_frames_both_usable(self):
        full = [frame(0), frame(1), frame(2, status="NO_POSE")]
        lite = [frame(0), frame(1, knee=(0.53, 0.6)), frame(2)]
        a = cv.agreement(full, lite)
        self.assertEqual(2, a["frames_both_usable"])
        # Frame 1 knee is 30 px off on a 400 px leg (0.075): inside 10 %, outside 5 %.
        self.assertEqual(7 / 8, a["pck_vs_full_05"])
        self.assertEqual(1.0, a["pck_vs_full_10"])
        self.assertGreater(a["knee_angle_mae_deg"], 0)

    def test_agreement_rejects_mismatched_inputs(self):
        with self.assertRaises(ValueError):
            cv.agreement([frame(0)], [frame(0), frame(1)])


class RunTest(unittest.TestCase):
    def write(self, root, name, clip, variant, frames, status="COMPLETE"):
        d = root / name
        d.mkdir()
        (d / "frames.jsonl").write_text("".join(json.dumps(row(f)) + "\n" for f in frames), encoding="utf-8")
        (d / "manifest.json").write_text(json.dumps({"status": status, "clip_id": clip, "model_variant": variant,
            "model_sha256": "0" * 64, "pc_inference_ms": {"p50": 10.0, "p95": 12.0, "mean": 10.5}}), encoding="utf-8")

    def test_run_writes_summary_for_each_clip_and_variant(self):
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            self.write(root, "b01_pilot_full_a_tag1", "clip_a", "Full", [frame(i) for i in range(4)])
            self.write(root, "b01_pilot_lite_a_tag1", "clip_a", "Lite", [frame(i) for i in range(4)])
            out = cv.run("unit", "tag1", root)
            lines = (out / "summary.csv").read_text(encoding="utf-8").splitlines()
            self.assertEqual(3, len(lines))
            self.assertIn("pck_vs_full_05", lines[0])
            self.assertTrue(lines[2].startswith("clip_a,Lite,"))
            meta = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
            self.assertFalse(meta["ground_truth_used"])

    def test_run_refuses_missing_variant(self):
        with tempfile.TemporaryDirectory() as t:
            root = Path(t)
            self.write(root, "b01_pilot_full_a_tag1", "clip_a", "Full", [frame(0)])
            with self.assertRaises(ValueError):
                cv.run("unit", "tag1", root)


if __name__ == "__main__":
    unittest.main()
