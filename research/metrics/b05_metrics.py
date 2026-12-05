"""B05: metrics from a B05 live-replay run (B0 vs P1 on identical poses and timestamps).

Only metrics that need no ground truth are computed from the replay alone. Metrics that
need reference labels are computed only when a labels CSV with status VALIDATED is given;
otherwise they are reported as NOT_RUN. Good/bad clip names are NOT labels for C1/C2 and
are never used here.

Usage (PowerShell, from the repo root):
    python research/metrics/b05_metrics.py data/processed/b05_<run_id>
    python research/metrics/b05_metrics.py data/processed/b05_<run_id> --labels path/to/rep_labels.csv
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
from dataclasses import dataclass
from pathlib import Path
from statistics import mean

NOT_RUN = "NOT_RUN"
UNKNOWN_MESSAGES = {"WAITING_FOR_POSE", "SHORT_GAP", "RECOVERING", "FAULT"}
LABEL_COLUMNS = ["clip_id", "reference_completed_reps", "label_status"]
# Metrics in the GĐ4 plan that this replay cannot produce without extra labels.
ALWAYS_NOT_RUN = {
    "phase_macro_f1": "needs per-frame phase labels",
    "feedback_event_matching": "needs event labels and a locked matching tolerance",
    "c1_c2_coverage": "C1/C2 not assessed: no validated TemplateVersion/targets",
    "decision_delay_vs_evidence": "needs labelled earliest-evidence times synchronized with the log",
}


@dataclass(frozen=True)
class ClipMethod:
    clip_id: str
    method_key: str
    method_id: str
    frames: int
    completed: int
    interrupted: int
    open_at_end: int
    active_frames: int
    unknown_frames: int
    short_gap_frames: int
    recovering_frames: int
    first_active_ms: int | None


def read_frames(path: Path) -> list[dict[str, str]]:
    with path.open(newline="", encoding="utf-8") as handle:
        rows = list(csv.DictReader(handle))
    expected = ["frame_id", "source_ms", "pose_status", "session_state", "phase", "message", "completed", "interrupted"]
    if not rows or list(rows[0].keys()) != expected:
        raise ValueError(f"Unexpected frames.csv schema in {path}")
    return rows


def summarize(run_dir: Path) -> list[ClipMethod]:
    summary_path = run_dir / "summary.csv"
    with summary_path.open(newline="", encoding="utf-8") as handle:
        summary = list(csv.DictReader(handle))
    results = []
    for row in summary:
        where = f"{row['clip_id']}/{row['method_key']}"
        # Older runs have no frames_not_fed column; they were checked by the count below.
        not_fed = int(row.get("frames_not_fed") or 0)
        if not_fed:
            raise ValueError(f"{where}: replay did not feed {not_fed} input frames; counts are not comparable")
        frames = read_frames(run_dir / row["clip_id"] / row["method_key"] / "frames.csv")
        if len(frames) != int(row["frames"]):
            raise ValueError(f"Frame count mismatch for {where}")
        active = [f for f in frames if f["session_state"] == "ACTIVE"]
        first_active = next((int(f["source_ms"]) for f in frames if f["session_state"] == "ACTIVE"), None)
        results.append(ClipMethod(
            clip_id=row["clip_id"], method_key=row["method_key"], method_id=row["method_id"],
            frames=len(frames), completed=int(row["completed"]), interrupted=int(row["interrupted"]),
            open_at_end=int(row["open_at_end_of_input"]), active_frames=len(active),
            unknown_frames=sum(f["message"] in UNKNOWN_MESSAGES for f in frames),
            short_gap_frames=sum(f["message"] == "SHORT_GAP" for f in frames),
            recovering_frames=sum(f["session_state"] == "RECOVERING" for f in frames),
            first_active_ms=first_active,
        ))
    return results


def read_labels(path: Path | None) -> dict[str, int]:
    """Only VALIDATED rows count; anything else is ignored and reported."""
    if path is None:
        return {}
    with path.open(newline="", encoding="utf-8") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames != LABEL_COLUMNS:
            raise ValueError(f"Labels must have columns {LABEL_COLUMNS}")
        labels = {}
        for row in reader:
            if row["label_status"] != "VALIDATED":
                continue
            value = int(row["reference_completed_reps"])
            if value < 0:
                raise ValueError("reference_completed_reps must be >= 0")
            labels[row["clip_id"]] = value
    return labels


def by_clip_rows(results: list[ClipMethod], labels: dict[str, int]) -> list[dict[str, object]]:
    b0 = {r.clip_id: r.completed for r in results if r.method_key == "B0"}
    rows = []
    for r in results:
        ref = labels.get(r.clip_id)
        rows.append({
            "clip_id": r.clip_id, "method_key": r.method_key, "method_id": r.method_id,
            "frames": r.frames, "completed": r.completed, "interrupted": r.interrupted,
            "open_at_end_of_input": r.open_at_end,
            "active_frame_ratio": round(r.active_frames / r.frames, 4) if r.frames else 0.0,
            "unknown_frame_ratio": round(r.unknown_frames / r.frames, 4) if r.frames else 0.0,
            "short_gap_frames": r.short_gap_frames, "recovering_frames": r.recovering_frames,
            "first_active_source_ms": r.first_active_ms if r.first_active_ms is not None else "",
            # Difference between methods, NOT an error against ground truth.
            "completed_minus_b0": r.completed - b0[r.clip_id] if r.clip_id in b0 else "",
            "reference_completed_reps": ref if ref is not None else NOT_RUN,
            "count_abs_error": abs(r.completed - ref) if ref is not None else NOT_RUN,
        })
    return rows


def by_method_rows(results: list[ClipMethod], labels: dict[str, int]) -> list[dict[str, object]]:
    rows = []
    for key in dict.fromkeys(r.method_key for r in results):
        group = [r for r in results if r.method_key == key]
        labelled = [r for r in group if r.clip_id in labels]
        errors = [r.completed - labels[r.clip_id] for r in labelled]
        rows.append({
            "method_key": key, "method_id": group[0].method_id, "clips": len(group),
            "completed_total": sum(r.completed for r in group),
            "interrupted_total": sum(r.interrupted for r in group),
            "mean_unknown_frame_ratio": round(mean(r.unknown_frames / r.frames for r in group), 4),
            "labelled_clips": len(labelled),
            "count_mae": round(mean(abs(e) for e in errors), 4) if errors else NOT_RUN,
            "overcount_total": sum(e for e in errors if e > 0) if errors else NOT_RUN,
            "undercount_total": -sum(e for e in errors if e < 0) if errors else NOT_RUN,
        })
    return rows


def write_csv(path: Path, rows: list[dict[str, object]]) -> None:
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("run_dir", type=Path)
    parser.add_argument("--labels", type=Path, default=None, help="CSV: clip_id,reference_completed_reps,label_status")
    args = parser.parse_args(argv)
    results = summarize(args.run_dir)
    labels = read_labels(args.labels)
    clip_rows = by_clip_rows(results, labels)
    method_rows = by_method_rows(results, labels)
    write_csv(args.run_dir / "metrics_by_clip.csv", clip_rows)
    write_csv(args.run_dir / "metrics_by_method.csv", method_rows)
    status = {
        "schema": "b05-metrics-v1",
        "labels_file": str(args.labels) if args.labels else None,
        "validated_label_clips": sorted(labels),
        "count_mae": "COMPUTED" if labels else NOT_RUN,
        "not_run": ALWAYS_NOT_RUN,
        "note": "completed_minus_b0 compares methods only; it is not accuracy.",
    }
    (args.run_dir / "metrics_status.json").write_text(json.dumps(status, indent=2, ensure_ascii=False), encoding="utf-8")
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    for row in method_rows:
        print(row)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
