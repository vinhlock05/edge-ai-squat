"""Pilot-only, video-source annotation primitives; no pose/model input is read.

Annotation files are local drafts, never automatic ground truth. Intervals use
inclusive frame indices and source PTS; millisecond columns are floored from
PTS relative to the first decoded frame and may not express sub-ms precision.
"""
from __future__ import annotations

import csv
from collections import Counter
import hashlib
import itertools
import json
import platform
import re
import uuid
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from typing import Any, Iterable

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_DATASET = ROOT.parent / "dataset" / "A Multi-View Raw Video Dataset of Seven Fitness Ex" / "Dataset Subject-wise"
MANIFEST = ROOT / "experiments" / "protocols" / "pilot_multiview_selection.csv"
SPLIT = ROOT / "experiments" / "protocols" / "multiview_split_proposed.json"
ANNOTATION_ROOT = ROOT / "data" / "annotations"
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
FIELDS = (
    "clipId", "annotatorId", "scope", "eventId", "cycleId", "phase", "criterionId", "label",
    "startSourceMs", "endSourceMs", "sufficientEvidenceSourceMs", "reason", "version",
    "startFrame", "endFrame", "startPts", "endPts", "timeBaseNum", "timeBaseDen",
)
ALLOWED = {
    "PHASE": {"STANDING", "DESCENDING", "BOTTOM", "ASCENDING", "UNKNOWN"},
    "REPETITION": {"COMPLETED", "INTERRUPTED", "UNKNOWN"},
    "FLAG": {"OCCLUDED", "OUT_OF_FRAME", "PERSON_AMBIGUOUS", "VIEW_UNCLEAR", "OTHER", "UNKNOWN"},
    "NOTE": {"UNKNOWN"},
}


class PilotError(ValueError):
    """An expected data, protocol, or annotation validation error."""


def _digest(path: Path) -> str:
    sha = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            sha.update(chunk)
    return sha.hexdigest()


def _safe_id(value: str, field: str) -> str:
    if not isinstance(value, str) or not SAFE_ID.fullmatch(value):
        raise PilotError(f"{field} must contain only ASCII letters, digits, _ or -")
    return value


@dataclass(frozen=True)
class FrameInfo:
    index: int
    pts: int
    time_base_num: int
    time_base_den: int
    relative_ms: int


@dataclass(frozen=True)
class AnnotationRow:
    row_type: str
    start_frame: int
    end_frame: int
    label: str
    note: str = ""
    # Manually supplied; never inferred from phase order or model outputs.
    cycle_id: str = ""


def _rotation_ok(frame: Any) -> bool:
    return getattr(frame, "rotation", None) == 0 and not any(
        getattr(key, "name", str(key)) == "DISPLAYMATRIX" for key in frame.side_data
    )


def _index_frames(frames: Iterable[Any]) -> tuple[FrameInfo, ...]:
    """Read every decoded frame's timestamp/rotation; retain metadata, never pixels."""
    result: list[FrameInfo] = []
    first_pts: int | None = None
    prev_pts: int | None = None
    prev_ms: int | None = None
    base: Fraction | None = None
    expected_geometry: tuple[int, int] | None = None
    for frame in frames:
        if frame.is_corrupt or not _rotation_ok(frame):
            raise PilotError("corrupt frame or unsupported rotation/display matrix")
        pts = frame.pts
        time_base = Fraction(frame.time_base) if frame.time_base is not None else None
        geometry = (frame.width, frame.height)
        if not isinstance(pts, int) or time_base is None or time_base <= 0:
            raise PilotError("missing or invalid source PTS/timebase")
        if geometry[0] <= 0 or geometry[1] <= 0:
            raise PilotError("invalid frame geometry")
        if first_pts is None:
            first_pts, base, expected_geometry = pts, time_base, geometry
        if time_base != base or geometry != expected_geometry:
            raise PilotError("source timebase or geometry changed")
        if prev_pts is not None and pts <= prev_pts:
            raise PilotError("source PTS must increase strictly")
        delta = (pts - first_pts) * time_base
        ms = (delta.numerator * 1000) // delta.denominator
        if prev_ms is not None and ms <= prev_ms:
            raise PilotError("source timestamps collide at millisecond precision")
        result.append(FrameInfo(len(result), pts, time_base.numerator, time_base.denominator, ms))
        prev_pts, prev_ms = pts, ms
    if not result:
        raise PilotError("video contains no decoded frames")
    return tuple(result)


