"""Recurrence rule parsing, validation, next-occurrence calculation, and anchor definitions."""

from __future__ import annotations

import re
from datetime import date, datetime, time, timedelta
from typing import Any
from zoneinfo import ZoneInfo

_WEEKDAY_ORDER: tuple[str, ...] = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")

_WEEKDAY_ALIASES: dict[str, int] = {
    "mon": 0,
    "monday": 0,
    "пн": 0,
    "понедельник": 0,
    "tue": 1,
    "tuesday": 1,
    "вт": 1,
    "вторник": 1,
    "wed": 2,
    "wednesday": 2,
    "ср": 2,
    "среда": 2,
    "thu": 3,
    "thursday": 3,
    "чт": 3,
    "четверг": 3,
    "fri": 4,
    "friday": 4,
    "пт": 4,
    "пятница": 4,
    "sat": 5,
    "saturday": 5,
    "сб": 5,
    "суббота": 5,
    "sun": 6,
    "sunday": 6,
    "вс": 6,
    "воскресенье": 6,
}

_PHRASE_ALIASES: dict[str, str] = {
    "каждый день": "daily",
    "ежедневно": "daily",
    "every day": "daily",
    "everyday": "daily",
    "будни": "weekdays",
    "по будням": "weekdays",
    "выходные": "weekends",
    "по выходным": "weekends",
    "еженедельно": "weekly",
    "раз в неделю": "weekly",
    "через день": "every:2d",
    "every other day": "every:2d",
}

_INTERVAL_RULE_RE = re.compile(r"^every:(\d+)d$")
_INTERVAL_INPUT_RE = re.compile(
    r"^(?:"
    r"every[:_\s-]+(\d+)\s*(?:d|day|days)"
    r"|(\d+)\s*d"
    r"|кажды[йе]\s+(\d+)\s*(?:дн(?:я|ей)?|день)"
    r"|раз\s+в\s+(\d+)\s*(?:дн(?:я|ей)?|день)"
    r")$",
    re.IGNORECASE,
)

DEFAULT_OWNER_WEEKLY_ANCHORS: tuple[dict[str, Any], ...] = (
    {
        "title": "Intermediate Microeconomics",
        "category": "study_exam",
        "local_start_time": time(14, 5),
        "duration_min": 75,
        "recurrence_rule": "mon,wed",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room A-201",
        "notes": "Core Econ | Mon/Wed 14:05-15:20",
    },
    {
        "title": "Introduction to Global Business Management",
        "category": "study_routine",
        "local_start_time": time(15, 30),
        "duration_min": 75,
        "recurrence_rule": "mon,wed",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room B-104",
        "notes": "Management | Mon/Wed 15:30-16:45",
    },
    {
        "title": "Зал (после пар + дорога)",
        "category": "life",
        "local_start_time": time(16, 55),
        "duration_min": 75,
        "recurrence_rule": "mon,wed",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Gym",
        "notes": "1h workout + 15m round-trip commute",
    },
    {
        "title": "Derivatives",
        "category": "study_exam",
        "local_start_time": time(10, 25),
        "duration_min": 75,
        "recurrence_rule": "tue,thu",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room A-201",
        "notes": "Finance | Tue/Thu 10:25-11:40",
    },
    {
        "title": "Advanced Strategic Management",
        "category": "study_routine",
        "local_start_time": time(12, 40),
        "duration_min": 75,
        "recurrence_rule": "tue,thu",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Lecture Hall B",
        "notes": "Management | Tue/Thu 12:40-13:55",
    },
    {
        "title": "Risk Management",
        "category": "study_routine",
        "local_start_time": time(14, 5),
        "duration_min": 75,
        "recurrence_rule": "tue,thu",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room C-202",
        "notes": "Risk Mgmt | Tue/Thu 14:05-15:20",
    },
    {
        "title": "Labor Economics: Jobs, Wages, and Why They Matter",
        "category": "study_exam",
        "local_start_time": time(15, 30),
        "duration_min": 75,
        "recurrence_rule": "tue,thu",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room A-202",
        "notes": "Core Econ | Tue/Thu 15:30-16:45",
    },
    {
        "title": "The Anthropology of Japan",
        "category": "study_routine",
        "local_start_time": time(16, 55),
        "duration_min": 75,
        "recurrence_rule": "tue,thu",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Room B-104",
        "notes": "Area Studies | Tue/Thu 16:55-18:10",
    },
    {
        "title": "Зал (пятница + дорога)",
        "category": "life",
        "local_start_time": time(17, 0),
        "duration_min": 75,
        "recurrence_rule": "fri",
        "escalation_level": "soft_push",
        "criticality": "ordinary",
        "location": "Gym",
        "notes": "1h workout + 15m round-trip commute",
    },
)


def parse_interval_days(rule: str | None) -> int | None:
    """Return day interval N for canonical `every:Nd` rules (2..365), else None."""
    if rule is None:
        return None
    match = _INTERVAL_RULE_RE.fullmatch(rule.strip().lower())
    if not match:
        return None
    days = int(match.group(1))
    return days if 2 <= days <= 365 else None


