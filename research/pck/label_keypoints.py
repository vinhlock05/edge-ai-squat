#!/usr/bin/env python3
"""Click hip, knee and ankle of the observed side on each chosen frame (Tkinter, stdlib only).

Keys:  click = place the current joint   x = joint not visible / unsure
       u = undo last joint               Enter = save frame and go on
       q = quit (saved frames are kept; run again to resume)

Labels are appended to a CSV, one row per joint. Coordinates are in original image pixels.
The pose output is never shown, so labels stay independent of Full and Lite.
"""
from __future__ import annotations

import argparse
import csv
import sys
import tkinter as tk
from datetime import datetime, timezone
from pathlib import Path

JOINTS = ("hip", "knee", "ankle")
FIELDS = ("clip_id", "frame_id", "side", "joint", "x_px", "y_px", "status", "annotator", "labelled_at_utc")
MAX_HEIGHT = 1000
COLORS = {"hip": "#ff4d4d", "knee": "#ffd11a", "ankle": "#33ccff"}


def done_frames(labels: Path) -> set[tuple[str, int]]:
    if not labels.exists():
        return set()
    with labels.open(encoding="utf-8", newline="") as source:
        return {(row["clip_id"], int(row["frame_id"])) for row in csv.DictReader(source)}


class Labeller:
    def __init__(self, todo: list[dict], image_dir: Path, labels: Path, annotator: str) -> None:
        self.todo, self.image_dir, self.labels, self.annotator = todo, image_dir, labels, annotator
        self.index, self.points = 0, []
        self.root = tk.Tk()
        self.canvas = tk.Canvas(self.root, highlightthickness=0)
        self.canvas.pack()
        self.status = tk.Label(self.root, font=("Segoe UI", 12), anchor="w")
        self.status.pack(fill="x")
        self.canvas.bind("<Button-1>", self.click)
        for key, action in (("x", self.not_visible), ("u", self.undo), ("<Return>", self.save), ("q", self.quit)):
            self.root.bind(key, lambda _event, act=action: act())
        self.load()

    def load(self) -> None:
        if self.index >= len(self.todo):
            self.quit()
            return
        row = self.todo[self.index]
        self.photo = tk.PhotoImage(file=str(self.image_dir / row["image"]))
        self.scale = max(1, -(-self.photo.height() // MAX_HEIGHT))  # integer downscale only
        self.shown = self.photo.subsample(self.scale) if self.scale > 1 else self.photo
        self.canvas.config(width=self.shown.width(), height=self.shown.height())
        self.points = []
        self.redraw()

    def redraw(self) -> None:
        self.canvas.delete("all")
        self.canvas.create_image(0, 0, image=self.shown, anchor="nw")
        for joint, point in zip(JOINTS, self.points):
            if point is not None:
                x, y = point[0] / self.scale, point[1] / self.scale
                self.canvas.create_oval(x - 5, y - 5, x + 5, y + 5, outline=COLORS[joint], width=3)
        row = self.todo[self.index]
        nxt = JOINTS[len(self.points)] if len(self.points) < len(JOINTS) else "Enter để lưu"
        self.status.config(text=f"{self.index + 1}/{len(self.todo)}  {row['clip_id']} #{row['frame_id']}  "
                                f"chân {row['side']}  →  {nxt}   (x: không thấy, u: hoàn tác, q: thoát)")

    def click(self, event: tk.Event) -> None:
        if len(self.points) < len(JOINTS):
            self.points.append((event.x * self.scale, event.y * self.scale))
            self.redraw()

    def not_visible(self) -> None:
        if len(self.points) < len(JOINTS):
            self.points.append(None)
            self.redraw()

    def undo(self) -> None:
        if self.points:
            self.points.pop()
            self.redraw()

    def save(self) -> None:
        if len(self.points) < len(JOINTS):
            return
        row = self.todo[self.index]
        stamp = datetime.now(timezone.utc).isoformat(timespec="seconds")
        new_file = not self.labels.exists()
        with self.labels.open("a", encoding="utf-8", newline="") as target:
            writer = csv.DictWriter(target, fieldnames=FIELDS)
            if new_file:
                writer.writeheader()
            for joint, point in zip(JOINTS, self.points):
                writer.writerow({"clip_id": row["clip_id"], "frame_id": row["frame_id"], "side": row["side"],
                                 "joint": joint, "x_px": "" if point is None else f"{point[0]:.1f}",
                                 "y_px": "" if point is None else f"{point[1]:.1f}",
                                 "status": "NOT_VISIBLE" if point is None else "LABELLED",
                                 "annotator": self.annotator, "labelled_at_utc": stamp})
        self.index += 1
        self.load()

    def quit(self) -> None:
        self.root.destroy()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--frames-csv", type=Path, required=True)
    parser.add_argument("--image-dir", type=Path, required=True)
    parser.add_argument("--labels", type=Path, required=True, help="CSV to append to; resumes if it exists")
    parser.add_argument("--annotator", required=True, help="Short annotator code, e.g. A1")
    parser.add_argument("--only", nargs="*", help="Optional clip ids to label (split the work)")
    args = parser.parse_args(argv)
    with args.frames_csv.open(encoding="utf-8", newline="") as source:
        frames = list(csv.DictReader(source))
    finished = done_frames(args.labels)
    todo = [r for r in frames if (r["clip_id"], int(r["frame_id"])) not in finished
            and (not args.only or r["clip_id"] in args.only)]
    if not todo:
        print("nothing left to label")
        return 0
    Labeller(todo, args.image_dir, args.labels, args.annotator).root.mainloop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
