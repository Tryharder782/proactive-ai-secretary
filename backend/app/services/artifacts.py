"""Private Markdown storage; callers use opaque UUID keys, never filesystem paths."""

import asyncio
import os
import stat
import tempfile
from collections.abc import AsyncIterator, Callable, Iterator
from dataclasses import dataclass
from itertools import islice
from pathlib import Path
from typing import Any, Protocol, TypeVar
from uuid import UUID

T = TypeVar("T")


async def disk_call(function: Callable[..., T], *args: Any) -> T:
    """Drain cancelled filesystem operations before their database guard can be released."""
    operation = asyncio.create_task(asyncio.to_thread(function, *args))
    try:
        return await asyncio.shield(operation)
    except asyncio.CancelledError:
        # A second cancellation must not release a guard while unlink is still in flight.
        while not operation.done():
            try:
                await asyncio.shield(operation)
            except asyncio.CancelledError:
                continue
            except Exception:
                break
        if not operation.cancelled():
            operation.exception()
        raise


@dataclass(frozen=True)
class ArtifactCandidate:
    key: str
    identity: tuple[int, int, int, int]
    temporary: bool


def file_identity(info: os.stat_result) -> tuple[int, int, int, int]:
    return info.st_dev, info.st_ino, info.st_mtime_ns, info.st_size


def canonical_uuid(value: str) -> bool:
    try:
        return str(UUID(value)) == value
    except ValueError:
        return False


class ArtifactStore(Protocol):
    async def put(self, owner: UUID, task: UUID, generation: UUID, markdown: str) -> str: ...
    async def read(self, key: str) -> str: ...
    def candidates(self, older_than: float) -> AsyncIterator[ArtifactCandidate]: ...
    async def remove_candidate(self, candidate: ArtifactCandidate, older_than: float) -> bool: ...


class LocalArtifactStore:
    def __init__(self, root: Path) -> None:
        self.root = root.resolve()

    def _path(self, key: str) -> Path:
        parts = key.split("/")
        if len(parts) != 3 or not parts[2].endswith(".md"):
            raise ValueError("Invalid artifact key")
        identifiers = [parts[0], parts[1], parts[2][:-3]]
        if any(str(UUID(value)) != value for value in identifiers):
            raise ValueError("Invalid artifact key")
        target = (self.root / key).resolve()
        if not target.is_relative_to(self.root):
            raise ValueError("Artifact outside storage root")
        return target

    async def put(self, owner: UUID, task: UUID, generation: UUID, markdown: str) -> str:
        key = f"{owner}/{task}/{generation}.md"
        await asyncio.to_thread(self._write, key, markdown)
        return key

    def _write(self, key: str, markdown: str) -> None:
        target = self._path(key)
        target.parent.mkdir(parents=True, exist_ok=True)
        temporary = None
        try:
            with tempfile.NamedTemporaryFile(
                mode="w", encoding="utf-8", newline="", dir=target.parent, delete=False
            ) as output:
                temporary = Path(output.name)
                output.write(markdown)
            os.replace(temporary, target)
        finally:
            if temporary is not None:
                temporary.unlink(missing_ok=True)

    async def read(self, key: str) -> str:
        return await asyncio.to_thread(self._path(key).read_text, encoding="utf-8")

    def _candidate_path(self, key: str) -> Path | None:
        parts = key.split("/")
        if len(parts) != 3 or not all(canonical_uuid(part) for part in parts[:2]):
            return None
        name = parts[2]
        if not (name.endswith(".md") and canonical_uuid(name[:-3])) and not (
            name.startswith("tmp") and len(name) > 3 and all(c in "abcdefghijklmnopqrstuvwxyz0123456789_" for c in name)
        ):
            return None
        target = self.root
        for part in parts:
            target = target / part
            if target.is_symlink() or target.is_junction():
                return None
        return target if target.resolve().is_relative_to(self.root) else None

    def _scan(self, older_than: float) -> Iterator[ArtifactCandidate]:
        if not self.root.exists():
            return
        # Depth is fixed; scandir iterators and batches avoid a whole-tree in-memory snapshot.
        with os.scandir(self.root) as owners:
            for owner in owners:
                if (
                    not canonical_uuid(owner.name)
                    or not owner.is_dir(follow_symlinks=False)
                    or Path(owner.path).is_junction()
                ):
                    continue
                with os.scandir(owner.path) as tasks:
                    for task in tasks:
                        if (
                            not canonical_uuid(task.name)
                            or not task.is_dir(follow_symlinks=False)
                            or Path(task.path).is_junction()
                        ):
                            continue
                        with os.scandir(task.path) as files:
                            for file in files:
                                key = f"{owner.name}/{task.name}/{file.name}"
                                path = self._candidate_path(key)
                                if path is None:
                                    continue
                                try:
                                    info = path.stat(follow_symlinks=False)
                                except FileNotFoundError:
                                    continue
                                if stat.S_ISREG(info.st_mode) and info.st_mtime < older_than:
                                    yield ArtifactCandidate(key, file_identity(info), not file.name.endswith(".md"))

    async def candidates(self, older_than: float) -> AsyncIterator[ArtifactCandidate]:
        iterator = self._scan(older_than)
        try:
            while batch := await disk_call(lambda: list(islice(iterator, 100))):
                for candidate in batch:
                    yield candidate
        finally:
            await disk_call(iterator.close)

    def _remove_candidate(self, candidate: ArtifactCandidate, older_than: float) -> bool:
        path = self._candidate_path(candidate.key)
        if path is None:
            return False
        try:
            info = path.stat(follow_symlinks=False)
            if (
                not stat.S_ISREG(info.st_mode)
                or file_identity(info) != candidate.identity
                or info.st_mtime >= older_than
            ):
                return False
            path.unlink()
            return True
        except FileNotFoundError:
            return False

    async def remove_candidate(self, candidate: ArtifactCandidate, older_than: float) -> bool:
        return await disk_call(self._remove_candidate, candidate, older_than)
