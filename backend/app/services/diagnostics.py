"""Bounded in-memory server log and Android client telemetry ring buffer (P-07)."""

from __future__ import annotations

import logging
import re
from collections import deque
from datetime import datetime, timezone
from typing import Any
from uuid import UUID
from time import monotonic

MAX_DIAGNOSTIC_ENTRIES = 200
VOICE_RECOGNITION_MAX_AGE_SECONDS = 24 * 60 * 60

_SECRET_PATTERNS = (
    re.compile(r"(Bearer\s+)[A-Za-z0-9._\-]+", re.IGNORECASE),
    re.compile(r"AIza[0-9A-Za-z\-_]{20,}"),
)


def redact_secrets(text: str | None) -> str | None:
    if text is None:
        return None
    cleaned = text
    cleaned = _SECRET_PATTERNS[0].sub(r"\1[REDACTED]", cleaned)
    cleaned = _SECRET_PATTERNS[1].sub("[REDACTED_API_KEY]", cleaned)
    return cleaned


class DiagnosticsStore:
    """Thread-safe bounded ring buffers for server logs and Android client diagnostic events."""

    def __init__(self, max_entries: int = MAX_DIAGNOSTIC_ENTRIES) -> None:
        self.server_logs: deque[dict[str, Any]] = deque(maxlen=max_entries)
        self.client_events: deque[dict[str, Any]] = deque(maxlen=max_entries)
        self._voice_recognitions: deque[tuple[float, dict[str, Any]]] = deque(maxlen=max_entries)

    def record_voice_recognition(
        self, *, user_id: UUID, connection_id: str, provider_turn: int, sequence: int,
        fragment: str | None, recognized_text: str, finished: bool | None,
        truncated: bool, model: str, api_revision: str,
    ) -> None:
        """Owner-authorized ASR text only; never Python logging, SQL, audio or model context."""
        self._expire_voice_recognitions()
        self._voice_recognitions.append((monotonic(), {
            "timestamp_iso": datetime.now(timezone.utc).isoformat(), "user_id": str(user_id),
            "connection_id": connection_id[:64], "provider_turn": provider_turn, "sequence": sequence,
            "fragment": (redact_secrets(fragment) or "")[:512],
            "recognized_text": (redact_secrets(recognized_text) or "")[:2048],
            "finished": finished,
            "truncated": truncated or len(fragment or "") > 512 or len(recognized_text) > 2048,
            "model": model[:128], "api_revision": api_revision[:64],
        }))

    def _expire_voice_recognitions(self) -> None:
        cutoff = monotonic() - VOICE_RECOGNITION_MAX_AGE_SECONDS
        while self._voice_recognitions and self._voice_recognitions[0][0] <= cutoff:
            self._voice_recognitions.popleft()

    def recent_voice_recognitions(self, limit: int = 50) -> list[dict[str, Any]]:
        self._expire_voice_recognitions()
        return [dict(entry) for _, entry in reversed(list(self._voice_recognitions)[-max(1, min(limit, MAX_DIAGNOSTIC_ENTRIES)):])]

    def record_server_log(
        self,
        *,
        level: str,
        logger_name: str,
        message: str,
        exception_type: str | None = None,
        exception_detail: str | None = None,
    ) -> None:
        self.server_logs.append(
            {
                "timestamp_iso": datetime.now(timezone.utc).isoformat(),
                "level": level.lower(),
                "logger": logger_name,
                "message": (redact_secrets(message) or "")[:1000],
                "exception_type": exception_type,
                "exception_detail": (redact_secrets(exception_detail) or "")[:2000] if exception_detail else None,
            }
        )

    def record_client_event(
        self,
        *,
        user_id: UUID,
        source: str,
        level: str,
        code: str,
        message: str,
        details: str | None = None,
        device_info: str | None = None,
    ) -> dict[str, Any]:
        entry = {
            "timestamp_iso": datetime.now(timezone.utc).isoformat(),
            "user_id": str(user_id),
            "source": source.strip()[:64],
            "level": level.lower(),
            "code": code.strip()[:64],
            "message": (redact_secrets(message.strip()) or "")[:1000],
            "details": (redact_secrets(details.strip()) or "")[:4000] if details else None,
            "device_info": device_info.strip()[:256] if device_info else None,
        }
        self.client_events.append(entry)
        return entry

    def recent_server_logs(self, limit: int = 50) -> list[dict[str, Any]]:
        items = list(self.server_logs)
        return list(reversed(items[-max(1, min(limit, MAX_DIAGNOSTIC_ENTRIES)) :]))

    def recent_client_events(self, limit: int = 50) -> list[dict[str, Any]]:
        items = list(self.client_events)
        return list(reversed(items[-max(1, min(limit, MAX_DIAGNOSTIC_ENTRIES)) :]))


GLOBAL_DIAGNOSTICS_STORE = DiagnosticsStore()


class _DiagnosticsLogHandler(logging.Handler):
    def emit(self, record: logging.LogRecord) -> None:
        try:
            msg = record.getMessage()
            exc_type = None
            exc_detail = None
            if record.exc_info and record.exc_info[0] is not None:
                exc_type = record.exc_info[0].__name__
                exc_detail = str(record.exc_info[1])
            GLOBAL_DIAGNOSTICS_STORE.record_server_log(
                level=record.levelname,
                logger_name=record.name,
                message=msg,
                exception_type=exc_type,
                exception_detail=exc_detail,
            )
        except Exception:
            pass


def ensure_diagnostics_log_handler() -> None:
    backend_logger = logging.getLogger("proactive_ai_backend")
    if not any(isinstance(h, _DiagnosticsLogHandler) for h in backend_logger.handlers):
        handler = _DiagnosticsLogHandler(level=logging.INFO)
        backend_logger.addHandler(handler)
