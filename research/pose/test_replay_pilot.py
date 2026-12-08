"""Synthetic unit fixtures only; these are not pilot labels or model results."""
import csv
import hashlib
import io
import json
import tempfile
import unittest
import unittest.mock
from fractions import Fraction
from pathlib import Path
from types import SimpleNamespace

import replay_pilot as replay


class ClockTest(unittest.TestCase):
    def test_exact_pts_and_nonzero_negative_origin(self):
        clock = replay.VideoClock()
        self.assertEqual(0, clock.next(-10, Fraction(1, 1000)))
        self.assertEqual(33, clock.next(23, Fraction(1, 1000)))
        self.assertEqual(67, clock.next(57, Fraction(1, 1000)))

    def test_missing_duplicate_backward_changed_timebase_and_ms_collision_fail(self):
        for pts, base, reason in [(None, Fraction(1, 30), "missing"), (0, None, "missing"),
                                  (0, Fraction(0), "invalid")]:
            with self.subTest(pts=pts, base=base), self.assertRaisesRegex(replay.ReplayError, reason):
                replay.VideoClock().next(pts, base)
        for next_pts in (0, -1):
            clock = replay.VideoClock()
            clock.next(0, Fraction(1, 30))
            with self.assertRaisesRegex(replay.ReplayError, "pts_not_increasing"):
                clock.next(next_pts, Fraction(1, 30))
        clock = replay.VideoClock()
        clock.next(1, Fraction(1, 30))
        with self.assertRaisesRegex(replay.ReplayError, "time_base_changed"):
            clock.next(2, Fraction(1, 60))
        clock = replay.VideoClock()
        clock.next(0, Fraction(1, 10_000))
        with self.assertRaisesRegex(replay.ReplayError, "millisecond"):
            clock.next(1, Fraction(1, 10_000))

    def test_orientation_metadata_must_be_simple_and_explicit(self):
        replay.validate_rotation_metadata(0, [SimpleNamespace(name="SEI_UNREGISTERED")])
        for rotation, side_data in ((None, []), (90, []), (0, [SimpleNamespace(name="DISPLAYMATRIX")])):
            with self.subTest(rotation=rotation, side_data=side_data), self.assertRaises(replay.ReplayError):
                replay.validate_rotation_metadata(rotation, side_data)


class PoseSerializationTest(unittest.TestCase):
    def test_no_pose_and_optional_scores(self):
        self.assertEqual(("NO_POSE", []), replay.serialize_landmarks([]))
        point = SimpleNamespace(x=0.25, y=0.5, z=-0.1, visibility=None, presence=0.7)
        status, landmarks = replay.serialize_landmarks([[point] * 33])
        self.assertEqual("SUCCESS", status)
        self.assertEqual(list(range(33)), [item["index"] for item in landmarks])
        self.assertIsNone(landmarks[0]["visibility"])
        self.assertEqual(0.7, landmarks[0]["presence"])

    def test_invalid_coordinates_scores_and_count_rejected(self):
        with self.assertRaisesRegex(replay.ReplayError, "count"):
            replay.serialize_landmarks([[SimpleNamespace(x=1, y=1, z=1)]])
        for point in (SimpleNamespace(x=float("nan"), y=0, z=0),
                      SimpleNamespace(x=0, y=0, z=0, visibility=1.1),
                      SimpleNamespace(y=0, z=0)):
            with self.subTest(point=point), self.assertRaises(replay.ReplayError):
                replay.serialize_landmarks([[point] * 33])


class FrameReplayTest(unittest.TestCase):
    def setUp(self):
        self.output = io.StringIO()
        self.progress = {"frames_written": 0, "pose_detected": 0, "no_pose": 0, "errors": 0}

    def frame(self, pts, corrupt=False):
        return replay.DecodedFrame(pts, Fraction(1, 1000), 810, 1440, object(), corrupt)

    def test_real_pts_preserved_without_creating_labels(self):
        timestamps = []
        def detect(_image, timestamp):
            timestamps.append(timestamp)
            return []
        replay.process_frames([self.frame(100), self.frame(140)], detect, self.output, self.progress)
        rows = [json.loads(line) for line in self.output.getvalue().splitlines()]
        self.assertEqual([100, 140], [row["source_pts"] for row in rows])
        self.assertEqual([0, 40], timestamps)
        self.assertEqual(["NO_POSE", "NO_POSE"], [row["status"] for row in rows])
        self.assertNotIn("label", rows[0])
        self.assertEqual(2, self.progress["no_pose"])

    def test_error_frame_is_explicit_and_run_stops(self):
        def failed(_image, _timestamp):
            raise RuntimeError("synthetic")
        with self.assertRaisesRegex(replay.ReplayError, "pose_inference_failed"):
            replay.process_frames([self.frame(1), self.frame(2)], failed, self.output, self.progress)
        rows = [json.loads(line) for line in self.output.getvalue().splitlines()]
        self.assertEqual(1, len(rows))
        self.assertEqual("ERROR", rows[0]["status"])
        self.assertEqual(1, self.progress["errors"])

    def test_corrupt_or_empty_video_not_complete(self):
        with self.assertRaisesRegex(replay.ReplayError, "corrupt"):
            replay.process_frames([self.frame(1, True)], lambda *_: [], self.output, self.progress)
        with self.assertRaisesRegex(replay.ReplayError, "no_decoded"):
            replay.process_frames([], lambda *_: [], self.output, self.progress)

    def test_invalid_pose_schema_is_recorded_as_error_and_aborts(self):
        with self.assertRaisesRegex(replay.ReplayError, "unexpected_pose_or_landmark_count"):
            replay.process_frames([self.frame(1)], lambda *_: [[object()]], self.output, self.progress)
        row = json.loads(self.output.getvalue())
        self.assertEqual("ERROR", row["status"])
        self.assertEqual("unexpected_pose_or_landmark_count", row["error_reason"])
        self.assertEqual(1, self.progress["errors"])


