#!/usr/bin/env python3
"""Extract pose from one hash-verified pilot clip with Full or Lite; no labels or benchmark claims."""
from __future__ import annotations

import argparse
import csv
import hashlib
import importlib.metadata
import itertools
import json
import math
import platform
import re
import subprocess
import statistics
import sys
import time
from dataclasses import dataclass
from fractions import Fraction
from pathlib import Path
from typing import Any, Callable, Iterable, TextIO

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_DATASET = ROOT.parent / "dataset" / "A Multi-View Raw Video Dataset of Seven Fitness Ex" / "Dataset Subject-wise"
MODEL_DIR = ROOT.parent
PILOT_MANIFEST = ROOT / "experiments" / "protocols" / "pilot_multiview_selection.csv"
TEST_MANIFEST = ROOT / "experiments" / "protocols" / "test_multiview_selection.csv"
# Self-recorded clips (not Multi-View): subject ids start with "own_"; prepared by prepare_own_clip.py.
OWN_MANIFEST = ROOT / "experiments" / "protocols" / "own_side_selection.csv"
# Selection file per split; a clip is eligible only in its own split (usage column).
SELECTIONS = {"pilot": PILOT_MANIFEST, "test": TEST_MANIFEST, "own": OWN_MANIFEST}
SPLIT = ROOT / "experiments" / "protocols" / "multiview_split_proposed.json"
OUTPUT_ROOT = ROOT / "data" / "processed"
FULL_SHA256 = "4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad"
# Pinned at first use (team download, 2026-11-29); not checked against a published checksum.
LITE_SHA256 = "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a"
VARIANTS = {"full": ("Full", FULL_SHA256), "lite": ("Lite", LITE_SHA256)}
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$")
SOURCE_DOI = "10.17632/kgbb3yn47p.3"


class ReplayError(Exception):
    """Failure that is safe to record without local file paths."""


def verify_model(variant: str, model: bytes) -> tuple[str, str]:
    """Returns (display name, sha256) or raises if the bytes are not the pinned bundle."""
    if variant not in VARIANTS:
        raise ReplayError("unknown_model_variant")
    name, expected = VARIANTS[variant]
    digest = hashlib.sha256(model).hexdigest()
    if digest != expected:
        raise ReplayError(f"{variant}_model_hash_mismatch")
    return name, digest


def timing_summary(values_ms: list[float]) -> dict:
    """Desktop wall time of detect_for_video; describes this PC only, not a phone."""
    if not values_ms:
        return {"n": 0}
    ordered = sorted(values_ms)
    def pct(q: float) -> float:
        return round(ordered[min(len(ordered) - 1, max(0, math.ceil(q * len(ordered)) - 1))], 3)
    return {"n": len(ordered), "mean": round(statistics.fmean(ordered), 3), "p50": pct(.5), "p95": pct(.95),
            "max": round(ordered[-1], 3), "method": "nearest-rank percentiles"}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for part in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(part)
    return digest.hexdigest()


