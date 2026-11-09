#!/usr/bin/env python3
"""ADB resource sampling; this does not measure camera or inference latency."""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import json
import math
import re
import subprocess
import sys
import time
from pathlib import Path

PACKAGE = "vn.edu.se405.edgeaisquat"
ROOT = Path(__file__).resolve().parents[2]
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
PSS = re.compile(r"^\s*TOTAL PSS:\s*([\d,]+)(?:\s|$)", re.MULTILINE)
THERMAL = re.compile(r"^\s*Thermal Status:\s*(\d+)\s*$", re.MULTILINE | re.IGNORECASE)
BATTERY = re.compile(r"^\s*([\w ]+):\s*(.*?)\s*$", re.MULTILINE)
VERSION = re.compile(r"^\s*(versionName|versionCode)=([^\s]+)", re.MULTILINE)


def parse_pss(text: str) -> int | None:
    matches = PSS.findall(text)
    if len(matches) == 1:
        return int(matches[0].replace(",", ""))
    return None


def parse_thermal(text: str) -> int | None:
    matches = THERMAL.findall(text)
    return int(matches[0]) if len(matches) == 1 else None


def parse_battery(text: str) -> dict[str, str]:
    fields = {key.strip().lower(): val for key, val in BATTERY.findall(text)}
    return {key: fields[key] for key in (
        "usb powered", "ac powered", "wireless powered", "status", "level",
        "scale", "temperature", "charge counter",
    ) if key in fields}


def utc_now() -> str:
    return dt.datetime.now(dt.timezone.utc).isoformat()


class AdbError(Exception):
    pass


class Adb:
    def __init__(self, executable: str, timeout: float, serial: str | None = None):
        self.executable, self.timeout, self.serial = executable, timeout, serial

    def call(self, *args: str, target: bool = True) -> tuple[str | None, str | None, int, int]:
        cmd = [self.executable]
        if target and self.serial:
            cmd += ["-s", self.serial]
        cmd += list(args)
        start = time.monotonic_ns()
        try:
            result = subprocess.run(cmd, capture_output=True, text=True,
                                    encoding="utf-8", errors="replace",
                                    timeout=self.timeout, check=False)
            end = time.monotonic_ns()
            if result.returncode:
                return None, "adb_exit_" + str(result.returncode), start, end
            # Even raw evidence must not include the selected device identifier.
            output = result.stdout.replace(self.serial, "[REDACTED]") if self.serial else result.stdout
            return output, None, start, end
        except subprocess.TimeoutExpired:
            return None, "timeout", start, time.monotonic_ns()
        except OSError:
            return None, "adb_unavailable", start, time.monotonic_ns()


def choose_device(adb: Adb, requested: str | None) -> str:
    text, error, _, _ = adb.call("devices", target=False)
    if error or text is None:
        raise AdbError("Không gọi được adb devices: " + str(error))
    entries = []
    for line in text.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2:
            entries.append((parts[0], parts[1]))
    if requested:
        matches = [state for serial, state in entries if serial == requested]
        if matches != ["device"]:
            raise AdbError("Thiết bị chỉ định không kết nối hoặc chưa cấp quyền ADB.")
        return requested
    usable = [serial for serial, state in entries if state == "device"]
    if len(usable) != 1:
        raise AdbError("Cần đúng một thiết bị sẵn sàng; dùng --serial để chọn khi có nhiều máy.")
    return usable[0]


def git_revision() -> dict:
    def git(*args: str) -> str | None:
        try:
            p = subprocess.run(["git", *args], cwd=ROOT, capture_output=True,
                               text=True, timeout=5, check=False)
            return p.stdout.strip() if p.returncode == 0 else None
        except (OSError, subprocess.TimeoutExpired):
            return None
    revision = git("rev-parse", "HEAD")
    dirty = git("status", "--porcelain")
    return {"commit": revision, "dirty": None if dirty is None else bool(dirty)}


