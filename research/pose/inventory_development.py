#!/usr/bin/env python3
"""Inventory the reviewed proposed development clips; never open test videos.

This is a byte-level inventory, not a split lock, pose extraction or evaluation.
"""
from __future__ import annotations

import argparse
from collections import defaultdict
import csv
from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_DATASET = ROOT.parent / 'dataset' / 'A Multi-View Raw Video Dataset of Seven Fitness Ex' / 'Dataset Subject-wise'
SPLIT = ROOT / 'experiments/protocols/multiview_split_proposed.json'
PILOT = ROOT / 'experiments/protocols/pilot_multiview_selection.csv'
OUTPUT_ROOT = ROOT / 'data/manifests'
# Canonical JSON hash pins semantics but permits whitespace and CRLF differences.
SPLIT_SHA256 = 'da4d022d0f047202b2b33c832034a9398a2f801faa7d835b7c5b087d7cdd97ab'
DEV_SUBJECTS_20261117 = frozenset(f'subject_{n:03d}' for n in range(4, 18))
PILOT_HEADER = ['subjectId', 'exercise', 'sourceQuality', 'sourceView', 'relativePath',
                'bytes', 'sha256', 'usage', 'visualReview', 'annotationStatus']
_SUBJECT = re.compile(r'subject_[0-9]{3}\Z')
_HASH = re.compile(r'[0-9a-f]{64}\Z')
_RUN_ID = re.compile(r'[A-Za-z0-9][A-Za-z0-9_-]{0,63}\Z')


class InventoryError(ValueError):
    """Safe, path-free error code suitable for console output."""


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise InventoryError('duplicate_json_key')
        result[key] = value
    return result


def canonical_sha256(data: bytes) -> str:
    try:
        parsed = json.loads(data.decode('utf-8'), object_pairs_hook=_unique_object,
                            parse_constant=lambda _: (_ for _ in ()).throw(InventoryError('invalid_json_number')))
        canonical = json.dumps(parsed, sort_keys=True, ensure_ascii=False, separators=(',', ':'), allow_nan=False)
        return hashlib.sha256(canonical.encode('utf-8')).hexdigest()
    except (UnicodeError, json.JSONDecodeError, TypeError, ValueError) as error:
        if isinstance(error, InventoryError):
            raise
        raise InventoryError('invalid_split_json') from error


def validate_split(data: bytes, expected_sha256: str) -> dict[str, set[str]]:
    if not isinstance(expected_sha256, str) or not _HASH.fullmatch(expected_sha256):
        raise InventoryError('invalid_split_fingerprint')
    if canonical_sha256(data) != expected_sha256:
        raise InventoryError('split_fingerprint_mismatch')
    try:
        split = json.loads(data.decode('utf-8'), object_pairs_hook=_unique_object)
        if not isinstance(split, dict) or split.get('status') != 'PROPOSED_NOT_LOCKED':
            raise InventoryError('split_not_proposed')
        groups = {}
        for name in ('pilot', 'development', 'test'):
            values = split[name]
            if not isinstance(values, list) or not values or any(
                not isinstance(value, str) or not _SUBJECT.fullmatch(value) for value in values
            ):
                raise InventoryError('invalid_subject_group')
            groups[name] = set(values)
            if len(groups[name]) != len(values):
                raise InventoryError('duplicate_subject')
        if any(groups[a] & groups[b] for a, b in (('pilot', 'development'), ('pilot', 'test'), ('development', 'test'))):
            raise InventoryError('subject_overlap')
        if groups['development'] != set(DEV_SUBJECTS_20261117):
            raise InventoryError('development_allowlist_mismatch')
        if len(groups['pilot']) != 3:
            raise InventoryError('pilot_subject_count_mismatch')
        return groups
    except (KeyError, TypeError, UnicodeError, json.JSONDecodeError) as error:
        raise InventoryError('invalid_split_metadata') from error


