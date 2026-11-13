"""Validated image attachment helpers for multimodal Interactions API requests."""

from __future__ import annotations

import base64
import binascii
from typing import Literal

ImageMimeType = Literal["image/png", "image/jpeg", "image/webp"]
ALLOWED_IMAGE_MIME_TYPES: tuple[ImageMimeType, ...] = ("image/png", "image/jpeg", "image/webp")
MAX_IMAGE_BYTES = 1_500_000
MAX_IMAGE_BASE64_CHARS = 2_050_000


def _matches_magic_bytes(raw: bytes, mime_type: str) -> bool:
    if mime_type == "image/png":
        return raw.startswith(b"\x89PNG\r\n\x1a\n")
    if mime_type == "image/jpeg":
        return raw.startswith(b"\xff\xd8\xff")
    if mime_type == "image/webp":
        return len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP"
    return False


def validate_image_attachment(
    image_base64: str | None,
    image_mime_type: str | None,
) -> tuple[str, str, int] | None:
    """Validate optional image base64 + mime_type pair and return `(canonical_b64, mime_type, byte_len)`."""
    if image_base64 is None and image_mime_type is None:
        return None
    if not image_base64 or not image_mime_type:
        raise ValueError("image_base64 and image_mime_type must be provided together")
    if image_mime_type not in ALLOWED_IMAGE_MIME_TYPES:
        raise ValueError(f"Unsupported image_mime_type: {image_mime_type}")
    cleaned_b64 = "".join(image_base64.split())
    if not cleaned_b64 or len(cleaned_b64) > MAX_IMAGE_BASE64_CHARS:
        raise ValueError("Image base64 payload is empty or exceeds maximum allowed size")
    try:
        raw = base64.b64decode(cleaned_b64, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ValueError("Invalid base64 image payload") from exc
    if not raw or len(raw) > MAX_IMAGE_BYTES:
        raise ValueError(f"Image size must be between 1 and {MAX_IMAGE_BYTES} bytes")
    if not _matches_magic_bytes(raw, image_mime_type):
        raise ValueError("Image binary header does not match declared image_mime_type")
    canonical_b64 = base64.b64encode(raw).decode("ascii")
    return canonical_b64, image_mime_type, len(raw)


def build_multimodal_input(text: str, image: tuple[str, str] | None) -> str | list[dict[str, str]]:
    """Return plain string for text-only turns, or Interactions SDK content list when an image is present."""
    if image is None:
        return text
    image_b64, mime_type = image
    return [
        {"type": "text", "text": text},
        {"type": "image", "data": image_b64, "mime_type": mime_type},
    ]
