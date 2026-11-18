"""Smart schedule intelligence for conflict checks, sleep protection, slot finding, and duration estimation."""

from __future__ import annotations

import re
from collections.abc import Mapping, Sequence
from datetime import datetime, time, timedelta
from statistics import median
from typing import Any
from zoneinfo import ZoneInfo

from app.schemas.persona import UserPersonaState

_WINDOW_RE = re.compile(r"^([01]\d|2[0-3]):([0-5]\d)-([01]\d|2[0-3]):([0-5]\d)$")

_CATEGORY_DEFAULT_MIN: dict[str, int] = {
    "study_exam": 45,
    "study_routine": 30,
    "project": 60,
    "life": 30,
}

_ROUTINE_KEYWORDS: tuple[tuple[tuple[str, ...], str], ...] = (
    (("зал", "трениров", "качал", "gym", "workout"), "gym_total"),
    (("душ", "shower", "помыт"), "shower"),
    (("поест", "еда", "обед", "ужин", "завтрак", "готов", "meal", "cook"), "meal"),
)

_HEAVY_TASK_KEYWORDS: tuple[str, ...] = (
    "midterm",
    "мидтерм",
    "экзам",
    "exam",
    "final",
    "курсов",
    "thesis",
    "essay",
    "эссе",
    "research",
    "отчёт",
    "отчет",
    "report",
    "ассайнмент",
    "assignment",
)

_MODERATE_STUDY_KEYWORDS: tuple[str, ...] = (
    "homework",
    "домаш",
    "лаб",
    "lab",
    "реферат",
    "конспект",
    "презентац",
    "risk management",
    "anthropology",
)


def deadline_safety_buffer_min(duration_min: int) -> int:
    """Keep 15-120m proportional safety cushion before a deadline based on task duration."""
    return max(15, min(120, int(duration_min)))


_CRITICAL_EXAM_KEYWORDS: tuple[str, ...] = (
    "экзам",
    "зачёт",
    "зачет",
    "exam",
    "final",
    "midterm",
    "мидтерм",
    "контрольн",
)


def is_critical_exam_task(
    title: str | None,
    category: str,
    *,
    kind: str = "task",
    recurrence_rule: str | None = None,
    delegatable_to_ai: bool = False,
) -> bool:
    """Return True when a one-off exam or exam-prep task must carry mandatory `fullscreen_lock`."""
    if kind != "task" or recurrence_rule is not None:
        return False
    if category == "study_exam":
        return True
    if not delegatable_to_ai and category == "study_routine":
        lowered = (title or "").lower()
        return any(word in lowered for word in _CRITICAL_EXAM_KEYWORDS)
    return False


def parse_hhmm_window(window_str: str) -> tuple[time, time] | None:
    """Parse 'HH:MM-HH:MM' into naive start/end times; returns None if malformed."""
    match = _WINDOW_RE.fullmatch(window_str.strip())
    if not match:
        return None
    sh, sm, eh, em = (int(group) for group in match.groups())
    return time(sh, sm), time(eh, em)


def _window_bounds_for_date(base_date, start_t: time, end_t: time, tz: ZoneInfo) -> tuple[datetime, datetime]:
    start_dt = datetime.combine(base_date, start_t, tzinfo=tz)
    end_date = base_date + timedelta(days=1) if end_t <= start_t else base_date
    end_dt = datetime.combine(end_date, end_t, tzinfo=tz)
    return start_dt, end_dt


def interval_overlaps_daily_window(start_local: datetime, duration_min: int, window_str: str) -> bool:
    """Return True when [start_local, start_local + duration_min) overlaps daily HH:MM-HH:MM."""
    parsed = parse_hhmm_window(window_str)
    if parsed is None or start_local.tzinfo is None:
        return False
    tz = start_local.tzinfo
    if not isinstance(tz, ZoneInfo):
        tz = ZoneInfo(str(tz))
    start_t, end_t = parsed
    end_local = start_local + timedelta(minutes=duration_min)
    base_day = start_local.date()
    for offset in (-1, 0, 1):
        w_start, w_end = _window_bounds_for_date(base_day + timedelta(days=offset), start_t, end_t, tz)
        if start_local < w_end and end_local > w_start:
            return True
    return False


def interval_overlaps_any_window(start_local: datetime, duration_min: int, windows: Sequence[str]) -> bool:
    """Return True if interval intersects any window in `windows`."""
    return any(interval_overlaps_daily_window(start_local, duration_min, window) for window in windows)


