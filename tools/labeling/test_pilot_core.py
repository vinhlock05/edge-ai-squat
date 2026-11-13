"""Synthetic fixtures test validation only; none are project labels or results."""
import csv
import hashlib
import json
import tempfile
import unittest
from fractions import Fraction
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import pilot_core as core


def fake_frame(pts, base=Fraction(1, 15), width=100, height=200, rotation=0, side_data=(), corrupt=False):
    return SimpleNamespace(pts=pts, time_base=base, width=width, height=height,
                           rotation=rotation, side_data=side_data, is_corrupt=corrupt)


class FrameIndexTest(unittest.TestCase):
    def test_source_pts_and_timebase_are_preserved_not_estimated_from_fps(self):
        items = core._index_frames([fake_frame(12, Fraction(1, 60)), fake_frame(16, Fraction(1, 60)),
                                   fake_frame(22, Fraction(1, 60))])
        self.assertEqual([(x.index, x.pts, x.relative_ms) for x in items], [(0, 12, 0), (1, 16, 66), (2, 22, 166)])
        self.assertEqual((items[0].time_base_num, items[0].time_base_den), (1, 60))

    def test_duplicate_missing_backward_changed_or_ambiguous_times_are_rejected(self):
        for frames in ([fake_frame(None)], [fake_frame(0), fake_frame(0)], [fake_frame(1), fake_frame(0)],
                       [fake_frame(0), fake_frame(1, Fraction(1, 30))],
                       [fake_frame(0, Fraction(1, 2000)), fake_frame(1, Fraction(1, 2000))]):
            with self.subTest(frames=frames), self.assertRaises(core.PilotError):
                core._index_frames(frames)

    def test_unsupported_orientation_corrupt_and_geometry_change_fail(self):
        matrix = SimpleNamespace(name="DISPLAYMATRIX")
        for frames in ([], [fake_frame(0, rotation=90)], [fake_frame(0, side_data=[matrix])],
                       [fake_frame(0, corrupt=True)], [fake_frame(0), fake_frame(1, width=101)]):
            with self.subTest(frames=frames), self.assertRaises(core.PilotError):
                core._index_frames(frames)

    def test_seek_uses_stream_timebase_and_exact_decoded_pts(self):
        class MockImage:
            def convert(self, mode):
                return mode
        class MockContainer:
            def __init__(self):
                self.stream = SimpleNamespace(time_base=Fraction(1, 100))
                self.streams = SimpleNamespace(video=[self.stream])
                self.offset = None
            def __enter__(self): return self
            def __exit__(self, *args): return False
            def seek(self, offset, **kwargs): self.offset = offset
            def decode(self, stream):
                f = fake_frame(3, Fraction(1, 10))
                f.to_image = lambda: MockImage()
                return iter([f])
        with tempfile.TemporaryDirectory() as tmp:
            video_path = Path(tmp) / "video.bin"
            video_path.write_bytes(b"synthetic fixture")
            video = core.PilotVideo(video_path, "pilot_fixture", "unused", "test_subject",
                                    (core.FrameInfo(0, 3, 1, 10, 0),), 100, 200)
            container = MockContainer()
            with patch("av.open", return_value=container):
                self.assertEqual(video.get_frame(0), "RGB")
            self.assertEqual(container.offset, 30)


class AnnotationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.video_path = self.root / "synthetic_video.bin"
        self.video_path.write_bytes(b"this is a synthetic fixture, not video")
        digest = hashlib.sha256(self.video_path.read_bytes()).hexdigest()
        frames = tuple(core.FrameInfo(i, i * 1024, 1, 15360, (i * 1024 * 1000) // 15360) for i in range(6))
        self.video = core.PilotVideo(self.video_path, "synthetic_clip", digest, "synthetic_subject", frames, 100, 200)

    def test_only_human_entered_rows_export_with_pts_and_unknown_targets(self):
        run = core.AnnotationRun.create(self.video, "annotator_01", "draft_v1", self.root / "runs")
        rows = [core.AnnotationRow("PHASE", 0, 1, "STANDING"),
                core.AnnotationRow("PHASE", 2, 4, "DESCENDING", cycle_id="rep_01"),
                core.AnnotationRow("REPETITION", 2, 5, "INTERRUPTED", "left frame", "rep_01")]
        out = run.save(rows)
        with (out / "annotations.csv").open(encoding="utf-8", newline="") as f:
            saved = list(csv.DictReader(f))
        manifest = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(len(saved), 3)
        self.assertEqual((saved[1]["startFrame"], saved[1]["startPts"], saved[1]["startSourceMs"]), ("2", "2048", "133"))
        self.assertEqual((saved[2]["scope"], saved[2]["label"]), ("CYCLE", "INTERRUPTED"))
        self.assertEqual((saved[1]["cycleId"], saved[2]["cycleId"]), ("rep_01", "rep_01"))
        self.assertEqual(manifest["unlinked_phase_rows"], 1)
        self.assertEqual(manifest["criteria_labels"], "NOT_ANNOTATED")
        self.assertEqual(manifest["targets"], {"C1": "NOT_LOCKED", "C2": "NOT_LOCKED"})
        self.assertFalse(manifest["model_predictions_shown_in_tool"])
        self.assertEqual(manifest["annotator_exposure_to_predictions"], "NOT_VERIFIED")
        self.assertEqual((manifest["first_pts"], manifest["time_base_num"], manifest["time_base_den"]), (0, 1, 15360))
        self.assertEqual(manifest["last_pts"], 5120)
        self.assertEqual(manifest["annotations_csv_sha256"], hashlib.sha256((out / "annotations.csv").read_bytes()).hexdigest())
        with self.assertRaises(core.PilotError):
            run.save(rows)
        other = core.AnnotationRun.create(self.video, "annotator_01", "draft_v1", self.root / "runs")
        self.assertNotEqual(run.path, other.path)

    def test_no_synthetic_automatic_criterion_or_out_of_range_rows(self):
        for rows in ([], [core.AnnotationRow("CRITERION", 0, 1, "MATCH")],
                     [core.AnnotationRow("PHASE", 0, 6, "STANDING")],
                     [core.AnnotationRow("PHASE", 2, 1, "STANDING")],
                     [core.AnnotationRow("NOTE", 0, 0, "UNKNOWN", "")]):
            run = core.AnnotationRun.create(self.video, "ann_1", "draft", self.root / "runs")
            with self.subTest(rows=rows), self.assertRaises(core.PilotError):
                run.save(rows)
            self.assertFalse((run.path / "annotations.csv").exists())

    def test_completed_repetition_cannot_cross_unknown_or_observation_flags(self):
        for extra in (core.AnnotationRow("PHASE", 2, 3, "UNKNOWN"),
                      core.AnnotationRow("FLAG", 3, 3, "OUT_OF_FRAME"),
                      core.AnnotationRow("FLAG", 3, 3, "OCCLUDED")):
            run = core.AnnotationRun.create(self.video, "ann_1", "draft", self.root / "runs")
            with self.subTest(extra=extra), self.assertRaises(core.PilotError):
                run.save([core.AnnotationRow("REPETITION", 1, 4, "COMPLETED", cycle_id="rep_01"), extra])

    def test_changed_input_or_overlapping_phases_fail_before_csv(self):
        run = core.AnnotationRun.create(self.video, "ann_1", "draft", self.root / "runs")
        with self.assertRaises(core.PilotError):
            run.save([core.AnnotationRow("PHASE", 0, 2, "STANDING"), core.AnnotationRow("PHASE", 2, 3, "DESCENDING")])
        self.video_path.write_bytes(b"changed")
        with self.assertRaises(core.PilotError):
            run.save([core.AnnotationRow("PHASE", 0, 1, "STANDING")])
        self.assertFalse((run.path / "annotations.csv").exists())

    def test_unknown_and_interrupted_reasons_must_be_entered_by_annotator(self):
        for row in (core.AnnotationRow("PHASE", 0, 1, "UNKNOWN"),
                    core.AnnotationRow("REPETITION", 0, 1, "INTERRUPTED", cycle_id="rep_01"),
                    core.AnnotationRow("FLAG", 0, 1, "OTHER")):
            with self.subTest(row=row), self.assertRaises(core.PilotError):
                core._validate_rows([row], self.video.frame_count)
        core._validate_rows([core.AnnotationRow("PHASE", 0, 1, "UNKNOWN", "khop bi che")], self.video.frame_count)

    def test_phase_cycle_link_must_be_explicit_valid_and_inside_cycle(self):
        rep = core.AnnotationRow("REPETITION", 1, 4, "COMPLETED", cycle_id="R1")
        with self.assertRaises(core.PilotError):
            core.validate_annotations([rep, core.AnnotationRow("PHASE", 2, 3, "DESCENDING", cycle_id="missing")], 6)
        with self.assertRaises(core.PilotError):
            core.validate_annotations([rep, core.AnnotationRow("PHASE", 0, 3, "DESCENDING", cycle_id="R1")], 6)
        with self.assertRaises(core.PilotError):
            core.validate_annotations([rep, core.AnnotationRow("REPETITION", 5, 5, "COMPLETED", cycle_id="R1")], 6)
        with self.assertRaises(core.PilotError):
            core.validate_annotations([core.AnnotationRow("REPETITION", 1, 4, "COMPLETED")], 6)
        core.validate_annotations([rep, core.AnnotationRow("PHASE", 2, 3, "DESCENDING", cycle_id="R1")], 6)

    def test_verify_export_rejects_incomplete_or_modified_file(self):
        run = core.AnnotationRun.create(self.video, "ann_1", "draft", self.root / "runs")
        with self.assertRaises(core.PilotError):
            core.verify_saved_run(run.path)
        run.save([core.AnnotationRow("PHASE", 0, 1, "STANDING")])
        self.assertEqual(core.verify_saved_run(run.path)["labels_and_independence"], "NOT_VERIFIED")
        with (run.path / "annotations.csv").open("a", encoding="utf-8") as f:
            f.write("tampered\n")
        with self.assertRaises(core.PilotError):
            core.verify_saved_run(run.path)


class PilotSelectionTest(unittest.TestCase):
    def test_only_manifest_pilot_and_matching_file_hash_are_allowed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            data = root / "dataset"
            data.mkdir()
            video = data / "pilot_clip.mp4"
            video.write_bytes(b"synthetic fixture")
            digest = hashlib.sha256(video.read_bytes()).hexdigest()
            manifest = root / "manifest.csv"
            fields = ["relativePath", "subjectId", "usage", "exercise", "sourceView", "bytes", "sha256"]
            row = {"relativePath": "pilot_clip.mp4", "subjectId": "s1", "usage": "pilot", "exercise": "squat",
                   "sourceView": "side", "bytes": str(video.stat().st_size), "sha256": digest}
            with manifest.open("w", encoding="utf-8", newline="") as f:
                w = csv.DictWriter(f, fieldnames=fields)
                w.writeheader()
                w.writerow(row)
                for subject, suffix in (("s1", "b"), ("s2", "a"), ("s2", "b"), ("s3", "a"), ("s3", "b")):
                    extra = dict(row, relativePath=f"{subject}_{suffix}.mp4", subjectId=subject)
                    w.writerow(extra)
            split = root / "split.json"
            split.write_text(json.dumps({"status": "PROPOSED_NOT_LOCKED", "pilot": ["s1", "s2", "s3"],
                                         "development": ["s4"], "test": ["s5"]}), encoding="utf-8")
            self.assertEqual(core._select_clip("pilot_clip", data, manifest, split), (video.resolve(), digest, "s1"))
            video.write_bytes(b"changed fixture")
            with self.assertRaises(core.PilotError):
                core._select_clip("pilot_clip", data, manifest, split)
            split.write_text(json.dumps({"status": "PROPOSED_NOT_LOCKED", "pilot": ["s1", "s2", "s3"],
                                         "development": ["s1"], "test": ["s5"]}), encoding="utf-8")
            with self.assertRaises(core.PilotError):
                core._select_clip("pilot_clip", data, manifest, split)

    def test_incomplete_manifest_is_not_treated_as_six_pilot_clips(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            manifest = root / "manifest.csv"
            manifest.write_text("relativePath,subjectId,usage,exercise,sourceView,bytes,sha256\n"
                                "clip.mp4,s1,pilot,squat,side,1,abc\n", encoding="utf-8")
            split = root / "split.json"
            split.write_text(json.dumps({"status": "PROPOSED_NOT_LOCKED", "pilot": ["s1", "s2", "s3"],
                                         "development": ["s4"], "test": ["s5"]}), encoding="utf-8")
            with self.assertRaises(core.PilotError):
                core._select_clip("clip", root, manifest, split)


if __name__ == "__main__":
    unittest.main()
