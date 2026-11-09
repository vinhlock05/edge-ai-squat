#!/usr/bin/env python3
"""Summarize recorded app-clock trace pairs; never infers sensor or display latency."""
from __future__ import annotations

import argparse
import csv
import json
import sys
from collections import Counter, defaultdict
from pathlib import Path

COLUMNS = {
    "instance_id", "frame_id", "lifecycle_epoch", "stage", "app_elapsed_realtime_ns",
    "source_timestamp_ns", "source_timebase", "width_px", "height_px", "rotation_degrees", "reason",
}
STAGES = {
    "CAMERA_INGRESS", "CAMERA_DROPPED", "POSE_ADMITTED", "POSE_DROPPED", "POSE_START", "POSE_END",
    "POSE_CALLBACK", "UI_QUEUED", "UI_APPLIED", "UI_DROPPED",
}
REASONS = {"NONE", "BUSY", "GLOBAL_BUSY", "STALE", "CLOSED", "PENDING", "ERROR"}


def percentile_nearest_rank(values_ns: list[int], percent: int) -> float | None:
    """Return milliseconds; nearest rank is ceil(p/100*n), one-indexed."""
    if not values_ns:
        return None
    if not 1 <= percent <= 100:
        raise ValueError("percent must be between 1 and 100")
    ordered = sorted(values_ns)
    return ordered[(percent * len(ordered) + 99) // 100 - 1] / 1_000_000


def read_events(path: Path) -> tuple[dict, int, int, list[str]]:
    frames = defaultdict(list)
    malformed = rows = 0
    warnings = []
    with path.open("r", newline="", encoding="utf-8-sig") as file:
        reader = csv.DictReader(file, strict=True)
        if reader.fieldnames is None or len(reader.fieldnames) != len(set(reader.fieldnames)) or not COLUMNS.issubset(reader.fieldnames):
            raise ValueError("events.csv is missing required columns or has duplicate columns")
        try:
            for row in reader:
                rows += 1
                try:
                    if None in row or any(value is None for value in row.values()):
                        raise ValueError("malformed row")
                    instance, frame, epoch, timestamp = (int(row[key]) for key in (
                        "instance_id", "frame_id", "lifecycle_epoch", "app_elapsed_realtime_ns"))
                    if min(instance, frame, epoch, timestamp) < 0 or row["stage"] not in STAGES or row["reason"] not in REASONS:
                        raise ValueError("invalid field")
                    frames[(instance, frame)].append((row["stage"], timestamp, epoch, row["reason"]))
                except (ValueError, TypeError):
                    malformed += 1
                    # If an unusable row can still be tied to a frame, poison that
                    # frame instead of calculating a pair from its remaining rows.
                    try:
                        key = (int(row["instance_id"]), int(row["frame_id"]))
                        if min(key) >= 0:
                            frames[key].append(("INVALID_ROW", 0, 0, "ERROR"))
                    except (ValueError, TypeError, KeyError):
                        pass
        except csv.Error:
            malformed += 1
            warnings.append("events_csv_parse_error")
    if malformed:
        warnings.append("malformed_event_rows")
    return frames, rows, malformed, warnings


def read_summary(path: Path, event_rows: int) -> tuple[dict | None, list[str]]:
    if not path.is_file():
        return None, ["summary_missing_run_may_be_incomplete"]
    try:
        with path.open("r", newline="", encoding="utf-8-sig") as file:
            reader = csv.DictReader(file, strict=True)
            rows = list(reader)
        if len(rows) != 1 or None in rows[0] or any(value is None for value in rows[0].values()):
            raise ValueError("invalid summary rows")
        row = rows[0]
        fields = ("offered", "written", "dropped_full", "failed_writes", "pending")
        counts = {key: int(row[key]) for key in fields}
        if any(value < 0 for value in counts.values()) or row["writer_failed"].lower() not in {"true", "false"}:
            raise ValueError("invalid summary values")
        counts["writer_failed"] = row["writer_failed"].lower() == "true"
    except (OSError, ValueError, KeyError, TypeError, csv.Error):
        return None, ["summary_invalid_run_may_be_incomplete"]
    warnings = []
    if counts["writer_failed"] or counts["failed_writes"] or counts["pending"]:
        warnings.append("writer_failed_or_pending_events")
    if counts["dropped_full"]:
        warnings.append("trace_queue_dropped_events")
    if counts["written"] != event_rows:
        warnings.append("written_count_does_not_match_event_rows")
    if counts["offered"] != counts["written"] + counts["dropped_full"] + counts["failed_writes"] + counts["pending"]:
        warnings.append("summary_counts_inconsistent")
    return counts, warnings


def summarize_pairs(frames: dict, start: str, end: str) -> dict:
    exclusions: Counter[str] = Counter()
    durations = []
    for events in frames.values():
        if any(stage == "INVALID_ROW" for stage, _, _, _ in events):
            exclusions["invalid_event_row"] += 1
            continue
        by_stage = defaultdict(list)
        for stage, timestamp, epoch, reason in events:
            by_stage[stage].append((timestamp, epoch, reason))
        if any(len(items) != 1 for items in by_stage.values()):
            exclusions["duplicate_stage"] += 1
            continue
        if len({epoch for _, _, epoch, _ in events}) != 1:
            exclusions["conflicting_epoch"] += 1
            continue
        starts, ends = by_stage.get(start, []), by_stage.get(end, [])
        if not starts and not ends:
            exclusions["missing_both"] += 1
            continue
        if not starts:
            exclusions["missing_start"] += 1
            continue
        if not ends:
            exclusions["missing_end_including_right_censored"] += 1
            continue
        first, last = starts[0], ends[0]
        if first[2] != "NONE" or last[2] != "NONE":
            exclusions["endpoint_error_or_drop"] += 1
            continue
        if last[0] < first[0]:
            exclusions["non_monotonic_app_clock"] += 1
            continue
        durations.append(last[0] - first[0])
    return {
        "start": start, "end": end, "total_distinct_frames_observed": len(frames),
        "complete_pairs": len(durations), "excluded": dict(sorted(exclusions.items())),
        "p50_ms": percentile_nearest_rank(durations, 50),
        "p95_ms": percentile_nearest_rank(durations, 95),
        "percentile_method": "nearest_rank_ceil_p_times_n_over_100",
    }


def summarize(run_dir: Path) -> dict:
    frames, rows, malformed, warnings = read_events(run_dir / "events.csv")
    summary, summary_warnings = read_summary(run_dir / "summary.csv", rows)
    warnings.extend(summary_warnings)
    return {
        "schema": "pose-trace-summary-v1", "event_rows": rows,
        "malformed_rows": malformed, "distinct_frames_observed": len(frames),
        "recorder_summary": summary, "warnings": warnings,
        "limitations": [
            "Time pairs use app elapsedRealtime only; source camera timestamps are not subtracted.",
            "UI_APPLIED is a Compose state update, not physical display presentation.",
            "POSE_START to POSE_END approximates detectForVideo wall time including start-marker instrumentation overhead; it is not neural core inference time.",
            "Missing endpoints include right-censored events; stage loss and frame loss can bias percentiles.",
            "Frame counts cover recorded events, not all camera sensor frames.",
        ],
        "metrics": {
            "camera_ingress_to_ui_state": summarize_pairs(frames, "CAMERA_INGRESS", "UI_APPLIED"),
            "pose_detect_wall_time": summarize_pairs(frames, "POSE_START", "POSE_END"),
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_dir", type=Path, help="Run directory with events.csv and optional summary.csv")
    args = parser.parse_args()
    try:
        print(json.dumps(summarize(args.run_dir), ensure_ascii=True, indent=2))
    except (OSError, ValueError, csv.Error) as exc:
        message = f"Trace could not be summarized: {type(exc).__name__}: {exc}"
        print(message.encode("ascii", "backslashreplace").decode("ascii"), file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())