def find_interval_conflicts(
    start_dt: datetime,
    duration_min: int,
    tasks: Sequence[Mapping[str, Any]],
    *,
    tz: ZoneInfo,
    exclude_task_id: str | None = None,
) -> list[dict[str, Any]]:
    """Find active non-timer tasks whose [scheduled_at, +duration_min) overlaps the candidate interval."""
    start_utc = start_dt.astimezone(tz)
    end_utc = start_utc + timedelta(minutes=duration_min)
    conflicts: list[dict[str, Any]] = []
    for task in tasks:
        task_id = str(task["id"])
        if exclude_task_id and task_id == exclude_task_id:
            continue
        other_start = task["scheduled_at"]
        if isinstance(other_start, str):
            other_start = datetime.fromisoformat(other_start)
        other_local = other_start.astimezone(tz)
        other_dur = int(task.get("duration_min") or 45)
        other_end = other_local + timedelta(minutes=other_dur)
        if start_utc < other_end and end_utc > other_local:
            conflicts.append(
                {
                    "task_id": task_id,
                    "title": str(task["title"]),
                    "scheduled_at_iso": other_local.isoformat(timespec="minutes"),
                    "duration_min": other_dur,
                }
            )
    return conflicts


def recommend_free_slots(
    anchor_local: datetime,
    duration_min: int,
    tasks: Sequence[Mapping[str, Any]],
    *,
    sleep_window: str,
    quiet_hours: Sequence[str],
    tz: ZoneInfo,
    now_local: datetime | None = None,
    exclude_task_id: str | None = None,
    deadline_local: datetime | None = None,
    limit: int = 3,
    horizon_hours: int = 48,
) -> list[dict[str, str]]:
    """Search forward in 15-min steps for conflict-free awake slots; prefers non-quiet slots safely before deadline."""
    floor = max(anchor_local.astimezone(tz), (now_local or anchor_local).astimezone(tz))
    # Snap up to next 15-minute boundary unless already aligned cleanly.
    minute_mod = floor.minute % 15
    if minute_mod or floor.second or floor.microsecond:
        floor = floor.replace(second=0, microsecond=0) + timedelta(minutes=15 - minute_mod)
    else:
        floor = floor.replace(second=0, microsecond=0)

    local_dl = deadline_local.astimezone(tz) if deadline_local is not None else None
    hard_latest_start = local_dl - timedelta(minutes=duration_min) if local_dl is not None else None
    latest_safe_start = (
        local_dl - timedelta(minutes=duration_min + deadline_safety_buffer_min(duration_min))
        if local_dl is not None
        else None
    )

    preferred: list[dict[str, str]] = []
    quiet_fallback: list[dict[str, str]] = []
    tight_fallback: list[dict[str, str]] = []
    steps = max(1, (horizon_hours * 60) // 15)
    for step in range(steps):
        cand = floor + timedelta(minutes=15 * step)
        if hard_latest_start is not None and cand > hard_latest_start:
            break
        if interval_overlaps_daily_window(cand, duration_min, sleep_window):
            continue
        if find_interval_conflicts(cand, duration_min, tasks, tz=tz, exclude_task_id=exclude_task_id):
            continue
        slot_end = cand + timedelta(minutes=duration_min)
        in_quiet = interval_overlaps_any_window(cand, duration_min, quiet_hours)
        is_tight = latest_safe_start is not None and cand > latest_safe_start
        note = "впритык к дедлайну" if is_tight else ("тихое окно отдыха" if in_quiet else "свободное окно")
        entry = {
            "start_iso": cand.isoformat(timespec="minutes"),
            "end_iso": slot_end.isoformat(timespec="minutes"),
            "note": note,
        }
        if is_tight:
            if len(tight_fallback) < limit:
                tight_fallback.append(entry)
        elif not in_quiet:
            preferred.append(entry)
            if len(preferred) >= limit:
                return preferred
        elif len(preferred) + len(quiet_fallback) < limit:
            quiet_fallback.append(entry)
    return (preferred + quiet_fallback + tight_fallback)[:limit]


def _round_to_5(minutes: float) -> int:
    rounded = int(round(minutes / 5.0) * 5)
    return max(5, min(240, rounded))


def estimate_task_duration(
    title: str | None,
    category: str,
    persona: UserPersonaState,
    completed_history: Sequence[Mapping[str, Any]],
) -> tuple[int, str]:
    """Estimate realistic task minutes from past actual durations, routine durations, complexity keywords, or category."""
    clean_title = (title or "").strip().lower()
    title_tokens = {tok for tok in re.findall(r"[a-zа-яё0-9]+", clean_title) if len(tok) >= 3}

    if title_tokens:
        title_matches = [
            int(row["actual_duration_min"])
            for row in completed_history
            if row.get("actual_duration_min") is not None
            and any(tok in str(row.get("title", "")).lower() for tok in title_tokens)
        ]
        if title_matches:
            return _round_to_5(median(title_matches)), "history_title"

    for keywords, routine_key in _ROUTINE_KEYWORDS:
        if any(word in clean_title for word in keywords):
            routine_val = persona.daily_routine.typical_durations_min.get(routine_key)
            if routine_val is not None:
                return max(5, min(240, int(routine_val))), f"routine_profile:{routine_key}"

    if any(word in clean_title for word in _HEAVY_TASK_KEYWORDS):
        return 90, "complexity_estimate:heavy"
    if any(word in clean_title for word in _MODERATE_STUDY_KEYWORDS):
        return 60, "complexity_estimate:study"

    cat_matches = [
        int(row["actual_duration_min"])
        for row in completed_history
        if row.get("actual_duration_min") is not None and row.get("category") == category
    ]
    if cat_matches:
        return _round_to_5(median(cat_matches)), "history_category"

    return _CATEGORY_DEFAULT_MIN.get(category, 45), "category_default"


def evaluate_schedule_plan(
    persona: UserPersonaState,
    snapshot: Mapping[str, Any] | None,
    *,
    title: str | None = None,
    category: str = "project",
    start_local: datetime,
    duration_min: int | None = None,
    now_local: datetime | None = None,
    exclude_task_id: str | None = None,
    deadline_local: datetime | None = None,
) -> dict[str, Any]:
    """Compute duration estimate, deadline safety buffer, sleep/quiet checks, conflicts, free slots, and delegation."""
    snap = snapshot or {}
    active_tasks = snap.get("active_tasks") or []
    completed_history = snap.get("completed_history") or []
    delegation_rows = snap.get("delegation_candidates") or []
    tz = persona.timezone_info
    local_start = start_local.astimezone(tz)
    current_local = (now_local or datetime.now(tz)).astimezone(tz)

    if duration_min is None:
        estimated_min, duration_source = estimate_task_duration(title, category, persona, completed_history)
    else:
        estimated_min, duration_source = int(duration_min), "explicit"

    sleep_window = persona.daily_routine.sleep_window
    quiet_hours = persona.daily_routine.quiet_hours
    sleep_conflict = interval_overlaps_daily_window(local_start, estimated_min, sleep_window)
    quiet_overlap = interval_overlaps_any_window(local_start, estimated_min, quiet_hours)
    conflicts = find_interval_conflicts(
        local_start,
        estimated_min,
        active_tasks,
        tz=tz,
        exclude_task_id=exclude_task_id,
    )
    local_dl = deadline_local.astimezone(tz) if deadline_local is not None else None
    buffer_min = deadline_safety_buffer_min(estimated_min)
    latest_safe_start = local_dl - timedelta(minutes=estimated_min + buffer_min) if local_dl is not None else None
    if local_dl is None:
        deadline_risk = "none"
    elif local_start + timedelta(minutes=estimated_min) > local_dl:
        deadline_risk = "too_late"
    elif (
        category == "study_exam"
        and local_dl > current_local
        and current_local.date() < local_dl.date()
        and (local_dl - local_start) < timedelta(hours=6)
    ):
        deadline_risk = "exam_too_late"
        latest_safe_start = min(latest_safe_start, local_dl - timedelta(hours=12))
    elif latest_safe_start is not None and local_start > latest_safe_start:
        deadline_risk = "tight"
    else:
        deadline_risk = "ok"

    slot_anchor = current_local if deadline_risk in {"tight", "too_late", "exam_too_late"} else local_start
    recommended = recommend_free_slots(
        slot_anchor,
        estimated_min,
        active_tasks,
        sleep_window=sleep_window,
        quiet_hours=quiet_hours,
        tz=tz,
        now_local=current_local,
        exclude_task_id=exclude_task_id,
        deadline_local=local_dl,
    )
    delegation_candidates = [
        {
            "task_id": str(item["task_id"]),
            "title": str(item["title"]),
            "due_iso": (
                item["due_at"].astimezone(tz).isoformat(timespec="minutes")
                if hasattr(item["due_at"], "astimezone")
                else str(item["due_at"])
            ),
        }
        for item in delegation_rows
    ]
    return {
        "timezone": tz.key,
        "estimated_duration_min": estimated_min,
        "duration_source": duration_source,
        "sleep_window": sleep_window,
        "sleep_window_conflict": sleep_conflict,
        "quiet_window_overlap": quiet_overlap,
        "conflicts": conflicts,
        "recommended_slots": recommended,
        "proactive_delegation_candidates": delegation_candidates,
        "deadline_local_iso": local_dl.isoformat(timespec="minutes") if local_dl is not None else None,
        "latest_safe_start_iso": latest_safe_start.isoformat(timespec="minutes") if latest_safe_start is not None else None,
        "deadline_safety_buffer_min": buffer_min if local_dl is not None else None,
        "deadline_risk": deadline_risk,
    }
