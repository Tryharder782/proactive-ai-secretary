"""Private Markdown storage; callers use opaque UUID keys, never filesystem paths."""

import asyncio
import os
import tempfile
from pathlib import Path
from typing import Protocol
from uuid import UUID


class ArtifactStore(Protocol):
    async def put(self, owner: UUID, task: UUID, generation: UUID, markdown: str) -> str: ...
    async def read(self, key: str) -> str: ...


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
