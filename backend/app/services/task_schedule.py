"""Normalize absolute task times without guessing across daylight-saving transitions."""

from datetime import datetime, timezone
from zoneinfo import ZoneInfo


def normalize_task_time(value: str, owner_timezone: ZoneInfo) -> str:
    parsed = datetime.fromisoformat(value)
    if parsed.tzinfo is not None:
        return parsed.isoformat()
    local = parsed.replace(tzinfo=owner_timezone)
    roundtrip = local.astimezone(timezone.utc).astimezone(owner_timezone).replace(tzinfo=None)
    if roundtrip != parsed or local.utcoffset() != local.replace(fold=1).utcoffset():
        raise ValueError("Ambiguous or nonexistent local time requires an explicit UTC offset")
    return local.isoformat()