class ManifestTest(unittest.TestCase):
    def make_fixture(self, directory):
        root = Path(directory)
        dataset = root / "dataset"
        clip = dataset / "subject_001" / "squat" / "side.mp4"
        clip.parent.mkdir(parents=True)
        clip.write_bytes(b"synthetic video bytes, not a real video")
        manifest = root / "pilot.csv"
        row = {"subjectId": "subject_001", "exercise": "squat", "sourceQuality": "good",
               "sourceView": "side", "relativePath": "subject_001/squat/side.mp4",
               "bytes": str(clip.stat().st_size), "sha256": hashlib.sha256(clip.read_bytes()).hexdigest(),
               "usage": "pilot"}
        with manifest.open("w", encoding="utf-8", newline="") as target:
            writer = csv.DictWriter(target, fieldnames=list(row))
            writer.writeheader()
            writer.writerow(row)
        split = root / "split.json"
        split.write_text(json.dumps({"status": "PROPOSED_NOT_LOCKED", "pilot": ["subject_001"],
                                     "development": ["subject_002"], "test": ["subject_003"]}), encoding="utf-8")
        return dataset, clip, manifest, split

    def test_selects_only_hash_verified_pilot(self):
        with tempfile.TemporaryDirectory() as temporary:
            dataset, clip, manifest, split = self.make_fixture(temporary)
            selected, row, _ = replay.pick_pilot("side", dataset, manifest, split)
            self.assertEqual(clip.resolve(), selected)
            self.assertEqual("subject_001", row["subjectId"])
            clip.write_bytes(b"modified")
            with self.assertRaisesRegex(replay.ReplayError, "hash_or_size"):
                replay.pick_pilot("side", dataset, manifest, split)

    def test_test_split_selects_only_test_rows(self):
        with tempfile.TemporaryDirectory() as temporary:
            dataset, clip, manifest, split = self.make_fixture(temporary)
            with self.assertRaisesRegex(replay.ReplayError, "not_eligible"):
                replay.pick_pilot("side", dataset, manifest, split, "test")
            rows = manifest.read_text(encoding="utf-8").replace("subject_001,", "subject_003,").replace(",pilot", ",test")
            manifest.write_text(rows, encoding="utf-8")
            selected, row, _ = replay.pick_pilot("side", dataset, manifest, split, "test")
            self.assertEqual(clip.resolve(), selected)
            with self.assertRaisesRegex(replay.ReplayError, "not_eligible"):
                replay.pick_pilot("side", dataset, manifest, split, "pilot")
            with self.assertRaisesRegex(replay.ReplayError, "unknown_split"):
                replay.pick_pilot("side", dataset, manifest, split, "development")

    def test_own_split_takes_only_own_subjects_outside_the_dataset_split(self):
        with tempfile.TemporaryDirectory() as temporary:
            dataset, clip, manifest, split = self.make_fixture(temporary)
            rows = manifest.read_text(encoding="utf-8")
            # A dataset subject is never an own clip, even if its row says "own".
            manifest.write_text(rows.replace(",pilot", ",own"), encoding="utf-8")
            with self.assertRaisesRegex(replay.ReplayError, "not_eligible"):
                replay.pick_pilot("side", dataset, manifest, split, "own")
            manifest.write_text(rows.replace("subject_001,", "own_loc,").replace(",pilot", ",own"), encoding="utf-8")
            selected, row, _ = replay.pick_pilot("side", dataset, manifest, split, "own")
            self.assertEqual(clip.resolve(), selected)
            self.assertEqual("own_loc", row["subjectId"])
            with self.assertRaisesRegex(replay.ReplayError, "not_eligible"):
                replay.pick_pilot("side", dataset, manifest, split, "test")
            clip.write_bytes(b"modified")
            with self.assertRaisesRegex(replay.ReplayError, "hash_or_size"):
                replay.pick_pilot("side", dataset, manifest, split, "own")

    def test_rejects_split_overlap_and_nonpilot_id(self):
        with tempfile.TemporaryDirectory() as temporary:
            dataset, _, manifest, split = self.make_fixture(temporary)
            with self.assertRaisesRegex(replay.ReplayError, "not_unique"):
                replay.pick_pilot("other", dataset, manifest, split)
            split.write_text(json.dumps({"status": "PROPOSED_NOT_LOCKED", "pilot": ["subject_001"],
                                         "development": ["subject_001"], "test": []}), encoding="utf-8")
            with self.assertRaisesRegex(replay.ReplayError, "overlap"):
                replay.pick_pilot("side", dataset, manifest, split)


class ModelVariantTest(unittest.TestCase):
    def test_only_pinned_bundles_are_accepted(self):
        for variant, (name, digest) in replay.VARIANTS.items():
            with unittest.mock.patch.object(replay.hashlib, "sha256") as sha:
                sha.return_value.hexdigest.return_value = digest
                self.assertEqual((name, digest), replay.verify_model(variant, b"bytes"))
        with self.assertRaisesRegex(replay.ReplayError, "lite_model_hash_mismatch"):
            replay.verify_model("lite", b"not the bundle")
        with self.assertRaisesRegex(replay.ReplayError, "unknown_model_variant"):
            replay.verify_model("heavy", b"x")

    def test_timing_summary_uses_nearest_rank(self):
        summary = replay.timing_summary([float(v) for v in range(1, 101)])
        self.assertEqual((100, 50.0, 95.0, 100.0), (summary["n"], summary["p50"], summary["p95"], summary["max"]))
        self.assertEqual({"n": 0}, replay.timing_summary([]))


if __name__ == "__main__":
    unittest.main()