def read_metadata(adb: Adb, model_profile: str | None, model_hash: str | None) -> dict:
    def call(*args: str) -> str | None:
        output, _, _, _ = adb.call(*args)
        return output.strip() if output is not None else None
    version = call("shell", "dumpsys", "package", PACKAGE) or ""
    parsed = dict(VERSION.findall(version))
    return {
        "device_model": call("shell", "getprop", "ro.product.model"),
        "android_release": call("shell", "getprop", "ro.build.version.release"),
        "android_api": call("shell", "getprop", "ro.build.version.sdk"),
        "package": PACKAGE,
        "app_version_name": parsed.get("versionName"),
        "app_version_code_raw": parsed.get("versionCode"),
        # Avoid writing the host's installed executable path to shared metadata.
        "adb_version": "\n".join((call("version") or "").splitlines()[:2]) or None,
        "git_checkout": git_revision(),
        "model_profile_supplied_unverified": model_profile,
        "model_sha256_supplied_unverified": model_hash,
    }


FIELDS = [
    "sample_index", "sample_utc", "scheduled_offset_ms", "actual_offset_ms",
    "overrun_ms", "mem_start_host_mono_ns", "mem_end_host_mono_ns",
    "pss_kib", "mem_error", "thermal_start_host_mono_ns",
    "thermal_end_host_mono_ns", "thermal_status", "thermal_error",
    "battery_start_host_mono_ns", "battery_end_host_mono_ns", "usb_powered",
    "ac_powered", "wireless_powered", "battery_status_raw", "battery_level",
    "battery_scale", "battery_temperature_raw", "charge_counter_raw",
    "battery_energy_counter_raw", "battery_error",
]

METRICS = ("pss", "thermal", "battery")


def metric_counts() -> dict:
    return {name: {"attempted": 0, "valid": 0, "failed": 0} for name in METRICS}


def update_metric_counts(counts: dict, row: dict) -> None:
    battery_columns = (
        "usb_powered", "ac_powered", "wireless_powered", "battery_status_raw",
        "battery_level", "battery_scale", "battery_temperature_raw", "charge_counter_raw",
    )
    usable = {
        "pss": row["pss_kib"] is not None and not row["mem_error"],
        "thermal": row["thermal_status"] is not None and not row["thermal_error"],
        "battery": not row["battery_error"] and any(row[key] is not None for key in battery_columns),
    }
    for name, valid in usable.items():
        counts[name]["attempted"] += 1
        counts[name]["valid" if valid else "failed"] += 1


def completed_status(counts: dict) -> str:
    if sum(item["valid"] for item in counts.values()) == 0:
        return "failed"
    if any(item["failed"] for item in counts.values()):
        return "completed_with_errors"
    return "completed"


def summarize_samples(path: Path) -> tuple[int, dict, int]:
    """Rebuild counters from complete CSV records, including after Ctrl+C."""
    counts = metric_counts()
    samples = invalid_records = 0
    with path.open("r", newline="", encoding="utf-8") as file:
        header = file.readline()
        if not header.endswith("\n") or next(csv.reader([header]), []) != FIELDS:
            raise ValueError("invalid CSV header")
        for line in file:
            if not line.endswith("\n"):
                invalid_records += 1
                continue
            try:
                values = next(csv.reader([line]))
            except csv.Error:
                invalid_records += 1
                continue
            if len(values) != len(FIELDS):
                invalid_records += 1
                continue
            row = {key: value if value != "" else None for key, value in zip(FIELDS, values)}
            update_metric_counts(counts, row)
            samples += 1
    return samples, counts, invalid_records


