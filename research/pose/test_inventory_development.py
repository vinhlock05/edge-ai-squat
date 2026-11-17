"""Synthetic fixtures only. No actual dataset, video, pose, labels, or test split is read."""
import csv
import hashlib
import io
import json
import os
import stat
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

import inventory_development as inv


PILOT_FIELDS = ["subjectId", "exercise", "sourceQuality", "sourceView", "relativePath", "bytes", "sha256", "usage", "visualReview", "annotationStatus"]


def canonical_hash(obj):
    return hashlib.sha256(json.dumps(obj, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode("utf-8")).hexdigest()


class InventoryFixture(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.dataset = self.root / "dataset"
        self.dataset.mkdir()
        self.output = self.root / "output"
        self.output.mkdir()
        self.split_path = self.root / "split.json"
        self.pilot_path = self.root / "pilot.csv"
        self.split = {"status": "PROPOSED_NOT_LOCKED", "pilot": ["subject_001", "subject_002", "subject_003"],
                      "development": ["subject_004"], "test": ["subject_005"]}
        self.split_path.write_text(json.dumps(self.split, indent=2), encoding="utf-8")
        self.pin = canonical_hash(self.split)
        self.pilot_rows = []
        for subject in self.split["pilot"]:
            for quality in ("good", "bad"):
                name = f"{subject}_squat_{quality}_side.mp4"
                self.pilot_rows.append({"subjectId": subject, "exercise": "squat", "sourceQuality": quality,
                    "sourceView": "side", "relativePath": f"{subject}/squat/{quality}/side/{name}", "bytes": "17",
                    "sha256": hashlib.sha256(f"synthetic-{subject}-{quality}".encode()).hexdigest(), "usage": "pilot",
                    "visualReview": "awaiting_visual_review", "annotationStatus": "labels_pending"})
        self.write_pilot(self.pilot_rows)
        self.clips = {}
        for quality in ("good", "bad"):
            path = self.dataset / "subject_004" / "squat" / quality / "side" / f"subject_004_squat_{quality}_side.mp4"
            path.parent.mkdir(parents=True)
            path.write_bytes(f"synthetic-bytes-{quality}".encode())
            self.clips[quality] = path
        patcher = mock.patch.object(inv, "DEV_SUBJECTS_20261117", {"subject_004"})
        patcher.start()
        self.addCleanup(patcher.stop)

    def write_pilot(self, rows):
        with self.pilot_path.open("w", encoding="utf-8", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=PILOT_FIELDS)
            writer.writeheader()
            writer.writerows(rows)

    def run_inventory(self, run_id="unit"):
        return inv.inventory(self.dataset, self.output, run_id, split_path=self.split_path,
                             pilot_path=self.pilot_path, expected_split_sha256=self.pin)

    def load_output(self, result):
        return json.loads(Path(result).read_text(encoding="utf-8"))

    def test_dev_inventory_never_accesses_test_subject_and_marks_limits(self):
        # The test subject does not exist. Also intercept any attempted path metadata/read access.
        original_stat = Path.stat
        original_open = Path.open
        original_os_open = os.open
        original_os_stat = os.stat
        original_os_lstat = os.lstat
        def forbidden(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def safe_stat(path, *args, **kwargs):
            if forbidden(path): raise AssertionError("test split metadata accessed")
            return original_stat(path, *args, **kwargs)
        def safe_open(path, *args, **kwargs):
            if forbidden(path): raise AssertionError("test split file opened")
            return original_open(path, *args, **kwargs)
        def safe_os_open(path, *args, **kwargs):
            if forbidden(path): raise AssertionError("test split file opened")
            return original_os_open(path, *args, **kwargs)
        def safe_os_stat(path, *args, **kwargs):
            if forbidden(path): raise AssertionError("test split metadata stat'ed")
            return original_os_stat(path, *args, **kwargs)
        def safe_os_lstat(path, *args, **kwargs):
            if forbidden(path): raise AssertionError("test split metadata lstat'ed")
            return original_os_lstat(path, *args, **kwargs)
        with mock.patch.object(Path, "stat", safe_stat), mock.patch.object(Path, "open", safe_open), \
                mock.patch.object(os, "open", safe_os_open), mock.patch.object(os, "stat", safe_os_stat), \
                mock.patch.object(os, "lstat", safe_os_lstat):
            manifest = self.load_output(self.run_inventory())
        self.assertEqual("PROPOSED_NOT_LOCKED", manifest["status"])
        self.assertFalse(manifest["testVideoFilesOpened"])
        self.assertEqual(2, manifest["devClipCount"])
        self.assertTrue(all(c["split"] == "development" for c in manifest["clips"]))
        self.assertTrue(all(c["annotationStatus"] == "NOT_ANNOTATED" for c in manifest["clips"]))

    def test_dataset_root_inside_test_subject_or_test_file_rejected_before_metadata(self):
        # Synthetic test split in TemporaryDirectory; its bytes and metadata must never be read.
        test_root = self.dataset / "subject_005"
        test_root.mkdir()
        test_video = test_root / "fixture.mp4"
        test_video.write_bytes(b"synthetic-test-file-do-not-inspect")
        original_open, original_stat, original_lstat = os.open, os.stat, os.lstat
        def is_test_path(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def guarded(original, label):
            def check(path, *args, **kwargs):
                if is_test_path(path): raise AssertionError(f"test path {label} before rejection")
                return original(path, *args, **kwargs)
            return check
        with mock.patch.object(os, "open", guarded(original_open, "opened")), \
                mock.patch.object(os, "stat", guarded(original_stat, "stat'ed")), \
                mock.patch.object(os, "lstat", guarded(original_lstat, "lstat'ed")):
            for index, supplied_root in enumerate((test_root, test_video)):
                with self.subTest(root_kind=index), self.assertRaises(inv.InventoryError):
                    inv.inventory(supplied_root, self.output, f"test_root_{index}", split_path=self.split_path,
                                  pilot_path=self.pilot_path, expected_split_sha256=self.pin)
        for index in range(2):
            self.assertFalse((self.output / f"dev_inventory_test_root_{index}" / "manifest.json").exists())

    def test_dataset_root_simulated_link_or_junction_rejected_before_resolution(self):
        # An alias root must be rejected by lstat before its potential target can be resolved.
        alias = self.root / "root_alias"
        alias.mkdir()
        original_lstat = Path.lstat
        original_resolve = Path.resolve
        original_os_stat, original_os_lstat, original_os_open = os.stat, os.lstat, os.open
        alias_resolves = []
        def is_test_path(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def guarded(original):
            def check(path, *args, **kwargs):
                if is_test_path(path): raise AssertionError("root alias caused test path access")
                return original(path, *args, **kwargs)
            return check
        def spy_resolve(path, *args, **kwargs):
            if path == alias: alias_resolves.append(path)
            return original_resolve(path, *args, **kwargs)
        for kind, fake in (("link", SimpleNamespace(st_mode=stat.S_IFLNK, st_file_attributes=0)),
                           ("junction", SimpleNamespace(st_mode=stat.S_IFDIR, st_file_attributes=0x400))):
            def fake_lstat(path, *args, **kwargs):
                return fake if path == alias else original_lstat(path, *args, **kwargs)
            with self.subTest(kind=kind), mock.patch.object(Path, "lstat", fake_lstat), \
                    mock.patch.object(Path, "resolve", spy_resolve), \
                    mock.patch.object(os, "stat", guarded(original_os_stat)), \
                    mock.patch.object(os, "lstat", guarded(original_os_lstat)), \
                    mock.patch.object(os, "open", guarded(original_os_open)):
                with self.assertRaises(inv.InventoryError):
                    inv.inventory(alias, self.output, f"root_{kind}", split_path=self.split_path,
                                  pilot_path=self.pilot_path, expected_split_sha256=self.pin)
            self.assertFalse((self.output / f"dev_inventory_root_{kind}" / "manifest.json").exists())
        self.assertEqual([], alias_resolves)

    def test_output_child_simulated_symlink_to_test_is_not_followed(self):
        # Synthetic lstat: emulate an existing output symlink without requiring Windows
        # symlink privileges. A following stat/open on its path would reach its target.
        alias = self.output / "dev_inventory_link"
        original_path_lstat = Path.lstat
        original_stat, original_lstat, original_open = os.stat, os.lstat, os.open
        fake_link = SimpleNamespace(st_mode=stat.S_IFLNK, st_file_attributes=0x400)
        def is_alias(path):
            return isinstance(path, (str, bytes, os.PathLike)) and os.path.normcase(os.path.abspath(os.fsdecode(path))) == os.path.normcase(str(alias))
        def is_test(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def fake_path_lstat(path, *args, **kwargs):
            return fake_link if path == alias else original_path_lstat(path, *args, **kwargs)
        def guarded_stat(path, *args, **kwargs):
            if is_test(path) or (is_alias(path) and kwargs.get("follow_symlinks", True)):
                raise AssertionError("output symlink or test target was followed")
            if is_alias(path): return fake_link
            return original_stat(path, *args, **kwargs)
        def guarded_lstat(path, *args, **kwargs):
            if is_test(path): raise AssertionError("test target was lstat'ed")
            if is_alias(path): return fake_link
            return original_lstat(path, *args, **kwargs)
        def guarded_open(path, *args, **kwargs):
            if is_test(path) or is_alias(path): raise AssertionError("output symlink or test target was opened")
            return original_open(path, *args, **kwargs)
        with mock.patch.object(Path, "lstat", fake_path_lstat), mock.patch.object(os, "stat", guarded_stat), \
                mock.patch.object(os, "lstat", guarded_lstat), mock.patch.object(os, "open", guarded_open):
            with self.assertRaisesRegex(inv.InventoryError, "output_exists"):
                self.run_inventory("link")

    def test_output_root_simulated_reparse_rejected_without_following(self):
        alias = self.root / "output_alias"
        alias.mkdir()
        original_path_lstat, original_resolve = Path.lstat, Path.resolve
        original_stat, original_lstat, original_open = os.stat, os.lstat, os.open
        resolved = []
        def is_test(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def guarded(original):
            def call(path, *args, **kwargs):
                if is_test(path): raise AssertionError("test target was accessed")
                return original(path, *args, **kwargs)
            return call
        def fake_lstat(path, *args, **kwargs):
            if path == alias: return SimpleNamespace(st_mode=stat.S_IFDIR, st_file_attributes=0x400)
            return original_path_lstat(path, *args, **kwargs)
        def spy_resolve(path, *args, **kwargs):
            if path == alias: resolved.append(path)
            return original_resolve(path, *args, **kwargs)
        with mock.patch.object(Path, "lstat", fake_lstat), mock.patch.object(Path, "resolve", spy_resolve), \
                mock.patch.object(os, "stat", guarded(original_stat)), mock.patch.object(os, "lstat", guarded(original_lstat)), \
                mock.patch.object(os, "open", guarded(original_open)):
            with self.assertRaises(inv.InventoryError):
                inv.inventory(self.dataset, alias, "rootlink", split_path=self.split_path,
                              pilot_path=self.pilot_path, expected_split_sha256=self.pin)
        self.assertEqual([], resolved)

    def test_real_output_symlink_to_synthetic_test_file_not_followed(self):
        target = self.dataset / "subject_005" / "fixture.mp4"
        target.parent.mkdir(parents=True)
        target.write_bytes(b"synthetic-test-content")
        alias = self.output / "dev_inventory_real_link"
        try:
            alias.symlink_to(target)
        except (OSError, NotImplementedError) as error:
            self.skipTest(f"symlink creation unavailable: {error}")
        original_stat, original_lstat, original_open = os.stat, os.lstat, os.open
        def is_target(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def is_alias(path):
            return isinstance(path, (str, bytes, os.PathLike)) and os.path.normcase(os.path.abspath(os.fsdecode(path))) == os.path.normcase(str(alias))
        def guarded_stat(path, *args, **kwargs):
            if is_target(path) or (is_alias(path) and kwargs.get("follow_symlinks", True)):
                raise AssertionError("test target or output symlink followed")
            return original_stat(path, *args, **kwargs)
        def guarded_lstat(path, *args, **kwargs):
            if is_target(path): raise AssertionError("test target lstat'ed")
            return original_lstat(path, *args, **kwargs)
        def guarded_open(path, *args, **kwargs):
            if is_target(path) or is_alias(path): raise AssertionError("test target or output symlink opened")
            return original_open(path, *args, **kwargs)
        with mock.patch.object(os, "stat", guarded_stat), mock.patch.object(os, "lstat", guarded_lstat), \
                mock.patch.object(os, "open", guarded_open):
            with self.assertRaisesRegex(inv.InventoryError, "output_exists"): self.run_inventory("real_link")

    def test_canonical_split_accepts_different_whitespace_and_line_endings(self):
        canonical = json.dumps(self.split, ensure_ascii=False, indent=2)
        equivalent = canonical.replace("\n", "\r\n").encode("utf-8")
        groups = inv.validate_split(equivalent, self.pin)
        self.assertEqual({"subject_004"}, groups["development"])
        self.split_path.write_bytes(equivalent)
        self.assertEqual(2, self.load_output(self.run_inventory())["devClipCount"])

    def test_bad_hash_or_edited_split_membership_and_status_are_rejected(self):
        source = json.dumps(self.split).encode("utf-8")
        with self.assertRaises(inv.InventoryError): inv.validate_split(source, "0" * 64)
        for field, replacement in (("status", "LOCKED"), ("development", ["subject_005"]), ("test", ["subject_004"])):
            bad = dict(self.split)
            bad[field] = replacement
            with self.subTest(field=field), self.assertRaises(inv.InventoryError):
                inv.validate_split(json.dumps(bad).encode("utf-8"), self.pin)

    def test_overlap_and_duplicate_group_rejected_even_with_matching_pin(self):
        for field, replacement in (("test", ["subject_004"]), ("pilot", ["subject_001", "subject_001", "subject_003"]),
                                   ("development", ["../subject_005"])):
            bad = dict(self.split)
            bad[field] = replacement
            with self.subTest(field=field), self.assertRaises(inv.InventoryError):
                inv.validate_split(json.dumps(bad).encode("utf-8"), canonical_hash(bad))

    def test_malformed_pilot_manifest_rejected(self):
        groups = inv.validate_split(self.split_path.read_bytes(), self.pin)
        cases = [self.pilot_rows[:-1], self.pilot_rows[:-1] + [self.pilot_rows[0]]]
        bad_path = [dict(row) for row in self.pilot_rows]
        bad_path[0]["relativePath"] = "../outside.mp4"
        cases.append(bad_path)
        bad_hash = [dict(row) for row in self.pilot_rows]
        bad_hash[0]["sha256"] = "not-a-sha256"
        cases.append(bad_hash)
        for rows in cases:
            buffer = io.StringIO(newline="")
            writer = csv.DictWriter(buffer, fieldnames=PILOT_FIELDS)
            writer.writeheader()
            writer.writerows(rows)
            with self.subTest(rows=rows), self.assertRaises(inv.InventoryError):
                inv.validate_pilot(buffer.getvalue().encode("utf-8"), groups)

    def test_run_id_and_no_overwrite(self):
        for bad in ("", "../escape", "x/y", "x\\y", " ", "a" * 65):
            with self.subTest(run_id=bad), self.assertRaises((inv.InventoryError, ValueError)):
                self.run_inventory(bad)
        result = Path(self.run_inventory("once"))
        before = result.read_bytes()
        with self.assertRaises((inv.InventoryError, FileExistsError)):
            self.run_inventory("once")
        self.assertEqual(before, result.read_bytes())

    def test_duplicate_bytes_are_reported_not_claimed_to_be_same_person(self):
        self.clips["bad"].write_bytes(self.clips["good"].read_bytes())
        manifest = self.load_output(self.run_inventory())
        self.assertEqual(1, manifest["devUniqueByteContentCount"])
        self.assertEqual(1, len(manifest["duplicatesWithinDevelopment"]))
        self.assertEqual(2, len(manifest["duplicatesWithinDevelopment"][0]["members"]))

    def check_link_rejected(self, kind):
        outside = self.root / "outside.mp4"
        outside.write_bytes(b"synthetic-outside")
        path = self.clips["good"]
        original = path.read_bytes()
        path.unlink()
        try:
            try:
                if kind == "symlink": path.symlink_to(outside)
                else: os.link(outside, path)
            except (OSError, NotImplementedError) as error:
                self.skipTest(f"{kind} creation not supported in this test environment: {error}")
            with self.assertRaises(inv.InventoryError): self.run_inventory(f"case_{kind}")
        finally:
            if path.exists() or path.is_symlink(): path.unlink()
            path.write_bytes(original)

    def test_symlink_to_outside_is_rejected(self):
        self.check_link_rejected("symlink")

    def test_hardlink_is_rejected(self):
        self.check_link_rejected("hardlink")

    def test_symlink_to_test_fixture_rejected_before_any_test_file_access(self):
        # This is a fake test-split file inside TemporaryDirectory, never a project dataset.
        test_target = self.dataset / "subject_005" / "squat" / "good" / "side" / "fixture.mp4"
        test_target.parent.mkdir(parents=True)
        test_target.write_bytes(b"synthetic-do-not-read")
        dev_path = self.clips["good"]
        dev_path.unlink()
        try:
            dev_path.symlink_to(test_target)
        except (OSError, NotImplementedError) as error:
            self.skipTest(f"symlink creation unavailable: {error}")
        original_open, original_stat, original_lstat = os.open, os.stat, os.lstat
        def is_test_path(path):
            return isinstance(path, (str, bytes, os.PathLike)) and "subject_005" in os.fsdecode(path).replace("\\", "/").split("/")
        def no_test_open(path, *args, **kwargs):
            if is_test_path(path): raise AssertionError("test fixture opened")
            return original_open(path, *args, **kwargs)
        def no_test_stat(path, *args, **kwargs):
            if is_test_path(path): raise AssertionError("test fixture stat'ed")
            return original_stat(path, *args, **kwargs)
        def no_test_lstat(path, *args, **kwargs):
            if is_test_path(path): raise AssertionError("test fixture lstat'ed")
            return original_lstat(path, *args, **kwargs)
        with mock.patch.object(os, "open", no_test_open), mock.patch.object(os, "stat", no_test_stat), \
                mock.patch.object(os, "lstat", no_test_lstat):
            with self.assertRaises(inv.InventoryError): self.run_inventory("symlink_to_test")

    def test_reparse_component_rejected_before_source_resolve(self):
        # Synthetic metadata exercises the Windows junction/reparse check even when the
        # operating system does not grant symlink creation privileges to the test process.
        component = self.dataset / "subject_004" / "squat"
        source = self.clips["bad"]
        original_lstat = Path.lstat
        original_resolve = Path.resolve
        source_resolves = []
        def fake_lstat(path, *args, **kwargs):
            if path == component:
                return SimpleNamespace(st_mode=stat.S_IFDIR, st_file_attributes=0x400)
            return original_lstat(path, *args, **kwargs)
        def spy_resolve(path, *args, **kwargs):
            if path == source: source_resolves.append(path)
            return original_resolve(path, *args, **kwargs)
        with mock.patch.object(Path, "lstat", fake_lstat), mock.patch.object(Path, "resolve", spy_resolve):
            with self.assertRaises(inv.InventoryError): self.run_inventory("reparse")
        self.assertEqual([], source_resolves, "a reparse path must be rejected before resolution")

    def test_simulated_symlink_component_rejected_before_source_resolve(self):
        component = self.dataset / "subject_004" / "squat"
        source = self.clips["bad"]
        original_lstat = Path.lstat
        original_resolve = Path.resolve
        source_resolves = []
        def fake_lstat(path, *args, **kwargs):
            if path == component:
                return SimpleNamespace(st_mode=stat.S_IFLNK, st_file_attributes=0)
            return original_lstat(path, *args, **kwargs)
        def spy_resolve(path, *args, **kwargs):
            if path == source: source_resolves.append(path)
            return original_resolve(path, *args, **kwargs)
        with mock.patch.object(Path, "lstat", fake_lstat), mock.patch.object(Path, "resolve", spy_resolve):
            with self.assertRaises(inv.InventoryError): self.run_inventory("sim_symlink")
        self.assertEqual([], source_resolves, "a symlink component must be rejected before resolution")

    def test_mutation_between_hashes_does_not_complete_inventory(self):
        original_hash = inv._hash_open_file
        calls = 0
        def change_after_hash(fd):
            nonlocal calls
            value = original_hash(fd)
            calls += 1
            if calls == 1:
                opened = os.fstat(fd)
                matching = [p for p in self.clips.values()
                            if (p.stat().st_dev, p.stat().st_ino) == (opened.st_dev, opened.st_ino)]
                self.assertEqual(1, len(matching), "test must mutate the actual synthetic file being hashed")
                with matching[0].open("ab") as target:
                    target.write(b"-changed-after-first-hash")
            return value
        with mock.patch.object(inv, "_hash_open_file", side_effect=change_after_hash):
            with self.assertRaises(inv.InventoryError): self.run_inventory("changing")
        self.assertGreaterEqual(calls, 1)
        manifest = self.output / "dev_inventory_changing" / "manifest.json"
        self.assertFalse(manifest.exists(), "an interrupted inventory must not produce a completed manifest")


if __name__ == "__main__":
    unittest.main()
