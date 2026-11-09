#!/usr/bin/env python3
"""Export an opt-in debug run from app-private storage without overwriting logs."""
import argparse
import re
import subprocess
import sys
from pathlib import Path

PACKAGE = "vn.edu.se405.edgeaisquat"
SAFE_RUN = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
FILES = ("metadata.csv", "events.csv", "summary.csv")


def export_run(run_id: str, destination: Path, serial: str | None = None) -> None:
    if not SAFE_RUN.fullmatch(run_id):
        raise ValueError("invalid run ID")
    # Do not create any files until every input is read, including summary.csv.
    files = {}
    for name in FILES:
        cmd = ["adb"] + (["-s", serial] if serial else []) + [
            "exec-out", "run-as", PACKAGE, "cat", f"files/pose-traces/{run_id}/{name}"
        ]
        result = subprocess.run(cmd, capture_output=True, timeout=30, check=False)
        if result.returncode != 0 or not result.stdout:
            raise RuntimeError(f"cannot read {name}; verify debug app, ID, and stopped recorder")
        files[name] = result.stdout
    destination.mkdir(parents=True, exist_ok=False)
    for name, content in files.items():
        with (destination / name).open("xb") as stream:
            stream.write(content)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--destination", type=Path, required=True, help="New directory; must not already exist")
    parser.add_argument("--serial", help="Select a device if multiple are attached; never saved in logs")
    args = parser.parse_args()
    try:
        export_run(args.run_id, args.destination, args.serial)
    except (ValueError, RuntimeError, OSError, subprocess.TimeoutExpired) as error:
        message = f"Export failed: {type(error).__name__}: {error}"
        print(message.encode("ascii", "backslashreplace").decode("ascii"), file=sys.stderr)
        return 1
    message = f"Exported to {args.destination}; data is local and must remain outside Git."
    print(message.encode("ascii", "backslashreplace").decode("ascii"))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())