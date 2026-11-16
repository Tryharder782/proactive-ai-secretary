"""Proactive Nudge briefing builder ('what to do now + what comes next')."""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from datetime import datetime, time, timedelta
from typing import Any
from zoneinfo import ZoneInfo

from app.schemas.persona import UserPersonaState
from app.services.scheduler import (
    deadline_safety_buffer_min,
    interval_overlaps_any_window,
    interval_overlaps_daily_window,
    parse_hhmm_window,
)


def _task_local_bounds(task: Mapping[str, Any], tz: ZoneInfo) -> tuple[datetime, datetime, int]:
    raw_start = task["scheduled_at"]
    if isinstance(raw_start, str):
        raw_start = datetime.fromisoformat(raw_start)
    start_local = raw_start.astimezone(tz)
    duration_min = int(task.get("duration_min") or 45)
    end_local = start_local + timedelta(minutes=duration_min)
    return start_local, end_local, duration_min


def _task_deadline_local(task: Mapping[str, Any], tz: ZoneInfo) -> datetime | None:
    raw_deadline = task.get("deadline")
    if raw_deadline is None:
        return None
    if isinstance(raw_deadline, str):
        raw_deadline = datetime.fromisoformat(raw_deadline)
    return raw_deadline.astimezone(tz)


def _serialize_briefing_item(task: Mapping[str, Any], tz: ZoneInfo) -> dict[str, Any]:
    start_local, end_local, duration_min = _task_local_bounds(task, tz)
    deadline_local = _task_deadline_local(task, tz)
    return {
        "task_id": str(task["id"]),
        "title": str(task["title"]),
        "category": str(task.get("category") or "project"),
        "status": str(task.get("status") or "pending"),
        "scheduled_at_local_iso": start_local.isoformat(timespec="minutes"),
        "ends_at_local_iso": end_local.isoformat(timespec="minutes"),
        "deadline_local_iso": deadline_local.isoformat(timespec="minutes") if deadline_local is not None else None,
        "duration_min": duration_min,
        "escalation_level": str(task.get("escalation_level") or "soft_push"),
        "criticality": "critical" if task.get("escalation_level") == "fullscreen_lock" else "ordinary",
        "recurrence_rule": task.get("recurrence_rule"),
        "delegatable_to_ai": bool(task.get("delegatable_to_ai", False)),
        "homework_ready": bool(task.get("homework_ready", False)),
    }


