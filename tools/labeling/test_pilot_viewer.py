"""Unit tests for blind presentation and timing; no video or real annotation."""
import csv
import json
import os
import random
import tempfile
import time
import tkinter as tk
import unittest
from dataclasses import asdict, dataclass
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import pilot_viewer as viewer


class Value:
    def __init__(self, value):
        self.value = value
    def get(self):
        return self.value
    def set(self, value):
        self.value = value


class Rows:
    def __init__(self):
        self.items = []
    def insert(self, _position, text):
        self.items.append(text)


class Configurable:
    def __init__(self):
        self.state = None
    def configure(self, **kwargs):
        self.state = kwargs.get("state", self.state)


class ViewerLogicTest(unittest.TestCase):
    def test_blind_choices_hide_source_quality_and_avoid_duplicates(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "manifest.csv"
            with path.open("w", encoding="utf-8", newline="") as stream:
                writer = csv.DictWriter(stream, fieldnames=["relativePath", "usage", "sha256"])
                writer.writeheader()
                writer.writerow({"relativePath": "one/good/clip_good.mp4", "usage": "pilot", "sha256": "a" * 64})
                writer.writerow({"relativePath": "two/bad/clip_bad.mp4", "usage": "pilot", "sha256": "b" * 64})
                writer.writerow({"relativePath": "test/test_person.mp4", "usage": "test", "sha256": "c" * 64})
            choices = viewer.pilot_choices(path, random.Random(2))
            self.assertEqual(set(choices), {"Pilot AAAAAAAA", "Pilot BBBBBBBB"})
            self.assertEqual(set(choices.values()), {"clip_good", "clip_bad"})
            self.assertTrue(all("good" not in text and "bad" not in text for text in choices))
            self.assertEqual(choices, viewer.pilot_choices(path, random.Random(17)))
            with path.open("a", encoding="utf-8", newline="") as stream:
                csv.writer(stream).writerow(["repeat/clip_good.mp4", "pilot", "d" * 64])
            with self.assertRaises(ValueError):
                viewer.pilot_choices(path, random.Random(2))

    def test_video_time_format_and_pts_driven_delay(self):
        self.assertEqual(viewer.timestamp_text(61_234), "01:01.234")
        self.assertEqual(viewer.playback_delay_ms(100.0, 100, 350, 100.1), 150)
        self.assertEqual(viewer.playback_delay_ms(100.0, 100, 350, 101.0), 0)
        with self.assertRaises(ValueError):
            viewer.playback_delay_ms(100.0, 100, 100, 100.0)
        with self.assertRaises(ValueError):
            viewer.timestamp_text(-1)

    def test_no_c1_c2_or_automatic_source_quality_label(self):
        types = {kind for kind, _ in viewer.KINDS.values()}
        values = {value for _, choices in viewer.KINDS.values() for value in choices.values()}
        self.assertEqual(types, {"PHASE", "REPETITION", "FLAG", "NOTE"})
        self.assertFalse(values & {"C1", "C2", "MATCH", "DEVIATION", "good", "bad"})

    def test_mark_uses_only_a_stable_visible_frame(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.saving = False
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.playing, app.decoding, app.pending_index = False, False, None
        app.displayed_index = 9
        app.start_frame = app.end_frame = None
        app.range_var = Value("")
        app.mark("start")
        self.assertEqual(app.start_frame, 9)
        self.assertIn("10", app.range_var.get())
        app.decoding = True
        app.displayed_index = 10
        with patch.object(viewer.messagebox, "showinfo"):
            app.mark("end")
        self.assertIsNone(app.end_frame)

    def test_explicit_manual_row_preserves_inclusive_frame_indices(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.saving = False
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.reader, app.playing, app.decoding = object(), False, False
        app.start_frame, app.end_frame = 4, 8
        app.kind_var, app.label_var, app.note_var = Value("Pha"), Value("Đi xuống"), Value("")
        app.cycle_var = Value("R01")
        app.backend = SimpleNamespace(AnnotationRow=lambda *args: args)
        app.entries, app.rows, app.status_var = [], Rows(), Value("")
        app.unsaved = False
        app.add_row()
        self.assertEqual(app.entries, [("PHASE", 4, 8, "DESCENDING", "", "R01")])
        self.assertTrue(app.unsaved)
        self.assertIn("5–9", app.rows.items[0])

    def test_empty_label_and_selected_other_clip_are_rejected(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.reader, app.playing, app.decoding, app.saving = object(), False, False, False
        app.start_frame, app.end_frame = 4, 8
        app.kind_var, app.label_var, app.note_var = Value("Pha"), Value(""), Value("")
        app.cycle_var = Value("")
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.backend = SimpleNamespace(AnnotationRow=lambda *args: args)
        app.entries, app.rows, app.status_var = [], Rows(), Value("")
        app.unsaved = False
        with patch.object(viewer.messagebox, "showerror") as error:
            app.add_row()
        error.assert_called_once()
        self.assertEqual(app.entries, [])
        app.label_var.set("Đứng")
        app.clip_var.set("Pilot BBBBBBBB")
        with patch.object(viewer.messagebox, "showinfo") as info:
            app.add_row()
        info.assert_called_once()
        self.assertEqual(app.entries, [])

    def test_uncertain_and_interrupted_require_a_human_reason(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.reader, app.playing, app.decoding, app.saving = object(), False, False, False
        app.start_frame, app.end_frame = 4, 8
        app.kind_var, app.label_var, app.note_var = Value("Chu kỳ"), Value("Gián đoạn"), Value("")
        app.cycle_var = Value("R01")
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.backend = SimpleNamespace(AnnotationRow=lambda *args: args)
        app.entries, app.rows, app.status_var = [], Rows(), Value("")
        app.unsaved = False
        with patch.object(viewer.messagebox, "showerror") as error:
            app.add_row()
        error.assert_called_once()
        self.assertEqual(app.entries, [])
        app.note_var.set("Khuat chan")
        app.add_row()
        self.assertEqual(app.entries[0][3:], ("INTERRUPTED", "Khuat chan", "R01"))

    def test_cycle_identifier_must_be_human_supplied_and_not_used_for_flags(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.reader, app.playing, app.decoding, app.saving = object(), False, False, False
        app.start_frame, app.end_frame = 4, 8
        app.kind_var, app.label_var, app.note_var = Value("Chu kỳ"), Value("Hoàn thành"), Value("")
        app.cycle_var = Value("")
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.backend = SimpleNamespace(AnnotationRow=lambda *args: args)
        app.entries, app.rows, app.status_var = [], Rows(), Value("")
        app.unsaved = False
        with patch.object(viewer.messagebox, "showerror") as error:
            app.add_row()
        error.assert_called_once()
        self.assertEqual(app.entries, [])
        app.kind_var.set("Quan sát")
        app.label_var.set("Bị che")
        app.cycle_var.set("R01")
        with patch.object(viewer.messagebox, "showerror") as error:
            app.add_row()
        error.assert_called_once()
        self.assertEqual(app.entries, [])

    def test_unknown_backend_errors_do_not_expose_paths_or_source_quality(self):
        message = viewer.annotation_error_message(ValueError("C:/secret/clip_good.mp4"))
        self.assertNotIn("clip_good", message)
        self.assertIn("chồng", viewer.annotation_error_message(ValueError("overlapping PHASE intervals")))

    def test_clip_selector_is_locked_while_save_is_in_flight(self):
        app = viewer.PilotViewer.__new__(viewer.PilotViewer)
        app.reader = SimpleNamespace(frame_count=5)
        app.entries, app.saving, app.unsaved = [object()], False, True
        app.clip_var, app.active_clip = Value("Pilot AAAAAAAA"), "Pilot AAAAAAAA"
        app.annotator_var, app.protocol_var = Value("labeler1"), Value("pilot_v1")
        app.status_var, app.clip_combo = Value(""), Configurable()
        app.pause = lambda: None
        callbacks = []
        app._submit = lambda operation, callback: callbacks.append(callback)
        app.save()
        self.assertTrue(app.saving)
        self.assertEqual(app.clip_combo.state, "disabled")
        with patch.object(viewer.messagebox, "showinfo"):
            callbacks[0]("opaque_path", None)
        self.assertFalse(app.saving)
        self.assertEqual(app.clip_combo.state, "readonly")
        self.assertFalse(app.unsaved)


@unittest.skipUnless(os.environ.get("C05_GUI_SMOKE") == "1", "GUI smoke is opt-in and requires a display")
class HiddenGuiSmokeTest(unittest.TestCase):
    def test_open_mark_and_save_with_fake_backend_in_temporary_directory(self):
        """The only generated rows/files are synthetic and live in a temporary directory."""
        @dataclass(frozen=True)
        class Row:
            row_type: str
            start_frame: int
            end_frame: int
            label: str
            note: str = ""
            cycle_id: str = ""

        class Video:
            frame_count = 3
            def frame_info(self, index):
                return SimpleNamespace(relative_ms=index * 100, pts=index * 100)
            def get_frame(self, index):
                return viewer.Image.new("RGB", (30, 40), (index, 0, 0))
            def close(self):
                pass

        with tempfile.TemporaryDirectory(prefix="c05_gui_test_") as tmp:
            output = Path(tmp) / "synthetic_test_rows.json"
            class AnnotationRun:
                @staticmethod
                def create(video, annotator, protocol):
                    class Run:
                        def save(self, rows):
                            output.write_text(json.dumps([asdict(row) for row in rows]), encoding="utf-8")
                            return output
                    return Run()

            backend = SimpleNamespace(open_pilot=lambda _clip: Video(), AnnotationRow=Row,
                                      AnnotationRun=AnnotationRun,
                                      validate_annotations=lambda rows, count: None)
            root = tk.Tk()
            root.withdraw()
            app = viewer.PilotViewer(root, backend, {"Pilot AAAAAAAA": "test_only_clip"})
            def pump_until(predicate):
                deadline = time.monotonic() + 8
                while time.monotonic() < deadline:
                    root.update()
                    if predicate():
                        return
                    time.sleep(0.01)
                self.fail("Timed out waiting for GUI operation")

            try:
                app.open_clip()
                pump_until(lambda: app.displayed_index == 0 and not app.decoding)
                self.assertNotIn("lỗi", app.status_var.get().lower())
                app.mark("start")
                app.step(1)
                pump_until(lambda: app.displayed_index == 1 and not app.decoding)
                app.mark("end")
                app.kind_var.set("Pha")
                app.label_var.set("Đi xuống")
                app.add_row()
                self.assertEqual(len(app.entries), 1)
                app.annotator_var.set("test_annotator")
                app.protocol_var.set("test_protocol")
                with patch.object(viewer.messagebox, "showinfo"):
                    app.save()
                    pump_until(lambda: not app.saving)
                self.assertTrue(output.is_file())
                self.assertEqual(json.loads(output.read_text(encoding="utf-8")), [{
                    "row_type": "PHASE", "start_frame": 0, "end_frame": 1,
                    "label": "DESCENDING", "note": "", "cycle_id": "",
                }])
                self.assertFalse(app.unsaved)
            finally:
                if not app.closed:
                    app.unsaved = False
                    app.close()


if __name__ == "__main__":
    unittest.main()
