#!/usr/bin/env python3
"""PCK of MediaPipe Full and Lite against hand labels (rules locked 14/12, see README).

A joint is correct when its distance to the hand label is <= alpha x leg length, where the
leg length is |hip-knee| + |knee-ankle| from the hand labels of that frame. Frames with a
NOT_VISIBLE joint have no leg length and are excluded (counted). A missing prediction, or a
frame where the model found no pose, counts as wrong (counted separately as missing).
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import statistics
import sys
from dataclasses import dataclass
from pathlib import Path

JOINTS = ("hip", "knee", "ankle")
ALPHAS = (0.05, 0.10)
Point = tuple[float, float]


@dataclass(frozen=True)
class Frame:
    clip_id: str
    frame_id: int
    side: str
    joints: dict[str, Point | None]


def side_indices(side: str) -> dict[str, int]:
    if side == "LEFT":
        return {"hip": 23, "knee": 25, "ankle": 27}
    if side == "RIGHT":
        return {"hip": 24, "knee": 26, "ankle": 28}
    raise ValueError(f"unknown side {side!r}")


def leg_length(frame: Frame) -> float:
    hip, knee, ankle = (frame.joints[j] for j in JOINTS)
    return math.dist(hip, knee) + math.dist(knee, ankle)


def knee_angle(hip: Point, knee: Point, ankle: Point) -> float:
    a = (hip[0] - knee[0], hip[1] - knee[1])
    b = (ankle[0] - knee[0], ankle[1] - knee[1])
    cos = (a[0] * b[0] + a[1] * b[1]) / (math.hypot(*a) * math.hypot(*b))
    return math.degrees(math.acos(max(-1.0, min(1.0, cos))))


def _empty_counts(alphas: tuple[float, ...]) -> dict:
    return {"n": 0, "missing": 0, "correct": {a: 0 for a in alphas}}


def evaluate(labels: list[Frame], predictions: dict[tuple[str, int], dict[int, Point]],
             alphas: tuple[float, ...] = ALPHAS) -> dict:
    """predictions[(clip_id, frame_id)] maps MediaPipe landmark index to pixel coordinates."""
    joints = {j: _empty_counts(alphas) for j in JOINTS}
    pooled = _empty_counts(alphas)
    angle_errors: list[float] = []
    used = excluded = no_pose = 0
    swap_n = swap_frames = 0
    for frame in labels:
        if any(frame.joints.get(j) is None for j in JOINTS):
            excluded += 1
            continue
        used += 1
        pred = predictions.get((frame.clip_id, frame.frame_id))
        if not pred:
            no_pose += 1
        pred = pred or {}
        limit = leg_length(frame)
        index = side_indices(frame.side)
        for joint in JOINTS:
            truth = frame.joints[joint]
            guess = pred.get(index[joint])
            for bucket in (joints[joint], pooled):
                bucket["n"] += 1
                if guess is None:
                    bucket["missing"] += 1
                    continue
                error = math.dist(truth, guess)
                for alpha in alphas:
                    if error <= alpha * limit:
                        bucket["correct"][alpha] += 1
        other = side_indices("RIGHT" if frame.side == "LEFT" else "LEFT")
        if all(index[j] in pred and other[j] in pred for j in JOINTS):
            # Post-hoc: is the predicted opposite leg closer to the labels (left/right swap)?
            swap_n += 1
            own = sum(math.dist(frame.joints[j], pred[index[j]]) for j in JOINTS)
            opposite = sum(math.dist(frame.joints[j], pred[other[j]]) for j in JOINTS)
            swap_frames += opposite < own
        if all(index[j] in pred for j in JOINTS):
            truth_angle = knee_angle(*(frame.joints[j] for j in JOINTS))
            guess_angle = knee_angle(*(pred[index[j]] for j in JOINTS))
            angle_errors.append(abs(guess_angle - truth_angle))
    angle = {"n": len(angle_errors), "mean_abs_deg": None, "median_abs_deg": None, "max_abs_deg": None}
    if angle_errors:
        angle.update(mean_abs_deg=statistics.fmean(angle_errors), median_abs_deg=statistics.median(angle_errors),
                     max_abs_deg=max(angle_errors))
    return {"frames_used": used, "frames_excluded_not_visible": excluded, "frames_no_pose": no_pose,
            "joints": joints, "all": pooled, "knee_angle": angle,
            "other_side_closer": {"n": swap_n, "frames": swap_frames}}


def load_labels(path: Path, annotator: str | None = None) -> list[Frame]:
    by_frame: dict[tuple[str, int], dict] = {}
    with path.open(encoding="utf-8", newline="") as source:
        for row in csv.DictReader(source):
            if annotator and row["annotator"] != annotator:
                continue
            key = (row["clip_id"], int(row["frame_id"]))
            entry = by_frame.setdefault(key, {"side": row["side"], "joints": {}})
            if row["joint"] in entry["joints"]:
                raise ValueError(f"duplicate label {key} {row['joint']}")
            point = None if row["status"] == "NOT_VISIBLE" else (float(row["x_px"]), float(row["y_px"]))
            entry["joints"][row["joint"]] = point
    frames = []
    for (clip, frame_id), entry in sorted(by_frame.items()):
        if set(entry["joints"]) != set(JOINTS):
            raise ValueError(f"incomplete label {clip} #{frame_id}")
        frames.append(Frame(clip, frame_id, entry["side"], entry["joints"]))
    return frames


def load_run(run_dir: Path, wanted: set[int]) -> tuple[str, dict[tuple[str, int], dict[int, Point]]]:
    """Reads a b01 pose run (manifest.json + frames.jsonl); returns pixel landmarks for wanted frames."""
    manifest = json.loads((run_dir / "manifest.json").read_text(encoding="utf-8"))
    if manifest.get("status") != "COMPLETE":
        raise ValueError(f"{run_dir} is not COMPLETE")
    clip = manifest["clip_id"]
    out: dict[tuple[str, int], dict[int, Point]] = {}
    with (run_dir / "frames.jsonl").open(encoding="utf-8") as source:
        for line in source:
            row = json.loads(line)
            if row["frame_id"] not in wanted:
                continue
            width, height = row["width_px"], row["height_px"]
            out[(clip, row["frame_id"])] = {
                lm["index"]: (lm["x"] * width, lm["y"] * height) for lm in row.get("landmarks") or []
            } if row["status"] == "SUCCESS" else {}
    return clip, out


def _format(result: dict) -> dict:
    """JSON-friendly copy with PCK percentages."""
    def pct(bucket: dict) -> dict:
        n = bucket["n"]
        return {"n": n, "missing": bucket["missing"],
                **{f"pck@{a:.2f}": (round(100 * c / n, 1) if n else None) for a, c in bucket["correct"].items()},
                **{f"correct@{a:.2f}": c for a, c in bucket["correct"].items()}}
    return {**{k: v for k, v in result.items() if k not in ("joints", "all")},
            "joints": {j: pct(b) for j, b in result["joints"].items()}, "all": pct(result["all"])}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--labels", type=Path, required=True)
    parser.add_argument("--annotator", default=None)
    parser.add_argument("--run", action="append", required=True, metavar="MODEL=DIR",
                        help="One b01 pose run directory; repeat for every clip and model, e.g. Full=<dir>")
    parser.add_argument("--output", type=Path, help="Write the summary JSON here")
    args = parser.parse_args(argv)

    labels = load_labels(args.labels, args.annotator)
    wanted = {f.frame_id for f in labels}
    predictions: dict[str, dict] = {}
    for spec in args.run:
        model, _, directory = spec.partition("=")
        _, preds = load_run(Path(directory), wanted)
        predictions.setdefault(model, {}).update(preds)
    clips_with_runs = {model: {clip for clip, _ in preds} for model, preds in predictions.items()}
    summary = {"schema": "pck-summary-v1", "labels": str(args.labels.name), "alphas": list(ALPHAS),
               "normalisation": "hand-label leg length |hip-knee|+|knee-ankle|", "models": {}}
    for model, preds in predictions.items():
        scoped = [f for f in labels if f.clip_id in clips_with_runs[model]]
        summary["models"][model] = {"clips": sorted(clips_with_runs[model]), **_format(evaluate(scoped, preds))}
    text = json.dumps(summary, ensure_ascii=False, indent=2)
    if args.output:
        args.output.write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