def collect_sample(adb: Adb, raw_dir: Path, index: int, scheduled_ms: int,
                   start_ns: int) -> dict:
    actual_ns = time.monotonic_ns()
    row = {key: None for key in FIELDS}
    row.update(sample_index=index, sample_utc=utc_now(), scheduled_offset_ms=scheduled_ms,
               actual_offset_ms=(actual_ns - start_ns) // 1_000_000,
               overrun_ms=max(0, (actual_ns - start_ns) // 1_000_000 - scheduled_ms))
    commands = (
        ("mem", ("shell", "dumpsys", "meminfo", PACKAGE)),
        ("thermal", ("shell", "dumpsys", "thermalservice")),
        ("battery", ("shell", "dumpsys", "battery")),
    )
    for label, args in commands:
        output, error, started, ended = adb.call(*args)
        row[label + "_start_host_mono_ns"] = started
        row[label + "_end_host_mono_ns"] = ended
        row[label + "_error"] = error
        if output is None:
            continue
        (raw_dir / f"{index:06d}_{label}.txt").write_text(output, encoding="utf-8")
        if label == "mem":
            row["pss_kib"] = parse_pss(output)
            if row["pss_kib"] is None:
                row["mem_error"] = "unavailable_or_unrecognized"
        elif label == "thermal":
            row["thermal_status"] = parse_thermal(output)
            if row["thermal_status"] is None:
                row["thermal_error"] = "unavailable_or_unrecognized"
        else:
            fields = parse_battery(output)
            for source, target in (("usb powered", "usb_powered"), ("ac powered", "ac_powered"),
                                   ("wireless powered", "wireless_powered"), ("status", "battery_status_raw"),
                                   ("level", "battery_level"), ("scale", "battery_scale"),
                                   ("temperature", "battery_temperature_raw"), ("charge counter", "charge_counter_raw")):
                row[target] = fields.get(source)
            if not fields:
                row["battery_error"] = "unavailable_or_unrecognized"
            # dumpsys battery does not expose a standard energy-counter field.
    return row


def atomic_json(path: Path, data: dict) -> None:
    temp = path.with_suffix(".tmp")
    temp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    temp.replace(path)


def run(args: argparse.Namespace) -> int:
    if not SAFE_ID.fullmatch(args.run_id) or not SAFE_ID.fullmatch(args.config_id):
        raise ValueError("run-id và config-id chỉ dùng chữ, số, gạch dưới hoặc gạch ngang.")
    if not math.isfinite(args.duration_s) or not math.isfinite(args.interval_s) or not math.isfinite(args.timeout_s) or min(args.duration_s, args.interval_s, args.timeout_s) < 0.001:
        raise ValueError("Thời lượng, chu kỳ lấy mẫu và timeout phải hữu hạn và ít nhất 0,001 giây.")
    if args.model_sha256 and not re.fullmatch(r"[a-fA-F0-9]{64}", args.model_sha256):
        raise ValueError("model-sha256 phải là 64 ký tự hex.")
    adb = Adb(args.adb, args.timeout_s)
    adb.serial = choose_device(adb, args.serial)
    if any(adb.serial in value for value in
           (args.run_id, args.config_id, args.model_profile or "", args.notes or "")):
        raise ValueError("Không đưa serial thiết bị vào metadata hoặc tên lượt đo.")
    output_root = Path(args.output_dir)
    output_root.mkdir(parents=True, exist_ok=True)
    run_dir = output_root / args.run_id
    run_dir.mkdir(exist_ok=False)
    raw_dir = run_dir / "raw"
    raw_dir.mkdir()
    manifest = {
        "schema": "adb-resource-sampler-v1", "status": "initializing",
        "run_id": args.run_id, "config_id": args.config_id,
        "start_utc": utc_now(), "end_utc": None, "samples": 0,
        "sampling_start_utc": None, "sampling_end_utc": None,
        "duration_s_requested": args.duration_s, "interval_s_requested": args.interval_s,
        "adb_timeout_s": args.timeout_s, "host_clock": "python.time.monotonic_ns",
        "host_clock_scope": "host only; not synchronized to Android camera or app clock",
        "script_sha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        "metadata": {}, "notes_supplied": args.notes, "metric_counts": metric_counts(),
    }
    atomic_json(run_dir / "manifest.json", manifest)
    status = "failed"
    try:
        manifest["metadata"] = read_metadata(adb, args.model_profile, args.model_sha256)
        manifest["status"] = "running"
        atomic_json(run_dir / "manifest.json", manifest)
        with (run_dir / "samples.csv").open("x", newline="", encoding="utf-8") as file:
            writer = csv.DictWriter(file, fieldnames=FIELDS)
            writer.writeheader()
            file.flush()
            manifest["sampling_start_utc"] = utc_now()
            start_ns = time.monotonic_ns()
            deadline_ns = start_ns + int(args.duration_s * 1_000_000_000)
            interval_ns = int(args.interval_s * 1_000_000_000)
            scheduled_ns = start_ns
            while time.monotonic_ns() < deadline_ns:
                now = time.monotonic_ns()
                if now < scheduled_ns:
                    time.sleep((scheduled_ns - now) / 1_000_000_000)
                if time.monotonic_ns() >= deadline_ns:
                    break
                row = collect_sample(adb, raw_dir, manifest["samples"] + 1,
                                     (scheduled_ns - start_ns) // 1_000_000, start_ns)
                writer.writerow(row)
                file.flush()
                manifest["samples"] += 1
                update_metric_counts(manifest["metric_counts"], row)
                scheduled_ns += interval_ns
                # Skip slots already missed: never generate a burst of catch-up samples.
                now = time.monotonic_ns()
                if scheduled_ns <= now:
                    scheduled_ns += ((now - scheduled_ns) // interval_ns + 1) * interval_ns
        status = completed_status(manifest["metric_counts"])
    except KeyboardInterrupt:
        status = "interrupted"
    except Exception as exc:
        # Avoid recording exception text, which may include paths or device IDs.
        manifest["error_type"] = type(exc).__name__
        status = "failed"
    finally:
        csv_path = run_dir / "samples.csv"
        if csv_path.exists():
            try:
                manifest["samples"], manifest["metric_counts"], invalid = summarize_samples(csv_path)
                manifest["invalid_csv_records"] = invalid
                if status in ("completed", "completed_with_errors"):
                    status = completed_status(manifest["metric_counts"])
                    if invalid and status == "completed":
                        status = "completed_with_errors"
            except (OSError, ValueError, csv.Error) as exc:
                manifest["error_type"] = type(exc).__name__
                if status != "interrupted":
                    status = "failed"
        ended = utc_now()
        manifest.update(status=status, end_utc=ended)
        if manifest["sampling_start_utc"] is not None:
            manifest["sampling_end_utc"] = ended
        atomic_json(run_dir / "manifest.json", manifest)
    message = f"{status}: {manifest['samples']} samples in {run_dir}"
    print(message.encode("ascii", "backslashreplace").decode("ascii"))
    return {"completed": 0, "completed_with_errors": 3, "interrupted": 130, "failed": 1}[status]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--config-id", required=True)
    parser.add_argument("--duration-s", type=float, default=600)
    parser.add_argument("--interval-s", type=float, default=5)
    parser.add_argument("--timeout-s", type=float, default=8)
    parser.add_argument("--output-dir", default=str(ROOT / "experiments" / "runs"))
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", help="Chọn máy khi có nhiều thiết bị; không ghi serial vào metadata.")
    parser.add_argument("--model-profile", help="Khai báo thủ công, chưa xác minh trong APK.")
    parser.add_argument("--model-sha256", help="Khai báo thủ công, chưa xác minh trong APK.")
    parser.add_argument("--notes", help="Điều kiện đo không chứa thông tin định danh.")
    try:
        return run(parser.parse_args(argv))
    except (ValueError, FileExistsError, AdbError, OSError) as exc:
        message = f"Lỗi: {type(exc).__name__}: {exc}"
        print(message.encode("ascii", "backslashreplace").decode("ascii"), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
