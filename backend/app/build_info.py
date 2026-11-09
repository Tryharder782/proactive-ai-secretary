"""Non-secret release identity, stamped into the image rather than runtime settings."""

import re
from importlib.metadata import PackageNotFoundError, version
from pathlib import Path

from pydantic import BaseModel

API_VERSION = "2026.11.1"


class BuildInfo(BaseModel):
    api_version: str
    revision: str
    google_genai_version: str


def get_build_info() -> BuildInfo:
    stamp = Path(__file__).with_name("_revision.txt")
    try:
        revision = stamp.read_text(encoding="ascii").strip()
    except (OSError, UnicodeError):
        revision = "unknown"
    if not re.fullmatch(r"[0-9a-f]{40}|unknown", revision):
        revision = "unknown"
    try:
        sdk_version = version("google-genai")
    except PackageNotFoundError:
        sdk_version = "not_installed"
    return BuildInfo(api_version=API_VERSION, revision=revision, google_genai_version=sdk_version)
