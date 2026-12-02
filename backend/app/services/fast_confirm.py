"""Deterministic 0ms Russian confirmations for clean single-round tool executions (P-72)."""

from __future__ import annotations

from datetime import datetime
from typing import Any
from zoneinfo import ZoneInfo

from app.schemas.persona import UserPersonaState
from app.services.tools import ToolOutcome

FAST_INTERACTION_PREFIX = "fast:"

_CURRENCY_SYMBOLS: dict[str, str] = {
    "JPY": "¥",
    "USD": "$",
    "EUR": "€",
    "RUB": "₽",
    "KGS": "сом",
    "KZT": "₸",
    "KRW": "₩",
    "GBP": "£",
    "CNY": "¥",
}

_PREFIX_CURRENCIES: frozenset[str] = frozenset({"JPY", "USD", "EUR", "GBP", "KRW", "CNY"})


def is_fast_interaction_id(interaction_id: str | None) -> bool:
    """Return True if an interaction ID represents a synthetic fast-confirmed turn."""
    return isinstance(interaction_id, str) and interaction_id.startswith(FAST_INTERACTION_PREFIX)


def _format_number(value: Any) -> str:
    try:
        num = float(value)
    except (TypeError, ValueError):
        return str(value)
    if abs(num - round(num)) < 1e-6:
        return str(int(round(num)))
    formatted = f"{num:.2f}".rstrip("0").rstrip(".")
    return formatted


def _format_money(amount: Any, currency: str) -> str:
    code = (currency or "").strip().upper()
    num_str = _format_number(amount)
    symbol = _CURRENCY_SYMBOLS.get(code)
    if symbol is None:
        return f"{num_str} {code}".strip()
    if code in _PREFIX_CURRENCIES:
        return f"{symbol}{num_str}"
    return f"{num_str} {symbol}"


def _format_local_when(iso_str: str | None, tz: ZoneInfo) -> str | None:
    if not iso_str or not isinstance(iso_str, str):
        return None
    try:
        dt = datetime.fromisoformat(iso_str)
    except ValueError:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=tz)
    local_dt = dt.astimezone(tz)
    now_local = datetime.now(tz)
    hhmm = local_dt.strftime("%H:%M")
    if local_dt.date() == now_local.date():
        return hhmm
    return f"{local_dt.strftime('%d.%m')} в {hhmm}"


def _format_timer_duration(seconds: Any) -> str:
    try:
        sec = int(seconds)
    except (TypeError, ValueError):
        return ""
    if sec < 60:
        return f"{sec} сек"
    mins, rem = divmod(sec, 60)
    if rem == 0:
        return f"{mins} мин"
    return f"{mins} мин {rem} сек"


def _has_schedule_advisory(payload: dict[str, Any]) -> bool:
    return any(
        bool(payload.get(key))
        for key in (
            "conflicts",
            "quiet_window_overlap",
            "deadline_risk",
            "proactive_delegation_candidates",
        )
    )


def _format_finance_confirmation(payload: dict[str, Any]) -> str | None:
    status = payload.get("status")
    if status == "finance_logged":
        title = str(payload.get("title") or "Операция").strip()
        money = _format_money(payload.get("amount"), str(payload.get("currency") or ""))
        cat = str(payload.get("category_label_ru") or "").strip()
        verb = "Записал пополнение" if payload.get("kind") == "credit" else "Записал расход"
        base_cur = str(payload.get("base_currency") or "").strip().upper()
        cur = str(payload.get("currency") or "").strip().upper()
        approx = ""
        if base_cur and cur and base_cur != cur and payload.get("base_amount") is not None:
            approx = f" (≈ {_format_money(payload['base_amount'], base_cur)})"
        cat_part = f" в «{cat}»" if cat else ""
        return f"{verb}: «{title}» на {money}{approx}{cat_part}."

    if status == "finance_updated":
        title = str(payload.get("title") or "Операция").strip()
        money = _format_money(payload.get("amount"), str(payload.get("currency") or ""))
        cat = str(payload.get("category_label_ru") or "").strip()
        cat_part = f" ({cat})" if cat else ""
        return f"Обновил запись: «{title}» — {money}{cat_part}."

    if status == "finance_deleted":
        title = str(payload.get("title") or "Операция").strip()
        money = _format_money(payload.get("amount"), str(payload.get("currency") or ""))
        return f"Удалил запись «{title}» ({money})."

    if status == "finance_settings_updated":
        base_cur = str(payload.get("base_currency") or "").strip().upper()
        limit_val = payload.get("monthly_spending_limit")
        if limit_val is not None and float(limit_val) > 0:
            return f"Обновил бюджет: основная валюта {base_cur}, месячный лимит {_format_money(limit_val, base_cur)}."
        return f"Обновил настройки бюджета: основная валюта {base_cur}."

    return None