def pick_pilot(clip_id: str, dataset_root: Path, manifest_path: Path = PILOT_MANIFEST,
               split_path: Path = SPLIT, split_name: str = "pilot") -> tuple[Path, dict, dict]:
    """Hash-verified clip of [split_name] (pilot, test or own) from its selection file.

    "own" clips are self-recorded, outside the Multi-View subject split: their subject id
    must start with "own_" and must not be a dataset subject of any split group.
    """
    if split_name not in SELECTIONS:
        raise ReplayError("unknown_split")
    if not SAFE_ID.fullmatch(clip_id):
        raise ReplayError("invalid_clip_id")
    split = json.loads(split_path.read_text(encoding="utf-8"))
    groups = {name: set(split[name]) for name in ("pilot", "development", "test")}
    if any(len(groups[name]) != len(split[name]) for name in groups):
        raise ReplayError("duplicate_subject_in_split")
    if any(groups[a] & groups[b] for a, b in (("pilot", "development"), ("pilot", "test"), ("development", "test"))):
        raise ReplayError("subject_overlap_in_split")
    if split.get("status") != "PROPOSED_NOT_LOCKED":
        raise ReplayError("unexpected_split_status_review_protocol")
    with manifest_path.open(encoding="utf-8", newline="") as source:
        matches = [row for row in csv.DictReader(source) if Path(row["relativePath"]).stem == clip_id]
    if len(matches) != 1:
        raise ReplayError("clip_not_unique_in_selection")
    row = matches[0]
    if split_name == "own":
        in_split = row["subjectId"].startswith("own_") and not any(row["subjectId"] in g for g in groups.values())
    else:
        in_split = row["subjectId"] in groups[split_name]
    if (not in_split or row["usage"] != split_name or
            row["exercise"] != "squat" or row["sourceView"] != "side"):
        raise ReplayError("clip_not_eligible_for_split")
    root = dataset_root.resolve()
    clip = (root / row["relativePath"]).resolve()
    if not clip.is_relative_to(root) or not clip.is_file():
        raise ReplayError("invalid_or_missing_clip")
    if clip.stat().st_size != int(row["bytes"]) or sha256_file(clip) != row["sha256"].lower():
        raise ReplayError("video_hash_or_size_mismatch")
    return clip, row, split


@dataclass(frozen=True)
class DecodedFrame:
    pts: int | None
    time_base: Fraction | None
    width: int
    height: int
    image: Any
    corrupt: bool = False


class VideoClock:
    """Preserve integer PTS and reject ambiguity introduced by millisecond conversion."""
    def __init__(self) -> None:
        self.first_pts: int | None = None
        self.last_pts: int | None = None
        self.time_base: Fraction | None = None
        self.last_ms: int | None = None

    def next(self, pts: int | None, time_base: Fraction | None) -> int:
        if pts is None or time_base is None:
            raise ReplayError("missing_video_pts_or_time_base")
        if not isinstance(pts, int) or time_base <= 0:
            raise ReplayError("invalid_video_pts_or_time_base")
        if self.time_base is None:
            self.first_pts, self.time_base = pts, time_base
        if time_base != self.time_base:
            raise ReplayError("video_time_base_changed")
        if self.last_pts is not None and pts <= self.last_pts:
            raise ReplayError("video_pts_not_increasing")
        delta = Fraction(pts - self.first_pts) * time_base
        timestamp_ms = (delta.numerator * 1000) // delta.denominator
        if self.last_ms is not None and timestamp_ms <= self.last_ms:
            raise ReplayError("video_pts_collide_at_millisecond_resolution")
        self.last_pts, self.last_ms = pts, timestamp_ms
        return timestamp_ms


def validate_rotation_metadata(rotation: int | None, side_data: Iterable[Any]) -> None:
    if rotation != 0:
        raise ReplayError("unsupported_frame_rotation_or_display_matrix")
    if any(getattr(key, "name", str(key)) == "DISPLAYMATRIX" for key in side_data):
        raise ReplayError("unsupported_frame_rotation_or_display_matrix")


def serialize_landmarks(poses: Any) -> tuple[str, list[dict]]:
    if len(poses) == 0:
        return "NO_POSE", []
    if len(poses) != 1 or len(poses[0]) != 33:
        raise ReplayError("unexpected_pose_or_landmark_count")
    values = []
    for index, landmark in enumerate(poses[0]):
        point = {"index": index}
        for field in ("x", "y", "z", "visibility", "presence"):
            raw = getattr(landmark, field, None)
            if raw is None:
                if field in ("x", "y", "z"):
                    raise ReplayError("missing_landmark_coordinate")
                point[field] = None
                continue
            value = float(raw)
            if not math.isfinite(value) or (field in ("visibility", "presence") and not 0 <= value <= 1):
                raise ReplayError("invalid_landmark_value")
            point[field] = value
        values.append(point)
    return "SUCCESS", values


