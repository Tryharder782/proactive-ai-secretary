"""Streaming storage and atomic metadata management for self-hosted Android APK updates."""

from __future__ import annotations

import hashlib
import json
import os
import re
import tempfile
from collections.abc import AsyncIterator
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

RELEASES_SUBDIR = "releases"
APK_FILENAME = "android-latest.apk"
META_FILENAME = "android-latest.json"
MAX_APK_BYTES = 100 * 1024 * 1024
ZIP_MAGIC = b"PK\x03\x04"

_REVISION_RE = re.compile(r"^(?:[0-9a-f]{7,40}|unknown)$")
_SHA256_RE = re.compile(r"^[0-9a-f]{64}$")


def releases_dir(artifact_dir: str | Path) -> Path:
    return Path(artifact_dir).resolve() / RELEASES_SUBDIR


def get_latest_android_release(artifact_dir: str | Path) -> dict[str, Any] | None:
    root = releases_dir(artifact_dir)
    meta_path = root / META_FILENAME
    apk_path = root / APK_FILENAME
    if not meta_path.is_file() or not apk_path.is_file():
        return None
    try:
        raw = json.loads(meta_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    if not isinstance(raw, dict):
        return None
    try:
        version_code = int(raw["version_code"])
        version_name = str(raw["version_name"]).strip()
        revision = str(raw["revision"]).strip().lower()
        sha256 = str(raw["sha256"]).strip().lower()
        size_bytes = int(raw["size_bytes"])
        release_notes = str(raw.get("release_notes") or "")
        published_at_iso = str(raw["published_at_iso"])
    except (KeyError, TypeError, ValueError):
        return None
    if version_code < 1 or not version_name or not _SHA256_RE.fullmatch(sha256) or size_bytes <= 0:
        return None
    try:
        actual_size = apk_path.stat().st_size
    except OSError:
        return None
    if actual_size != size_bytes:
        return None
    return {
        "version_code": version_code,
        "version_name": version_name,
        "revision": revision,
        "sha256": sha256,
        "size_bytes": size_bytes,
        "release_notes": release_notes,
        "published_at_iso": published_at_iso,
    }


def get_latest_android_apk(artifact_dir: str | Path) -> tuple[Path, dict[str, Any]] | None:
    meta = get_latest_android_release(artifact_dir)
    if meta is None:
        return None
    apk_path = releases_dir(artifact_dir) / APK_FILENAME
    if not apk_path.is_file():
        return None
    return apk_path, meta


async def save_android_release_stream(
    artifact_dir: str | Path,
    chunks: AsyncIterator[bytes],
    *,
    version_code: int,
    version_name: str,
    revision: str,
    release_notes: str = "",
    expected_sha256: str | None = None,
) -> dict[str, Any]:
    if version_code < 1:
        raise ValueError("version_code must be >= 1")
    clean_version_name = " ".join(version_name.split()).strip()
    if not clean_version_name:
        raise ValueError("version_name must not be empty")
    clean_revision = revision.strip().lower()
    if not _REVISION_RE.fullmatch(clean_revision):
        raise ValueError("revision must be hex sha or 'unknown'")

    clean_expected_sha: str | None = None
    if expected_sha256 is not None:
        clean_expected_sha = expected_sha256.strip().lower()
        if not _SHA256_RE.fullmatch(clean_expected_sha):
            raise ValueError("expected_sha256 must be 64 hex chars")

    root = releases_dir(artifact_dir)
    root.mkdir(parents=True, exist_ok=True)
    apk_target = root / APK_FILENAME
    meta_target = root / META_FILENAME

    fd, temp_apk_str = tempfile.mkstemp(prefix=".apk_", suffix=".tmp", dir=str(root))
    temp_apk = Path(temp_apk_str)
    temp_meta: Path | None = None
    hasher = hashlib.sha256()
    header = bytearray()
    total_bytes = 0

    try:
        with os.fdopen(fd, "wb") as handle:
            async for chunk in chunks:
                if not chunk:
                    continue
                total_bytes += len(chunk)
                if total_bytes > MAX_APK_BYTES:
                    raise OverflowError("APK exceeds maximum allowed size")
                if len(header) < len(ZIP_MAGIC):
                    need = len(ZIP_MAGIC) - len(header)
                    header.extend(chunk[:need])
                hasher.update(chunk)
                handle.write(chunk)
            handle.flush()

        if total_bytes < len(ZIP_MAGIC) or bytes(header[: len(ZIP_MAGIC)]) != ZIP_MAGIC:
            raise ValueError("Uploaded payload is not a valid APK/ZIP archive")

        computed_sha = hasher.hexdigest().lower()
        if clean_expected_sha is not None and computed_sha != clean_expected_sha:
            raise ValueError("APK SHA-256 mismatch")

        meta = {
            "version_code": version_code,
            "version_name": clean_version_name,
            "revision": clean_revision,
            "sha256": computed_sha,
            "size_bytes": total_bytes,
            "release_notes": release_notes.strip(),
            "published_at_iso": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        }

        os.replace(temp_apk, apk_target)

        meta_fd, temp_meta_str = tempfile.mkstemp(prefix=".meta_", suffix=".tmp", dir=str(root))
        temp_meta = Path(temp_meta_str)
        with os.fdopen(meta_fd, "w", encoding="utf-8", newline="") as meta_handle:
            json.dump(meta, meta_handle, ensure_ascii=False, indent=2)
            meta_handle.flush()
        os.replace(temp_meta, meta_target)
        return meta
    except Exception:
        if temp_apk.exists():
            temp_apk.unlink(missing_ok=True)
        if temp_meta is not None and temp_meta.exists():
            temp_meta.unlink(missing_ok=True)
        raise
