"""Verify the selected public pilot files and proposed subject split; no video decoding."""

import argparse
import csv
import hashlib
import json
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_DATASET = (
    PROJECT_ROOT.parent
    / "dataset"
    / "A Multi-View Raw Video Dataset of Seven Fitness Ex"
    / "Dataset Subject-wise"
)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset-root", type=Path, default=DEFAULT_DATASET)
    args = parser.parse_args()
    root = args.dataset_root.resolve()
    if not root.is_dir():
        parser.error(f"Dataset Subject-wise directory not found: {root}")

    protocol = PROJECT_ROOT / "experiments" / "protocols"
    split = json.loads((protocol / "multiview_split_proposed.json").read_text(encoding="utf-8"))
    groups = {name: set(split[name]) for name in ("pilot", "development", "test")}
    errors = []
    for group_name, subjects in groups.items():
        if len(subjects) != len(split[group_name]):
            errors.append(f"Duplicate subject within {group_name}")
    if len(set.union(*groups.values())) != sum(map(len, groups.values())):
        errors.append("Subject overlap between pilot, development and test")

    for group_name, subjects in groups.items():
        for subject in sorted(subjects):
            for quality in ("good", "bad"):
                clip = root / subject / "squat" / quality / "side" / f"{subject}_squat_{quality}_side.mp4"
                if not clip.is_file():
                    errors.append(f"Missing {group_name} file: {clip.relative_to(root)}")

    with (protocol / "pilot_multiview_selection.csv").open(encoding="utf-8", newline="") as source:
        rows = list(csv.DictReader(source))
    if len(rows) != 6 or {row["subjectId"] for row in rows} != groups["pilot"]:
        errors.append("Pilot manifest does not match proposed split")
    for row in rows:
        clip = (root / row["relativePath"]).resolve()
        if not clip.is_relative_to(root) or not clip.is_file():
            errors.append(f"Invalid pilot path: {row['relativePath']}")
        elif clip.stat().st_size != int(row["bytes"]) or sha256(clip) != row["sha256"]:
            errors.append(f"Pilot size/hash mismatch: {row['relativePath']}")

    for error in errors:
        print(f"ERROR: {error}")
    if errors:
        return 1
    counts = "/".join(str(len(groups[name])) for name in ("pilot", "development", "test"))
    side_files = sum(len(subjects) for subjects in groups.values()) * 2
    print(f"OK: {len(rows)} pilot file hashes match; {counts} subjects are disjoint; all {side_files} side-view files exist.")
    print("Split remains proposed. Video content and C1/C2 labels were not checked.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