def normalize_recurrence_rule(raw: str | None) -> str | None:
    """Validate and canonicalize 'daily', 'weekdays', 'weekends', 'weekly', 'every:Nd', or weekday masks."""
    if raw is None:
        return None
    cleaned = " ".join(raw.strip().lower().split())
    if not cleaned:
        return None
    if cleaned.startswith("days:"):
        cleaned = cleaned[5:].strip()
    if cleaned in _PHRASE_ALIASES:
        cleaned = _PHRASE_ALIASES[cleaned]
    if cleaned in {"daily", "weekdays", "weekends", "weekly"}:
        return cleaned
    interval_match = _INTERVAL_INPUT_RE.fullmatch(cleaned)
    if interval_match:
        raw_days = next(group for group in interval_match.groups() if group is not None)
        days = int(raw_days)
        if days < 1 or days > 365:
            raise ValueError(f"Recurrence interval must be between 1 and 365 days, got '{raw}'.")
        return "daily" if days == 1 else f"every:{days}d"
    tokens = [tok for tok in re.split(r"[\s,;/|]+", cleaned) if tok]
    if not tokens:
        raise ValueError("Recurrence rule cannot be empty")
    indices: set[int] = set()
    for tok in tokens:
        if tok not in _WEEKDAY_ALIASES:
            raise ValueError(
                f"Unsupported recurrence_rule '{raw}'. Use 'daily', 'weekdays', 'weekends', 'weekly', "
                "'every:3d', or weekday mask such as 'mon,wed,fri'."
            )
        indices.add(_WEEKDAY_ALIASES[tok])
    if len(indices) == 7:
        return "daily"
    return ",".join(_WEEKDAY_ORDER[idx] for idx in sorted(indices))


def matching_weekdays(rule: str, fallback_weekday: int | None = None) -> set[int]:
    """Return matching Python weekday ints (0=Mon..6=Sun) for a weekday/preset recurrence rule."""
    canonical = normalize_recurrence_rule(rule)
    if canonical is None or parse_interval_days(canonical) is not None:
        return set()
    if canonical == "daily":
        return set(range(7))
    if canonical == "weekdays":
        return {0, 1, 2, 3, 4}
    if canonical == "weekends":
        return {5, 6}
    if canonical == "weekly":
        if fallback_weekday is None:
            raise ValueError("fallback_weekday is required for 'weekly' recurrence")
        return {fallback_weekday}
    return {_WEEKDAY_ALIASES[part] for part in canonical.split(",")}


def _local_datetime(base_date: date, local_t: time, tz: ZoneInfo) -> datetime:
    return datetime.combine(base_date, local_t, tzinfo=tz)


def next_occurrence_after(current_local: datetime, rule: str) -> datetime:
    """Compute the earliest strictly-later occurrence matching `rule`, preserving wall-clock time."""
    if current_local.tzinfo is None:
        raise ValueError("current_local must be timezone-aware")
    tz = current_local.tzinfo
    if not isinstance(tz, ZoneInfo):
        tz = ZoneInfo(str(tz))
    canonical = normalize_recurrence_rule(rule)
    if canonical is None:
        raise ValueError("Recurrence rule is required")
    local_time = current_local.timetz().replace(tzinfo=None)
    base_date = current_local.date()
    interval_days = parse_interval_days(canonical)
    if interval_days is not None:
        return _local_datetime(base_date + timedelta(days=interval_days), local_time, tz)
    allowed = matching_weekdays(canonical, fallback_weekday=current_local.weekday())
    for offset in range(1, 15):
        cand_date = base_date + timedelta(days=offset)
        if cand_date.weekday() in allowed:
            return _local_datetime(cand_date, local_time, tz)
    raise ValueError(f"Could not compute next occurrence for rule '{rule}'")


def materialize_window_occurrences(
    local_start_time: time,
    rule: str,
    window_start_local: datetime,
    window_end_local: datetime,
    *,
    anchor_date: date | None = None,
) -> list[datetime]:
    """Enumerate all local start datetimes matching `rule` in [window_start_local, window_end_local]."""
    if window_start_local.tzinfo is None or window_end_local.tzinfo is None:
        raise ValueError("Window boundaries must be timezone-aware")
    tz = window_start_local.tzinfo
    if not isinstance(tz, ZoneInfo):
        tz = ZoneInfo(str(tz))
    canonical = normalize_recurrence_rule(rule)
    if canonical is None:
        return []
    clean_time = local_start_time.replace(tzinfo=None)
    end_date = window_end_local.astimezone(tz).date() + timedelta(days=1)
    occurrences: list[datetime] = []

    interval_days = parse_interval_days(canonical)
    if interval_days is not None:
        ref_date = anchor_date or window_start_local.date()
        cur_date = max(ref_date, window_start_local.date() - timedelta(days=1))
        while cur_date <= end_date:
            if (cur_date - ref_date).days % interval_days == 0:
                dt = _local_datetime(cur_date, clean_time, tz)
                if window_start_local <= dt <= window_end_local:
                    occurrences.append(dt)
            cur_date += timedelta(days=1)
        return occurrences

    fallback_wd = anchor_date.weekday() if anchor_date is not None else window_start_local.weekday()
    allowed = matching_weekdays(canonical, fallback_weekday=fallback_wd)
    cur_date = window_start_local.date() - timedelta(days=1)
    if anchor_date is not None and cur_date < anchor_date:
        cur_date = anchor_date
    while cur_date <= end_date:
        if cur_date.weekday() in allowed:
            dt = _local_datetime(cur_date, clean_time, tz)
            if window_start_local <= dt <= window_end_local:
                occurrences.append(dt)
        cur_date += timedelta(days=1)
    return occurrences