def _select_clip(clip_id: str, dataset_root: Path, manifest_path: Path, split_path: Path) -> tuple[Path, str, str]:
    _safe_id(clip_id, "clip_id")
    split = json.loads(split_path.read_text(encoding="utf-8"))
    if split.get("status") != "PROPOSED_NOT_LOCKED":
        raise PilotError("pilot split status changed; review protocol")
    groups = {k: set(split[k]) for k in ("pilot", "development", "test")}
    if any(len(groups[k]) != len(split[k]) for k in groups) or any(
        groups[a] & groups[b] for a, b in (("pilot", "development"), ("pilot", "test"), ("development", "test"))
    ):
        raise PilotError("invalid or overlapping subject split")
    with manifest_path.open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    if (len(groups["pilot"]) != 3 or len(rows) != 6 or
            Counter(row["subjectId"] for row in rows) != Counter({subject: 2 for subject in groups["pilot"]}) or
            any(row["usage"] != "pilot" or row["exercise"] != "squat" or row["sourceView"] != "side" for row in rows) or
            len({row["relativePath"] for row in rows}) != 6 or
            len({Path(row["relativePath"]).stem for row in rows}) != 6):
        raise PilotError("pilot manifest does not describe six distinct clips from three subjects")
    matches = [row for row in rows if Path(row["relativePath"]).stem == clip_id]
    if len(matches) != 1:
        raise PilotError("clip not uniquely present in pilot manifest")
    row = matches[0]
    if row["subjectId"] not in groups["pilot"] or row["usage"] != "pilot" or row["exercise"] != "squat" or row["sourceView"] != "side":
        raise PilotError("clip is not eligible for this pilot")
    root = dataset_root.resolve()
    path = (root / row["relativePath"]).resolve()
    if not path.is_relative_to(root) or not path.is_file():
        raise PilotError("pilot video missing or outside dataset root")
    expected = row["sha256"].lower()
    if path.stat().st_size != int(row["bytes"]) or _digest(path) != expected:
        raise PilotError("pilot video hash or size mismatch")
    return path, expected, row["subjectId"]


class PilotVideo:
    """Immutable in-memory timestamp index; image data is decoded on demand only."""
    def __init__(self, path: Path, clip_id: str, video_sha256: str, subject_id: str,
                 frames: tuple[FrameInfo, ...], width: int, height: int):
        self._path = path
        self.clip_id = clip_id
        self.video_sha256 = video_sha256
        self.subject_id = subject_id
        self._frames = frames
        self.frame_count = len(frames)
        self.width, self.height = width, height
        self._stat = path.stat()
        self._closed = False

    def frame_info(self, index: int) -> FrameInfo:
        if self._closed:
            raise PilotError("video is closed")
        if type(index) is not int or not 0 <= index < self.frame_count:
            raise PilotError("frame index out of range")
        return self._frames[index]

    def verify_source(self) -> None:
        if self._closed:
            raise PilotError("video is closed")
        if _digest(self._path) != self.video_sha256:
            raise PilotError("video changed since indexing")

    def get_frame(self, index: int):
        """Seek to a keyframe then decode until exact indexed PTS; return PIL RGB."""
        info = self.frame_info(index)
        stat = self._path.stat()
        if (stat.st_size, stat.st_mtime_ns) != (self._stat.st_size, self._stat.st_mtime_ns):
            raise PilotError("video changed since indexing")
        import av
        with av.open(str(self._path)) as container:
            if len(container.streams.video) != 1:
                raise PilotError("expected exactly one video stream")
            stream = container.streams.video[0]
            # PyAV seek offsets are in stream.time_base, whereas a decoded frame
            # can carry a different time_base. Floor toward -infinity so a
            # backward keyframe seek never starts after the desired frame.
            if stream.time_base is None or Fraction(stream.time_base) <= 0:
                raise PilotError("missing stream timebase for seek")
            target = Fraction(info.pts * info.time_base_num, info.time_base_den) / Fraction(stream.time_base)
            seek_offset = target.numerator // target.denominator
            container.seek(seek_offset, stream=stream, backward=True, any_frame=False)
            for frame in container.decode(stream):
                if frame.pts is None or frame.time_base is None:
                    raise PilotError("missing PTS after seek")
                if Fraction(frame.time_base) != Fraction(info.time_base_num, info.time_base_den):
                    raise PilotError("frame timebase changed after seek")
                if frame.pts > info.pts:
                    break
                if frame.pts == info.pts:
                    if (Fraction(frame.time_base) != Fraction(info.time_base_num, info.time_base_den)
                            or frame.is_corrupt or not _rotation_ok(frame)
                            or (frame.width, frame.height) != (self.width, self.height)):
                        raise PilotError("frame after seek differs from indexed frame")
                    image = frame.to_image().convert("RGB")
                    after = self._path.stat()
                    if (after.st_size, after.st_mtime_ns) != (self._stat.st_size, self._stat.st_mtime_ns):
                        raise PilotError("video changed during frame decode")
                    return image
        raise PilotError("could not decode exact indexed frame")

    def close(self) -> None:
        self._closed = True