def validate_pilot(data: bytes, groups: dict[str, set[str]]) -> list[dict[str, str]]:
    try:
        reader = csv.DictReader(io.StringIO(data.decode('utf-8'), newline=''))
        if reader.fieldnames != PILOT_HEADER:
            raise InventoryError('invalid_pilot_header')
        rows = list(reader)
        if len(rows) != 6:
            raise InventoryError('invalid_pilot_count')
        pairs = []
        paths = []
        hashes = []
        for row in rows:
            if None in row or any(not isinstance(row.get(k), str) or not row[k] for k in PILOT_HEADER):
                raise InventoryError('invalid_pilot_row')
            subject, quality = row['subjectId'], row['sourceQuality']
            if subject not in groups['pilot'] or quality not in ('bad', 'good'):
                raise InventoryError('invalid_pilot_subject_or_category')
            expected = f'{subject}/squat/{quality}/side/{subject}_squat_{quality}_side.mp4'
            if (row['relativePath'] != expected or row['exercise'] != 'squat' or row['sourceView'] != 'side'
                    or row['usage'] != 'pilot' or not _HASH.fullmatch(row['sha256'])
                    or not re.fullmatch(r'[1-9][0-9]*', row['bytes'])):
                raise InventoryError('invalid_pilot_metadata')
            pairs.append((subject, quality))
            paths.append(row['relativePath'])
            hashes.append(row['sha256'])
        expected_pairs = {(subject, quality) for subject in groups['pilot'] for quality in ('bad', 'good')}
        if set(pairs) != expected_pairs or len(set(pairs)) != 6 or len(set(paths)) != 6 or len(set(hashes)) != 6:
            raise InventoryError('duplicate_or_missing_pilot_clip')
        return rows
    except (UnicodeError, csv.Error, KeyError, TypeError) as error:
        raise InventoryError('invalid_pilot_manifest') from error


def _identity(info: os.stat_result) -> tuple[int, int, int, int, int, int]:
    return (info.st_dev, info.st_ino, info.st_mode, info.st_nlink, info.st_size, info.st_mtime_ns)


def _hash_open_file(fd: int) -> str:
    digest = hashlib.sha256()
    while True:
        block = os.read(fd, 1024 * 1024)
        if not block:
            return digest.hexdigest()
        digest.update(block)


def read_stable(path: Path) -> tuple[bytes, str]:
    """Read small metadata without following reparse points or hardlinks."""
    try:
        absolute = Path(os.path.abspath(path))
        anchor = Path(absolute.anchor)
        relative = absolute.relative_to(anchor)
        before = _check_components(anchor, relative)
        if before.st_size > 8 * 1024 * 1024:
            raise InventoryError('metadata_too_large')
        flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NOFOLLOW', 0)
        fd = os.open(absolute, flags)
        try:
            opened = os.fstat(fd)
            if _identity(opened) != _identity(before):
                raise InventoryError('metadata_changed_during_read')
            def read_all() -> bytes:
                chunks = []
                while True:
                    block = os.read(fd, 65536)
                    if not block:
                        return b''.join(chunks)
                    chunks.append(block)
                    if sum(map(len, chunks)) > 8 * 1024 * 1024:
                        raise InventoryError('metadata_too_large')
            data = read_all()
            middle = os.fstat(fd)
            os.lseek(fd, 0, os.SEEK_SET)
            again = read_all()
            after = os.fstat(fd)
        finally:
            os.close(fd)
        if (data != again or _identity(before) != _identity(middle) or _identity(before) != _identity(after)
                or _identity(_check_components(anchor, relative)) != _identity(before)):
            raise InventoryError('metadata_changed_during_read')
        return data, hashlib.sha256(data).hexdigest()
    except InventoryError:
        raise
    except OSError as error:
        raise InventoryError('metadata_read_failed') from error


def _check_components(root: Path, relative: Path) -> os.stat_result:
    current = root
    result = None
    for part in relative.parts:
        current = current / part
        result = current.lstat()
        if stat.S_ISLNK(result.st_mode) or getattr(result, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400):
            raise InventoryError('development_reparse_point_rejected')
    if result is None or not stat.S_ISREG(result.st_mode) or result.st_nlink != 1 or result.st_ino == 0:
        raise InventoryError('development_file_identity_unverified')
    return result