def process_frames(frames: Iterable[DecodedFrame], detect: Callable[[Any, int], Any],
                   output: TextIO, progress: dict) -> None:
    clock = VideoClock()
    for index, frame in enumerate(frames):
        if frame.corrupt:
            raise ReplayError("corrupt_video_frame")
        if frame.width <= 0 or frame.height <= 0:
            raise ReplayError("invalid_frame_dimensions")
        timestamp_ms = clock.next(frame.pts, frame.time_base)
        try:
            status, landmarks = serialize_landmarks(detect(frame.image, timestamp_ms))
        except Exception as exc:
            # Retain an explicit failed frame without treating the rest of the clip as valid.
            row = {"frame_id": index, "source_pts": frame.pts,
                   "source_time_base_num": frame.time_base.numerator,
                   "source_time_base_den": frame.time_base.denominator,
                   "source_relative_ms": timestamp_ms, "task_timestamp_ms": timestamp_ms,
                   "width_px": frame.width, "height_px": frame.height,
                   "status": "ERROR", "landmarks": [], "error_type": type(exc).__name__,
                   "error_reason": str(exc) if isinstance(exc, ReplayError) else "pose_inference_failed"}
            output.write(json.dumps(row, allow_nan=False, separators=(",", ":")) + "\n")
            progress["frames_written"] += 1
            progress["errors"] += 1
            if isinstance(exc, ReplayError):
                raise
            raise ReplayError("pose_inference_failed") from exc
        row = {"frame_id": index, "source_pts": frame.pts,
               "source_time_base_num": frame.time_base.numerator,
               "source_time_base_den": frame.time_base.denominator,
               "source_relative_ms": timestamp_ms, "task_timestamp_ms": timestamp_ms,
               "width_px": frame.width, "height_px": frame.height,
               "status": status, "landmarks": landmarks}
        output.write(json.dumps(row, allow_nan=False, separators=(",", ":")) + "\n")
        progress["frames_written"] += 1
        progress["pose_detected" if status == "SUCCESS" else "no_pose"] += 1
    if progress["frames_written"] == 0:
        raise ReplayError("video_has_no_decoded_frames")


def git_state() -> dict:
    try:
        def git(*args: str) -> str | None:
            result = subprocess.run(["git", *args], cwd=ROOT, capture_output=True,
                                    text=True, timeout=5, check=False)
            return result.stdout.strip() if result.returncode == 0 else None
        revision = git("rev-parse", "HEAD")
        status = git("status", "--porcelain")
        return {"revision": revision, "dirty": None if status is None else bool(status)}
    except (OSError, subprocess.TimeoutExpired):
        return {"revision": None, "dirty": None}