def open_pilot(clip_id: str, dataset_root: Path | None = None) -> PilotVideo:
    """Verify only the six pilot files, index source timestamps and return a reader."""
    path, digest, subject = _select_clip(clip_id, dataset_root or DEFAULT_DATASET, MANIFEST, SPLIT)
    import av
    with av.open(str(path)) as container:
        if len(container.streams.video) != 1:
            raise PilotError("expected exactly one video stream")
        stream = container.streams.video[0]
        if any(getattr(k, "name", str(k)) == "DISPLAYMATRIX" for k in stream.codec_context.coded_side_data):
            raise PilotError("unsupported stream display matrix")
        width, height = stream.codec_context.width, stream.codec_context.height
        decoded = iter(container.decode(stream))
        first = next(decoded, None)
        if first is None:
            raise PilotError("video contains no decoded frames")
        if (first.width, first.height) != (width, height):
            raise PilotError("codec geometry differs from decoded image")
        frames = _index_frames(itertools.chain((first,), decoded))
    if _digest(path) != digest:
        raise PilotError("video changed during indexing")
    return PilotVideo(path, clip_id, digest, subject, frames, width, height)


def _validate_rows(rows: list[AnnotationRow], frame_count: int) -> None:
    cycles: dict[str, AnnotationRow] = {}
    for row in rows:
        if not isinstance(row, AnnotationRow) or row.row_type not in ALLOWED or row.label not in ALLOWED[row.row_type]:
            raise PilotError("invalid annotation type or label")
        if type(row.start_frame) is not int or type(row.end_frame) is not int or not 0 <= row.start_frame <= row.end_frame < frame_count:
            raise PilotError("annotation frame range invalid")
        if not isinstance(row.note, str) or len(row.note) > 500 or any(ord(c) < 32 for c in row.note):
            raise PilotError("note must be a single line of at most 500 characters")
        if row.note.lstrip().startswith(("=", "+", "-", "@")):
            raise PilotError("note cannot begin with a spreadsheet formula")
        if (row.label in {"UNKNOWN", "INTERRUPTED"} or (row.row_type == "FLAG" and row.label == "OTHER")) and not row.note.strip():
            raise PilotError("UNKNOWN, INTERRUPTED and OTHER require a manually entered reason")
        if not isinstance(row.cycle_id, str):
            raise PilotError("cycle_id must be text")
        if row.row_type == "REPETITION":
            _safe_id(row.cycle_id, "cycle_id")
            if row.cycle_id in cycles:
                raise PilotError("cycle_id must be unique within the annotation run")
            cycles[row.cycle_id] = row
        elif row.row_type == "PHASE" and row.cycle_id:
            _safe_id(row.cycle_id, "cycle_id")
        elif row.row_type in {"FLAG", "NOTE"} and row.cycle_id:
            raise PilotError("cycle_id is supported only for PHASE and REPETITION")
    for row in (r for r in rows if r.row_type == "PHASE" and r.cycle_id):
        cycle = cycles.get(row.cycle_id)
        if cycle is None:
            raise PilotError("phase cycle_id must reference a repetition in the run")
        if not cycle.start_frame <= row.start_frame <= row.end_frame <= cycle.end_frame:
            raise PilotError("linked phase must lie within its repetition")
    for category in ("PHASE", "REPETITION"):
        intervals = sorted((row.start_frame, row.end_frame) for row in rows if row.row_type == category)
        if any(current[0] <= previous[1] for previous, current in zip(intervals, intervals[1:])):
            raise PilotError(f"overlapping {category} intervals")
    uncertain_phases = [r for r in rows if (r.row_type == "PHASE" and r.label == "UNKNOWN") or r.row_type == "FLAG"]
    for rep in (r for r in rows if r.row_type == "REPETITION" and r.label == "COMPLETED"):
        if any(r.start_frame <= rep.end_frame and r.end_frame >= rep.start_frame for r in uncertain_phases):
            raise PilotError("completed repetition cannot overlap an explicit UNKNOWN phase or observation flag")