def _checked_directory(path: Path, test_subjects: set[str]) -> Path:
    """Reject unsafe roots lexically before touching any supplied filesystem path."""
    absolute = Path(os.path.abspath(path))
    video_suffixes = {'.mp4', '.mov', '.mkv', '.avi', '.webm', '.m4v', '.mpeg', '.mpg'}
    if (absolute.suffix.lower() in video_suffixes or
            any(part.lower() in test_subjects for part in absolute.parts)):
        raise InventoryError('unsafe_directory_argument')
    current = Path(absolute.anchor)
    for part in absolute.relative_to(current).parts:
        current = current / part
        info = current.lstat()
        if (stat.S_ISLNK(info.st_mode) or
                getattr(info, 'st_file_attributes', 0) & getattr(stat, 'FILE_ATTRIBUTE_REPARSE_POINT', 0x400)):
            raise InventoryError('directory_reparse_point_rejected')
        if not stat.S_ISDIR(info.st_mode):
            raise InventoryError('directory_expected')
    return absolute


def _stable_development_hash(root: Path, relative: Path) -> tuple[str, int]:
    """Only called for a constructed allowlisted dev path; do not inspect test paths."""
    try:
        before = _check_components(root, relative)
        source = root / relative
        flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NOFOLLOW', 0)
        fd = os.open(source, flags)
        try:
            opened = os.fstat(fd)
            if _identity(opened) != _identity(before) or opened.st_nlink != 1 or opened.st_ino == 0:
                raise InventoryError('development_file_identity_changed')
            os.lseek(fd, 0, os.SEEK_SET)
            first = _hash_open_file(fd)
            middle = os.fstat(fd)
            os.lseek(fd, 0, os.SEEK_SET)
            second = _hash_open_file(fd)
            after = os.fstat(fd)
            if first != second or _identity(opened) != _identity(middle) or _identity(opened) != _identity(after):
                raise InventoryError('development_file_changed_during_hash')
        finally:
            os.close(fd)
        if _identity(_check_components(root, relative)) != _identity(opened):
            raise InventoryError('development_path_changed_during_hash')
        return first, opened.st_size
    except InventoryError:
        raise
    except (OSError, ValueError) as error:
        raise InventoryError('development_file_unavailable') from error


