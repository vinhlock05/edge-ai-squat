"""Prepare a self-recorded phone clip for B01 replay (split "own").

Phone videos usually store their orientation as a display matrix, which replay_pilot.py
rejects on purpose. This writes an upright H.264 copy with the rotation applied to the
pixels (no display matrix, no audio), keeps the source frame times, and appends a
hash-verified row to experiments/protocols/own_side_selection.csv.

The rotation is given explicitly and must be checked on the saved still image; nothing
is inferred from metadata. Clips and stills stay outside the repository.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import re
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
OWN_SELECTION = ROOT / "experiments" / "protocols" / "own_side_selection.csv"
FIELDS = ["subjectId", "exercise", "sourceQuality", "sourceView", "relativePath", "bytes", "sha256",
          "usage", "visualReview", "annotationStatus"]
NAME = re.compile(r"^own_[a-z0-9]{1,20}(_[a-z0-9]{1,20}){0,4}$")


class PrepareError(Exception):
    """Failure that is safe to print without local file paths."""


def check_name(subject: str, clip_name: str) -> None:
    if not NAME.fullmatch(subject):
        raise PrepareError("own_subject_must_match_own_<name>")
    if not NAME.fullmatch(clip_name) or not clip_name.startswith(subject + "_"):
        raise PrepareError("clip_name_must_start_with_subject")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for part in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(part)
    return digest.hexdigest()


def selection_row(subject: str, own_root: Path, clip: Path) -> dict[str, str]:
    return {"subjectId": subject, "exercise": "squat", "sourceQuality": "own", "sourceView": "side",
            "relativePath": clip.resolve().relative_to(own_root.resolve()).as_posix(),
            "bytes": str(clip.stat().st_size), "sha256": sha256_file(clip), "usage": "own",
            "visualReview": "pending_still_check", "annotationStatus": "not_labelled"}


def append_selection(selection: Path, row: dict[str, str]) -> None:
    with selection.open(encoding="utf-8", newline="") as source:
        reader = csv.DictReader(source)
        if reader.fieldnames != FIELDS:
            raise PrepareError("selection_header_mismatch")
        stems = {Path(r["relativePath"]).stem for r in reader}
    if Path(row["relativePath"]).stem in stems:
        raise PrepareError("clip_already_selected")
    with selection.open("a", encoding="utf-8", newline="") as target:
        csv.DictWriter(target, fieldnames=FIELDS, lineterminator="\n").writerow(row)


def rotate_clockwise(rgb: Any, degrees: int) -> Any:
    import numpy as np
    if degrees not in (0, 90, 180, 270):
        raise PrepareError("rotation_must_be_quarter_turn")
    return np.ascontiguousarray(np.rot90(rgb, k=(-degrees // 90) % 4))


def write_upright(source: Path, target: Path, degrees: int, still: Path | None = None) -> dict[str, Any]:
    """Re-encode [source] upright into [target] (must not exist); same frame times, video only."""
    import av
    if target.exists():
        raise PrepareError("target_exists")
    target.parent.mkdir(parents=True, exist_ok=True)
    frames = 0
    with av.open(str(source)) as container:
        if len(container.streams.video) != 1:
            raise PrepareError("expected_exactly_one_video_stream")
        stream = container.streams.video[0]
        with av.open(str(target), "w") as out:  # existence checked above
            encoder = None
            first_pts = None
            middle = (stream.frames or 0) // 2
            for frame in container.decode(stream):
                if frame.pts is None or frame.time_base is None:
                    raise PrepareError("frame_without_pts")
                rgb = rotate_clockwise(frame.to_ndarray(format="rgb24"), degrees)
                if encoder is None:
                    encoder = out.add_stream("libx264", rate=stream.average_rate or 30)
                    encoder.width, encoder.height = int(rgb.shape[1]) // 2 * 2, int(rgb.shape[0]) // 2 * 2
                    encoder.pix_fmt = "yuv420p"
                    encoder.codec_context.time_base = frame.time_base
                    encoder.options = {"crf": "12", "preset": "medium"}
                    first_pts = frame.pts
                rgb = rgb[:encoder.height, :encoder.width]
                if still is not None and frames == middle:
                    from PIL import Image
                    Image.fromarray(rgb).save(still)
                upright = av.VideoFrame.from_ndarray(rgb, format="rgb24")
                upright.pts = frame.pts - first_pts
                upright.time_base = frame.time_base
                out.mux(encoder.encode(upright))
                frames += 1
            if encoder is None:
                raise PrepareError("no_frames")
            out.mux(encoder.encode())
    return {"frames": frames, "width": encoder.width, "height": encoder.height}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--input", type=Path, required=True, help="Phone clip (stays outside the repository)")
    parser.add_argument("--own-root", type=Path, required=True, help="Folder for prepared clips (--dataset-root of replay)")
    parser.add_argument("--subject", required=True, help='e.g. "own_loc"')
    parser.add_argument("--name", required=True, help='Clip id, e.g. "own_loc_right_01"')
    parser.add_argument("--rotation-degrees", type=int, required=True, choices=(0, 90, 180, 270),
                        help="Clockwise rotation that makes the person upright; check the saved still")
    parser.add_argument("--selection", type=Path, default=OWN_SELECTION)
    args = parser.parse_args(argv)
    try:
        check_name(args.subject, args.name)
        own_root = args.own_root.resolve()
        if own_root.is_relative_to(ROOT):
            raise PrepareError("own_root_must_be_outside_the_repository")
        target = own_root / args.subject / "squat" / "side" / f"{args.name}.mp4"
        still = own_root / f"{args.name}_still.png"
        summary = write_upright(args.input, target, args.rotation_degrees, still)
        append_selection(args.selection, selection_row(args.subject, own_root, target))
    except (PrepareError, OSError) as exc:
        print(f"prepare_own_clip failed: {exc.__class__.__name__}: {exc}", file=sys.stderr)
        return 1
    print(f"{args.name}: {summary['frames']} frames {summary['width']}x{summary['height']}; "
          f"check {still.name} is upright, then replay with --split own --clip-id {args.name} --rotation-degrees 0")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
