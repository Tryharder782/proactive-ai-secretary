"""Validated image and file attachment helpers for multimodal Gemini API requests."""

from __future__ import annotations

import base64
import binascii
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

ImageMimeType = Literal["image/png", "image/jpeg", "image/webp"]
TextAttachmentMimeType = Literal["text/plain", "text/markdown", "text/csv", "application/json"]
AttachmentMimeType = Literal[
    "image/png",
    "image/jpeg",
    "image/webp",
    "application/pdf",
    "text/plain",
    "text/markdown",
    "text/csv",
    "application/json",
]

ALLOWED_IMAGE_MIME_TYPES: tuple[ImageMimeType, ...] = ("image/png", "image/jpeg", "image/webp")
ALLOWED_TEXT_MIME_TYPES: tuple[TextAttachmentMimeType, ...] = (
    "text/plain",
    "text/markdown",
    "text/csv",
    "application/json",
)
ALLOWED_ATTACHMENT_MIME_TYPES: tuple[AttachmentMimeType, ...] = (
    *ALLOWED_IMAGE_MIME_TYPES,
    "application/pdf",
    *ALLOWED_TEXT_MIME_TYPES,
)

MAX_IMAGE_BYTES = 1_500_000
MAX_IMAGE_BASE64_CHARS = 2_050_000
MAX_PDF_BYTES = 4_000_000
MAX_TEXT_ATTACHMENT_BYTES = 500_000
MAX_ATTACHMENT_BYTES = MAX_PDF_BYTES
MAX_ATTACHMENT_BASE64_CHARS = 5_400_000
MAX_ATTACHMENTS_PER_TURN = 4
MAX_TOTAL_ATTACHMENT_BYTES = 6_000_000
_MAX_FILENAME_CHARS = 120


class TurnAttachmentRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    data_base64: str = Field(..., min_length=1, max_length=MAX_ATTACHMENT_BASE64_CHARS)
    mime_type: AttachmentMimeType
    filename: str | None = Field(default=None, max_length=_MAX_FILENAME_CHARS)


@dataclass(frozen=True)
class ValidatedAttachment:
    data_base64: str
    mime_type: str
    byte_count: int
    filename: str | None = None

    @property
    def is_image(self) -> bool:
        return self.mime_type in ALLOWED_IMAGE_MIME_TYPES

    @property
    def is_pdf(self) -> bool:
        return self.mime_type == "application/pdf"

    @property
    def is_text(self) -> bool:
        return self.mime_type in ALLOWED_TEXT_MIME_TYPES


def sanitize_attachment_filename(filename: str | None) -> str | None:
    if filename is None:
        return None
    cleaned = "".join(ch if (ch >= " " and ch != "\x7f") else " " for ch in str(filename))
    cleaned = " ".join(cleaned.split())
    if not cleaned:
        return None
    return cleaned[:_MAX_FILENAME_CHARS]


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


def validate_attachment_item(
    data_base64: str,
    mime_type: str,
    filename: str | None = None,
) -> ValidatedAttachment:
    """Validate a single turn attachment (image, PDF, or UTF-8 text document)."""
    if mime_type not in ALLOWED_ATTACHMENT_MIME_TYPES:
        raise ValueError(f"Unsupported attachment mime_type: {mime_type}")
    cleaned_b64 = "".join(data_base64.split())
    if not cleaned_b64 or len(cleaned_b64) > MAX_ATTACHMENT_BASE64_CHARS:
        raise ValueError("Attachment base64 payload is empty or exceeds maximum allowed size")
    try:
        raw = base64.b64decode(cleaned_b64, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ValueError("Invalid base64 attachment payload") from exc
    if not raw:
        raise ValueError("Attachment payload must not be empty")

    if mime_type in ALLOWED_IMAGE_MIME_TYPES:
        if len(raw) > MAX_IMAGE_BYTES:
            raise ValueError(f"Image size must be between 1 and {MAX_IMAGE_BYTES} bytes")
        if not _matches_magic_bytes(raw, mime_type):
            raise ValueError("Image binary header does not match declared mime_type")
    elif mime_type == "application/pdf":
        if len(raw) > MAX_PDF_BYTES:
            raise ValueError(f"PDF size must be between 1 and {MAX_PDF_BYTES} bytes")
        if not raw.startswith(b"%PDF-"):
            raise ValueError("PDF binary header does not start with %PDF-")
    else:
        if len(raw) > MAX_TEXT_ATTACHMENT_BYTES:
            raise ValueError(f"Text attachment size must be between 1 and {MAX_TEXT_ATTACHMENT_BYTES} bytes")
        if b"\x00" in raw:
            raise ValueError("Text attachment must not contain NUL bytes")
        try:
            decoded = raw.decode("utf-8")
        except UnicodeDecodeError as exc:
            raise ValueError("Text attachment must be valid UTF-8") from exc
        if decoded.startswith("\ufeff"):
            raw = decoded.lstrip("\ufeff").encode("utf-8")
            if not raw:
                raise ValueError("Text attachment must not be empty")

    canonical_b64 = base64.b64encode(raw).decode("ascii")
    return ValidatedAttachment(
        data_base64=canonical_b64,
        mime_type=mime_type,
        byte_count=len(raw),
        filename=sanitize_attachment_filename(filename),
    )


def validate_turn_attachments(
    image_base64: str | None,
    image_mime_type: str | None,
    attachments: Sequence[TurnAttachmentRequest] | None,
) -> tuple[ValidatedAttachment, ...]:
    """Validate and merge optional legacy image + multi-attachment list with bounded count and total bytes."""
    merged: list[ValidatedAttachment] = []
    legacy_image = validate_image_attachment(image_base64, image_mime_type)
    if legacy_image is not None:
        canonical_b64, mime_type, byte_len = legacy_image
        merged.append(
            ValidatedAttachment(
                data_base64=canonical_b64,
                mime_type=mime_type,
                byte_count=byte_len,
                filename=None,
            )
        )
    if attachments:
        for item in attachments:
            merged.append(
                validate_attachment_item(
                    item.data_base64,
                    item.mime_type,
                    item.filename,
                )
            )
    if len(merged) > MAX_ATTACHMENTS_PER_TURN:
        raise ValueError(f"At most {MAX_ATTACHMENTS_PER_TURN} attachments are allowed per request")
    total_bytes = sum(att.byte_count for att in merged)
    if total_bytes > MAX_TOTAL_ATTACHMENT_BYTES:
        raise ValueError(f"Total attachment size must not exceed {MAX_TOTAL_ATTACHMENT_BYTES} bytes")
    return tuple(merged)


def format_attachment_input_preview(
    text: str,
    attachments: Sequence[ValidatedAttachment] | None = None,
    image: tuple[str, str] | None = None,
) -> str:
    """Build a short safe diagnostic preview prefix when multimodal attachments are present."""
    clean_text = text.strip()
    if attachments:
        if len(attachments) == 1:
            att = attachments[0]
            prefix = "[фото]" if att.is_image else f"[файл: {att.filename or att.mime_type}]"
        else:
            prefix = f"[вложений: {len(attachments)}]"
        return f"{prefix} {clean_text}".strip()
    if image is not None:
        return f"[фото] {clean_text}".strip()
    return clean_text


def build_multimodal_input(text: str, image: tuple[str, str] | None) -> str | list[dict[str, str]]:
    """Return plain string for text-only turns, or Interactions SDK content list when an image is present."""
    if image is None:
        return text
    image_b64, mime_type = image
    return [
        {"type": "text", "text": text},
        {"type": "image", "data": image_b64, "mime_type": mime_type},
    ]
