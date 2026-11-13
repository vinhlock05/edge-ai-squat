#!/usr/bin/env python3
"""Xem video pilot gốc và ghi nhãn thủ công; không đọc pose/dự đoán."""
from __future__ import annotations

import csv
import importlib
import queue
import random
import re
import time
import tkinter as tk
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tkinter import messagebox, ttk

from PIL import Image, ImageTk

ROOT = Path(__file__).resolve().parents[2]
PILOT_MANIFEST = ROOT / "experiments" / "protocols" / "pilot_multiview_selection.csv"

# Values are protocol keys; Vietnamese labels are only presentation.
KINDS = {
    "Pha": ("PHASE", {"Đứng": "STANDING", "Đi xuống": "DESCENDING", "Đáy / đổi hướng": "BOTTOM", "Đi lên": "ASCENDING", "Không rõ": "UNKNOWN"}),
    "Chu kỳ": ("REPETITION", {"Hoàn thành": "COMPLETED", "Gián đoạn": "INTERRUPTED", "Không rõ": "UNKNOWN"}),
    "Quan sát": ("FLAG", {"Bị che": "OCCLUDED", "Ra khỏi khung": "OUT_OF_FRAME", "Không rõ người tập": "PERSON_AMBIGUOUS", "Góc nhìn không rõ": "VIEW_UNCLEAR", "Khác": "OTHER", "Không rõ": "UNKNOWN"}),
    "Ghi chú": ("NOTE", {"Không rõ / ghi chú": "UNKNOWN"}),
}


def pilot_choices(manifest: Path = PILOT_MANIFEST, rng: random.Random | None = None) -> dict[str, str]:
    """Stable hash aliases let independent annotators select the same blinded clip."""
    with manifest.open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream))
    clips = []
    for row in rows:
        if row.get("usage") != "pilot":
            continue
        digest = row.get("sha256", "").lower()
        if not re.fullmatch(r"[0-9a-f]{64}", digest):
            raise ValueError("Manifest pilot thiếu hash hợp lệ")
        clips.append((f"Pilot {digest[:8].upper()}", Path(row["relativePath"]).stem))
    if not clips or len({clip for _, clip in clips}) != len(clips) or len({alias for alias, _ in clips}) != len(clips):
        raise ValueError("Danh sách clip pilot thiếu hoặc trùng mã")
    (rng or random.SystemRandom()).shuffle(clips)
    return dict(clips)


def timestamp_text(ms: int) -> str:
    if ms < 0:
        raise ValueError("timestamp must be non-negative")
    minutes, remainder = divmod(ms, 60_000)
    seconds, millis = divmod(remainder, 1000)
    return f"{minutes:02d}:{seconds:02d}.{millis:03d}"


def playback_delay_ms(anchor_wall: float, anchor_video_ms: int, next_video_ms: int, now: float) -> int:
    """Schedule by video PTS, processing every decoded frame even if playback lags."""
    if next_video_ms <= anchor_video_ms:
        raise ValueError("timestamps must increase")
    due = anchor_wall + (next_video_ms - anchor_video_ms) / 1000.0
    return max(0, round((due - now) * 1000))