def run(args: argparse.Namespace) -> Path:
    if not SAFE_ID.fullmatch(args.run_id):
        raise ReplayError("invalid_run_id")
    if not args.orientation_note.strip() or len(args.orientation_note) > 240:
        raise ReplayError("orientation_verification_note_required")
    if args.max_frames is not None and args.max_frames <= 0:
        raise ReplayError("max_frames_must_be_positive")
    clip, row, split = pick_pilot(args.clip_id, args.dataset_root, SELECTIONS[args.split], SPLIT, args.split)
    # Read once and use exactly these verified bytes for model initialization.
    model_path = args.model or MODEL_DIR / f"pose_landmarker_{args.variant}.task"
    model = model_path.read_bytes()
    variant_name, model_hash = verify_model(args.variant, model)
    try:
        import av
        import mediapipe as mp
        import numpy as np
    except ImportError as exc:
        raise ReplayError("dependencies_not_installed") from exc
    if getattr(av, "__version__", None) != "19.0.2" or getattr(mp, "__version__", None) != "1.0.0":
        raise ReplayError("unexpected_dependency_version")
    output_root = OUTPUT_ROOT.resolve()
    if not output_root.is_relative_to(ROOT.resolve()):
        raise ReplayError("output_root_must_stay_inside_repo")
    output_root.mkdir(parents=True, exist_ok=True)
    output_dir = output_root / ("b01_" + args.run_id)
    output_dir.mkdir(exist_ok=False)
    manifest = {
        "schema": "b01-pilot-pose-v1", "status": "RUNNING", "run_id": args.run_id,
        "clip_id": args.clip_id, "subject_id": row["subjectId"], "source_view": "side",
        "source_quality_video_only": row["sourceQuality"], "split": args.split,
        "source_view_meaning": "SOURCE_LABEL_NOT_WHOLE_CLIP_VISUAL_VERIFICATION",
        "visual_review": row["visualReview"], "annotation_status": row["annotationStatus"],
        "split_status": split["status"], "dataset_doi_claim": SOURCE_DOI,
        "local_dataset_identity_to_source": "not_verified_byte_for_byte",
        "dataset_rights": "team reports permission; source V3 reports CC BY 4.0",
        "video_sha256_expected": row["sha256"].lower(), "video_sha256_before": row["sha256"].lower(),
        "model_sha256": model_hash, "model_variant": variant_name, "delegate": "CPU",
        "mediapipe_version": mp.__version__, "pyav_version": av.__version__,
        "numpy_version": np.__version__, "ffmpeg_library_versions": av.library_versions,
        "installed_python_packages": dict(sorted(
            (dist.metadata["Name"], dist.version) for dist in importlib.metadata.distributions()
            if dist.metadata.get("Name")
        )),
        "python_version": platform.python_version(), "git_checkout": git_state(),
        "script_sha256": sha256_file(Path(__file__)),
        "running_mode": "VIDEO", "num_poses": 1,
        "confidence_thresholds": "SDK_DEFAULTS_NOT_LOCKED",
        "rotation_degrees_clockwise": args.rotation_degrees,
        "orientation_evidence_user_supplied": args.orientation_note,
        "orientation_automatically_verified": False,
        "detected_person_identity": "UNVERIFIED_MAY_BE_BACKGROUND_PERSON",
        "clock": "source PTS ticks and rational time_base; task ms floor relative to first PTS",
        "labels": "NOT_GENERATED", "video_or_images_saved": False,
        "max_frames_requested": args.max_frames, "decoded_to_eof_without_reported_error": False,
        "errors_count_definition": "pose inference or landmark validation ERROR rows; PTS/decode failures abort before row",
        "frames_written": 0, "pose_detected": 0, "no_pose": 0, "errors": 0,
        "pc_inference_ms_meaning": "desktop CPU wall time per detect_for_video call; NOT phone latency",
        "pc_processor": platform.processor(), "pc_machine": platform.machine(),
    }
    def save_manifest() -> None:
        (output_dir / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    save_manifest()
    try:
        options = mp.tasks.vision.PoseLandmarkerOptions(
            base_options=mp.tasks.BaseOptions(model_asset_buffer=model, delegate=mp.tasks.BaseOptions.Delegate.CPU),
            running_mode=mp.tasks.vision.RunningMode.VIDEO, num_poses=1,
        )
        manifest["confidence_thresholds"] = {
            "source": "sdk_defaults_not_locked_or_tuned",
            "values": {name: getattr(options, name, None) for name in (
                "min_pose_detection_confidence", "min_pose_presence_confidence", "min_tracking_confidence")},
        }
        with av.open(str(clip)) as container, mp.tasks.vision.PoseLandmarker.create_from_options(options) as landmarker:
            if len(container.streams.video) != 1:
                raise ReplayError("expected_exactly_one_video_stream")
            stream = container.streams.video[0]
            manifest["video_codec"] = stream.codec_context.name
            # Display-matrix semantics (including reflection) must be checked before use.
            if any(getattr(key, "name", str(key)) == "DISPLAYMATRIX" for key in stream.codec_context.coded_side_data):
                raise ReplayError("unsupported_stream_display_matrix")
            def decoded() -> Iterable[DecodedFrame]:
                for frame in container.decode(stream):
                    validate_rotation_metadata(frame.rotation, frame.side_data)
                    rgb = frame.to_ndarray(format="rgb24")
                    rotated = np.ascontiguousarray(np.rot90(rgb, k=(-args.rotation_degrees // 90) % 4))
                    yield DecodedFrame(frame.pts, Fraction(frame.time_base) if frame.time_base is not None else None,
                                       int(rotated.shape[1]), int(rotated.shape[0]), rotated,
                                       bool(frame.is_corrupt))
            timings: list[float] = []
            def detect(rgb: Any, timestamp_ms: int) -> Any:
                image = mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb)
                started = time.perf_counter()
                result = landmarker.detect_for_video(image, timestamp_ms)
                timings.append((time.perf_counter() - started) * 1000.0)
                return result.pose_landmarks
            with (output_dir / "frames.jsonl").open("x", encoding="utf-8", newline="\n") as output:
                frames = decoded()
                if args.max_frames is not None:
                    frames = itertools.islice(frames, args.max_frames)
                process_frames(frames, detect, output, manifest)
            # Kept out of frames.jsonl so pose output (and its hash) does not depend on timing.
            with (output_dir / "timings.csv").open("x", encoding="utf-8", newline="\n") as timing_file:
                timing_file.write("frame_id,pc_inference_ms\n")
                timing_file.writelines(f"{i},{ms:.3f}\n" for i, ms in enumerate(timings))
            manifest["pc_inference_ms"] = timing_summary(timings)
        manifest["video_sha256_after"] = sha256_file(clip)
        if manifest["video_sha256_after"] != row["sha256"].lower():
            raise ReplayError("pilot_video_changed_during_replay")
        manifest["status"] = "COMPLETE" if args.max_frames is None else "SMOKE_PARTIAL"
        manifest["decoded_to_eof_without_reported_error"] = args.max_frames is None
    except Exception as error:
        manifest["status"] = "FAILED"
        manifest["failure_reason"] = str(error) if isinstance(error, ReplayError) else type(error).__name__
        save_manifest()
        raise
    except KeyboardInterrupt:
        manifest["status"] = "INTERRUPTED"
        save_manifest()
        raise
    save_manifest()
    return output_dir


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--clip-id", required=True, help="File stem from the selection file of --split")
    parser.add_argument("--split", choices=sorted(SELECTIONS), default="pilot",
                        help="pilot (default), the held-out test split, or own (self-recorded clips)")
    parser.add_argument("--run-id", required=True, help="Unique local ID; output directory must not exist")
    parser.add_argument("--dataset-root", type=Path, default=DEFAULT_DATASET)
    parser.add_argument("--variant", choices=sorted(VARIANTS), default="full",
                        help="Pose Landmarker bundle; its SHA256 must match the pinned value")
    parser.add_argument("--model", type=Path, help="Bundle path (default: ../pose_landmarker_<variant>.task)")
    parser.add_argument("--rotation-degrees", type=int, required=True, choices=(0, 90, 180, 270),
                        help="Clockwise rotation required for the verified upright image")
    parser.add_argument("--orientation-note", required=True,
                        help="How this clip's decoded orientation was checked; no identifying information")
    parser.add_argument("--max-frames", type=int, help="Optional smoke limit; output is always marked partial")
    args = parser.parse_args(argv)
    try:
        output = run(args)
        print(("Replay complete: " + str(output)).encode("ascii", "backslashreplace").decode("ascii"))
        return 0
    except Exception as error:
        message = "Replay failed: " + (str(error) if isinstance(error, ReplayError) else type(error).__name__)
        print(message.encode("ascii", "backslashreplace").decode("ascii"), file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("Replay interrupted; do not use partial output.", file=sys.stderr)
        return 130


if __name__ == "__main__":
    raise SystemExit(main())