def _format_single_tool_confirmation(name: str, payload: dict[str, Any], *, tz: ZoneInfo) -> str | None:
    if name == "manage_finance":
        return _format_finance_confirmation(payload)

    if name in {"manage_ideas", "save_idea"}:
        if payload.get("status") != "idea_saved":
            return None
        title = str(payload.get("title") or "Идея").strip()
        tag = str(payload.get("tag") or "").strip()
        tag_part = f" (#{tag})" if tag else ""
        return f"Сохранил идею «{title}»{tag_part}."

    if name == "create_task":
        if payload.get("status") != "created" or _has_schedule_advisory(payload):
            return None
        title = str(payload.get("title") or "Задача").strip()
        if payload.get("kind") == "timer" and payload.get("timer_seconds"):
            dur = _format_timer_duration(payload.get("timer_seconds"))
            return f"Запустил таймер «{title}» на {dur}." if dur else f"Запустил таймер «{title}»."
        when = _format_local_when(payload.get("scheduled_at"), tz)
        if payload.get("merged_with_previous") or payload.get("deduplicated"):
            return f"Обновил задачу «{title}» на {when}." if when else f"Обновил задачу «{title}»."
        return f"Поставил задачу «{title}» на {when}." if when else f"Поставил задачу «{title}»."

    if name == "complete_task":
        if payload.get("status") != "completed":
            return None
        title = str(payload.get("title") or "Задача").strip()
        next_when = _format_local_when(payload.get("next_scheduled_at_iso"), tz)
        if next_when:
            return f"Отметил задачу «{title}» выполненной. Следующий повтор на {next_when}."
        return f"Отметил задачу «{title}» выполненной."

    if name == "cancel_task":
        if payload.get("status") != "cancelled":
            return None
        title = str(payload.get("title") or "Задача").strip()
        if payload.get("series_cancelled"):
            count = payload.get("cancelled_count")
            count_part = f" ({count})" if count is not None else ""
            return f"Отменил серию задач «{title}»{count_part}."
        return f"Отменил задачу «{title}»."

    if name == "cancel_timer":
        if "end_reason" not in payload:
            return None
        title = str(payload.get("title") or "").strip()
        return f"Остановил таймер «{title}»." if title else "Остановил таймер."

    if name == "reschedule_task":
        if payload.get("status") not in {"shifted", "rescheduled"} or _has_schedule_advisory(payload):
            return None
        title = str(payload.get("title") or "").strip()
        when = _format_local_when(payload.get("new_scheduled_at"), tz)
        base = (
            f"Перенёс задачу «{title}» на {when}."
            if title and when
            else f"Перенёс задачу «{title}»."
            if title
            else f"Перенёс задачу на {when}."
            if when
            else "Перенёс задачу."
        )
        fallback = str(payload.get("fallback_action") or "").strip()
        if payload.get("mode") == "bargain" and fallback:
            return f"{base} План Б: {fallback}."
        return base

    if name == "update_task":
        if payload.get("status") != "updated" or _has_schedule_advisory(payload):
            return None
        title = str(payload.get("title") or "Задача").strip()
        when = _format_local_when(payload.get("scheduled_at_iso"), tz)
        if payload.get("schedule_changed") and when:
            return f"Обновил задачу «{title}» — на {when}."
        return f"Обновил задачу «{title}»."

    return None


def build_fast_confirmation_reply(
    calls_and_outcomes: list[tuple[str, ToolOutcome]],
    *,
    persona: UserPersonaState,
) -> str | None:
    """
    Build a deterministic Russian confirmation to skip a slow Round 2 LLM call.

    Returns None whenever a follow-up LLM synthesis is still valuable (errors,
    conflicts/advisories, queries/planning/web/memory/subagents).
    """
    if not calls_and_outcomes:
        return None
    if any(outcome.is_error for _, outcome in calls_and_outcomes):
        return None

    if len(calls_and_outcomes) == 1:
        name, outcome = calls_and_outcomes[0]
        if name == "answer_question" and outcome.payload.get("route") == "answer":
            answer = str(outcome.payload.get("answer") or "").strip()
            if answer:
                return answer

    parts: list[str] = []
    tz = persona.timezone_info
    for name, outcome in calls_and_outcomes:
        part = _format_single_tool_confirmation(name, outcome.payload, tz=tz)
        if not part:
            return None
        parts.append(part)
    return " ".join(parts)