def annotation_error_message(error: Exception) -> str:
    """Translate only known validation errors; never echo a source path or clip ID."""
    text = str(error)
    known = {
        "overlapping PHASE intervals": "Các khoảng pha đang chồng lên nhau; hãy điều chỉnh lại.",
        "overlapping REPETITION intervals": "Các khoảng chu kỳ đang chồng lên nhau; hãy điều chỉnh lại.",
        "completed repetition cannot overlap an explicit UNKNOWN phase or observation flag":
            "Chu kỳ hoàn thành đang chồng khoảng pha không rõ hoặc cờ quan sát; hãy kiểm tra lại.",
        "UNKNOWN, INTERRUPTED and OTHER require a manually entered reason":
            "Nhãn không rõ, gián đoạn hoặc khác cần ghi lý do do người gán tự nhập.",
        "note cannot begin with a spreadsheet formula": "Ghi chú không được bắt đầu bằng =, +, - hoặc @.",
        "note must be a single line of at most 500 characters": "Ghi chú cần một dòng, tối đa 500 ký tự.",
        "annotation frame range invalid": "Khoảng frame không hợp lệ; hãy chọn lại đầu và cuối.",
        "cycle_id must be unique within the annotation run": "Mã chu kỳ bị trùng; mỗi chu kỳ cần một mã riêng.",
        "phase cycle_id must reference a repetition in the run": "Pha đang liên kết mã chưa có trong danh sách chu kỳ.",
        "linked phase must lie within its repetition": "Khoảng pha liên kết phải nằm trọn trong chu kỳ tương ứng.",
        "cycle_id is supported only for PHASE and REPETITION": "Mã chu kỳ chỉ dùng cho mục pha và chu kỳ.",
    }
    if text.startswith("annotator_id must"):
        return "Mã người gán chỉ dùng chữ không dấu, số, _ hoặc - (tối đa 64 ký tự)."
    if text.startswith("protocol_version must"):
        return "Phiên bản hướng dẫn chỉ dùng chữ không dấu, số, _ hoặc - (tối đa 64 ký tự)."
    return known.get(text, "Không lưu được; kiểm tra dữ liệu, video và quyền ghi. Nhãn trong màn hình vẫn còn.")