def validate_annotations(rows: list[AnnotationRow], frame_count: int) -> None:
    """Validate before reserving an output directory; labels still need human review."""
    if not isinstance(rows, list) or not rows:
        raise PilotError("at least one manually entered annotation is required")
    _validate_rows(rows, frame_count)


class AnnotationRun:
    """One immutable local export; user must initiate a new run for later edits."""
    def __init__(self, video: PilotVideo, annotator_id: str, protocol_version: str, path: Path, run_id: str):
        self.video, self.annotator_id, self.protocol_version = video, annotator_id, protocol_version
        self.path, self.run_id, self._saved = path, run_id, False

    @classmethod
    def create(cls, video: PilotVideo, annotator_id: str, protocol_version: str,
               output_root: Path = ANNOTATION_ROOT) -> "AnnotationRun":
        _safe_id(annotator_id, "annotator_id")
        _safe_id(protocol_version, "protocol_version")
        video.verify_source()
        output_root.mkdir(parents=True, exist_ok=True)
        run_id = "pilot_" + uuid.uuid4().hex
        path = output_root / run_id
        path.mkdir(exist_ok=False)
        return cls(video, annotator_id, protocol_version, path, run_id)

    def save(self, rows: list[AnnotationRow]) -> Path:
        if self._saved:
            raise PilotError("this run has already been saved; create a new run")
        validate_annotations(rows, self.video.frame_count)
        self.video.verify_source()
        records = []
        for index, row in enumerate(rows, 1):
            start, end = self.video.frame_info(row.start_frame), self.video.frame_info(row.end_frame)
            event_id = f"event-{index:06d}"
            scope = {"PHASE": "PHASE", "REPETITION": "CYCLE", "FLAG": "OBSERVATION", "NOTE": "OBSERVATION"}[row.row_type]
            records.append({
                "clipId": self.video.clip_id, "annotatorId": self.annotator_id, "scope": scope,
                "eventId": event_id, "cycleId": row.cycle_id,
                "phase": row.label if row.row_type == "PHASE" else "", "criterionId": "",
                "label": "" if row.row_type == "PHASE" else row.label,
                "startSourceMs": start.relative_ms, "endSourceMs": end.relative_ms,
                "sufficientEvidenceSourceMs": "", "reason": row.note, "version": self.protocol_version,
                "startFrame": start.index, "endFrame": end.index, "startPts": start.pts, "endPts": end.pts,
                "timeBaseNum": start.time_base_num, "timeBaseDen": start.time_base_den,
            })
        # The directory was reserved exclusively; x prevents accidental overwrite.
        with (self.path / "annotations.csv").open("x", encoding="utf-8", newline="") as output:
            writer = csv.DictWriter(output, fieldnames=FIELDS)
            writer.writeheader()
            writer.writerows(records)
        import av
        first = self.video.frame_info(0)
        last = self.video.frame_info(self.video.frame_count - 1)
        manifest = {
            "schema": "pilot-human-annotation-draft-v1", "status": "DRAFT_NOT_REVIEWED",
            "run_id": self.run_id, "clip_id": self.video.clip_id, "subject_id": self.video.subject_id,
            "video_sha256": self.video.video_sha256, "annotator_id_supplied": self.annotator_id,
            "protocol_version_supplied": self.protocol_version, "protocol_status": "NOT_LOCKED",
            "split": "pilot", "split_status": "PROPOSED_NOT_LOCKED", "tool_input": "original_video_only",
            "model_predictions_shown_in_tool": False, "annotator_exposure_to_predictions": "NOT_VERIFIED",
            "targets": {"C1": "NOT_LOCKED", "C2": "NOT_LOCKED"},
            "criteria_labels": "NOT_ANNOTATED", "interval_end": "inclusive_frame",
            "time": "original PTS/timebase, milliseconds floored relative to first decoded PTS",
            "first_pts": first.pts, "last_pts": last.pts,
            "time_base_num": first.time_base_num, "time_base_den": first.time_base_den,
            "decoder": "PyAV", "pyav_version": av.__version__, "ffmpeg_library_versions": av.library_versions,
            "python_version": platform.python_version(), "core_sha256_at_export": _digest(Path(__file__)),
            "code_hash_scope": "file at export; in-memory code may differ if modified during the run",
            "frame_count": self.video.frame_count, "width_px": self.video.width, "height_px": self.video.height,
            "rows": len(records), "annotations_csv_sha256": _digest(self.path / "annotations.csv"),
            "unlinked_phase_rows": sum(1 for r in rows if r.row_type == "PHASE" and not r.cycle_id),
            "independent_review": "NOT_VERIFIED",
        }
        with (self.path / "manifest.json").open("x", encoding="utf-8", newline="\n") as output:
            json.dump(manifest, output, ensure_ascii=False, indent=2)
            output.write("\n")
        verify_saved_run(self.path)
        self._saved = True
        return self.path