def _minutes_until_sleep_start(now_local: datetime, sleep_window: str, tz: ZoneInfo) -> int | None:
    parsed = parse_hhmm_window(sleep_window)
    if parsed is None:
        return None
    sleep_start_t, _ = parsed
    candidate = datetime.combine(now_local.date(), sleep_start_t, tzinfo=tz)
    if candidate <= now_local:
        candidate = datetime.combine(now_local.date() + timedelta(days=1), sleep_start_t, tzinfo=tz)
    return max(0, int((candidate - now_local).total_seconds() // 60))


def build_proactive_briefing(
    persona: UserPersonaState,
    *,
    now_local: datetime,
    active_tasks: Sequence[Mapping[str, Any]],
    delegation_candidates: Sequence[Mapping[str, Any]],
) -> dict[str, Any]:
    """Summarize what needs attention right now, what comes next, and the next open focus gap."""
    tz = persona.timezone_info
    local_now = now_local.astimezone(tz)
    sorted_tasks = sorted(active_tasks, key=lambda item: _task_local_bounds(item, tz)[0])

    current_item: dict[str, Any] | None = None
    next_item: dict[str, Any] | None = None
    upcoming_items: list[dict[str, Any]] = []
    deadline_alerts: list[dict[str, Any]] = []

    recent_cutoff = local_now - timedelta(hours=2)
    for task in sorted_tasks:
        start_local, end_local, duration_min = _task_local_bounds(task, tz)
        deadline_local = _task_deadline_local(task, tz)
        serialized = _serialize_briefing_item(task, tz)
        if deadline_local is not None and local_now < deadline_local:
            safe_start = deadline_local - timedelta(minutes=duration_min + deadline_safety_buffer_min(duration_min))
            if end_local < local_now or local_now >= safe_start:
                deadline_alerts.append(serialized)
        if end_local < recent_cutoff:
            continue
        if start_local <= local_now < end_local or (start_local < local_now and current_item is None):
            if current_item is None:
                current_item = serialized
                continue
        if start_local > local_now:
            if next_item is None:
                next_item = serialized
            upcoming_items.append(serialized)

    # Free gap lasts from current anchor (either now or when current_task finishes) until next_task or sleep.
    gap_start = local_now
    if current_item is not None:
        cur_end = datetime.fromisoformat(current_item["ends_at_local_iso"]).astimezone(tz)
        if cur_end > gap_start:
            gap_start = cur_end

    if next_item is not None:
        next_start = datetime.fromisoformat(next_item["scheduled_at_local_iso"]).astimezone(tz)
        free_window_min = max(0, int((next_start - gap_start).total_seconds() // 60))
    else:
        free_window_min = _minutes_until_sleep_start(gap_start, persona.daily_routine.sleep_window, tz)

    in_sleep = interval_overlaps_daily_window(local_now, 15, persona.daily_routine.sleep_window)
    in_quiet = in_sleep or interval_overlaps_any_window(local_now, 15, persona.daily_routine.quiet_hours)

    urgent_critical = (
        current_item is not None and current_item["escalation_level"] == "fullscreen_lock"
    ) or (
        next_item is not None
        and next_item["escalation_level"] == "fullscreen_lock"
        and (datetime.fromisoformat(next_item["scheduled_at_local_iso"]).astimezone(tz) - local_now)
        <= timedelta(minutes=15)
    )
    if urgent_critical:
        nudge_mode = "fullscreen_lock"
    elif in_quiet:
        nudge_mode = "quiet"
    else:
        nudge_mode = "soft_nudge"

    candidates = [
        {
            "task_id": str(item["task_id"]),
            "title": str(item["title"]),
            "due_iso": (
                item["due_at"].astimezone(tz).isoformat(timespec="minutes")
                if hasattr(item["due_at"], "astimezone")
                else str(item["due_at"])
            ),
        }
        for item in delegation_candidates
    ]

    parts: list[str] = []
    if current_item is not None:
        end_hhmm = current_item["ends_at_local_iso"][11:16]
        parts.append(f"Сейчас по плану: {current_item['title']} (до {end_hhmm}).")
    else:
        parts.append("Сейчас жёстких слотов нет — отличное окно для Project или отдыха.")
    if next_item is not None:
        next_hhmm = next_item["scheduled_at_local_iso"][11:16]
        parts.append(f"Дальше в {next_hhmm}: {next_item['title']}.")
    if deadline_alerts:
        urgent = deadline_alerts[0]
        dl_hhmm = (urgent.get("deadline_local_iso") or "")[11:16]
        parts.append(
            f"Не забудь до дедлайна к {dl_hhmm}: {urgent['title']} (нужно ~{urgent['duration_min']} мин)."
        )
    if free_window_min is not None and free_window_min >= 45:
        parts.append(f"Свободное окно: ~{free_window_min} мин — можно спокойно закрыть задачу по работе.")
    elif in_sleep and not urgent_critical:
        parts.append(f"Идёт окно сна ({persona.daily_routine.sleep_window}) — без срочных уведомлений.")
    if candidates:
        parts.append(f"Могу взять на черновик учебную задачу: {candidates[0]['title']}.")

    return {
        "timezone": tz.key,
        "generated_at_local_iso": local_now.isoformat(timespec="minutes"),
        "in_quiet_hours": in_quiet,
        "nudge_mode": nudge_mode,
        "current_task": current_item,
        "next_task": next_item,
        "free_window_until_next_min": free_window_min,
        "upcoming_tasks": upcoming_items[:6],
        "deadline_alerts": deadline_alerts[:4],
        "delegation_candidates": candidates,
        "spoken_briefing": " ".join(parts),
    }


def parse_hhmm_time(hhmm: str) -> time:
    """Parse 'HH:MM' into naive time object."""
    parts = hhmm.strip().split(":")
    if len(parts) != 2:
        raise ValueError("local_start_hhmm must use HH:MM format")
    return time(int(parts[0]), int(parts[1]))