class PilotViewer:
    def __init__(self, root: tk.Tk, backend, choices: dict[str, str]):
        self.root, self.backend, self.choices = root, backend, choices
        self.worker = ThreadPoolExecutor(max_workers=1, thread_name_prefix="pilot-video")
        self.done: queue.Queue = queue.Queue()
        self.reader = None
        self.active_clip = None
        self.generation = 0
        self.decoding = False
        self.pending_index = None
        self.displayed_index = None
        self.start_frame = None
        self.end_frame = None
        self.entries = []
        self.unsaved = False
        self.saving = False
        self.closed = False
        self.playing = False
        self.play_timer = None
        self.play_anchor_wall = 0.0
        self.play_anchor_ms = 0
        self.photo = None
        self._setting_slider = False
        self.clip_var = tk.StringVar(value=next(iter(choices), ""))
        self.annotator_var = tk.StringVar()
        self.protocol_var = tk.StringVar()
        self.kind_var = tk.StringVar(value="Pha")
        self.label_var = tk.StringVar(value="")
        self.cycle_var = tk.StringVar()
        self.note_var = tk.StringVar()
        self.status_var = tk.StringVar(value="Chọn clip pilot và nhấn Mở clip.")
        self.position_var = tk.StringVar(value="Chưa mở clip")
        self.active_clip_var = tk.StringVar(value="Đang xem: chưa mở clip")
        self.range_var = tk.StringVar(value="Chưa chọn đầu và cuối khoảng")
        self._build()
        root.protocol("WM_DELETE_WINDOW", self.close)
        root.after(30, self._drain)

    def _build(self) -> None:
        self.root.title("Gán nhãn pilot từ video gốc")
        self.root.geometry("1100x760")
        self.root.minsize(800, 560)
        container = ttk.Frame(self.root, padding=10)
        container.pack(fill="both", expand=True)
        top = ttk.Frame(container)
        top.pack(fill="x")
        ttk.Label(top, text="Clip:").pack(side="left")
        self.clip_combo = ttk.Combobox(top, textvariable=self.clip_var, values=list(self.choices), state="readonly", width=15)
        self.clip_combo.pack(side="left", padx=6)
        self.clip_combo.bind("<<ComboboxSelected>>", self._selection_changed)
        ttk.Button(top, text="Mở clip", command=self.open_clip).pack(side="left")
        ttk.Label(top, textvariable=self.active_clip_var).pack(side="left", padx=14)

        body = ttk.Frame(container)
        body.pack(fill="both", expand=True, pady=8)
        video = ttk.Frame(body)
        video.pack(side="left", fill="both", expand=True)
        self.canvas = tk.Canvas(video, background="#15191e", highlightthickness=0)
        self.canvas.pack(fill="both", expand=True)
        self.canvas.bind("<Configure>", self._redraw)
        self.slider = ttk.Scale(video, from_=0, to=1, orient="horizontal", command=self._slider_moved)
        self.slider.pack(fill="x", pady=(8, 2))
        ttk.Label(video, textvariable=self.position_var).pack(anchor="w")
        ttk.Label(video, text="Phát theo PTS, có thể chậm khi giải mã. Không dùng tốc độ nhìn thấy để gán C2.").pack(anchor="w")
        controls = ttk.Frame(video)
        controls.pack(fill="x", pady=4)
        for text, amount in (("« 10 frame", -10), ("‹ 1 frame", -1)):
            ttk.Button(controls, text=text, command=lambda n=amount: self.step(n)).pack(side="left", padx=(0, 4))
        self.play_button = ttk.Button(controls, text="Phát", command=self.toggle_play)
        self.play_button.pack(side="left", padx=4)
        for text, amount in (("1 frame ›", 1), ("10 frame »", 10)):
            ttk.Button(controls, text=text, command=lambda n=amount: self.step(n)).pack(side="left", padx=4)

        side = ttk.Frame(body, width=340)
        side.pack(side="right", fill="y", padx=(12, 0))
        side.pack_propagate(False)
        ttk.Label(side, text="Đánh dấu khoảng đang xem", font=("Segoe UI", 11, "bold")).pack(anchor="w")
        mark = ttk.Frame(side)
        mark.pack(fill="x", pady=4)
        ttk.Button(mark, text="Lấy frame đầu", command=lambda: self.mark("start")).pack(side="left", expand=True, fill="x", padx=(0, 4))
        ttk.Button(mark, text="Lấy frame cuối", command=lambda: self.mark("end")).pack(side="left", expand=True, fill="x")
        ttk.Label(side, textvariable=self.range_var, wraplength=330).pack(anchor="w", pady=4)
        ttk.Label(side, text="Loại nhãn").pack(anchor="w")
        kind = ttk.Combobox(side, textvariable=self.kind_var, values=list(KINDS), state="readonly")
        kind.pack(fill="x")
        kind.bind("<<ComboboxSelected>>", self._kind_changed)
        ttk.Label(side, text="Nội dung").pack(anchor="w", pady=(5, 0))
        self.label_combo = ttk.Combobox(side, textvariable=self.label_var, values=list(KINDS["Pha"][1]), state="readonly")
        self.label_combo.pack(fill="x")
        ttk.Label(side, text="Mã chu kỳ (tự nhập; ví dụ R01)").pack(anchor="w", pady=(5, 0))
        ttk.Entry(side, textvariable=self.cycle_var).pack(fill="x")
        ttk.Label(side, text="Chu kỳ bắt buộc có mã; pha có thể nhập cùng mã để liên kết.", wraplength=330).pack(anchor="w")
        ttk.Label(side, text="Ghi chú (không ghi tên/thông tin cá nhân)").pack(anchor="w", pady=(5, 0))
        ttk.Entry(side, textvariable=self.note_var).pack(fill="x")
        ttk.Button(side, text="Thêm vào danh sách", command=self.add_row).pack(fill="x", pady=6)
        self.rows = tk.Listbox(side, height=9, exportselection=False)
        self.rows.pack(fill="both", expand=True)
        ttk.Button(side, text="Xóa mục đang chọn", command=self.remove_row).pack(fill="x", pady=4)
        ttk.Label(side, text="Mã người gán (mã giả)").pack(anchor="w")
        ttk.Entry(side, textvariable=self.annotator_var).pack(fill="x")
        ttk.Label(side, text="Phiên bản hướng dẫn gán nhãn").pack(anchor="w", pady=(5, 0))
        ttk.Entry(side, textvariable=self.protocol_var).pack(fill="x")
        ttk.Button(side, text="Lưu bản nhãn riêng", command=self.save).pack(fill="x", pady=8)
        ttk.Label(side, text="C1/C2 chưa mở: mục tiêu chưa được khóa.", wraplength=330).pack(anchor="w")
        ttk.Label(container, textvariable=self.status_var, wraplength=1050).pack(fill="x")

    def _kind_changed(self, _event=None) -> None:
        values = list(KINDS[self.kind_var.get()][1])
        self.label_combo.configure(values=values)
        self.label_var.set("")
        self.cycle_var.set("")

    def _selection_changed(self, _event=None) -> None:
        if self.reader is not None and self.clip_var.get() != self.active_clip:
            self.pause()
            self.status_var.set("Bạn vừa chọn clip khác. Bấm Mở clip; video đang hiển thị vẫn thuộc clip đang xem.")

    def _submit(self, operation, callback) -> None:
        future = self.worker.submit(operation)
        future.add_done_callback(lambda result: self.done.put((result, callback)))

    def _drain(self) -> None:
        if self.closed:
            return
        while True:
            try:
                future, callback = self.done.get_nowait()
            except queue.Empty:
                break
            try:
                value = future.result()
            except Exception as error:
                try:
                    callback(None, error)
                except Exception:
                    self.status_var.set("Có lỗi hiển thị; hãy mở lại clip. Không có nhãn tự động được tạo.")
            else:
                try:
                    callback(value, None)
                except Exception:
                    self.status_var.set("Có lỗi hiển thị; hãy mở lại clip. Không có nhãn tự động được tạo.")
        self.root.after(30, self._drain)

    def open_clip(self) -> None:
        if self.saving:
            return
        if self.unsaved and not messagebox.askyesno("Chưa lưu", "Danh sách nhãn chưa lưu. Bỏ danh sách và mở clip khác?"):
            return
        name = self.clip_var.get()
        if name not in self.choices:
            messagebox.showerror("Clip", "Hãy chọn clip pilot.")
            return
        self.pause()
        self.generation += 1
        generation, previous = self.generation, self.reader
        self.reader = None
        self.active_clip = None
        self.active_clip_var.set("Đang xem: chưa mở clip")
        self.displayed_index = self.start_frame = self.end_frame = None
        self.pending_index = None
        self.entries.clear()
        self.rows.delete(0, "end")
        self.unsaved = False
        self.position_var.set("Đang mở clip…")
        self.range_var.set("Chưa chọn đầu và cuối khoảng")
        self.status_var.set("Đang đọc video gốc; lần mở đầu có thể mất một lúc.")
        self.canvas.delete("all")
        self._display_image = None

        def load():
            if previous is not None:
                previous.close()
            video = self.backend.open_pilot(self.choices[name])
            if self.closed:
                video.close()
                return None
            return video

        def loaded(video, error):
            if generation != self.generation:
                if video is not None:
                    self._submit(video.close, lambda *_: None)
                return
            if error is not None or video is None:
                self.status_var.set("Không mở được clip. Kiểm tra video, hash và môi trường trong hướng dẫn.")
                return
            self.reader = video
            self.active_clip = name
            self.active_clip_var.set(f"Đang xem: {name}")
            self.slider.configure(to=max(0, video.frame_count - 1))
            self.status_var.set("Đã mở video gốc. Dừng phát trước khi lấy mốc nhãn.")
            self._request_frame(0)

        self._submit(load, loaded)

    def _request_frame(self, index: int) -> None:
        if self.reader is None:
            return
        index = max(0, min(index, self.reader.frame_count - 1))
        self.pending_index = index
        if self.decoding:
            return
        self._start_decode()

    def _start_decode(self) -> None:
        if self.reader is None or self.pending_index is None:
            return
        index, self.pending_index = self.pending_index, None
        video, generation = self.reader, self.generation
        self.decoding = True
        def decode():
            return index, video.frame_info(index), video.get_frame(index)
        def decoded(result, error):
            self.decoding = False
            if generation == self.generation and self.reader is video:
                if error is not None:
                    self.pause()
                    self.status_var.set("Không đọc được frame; clip không được gán nhãn tự động.")
                elif self.pending_index is None:
                    frame_index, info, picture = result
                    self.displayed_index = frame_index
                    self._display_image = picture
                    self._redraw()
                    self._setting_slider = True
                    try:
                        self.slider.set(frame_index)
                    finally:
                        self._setting_slider = False
                    self.position_var.set(f"Frame {frame_index + 1}/{video.frame_count} · {timestamp_text(info.relative_ms)} · PTS {info.pts}")
                    if self.playing:
                        self._schedule_next()
            if self.pending_index is not None:
                self._start_decode()
        self._submit(decode, decoded)

    def _redraw(self, _event=None) -> None:
        picture = getattr(self, "_display_image", None)
        if picture is None:
            return
        width, height = max(1, self.canvas.winfo_width()), max(1, self.canvas.winfo_height())
        frame = picture.copy()
        frame.thumbnail((width, height), Image.Resampling.LANCZOS)
        self.photo = ImageTk.PhotoImage(frame, master=self.root)
        self.canvas.delete("all")
        self.canvas.create_image(width // 2, height // 2, image=self.photo)

    def _slider_moved(self, value: str) -> None:
        if self._setting_slider or self.reader is None:
            return
        self.pause()
        self._request_frame(round(float(value)))

    def step(self, amount: int) -> None:
        self.pause()
        if self.displayed_index is not None:
            self._request_frame(self.displayed_index + amount)

    def pause(self) -> None:
        # A frame already being decoded for playback must not appear after pause.
        if self.playing:
            self.generation += 1
            self.pending_index = None
        self.playing = False
        if self.play_timer is not None:
            self.root.after_cancel(self.play_timer)
            self.play_timer = None
        self.play_button.configure(text="Phát")

    def toggle_play(self) -> None:
        if self.playing:
            self.pause()
            return
        if self.reader is None or self.displayed_index is None or self.decoding:
            return
        if self.displayed_index >= self.reader.frame_count - 1:
            self.status_var.set("Đã tới cuối clip; lùi frame để phát lại.")
            return
        self.playing = True
        self.play_button.configure(text="Dừng")
        self.play_anchor_wall = time.monotonic()
        self.play_anchor_ms = self.reader.frame_info(self.displayed_index).relative_ms
        self._schedule_next()

    def _schedule_next(self) -> None:
        if not self.playing or self.reader is None or self.displayed_index is None:
            return
        index = self.displayed_index + 1
        if index >= self.reader.frame_count:
            self.pause()
            return
        info = self.reader.frame_info(index)
        try:
            now = time.monotonic()
            due = self.play_anchor_wall + (info.relative_ms - self.play_anchor_ms) / 1000.0
            delay = playback_delay_ms(self.play_anchor_wall, self.play_anchor_ms, info.relative_ms, now)
            if now - due > 0.2:
                self.status_var.set("Đang phát chậm so với PTS. Dùng timestamp hiển thị, không dùng tốc độ cảm nhận để gán C2.")
        except ValueError:
            self.pause()
            self.status_var.set("Timestamp video không hợp lệ; không thể phát.")
            return
        self.play_timer = self.root.after(delay, lambda: self._request_frame(index))

    def mark(self, which: str) -> None:
        if self.saving or self.clip_var.get() != self.active_clip or self.playing or self.decoding or self.pending_index is not None or self.displayed_index is None:
            messagebox.showinfo("Chọn mốc", "Hãy dừng phát và chờ frame hiển thị trước khi lấy mốc.")
            return
        if which == "start":
            self.start_frame = self.displayed_index
        else:
            self.end_frame = self.displayed_index
        start = "chưa chọn" if self.start_frame is None else str(self.start_frame + 1)
        end = "chưa chọn" if self.end_frame is None else str(self.end_frame + 1)
        self.range_var.set(f"Frame đầu: {start} · Frame cuối: {end} (bao gồm hai đầu)")

    def add_row(self) -> None:
        if self.saving or self.clip_var.get() != self.active_clip or self.reader is None or self.playing or self.decoding or self.start_frame is None or self.end_frame is None:
            messagebox.showinfo("Nhãn", "Dừng phát và chọn cả frame đầu lẫn frame cuối.")
            return
        if self.start_frame > self.end_frame:
            messagebox.showerror("Khoảng nhãn", "Frame cuối phải từ frame đầu trở đi.")
            return
        kind, options = KINDS[self.kind_var.get()]
        if self.label_var.get() not in options:
            messagebox.showerror("Nhãn", "Hãy chủ động chọn nội dung nhãn.")
            return
        note = self.note_var.get().strip()
        label = options[self.label_var.get()]
        cycle_id = self.cycle_var.get().strip()
        if kind == "REPETITION" and not cycle_id:
            messagebox.showerror("Mã chu kỳ", "Hãy tự nhập mã cho chu kỳ, ví dụ R01.")
            return
        if cycle_id and (kind not in {"PHASE", "REPETITION"} or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,63}", cycle_id)):
            messagebox.showerror("Mã chu kỳ", "Mã chỉ dùng cho pha/chu kỳ, gồm chữ không dấu, số, _ hoặc - (tối đa 64 ký tự).")
            return
        if (label in {"UNKNOWN", "INTERRUPTED"} or (kind == "FLAG" and label == "OTHER")) and not note:
            messagebox.showerror("Ghi chú", "Nhãn không rõ, gián đoạn hoặc khác cần lý do do bạn tự nhập.")
            return
        row = self.backend.AnnotationRow(kind, self.start_frame, self.end_frame, label, note, cycle_id)
        self.entries.append(row)
        suffix = f" · {cycle_id}" if cycle_id else ""
        self.rows.insert("end", f"{self.start_frame + 1}–{self.end_frame + 1} · {self.kind_var.get()} · {self.label_var.get()}{suffix}")
        self.unsaved = True
        self.note_var.set("")
        self.status_var.set("Đã thêm mục vào bộ nhớ; chưa lưu ra file.")

    def remove_row(self) -> None:
        if self.saving:
            return
        selected = self.rows.curselection()
        if selected:
            index = selected[0]
            self.rows.delete(index)
            self.entries.pop(index)
            self.unsaved = True

    def save(self) -> None:
        if self.clip_var.get() != self.active_clip or self.reader is None or not self.entries or self.saving:
            messagebox.showinfo("Lưu nhãn", "Mở clip và thêm ít nhất một mục trước khi lưu.")
            return
        annotator, protocol = self.annotator_var.get().strip(), self.protocol_var.get().strip()
        if not annotator or not protocol:
            messagebox.showerror("Lưu nhãn", "Cần mã người gán và phiên bản hướng dẫn.")
            return
        self.pause()
        self.saving = True
        self.clip_combo.configure(state="disabled")
        video, rows = self.reader, list(self.entries)
        self.status_var.set("Đang lưu một bản nhãn riêng…")
        def write():
            self.backend.validate_annotations(rows, video.frame_count)
            run = self.backend.AnnotationRun.create(video, annotator, protocol)
            return run.save(rows)
        def saved(path, error):
            self.saving = False
            self.clip_combo.configure(state="readonly")
            if error is not None:
                self.status_var.set(annotation_error_message(error))
                return
            self.unsaved = False
            self.status_var.set("Đã lưu bản nhãn riêng. Lần lưu tiếp theo sẽ tạo bản mới, không ghi đè.")
            # Do not expose source filenames/quality through the output path.
            messagebox.showinfo("Đã lưu", "Đã tạo bản nhãn riêng. Bạn có thể tiếp tục xem hoặc đóng công cụ.")
        self._submit(write, saved)

    def close(self) -> None:
        if self.saving:
            messagebox.showinfo("Đang lưu", "Vui lòng chờ lưu xong trước khi đóng.")
            return
        if self.unsaved and not messagebox.askyesno("Chưa lưu", "Có nhãn chưa lưu. Bạn muốn đóng và bỏ các nhãn này?"):
            return
        self.pause()
        self.closed = True
        reader = self.reader
        if reader is not None:
            self.worker.submit(reader.close)
        self.worker.shutdown(wait=False)
        self.root.destroy()


def main() -> int:
    backend = importlib.import_module("pilot_core")
    choices = pilot_choices()
    root = tk.Tk()
    PilotViewer(root, backend, choices)
    root.mainloop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
