#!/usr/bin/env python3
"""Pick frames for hand-labelled keypoints (PCK) by a fixed rule, without looking at pose output.

Rule (locked 14/12/2026, before any labelling):
- 5 pilot clips x 20 frames + 2 own right-leg clips x 25 frames = 150 frames.
- Per clip, frames are evenly spaced over [5%, 95%] of the decoded frame count.
- Frame ids are decode-order indices, the same ids as research/pose/replay_pilot.py writes,
  so labels line up with existing frames.jsonl of the Full and Lite runs.

Writes PNG images (Git-ignored, outside the repo by default) and a frames CSV without images.
"""
from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "research" / "pose"))

from replay_pilot import DEFAULT_DATASET, SELECTIONS, SPLIT, pick_pilot  # noqa: E402

# (clip_id, split, frames to pick, observed side)
CLIPS: tuple[tuple[str, str, int, str], ...] = (
    ("subject_001_squat_bad_side", "pilot", 20, "LEFT"),
    ("subject_002_squat_bad_side", "pilot", 20, "LEFT"),
    ("subject_002_squat_good_side", "pilot", 20, "LEFT"),
    ("subject_003_squat_bad_side", "pilot", 20, "LEFT"),
    ("subject_003_squat_good_side", "pilot", 20, "LEFT"),
    ("own_loc_right_01", "own", 25, "RIGHT"),
    ("own_loc_right_02", "own", 25, "RIGHT"),
)
START_FRACTION = 0.05
END_FRACTION = 0.95
FIELDS = ("clip_id", "split", "frame_id", "side", "width_px", "height_px", "image")


def evenly_spaced(frame_count: int, picks: int,
                  start: float = START_FRACTION, end: float = END_FRACTION) -> list[int]:
    """Distinct frame ids spread evenly over [start, end] of the clip; deterministic."""
    if frame_count <= 0 or picks <= 0:
        raise ValueError("frame_count and picks must be positive")
    first = int(round(start * (frame_count - 1)))
    last = int(round(end * (frame_count - 1)))
    if last - first + 1 < picks:
        raise ValueError("clip too short for the requested number of frames")
    if picks == 1:
        return [first]
    step = (last - first) / (picks - 1)
    return [int(round(first + i * step)) for i in range(picks)]


def decode_selected(clip: Path, wanted: set[int]) -> dict[int, object]:
    import av  # imported lazily so unit tests run without PyAV

    images = {}
    with av.open(str(clip)) as container:
        stream = container.streams.video[0]
        for index, frame in enumerate(container.decode(stream)):
            if index in wanted:
                images[index] = frame.to_image()
    return images


def count_frames(clip: Path) -> int:
    import av

    with av.open(str(clip)) as container:
        return sum(1 for _ in container.decode(container.streams.video[0]))


def run(output_dir: Path, frames_csv: Path, pilot_root: Path, own_root: Path) -> int:
    output_dir.mkdir(parents=True, exist_ok=False)
    rows = []
    for clip_id, split, picks, side in CLIPS:
        root = own_root if split == "own" else pilot_root
        clip, _, _ = pick_pilot(clip_id, root, SELECTIONS[split], SPLIT, split)
        ids = evenly_spaced(count_frames(clip), picks)
        images = decode_selected(clip, set(ids))
        for frame_id in ids:
            image = images[frame_id]
            name = f"{clip_id}_{frame_id:05d}.png"
            image.save(output_dir / name)
            rows.append({"clip_id": clip_id, "split": split, "frame_id": frame_id, "side": side,
                         "width_px": image.width, "height_px": image.height, "image": name})
    with frames_csv.open("x", encoding="utf-8", newline="") as target:
        writer = csv.DictWriter(target, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows(rows)
    return len(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, required=True, help="New directory for PNG frames")
    parser.add_argument("--frames-csv", type=Path, required=True, help="New CSV listing the chosen frames")
    parser.add_argument("--pilot-root", type=Path, default=DEFAULT_DATASET,
                        help="Multi-View 'Dataset Subject-wise' folder (default assumes the main checkout)")
    parser.add_argument("--own-root", type=Path, required=True, help="Folder holding prepared own clips")
    args = parser.parse_args(argv)
    count = run(args.output_dir, args.frames_csv, args.pilot_root, args.own_root)
    print(f"wrote {count} frames")
    return 0


if __name__ == "__main__":
    sys.exit(main())