def verify_saved_run(path: Path) -> dict:
    """Check local file integrity only; this does not validate labels or independence."""
    try:
        manifest = json.loads((path / "manifest.json").read_text(encoding="utf-8"))
        if not isinstance(manifest, dict) or manifest.get("schema") != "pilot-human-annotation-draft-v1":
            raise PilotError("invalid annotation manifest")
        if manifest.get("status") != "DRAFT_NOT_REVIEWED":
            raise PilotError("annotation manifest is not a completed draft export")
        expected = manifest.get("annotations_csv_sha256")
        if not isinstance(expected, str) or not re.fullmatch(r"[0-9a-f]{64}", expected):
            raise PilotError("annotation hash missing or invalid")
        if _digest(path / "annotations.csv") != expected:
            raise PilotError("annotation CSV hash mismatch")
        with (path / "annotations.csv").open(encoding="utf-8", newline="") as source:
            reader = csv.DictReader(source, strict=True)
            if reader.fieldnames != list(FIELDS):
                raise PilotError("annotation CSV header invalid")
            count = 0
            for row in reader:
                if None in row or any(value is None for value in row.values()):
                    raise PilotError("annotation CSV contains an incomplete row")
                count += 1
        if type(manifest.get("rows")) is not int or manifest["rows"] != count or count == 0:
            raise PilotError("annotation CSV count does not match manifest")
        return {"status": "DRAFT_NOT_REVIEWED", "rows": count,
                "integrity": "CSV_HASH_AND_COUNT_MATCH", "labels_and_independence": "NOT_VERIFIED"}
    except PilotError:
        raise
    except (OSError, ValueError, csv.Error) as error:
        raise PilotError("incomplete or unreadable annotation export") from error
