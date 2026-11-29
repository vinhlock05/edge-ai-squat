#!/usr/bin/env python3
"""B06: compare Full and Lite pose output on the same pilot frames.

Reads B01 outputs (frames.jsonl + manifest.json) for each clip and both variants, and
reports per clip and variant:
- coverage: pose found, and the joints the app uses (one side) usable at the app's
  visibility limit;
- visibility of those joints;
- jitter: frame-to-frame acceleration of those joints, as a fraction of leg length,
  and of the knee angle (degrees). It includes real motion, so it only compares the two
  variants on identical frames; it is not a noise measurement on its own;
- agreement of Lite with Full on frames where both are usable (Full as pseudo-reference):
  PCK@0.05 / @0.10 of leg length and knee-angle MAE. Agreement is NOT accuracy: there are
  no hand-labelled keypoints, so PCK against ground truth stays NOT_RUN;
- desktop inference time from the B01 manifest (this PC only, not a phone).
No images are read; only the stored landmarks.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import re
import statistics
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PROCESSED = ROOT / "data" / "processed"
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$")
# Same as the app (DemoConfigs): left side, visibility >= 0.5.
SIDE_JOINTS = {"shoulder": 11, "hip": 23, "knee": 25, "ankle": 27}
MIN_VISIBILITY = 0.5
PCK_THRESHOLDS = (0.05, 0.10)


@dataclass(frozen=True)
class Frame:
    frame_id: int
    width: int
    height: int
    status: str
    points: dict[int, tuple[float, float, float | None]]  # index -> (x_px, y_px, visibility)


def read_frames(path: Path) -> list[Frame]:
    frames = []
    with path.open(encoding="utf-8") as source:
        for line in source:
            row = json.loads(line)
            w, h = int(row["width_px"]), int(row["height_px"])
            points = {int(p["index"]): (float(p["x"]) * w, float(p["y"]) * h, p.get("visibility"))
                      for p in row.get("landmarks", [])}
            frames.append(Frame(int(row["frame_id"]), w, h, row["status"], points))
    ids = [f.frame_id for f in frames]
    if ids != list(range(len(frames))):
        raise ValueError("frame ids must be 0..n-1 in order")
    return frames


def usable(frame: Frame) -> bool:
    if frame.status != "SUCCESS":
        return False
    for index in SIDE_JOINTS.values():
        point = frame.points.get(index)
        if point is None or point[2] is None or point[2] < MIN_VISIBILITY:
            return False
    return True


def leg_length(frame: Frame) -> float:
    hip, knee, ankle = (frame.points[SIDE_JOINTS[k]] for k in ("hip", "knee", "ankle"))
    return math.dist(hip[:2], knee[:2]) + math.dist(knee[:2], ankle[:2])


def knee_angle(frame: Frame) -> float:
    hip, knee, ankle = (frame.points[SIDE_JOINTS[k]][:2] for k in ("hip", "knee", "ankle"))
    a = (hip[0] - knee[0], hip[1] - knee[1])
    b = (ankle[0] - knee[0], ankle[1] - knee[1])
    na, nb = math.hypot(*a), math.hypot(*b)
    if na == 0 or nb == 0:
        return float("nan")
    cos = max(-1.0, min(1.0, (a[0] * b[0] + a[1] * b[1]) / (na * nb)))
    return math.degrees(math.acos(cos))


def percentile(values: list[float], q: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    return ordered[min(len(ordered) - 1, max(0, math.ceil(q * len(ordered)) - 1))]


def rnd(value: float | None, digits: int = 4) -> float | None:
    return None if value is None or not math.isfinite(value) else round(value, digits)


def variant_metrics(frames: list[Frame]) -> dict:
    n = len(frames)
    ok = [usable(f) for f in frames]
    visibilities = [f.points[i][2] for f in frames if f.status == "SUCCESS"
                    for i in SIDE_JOINTS.values() if i in f.points and f.points[i][2] is not None]
    joint_jitter, angle_jitter = [], []
    for t in range(1, n - 1):
        if not (ok[t - 1] and ok[t] and ok[t + 1]):
            continue
        prev, cur, nxt = frames[t - 1], frames[t], frames[t + 1]
        length = leg_length(cur)
        if length <= 0:
            continue
        for i in SIDE_JOINTS.values():
            ax = nxt.points[i][0] - 2 * cur.points[i][0] + prev.points[i][0]
            ay = nxt.points[i][1] - 2 * cur.points[i][1] + prev.points[i][1]
            joint_jitter.append(math.hypot(ax, ay) / length)
        angles = (knee_angle(prev), knee_angle(cur), knee_angle(nxt))
        if all(math.isfinite(a) for a in angles):
            angle_jitter.append(abs(angles[2] - 2 * angles[1] + angles[0]))
    return {
        "frames": n,
        "pose_found_rate": rnd(sum(f.status == "SUCCESS" for f in frames) / n if n else None),
        "usable_rate": rnd(sum(ok) / n if n else None),
        "mean_side_visibility": rnd(statistics.fmean(visibilities) if visibilities else None),
        "joint_accel_leg_p50": rnd(percentile(joint_jitter, .5)),
        "joint_accel_leg_p95": rnd(percentile(joint_jitter, .95)),
        "knee_angle_accel_deg_p50": rnd(percentile(angle_jitter, .5), 3),
        "knee_angle_accel_deg_p95": rnd(percentile(angle_jitter, .95), 3),
        "jitter_triplets": len(angle_jitter),
    }


def agreement(reference: list[Frame], other: list[Frame]) -> dict:
    """Lite vs Full on frames where both are usable. Full is a pseudo-reference only."""
    if len(reference) != len(other):
        raise ValueError("variants must cover the same frames")
    distances, angle_errors, both = [], [], 0
    for ref, cand in zip(reference, other):
        if ref.width != cand.width or ref.height != cand.height:
            raise ValueError("frame size differs between variants")
        if not (usable(ref) and usable(cand)):
            continue
        both += 1
        length = leg_length(ref)
        if length <= 0:
            continue
        distances.extend(math.dist(ref.points[i][:2], cand.points[i][:2]) / length for i in SIDE_JOINTS.values())
        a, b = knee_angle(ref), knee_angle(cand)
        if math.isfinite(a) and math.isfinite(b):
            angle_errors.append(abs(a - b))
    result = {"frames_both_usable": both,
              "mean_joint_distance_leg": rnd(statistics.fmean(distances) if distances else None),
              "knee_angle_mae_deg": rnd(statistics.fmean(angle_errors) if angle_errors else None, 3),
              "knee_angle_err_p50_deg": rnd(percentile(angle_errors, .5), 3),
              "knee_angle_err_p95_deg": rnd(percentile(angle_errors, .95), 3)}
    for threshold in PCK_THRESHOLDS:
        key = f"pck_vs_full_{int(threshold * 100):02d}"
        result[key] = rnd(sum(d <= threshold for d in distances) / len(distances) if distances else None)
    return result


def sha256_file(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def discover(processed: Path, tag: str) -> dict[tuple[str, str], Path]:
    """(clip_id, variant) -> B01 dir, for COMPLETE runs whose run id ends with [tag]."""
    found: dict[tuple[str, str], Path] = {}
    for directory in sorted(processed.glob(f"b01_pilot_*_{tag}")):
        manifest = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
        if manifest.get("status") != "COMPLETE":
            continue
        key = (manifest["clip_id"], manifest["model_variant"])
        if key in found:
            raise ValueError(f"duplicate input for {key}")
        found[key] = directory
    return found


def run(run_id: str, tag: str, processed: Path = PROCESSED) -> Path:
    if not SAFE_ID.fullmatch(run_id) or not SAFE_ID.fullmatch(tag):
        raise ValueError("unsafe id")
    inputs = discover(processed, tag)
    clips = sorted({clip for clip, _ in inputs})
    if not clips or any((clip, v) not in inputs for clip in clips for v in ("Full", "Lite")):
        raise ValueError("need COMPLETE Full and Lite outputs for every clip")
    output = processed / f"b06_{run_id}"
    output.mkdir(exist_ok=False)
    rows, manifests = [], []
    for clip in clips:
        frames = {v: read_frames(inputs[(clip, v)] / "frames.jsonl") for v in ("Full", "Lite")}
        agree = agreement(frames["Full"], frames["Lite"])
        for variant in ("Full", "Lite"):
            directory = inputs[(clip, variant)]
            manifest = json.loads((directory / "manifest.json").read_text(encoding="utf-8"))
            timing = manifest.get("pc_inference_ms", {})
            row = {"clip_id": clip, "variant": variant, **variant_metrics(frames[variant]),
                   "pc_inference_ms_p50": timing.get("p50"), "pc_inference_ms_p95": timing.get("p95"),
                   "pc_inference_ms_mean": timing.get("mean")}
            row.update(agree if variant == "Lite" else {k: None for k in agree})
            rows.append(row)
            manifests.append({"clip_id": clip, "variant": variant, "input_dir": directory.name,
                              "model_sha256": manifest["model_sha256"],
                              "frames_sha256": sha256_file(directory / "frames.jsonl")})
    with (output / "summary.csv").open("x", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    meta = {"schema": "b06-full-vs-lite-v1", "run_id": run_id, "input_tag": tag, "inputs": manifests,
            "side_joints": SIDE_JOINTS, "min_visibility": MIN_VISIBILITY, "pck_thresholds_leg": PCK_THRESHOLDS,
            "ground_truth_used": False, "pck_vs_ground_truth": "NOT_RUN_NO_HAND_LABELS",
            "agreement_meaning": "Lite vs Full on frames both usable; Full is a pseudo-reference, not ground truth",
            "jitter_meaning": "second difference over 3 consecutive usable frames; includes true motion",
            "pc_timing_meaning": "desktop CPU per detect_for_video call from B01 manifests; not phone latency"}
    (output / "manifest.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    return output


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--input-tag", required=True, help="Suffix shared by the B01 run ids, e.g. 20261129_01")
    args = parser.parse_args(argv)
    try:
        print("B06 output:", run(args.run_id, args.input_tag).name)
        return 0
    except (ValueError, OSError, KeyError) as error:
        print("B06 failed:", type(error).__name__, error, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
