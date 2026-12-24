"""Synthetic fixtures only; no real video, labels or results."""
import csv
import hashlib
import tempfile
import unittest
from fractions import Fraction
from pathlib import Path

import prepare_own_clip as prep

HEADER = "subjectId,exercise,sourceQuality,sourceView,relativePath,bytes,sha256,usage,visualReview,annotationStatus\n"


class SelectionRowTest(unittest.TestCase):
    def test_row_is_hash_verified_own_side_squat(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            clip = root / "own_loc" / "squat" / "side" / "own_loc_right_01.mp4"
            clip.parent.mkdir(parents=True)
            clip.write_bytes(b"synthetic bytes")
            row = prep.selection_row("own_loc", root, clip)
            self.assertEqual("own_loc/squat/side/own_loc_right_01.mp4", row["relativePath"])
            self.assertEqual(hashlib.sha256(b"synthetic bytes").hexdigest(), row["sha256"])
            self.assertEqual(("own", "squat", "side", str(len(b"synthetic bytes"))),
                             (row["usage"], row["exercise"], row["sourceView"], row["bytes"]))

    def test_subject_must_be_own(self):
        with self.assertRaisesRegex(prep.PrepareError, "own_subject"):
            prep.check_name("subject_001", "own_loc_right_01")
        with self.assertRaisesRegex(prep.PrepareError, "clip_name"):
            prep.check_name("own_loc", "../escape")
        prep.check_name("own_loc", "own_loc_right_01")

    def test_append_refuses_a_second_row_for_the_same_clip(self):
        with tempfile.TemporaryDirectory() as temporary:
            selection = Path(temporary) / "own.csv"
            selection.write_text(HEADER, encoding="utf-8")
            row = {"subjectId": "own_loc", "exercise": "squat", "sourceQuality": "own", "sourceView": "side",
                   "relativePath": "own_loc/squat/side/a.mp4", "bytes": "1", "sha256": "0" * 64, "usage": "own",
                   "visualReview": "pending", "annotationStatus": "not_labelled"}
            prep.append_selection(selection, row)
            with self.assertRaisesRegex(prep.PrepareError, "already_selected"):
                prep.append_selection(selection, row)
            with selection.open(encoding="utf-8") as source:
                rows = list(csv.DictReader(source))
            self.assertEqual(["own_loc/squat/side/a.mp4"], [r["relativePath"] for r in rows])

    def test_header_must_match_the_selection_schema(self):
        with tempfile.TemporaryDirectory() as temporary:
            selection = Path(temporary) / "own.csv"
            selection.write_text("a,b\n", encoding="utf-8")
            with self.assertRaisesRegex(prep.PrepareError, "selection_header"):
                prep.append_selection(selection, {})


class RotationTest(unittest.TestCase):
    def test_clockwise_quarter_turns(self):
        try:
            import numpy as np
        except ImportError:
            self.skipTest("numpy not installed")
        image = np.array([[1, 2, 3], [4, 5, 6]])  # 2 rows, 3 columns
        self.assertEqual([[4, 1], [5, 2], [6, 3]], prep.rotate_clockwise(image, 90).tolist())
        self.assertEqual([[6, 5, 4], [3, 2, 1]], prep.rotate_clockwise(image, 180).tolist())
        self.assertEqual(image.tolist(), prep.rotate_clockwise(image, 0).tolist())


class EncodeTest(unittest.TestCase):
    def test_upright_copy_has_no_rotation_and_keeps_frame_times(self):
        try:
            import av
            import numpy as np
        except ImportError:
            self.skipTest("PyAV/numpy not installed")
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / "in.mp4"
            with av.open(str(source), "w") as out:
                stream = out.add_stream("libx264", rate=15)
                stream.width, stream.height, stream.pix_fmt = 64, 32, "yuv420p"
                for i in range(10):
                    frame = av.VideoFrame.from_ndarray(np.full((32, 64, 3), i * 20, dtype=np.uint8), format="rgb24")
                    frame.pts = i
                    out.mux(stream.encode(frame))
                out.mux(stream.encode())
            target = Path(temporary) / "out.mp4"
            summary = prep.write_upright(source, target, 90)
            self.assertEqual(10, summary["frames"])
            with av.open(str(target)) as check:
                stream = check.streams.video[0]
                frames = list(check.decode(stream))
            self.assertEqual((32, 64), (frames[0].width, frames[0].height))
            self.assertTrue(all(f.rotation == 0 for f in frames))
            times = [float(f.pts * f.time_base) for f in frames]
            self.assertEqual(sorted(times), times)
            self.assertAlmostEqual(9 / 15, times[-1] - times[0], places=2)

    def test_uneven_frame_times_are_kept_not_rounded_to_the_average_rate(self):
        try:
            import av
            import numpy as np
        except ImportError:
            self.skipTest("PyAV/numpy not installed")
        ticks = [0, 3000, 5700, 9900, 12600]  # 1/90000 s, e.g. a screen recording
        with tempfile.TemporaryDirectory() as temporary:
            source = Path(temporary) / "in.mp4"
            with av.open(str(source), "w") as out:
                stream = out.add_stream("libx264", rate=30)
                stream.width, stream.height, stream.pix_fmt = 64, 32, "yuv420p"
                stream.codec_context.time_base = Fraction(1, 90000)
                for tick in ticks:
                    frame = av.VideoFrame.from_ndarray(np.zeros((32, 64, 3), dtype=np.uint8), format="rgb24")
                    frame.pts, frame.time_base = tick, Fraction(1, 90000)
                    out.mux(stream.encode(frame))
                out.mux(stream.encode())
            target = Path(temporary) / "out.mp4"
            prep.write_upright(source, target, 0)
            with av.open(str(target)) as check:
                times = [f.time for f in check.decode(check.streams.video[0])]
        self.assertEqual(ticks, [round((t - times[0]) * 90000) for t in times])


if __name__ == "__main__":
    unittest.main()