def inventory(dataset_root: Path, output_root: Path, run_id: str, split_path: Path = SPLIT,
              pilot_path: Path = PILOT, expected_split_sha256: str = SPLIT_SHA256) -> Path:
    if not isinstance(run_id, str) or not _RUN_ID.fullmatch(run_id):
        raise InventoryError('invalid_run_id')
    try:
        split_bytes, split_raw_sha = read_stable(split_path)
        pilot_bytes, pilot_raw_sha = read_stable(pilot_path)
        source_bytes, source_sha = read_stable(Path(__file__))
        groups = validate_split(split_bytes, expected_split_sha256)
        pilot_rows = validate_pilot(pilot_bytes, groups)
        root = _checked_directory(dataset_root, groups['test'])
        output = _checked_directory(output_root, groups['test'])
        out = output / f'dev_inventory_{run_id}'
        try:
            out.lstat()
        except FileNotFoundError:
            pass
        else:
            raise InventoryError('output_exists')
        pilot_hashes = {row['sha256'] for row in pilot_rows}
        records = []
        by_hash: dict[str, list[str]] = defaultdict(list)
        for subject in sorted(groups['development']):
            for quality in ('bad', 'good'):
                relative = Path(subject) / 'squat' / quality / 'side' / f'{subject}_squat_{quality}_side.mp4'
                sha, size = _stable_development_hash(root, relative)
                clip_id = relative.stem
                records.append({'clipId': clip_id, 'sourceSubjectId': subject, 'split': 'development',
                                'sourceQualityVideoLevelOnly': quality, 'sourceViewClaim': 'side',
                                'relativePath': relative.as_posix(), 'bytes': size, 'sha256': sha,
                                'videoContentReviewed': False, 'orientationVerified': False,
                                'subjectIdentityVerified': False, 'annotationStatus': 'NOT_ANNOTATED'})
                by_hash[sha].append(clip_id)
        if read_stable(split_path)[1] != split_raw_sha or read_stable(pilot_path)[1] != pilot_raw_sha:
            raise InventoryError('metadata_changed_during_inventory')
        if read_stable(Path(__file__))[1] != source_sha:
            raise InventoryError('script_changed_during_inventory')
        duplicates = [{'sha256': sha, 'members': sorted(members), 'candidateRepresentative': min(members),
                       'interpretation': 'Byte-identical files, not proof of participant identity.'}
                      for sha, members in sorted(by_hash.items()) if len(members) > 1]
        overlaps = [{'sha256': sha, 'developmentClipIds': sorted(members)}
                    for sha, members in sorted(by_hash.items()) if sha in pilot_hashes]
        manifest = {'schema': 'development-inventory-proposed-v1', 'inventoryStatus': 'COMPLETE',
                    'status': 'PROPOSED_NOT_LOCKED', 'createdUtc': datetime.now(timezone.utc).isoformat(),
                    'scope': 'Allowlisted development side clips; byte inventory only',
                    'datasetSourceClaim': 'Multi-View Fitness Exercise; local Subject-wise copy',
                    'doiClaim': '10.17632/kgbb3yn47p.3', 'sourceLicenseClaim': 'Mendeley V3 reports CC BY 4.0',
                    'localIdentityToSource': 'NOT_VERIFIED_BYTE_FOR_BYTE',
                    'permission': 'Team reports permission; written scope not present in repository',
                    'splitManifestRawSha256': split_raw_sha, 'splitManifestCanonicalSha256': expected_split_sha256,
                    'pilotManifestSha256': pilot_raw_sha, 'scriptSha256': source_sha,
                    'pythonVersion': sys.version, 'fileHashCheck': 'Two hashes from same open handle; identity and metadata checked',
                    'testVideoFilesOpened': False, 'crossSplitDevTestContentComparison': 'NOT_PERFORMED',
                    'devSubjectIdsInProposedSplit': sorted(groups['development']), 'devClipCount': len(records),
                    'devUniqueByteContentCount': len(by_hash), 'duplicatesWithinDevelopment': duplicates,
                    'devMatchesToPilotManifestHashes': overlaps,
                    'limitations': ['Split proposed and not locked.', 'Unique bytes do not verify participant identity.',
                                    'Cross-split dev/test byte comparison was not performed.',
                                    'Video-level source labels are not C1/C2 or ground truth.',
                                    'Video contents, orientation and subject identities were not visually checked.',
                                    'No pose inference, annotation or evaluation was performed.'], 'clips': records}
        # New directory and exclusive file creation preserve any earlier output.
        out.mkdir(exist_ok=False)
        result = out / 'manifest.json'
        with result.open('x', encoding='utf-8', newline='\n') as target:
            json.dump(manifest, target, ensure_ascii=False, indent=2, allow_nan=False)
            target.write('\n')
        return result
    except InventoryError:
        raise
    except (OSError, ValueError) as error:
        raise InventoryError('inventory_failed') from error


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--dataset-root', type=Path, default=DEFAULT_DATASET)
    parser.add_argument('--run-id', required=True, help='Unique ID; output must not already exist')
    args = parser.parse_args(argv)
    try:
        if not _RUN_ID.fullmatch(args.run_id):
            raise InventoryError('invalid_run_id')
        output = _checked_directory(OUTPUT_ROOT, set())
        if output != OUTPUT_ROOT.absolute() or not output.is_relative_to(ROOT):
            raise InventoryError('output_root_not_safe')
        relative = f'data/manifests/dev_inventory_{args.run_id}/manifest.json'
        check = subprocess.run(['git', 'check-ignore', '--no-index', '-q', '--', relative],
                               cwd=ROOT, capture_output=True, check=False)
        if check.returncode != 0:
            raise InventoryError('output_not_git_ignored')
        result = inventory(args.dataset_root, output, args.run_id)
        print(f'Inventory complete: {result.relative_to(ROOT).as_posix()}')
        print('Split remains PROPOSED_NOT_LOCKED; test videos were not opened.')
        return 0
    except (InventoryError, OSError) as error:
        print(f'Inventory failed: {error if isinstance(error, InventoryError) else "environment_error"}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
