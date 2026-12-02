"""Versioned Gemini API USD pricing, non-double-counting ledger persistence, and GCP-style aggregations."""

from __future__ import annotations

import json
import logging
import math
import re
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
from typing import Any
from unittest.mock import NonCallableMock
from uuid import UUID, uuid4
from zoneinfo import ZoneInfo

logger = logging.getLogger("proactive_ai_backend")

PRICE_CATALOG_VERSION = "2026-11-28-v1"
PRICE_SOURCE_URL = "https://ai.google.dev/gemini-api/docs/pricing"
BILLING_DISCLAIMER_RU = (
    "Оценка по публичным тарифам Gemini API (snapshot 2026-11-28-v1); "
    "не является фактическим списанием GCP, остатком предоплаты или промо-кредитов."
)

PURPOSE_LABELS_RU: dict[str, str] = {
    "orchestrator": "Оркестратор (планирование и действия)",
    "assistant_question": "Вопросы и скриншоты",
    "place_lookup": "Поиск мест (Google Maps)",
    "web_search": "Веб-поиск (Google Search)",
    "live_voice": "Живой голос (Live)",
    "study_start": "Старт учебного спринта",
    "study_turn": "Ход учебного спринта",
    "homework_worker": "Фоновое задание",
    "tts": "Озвучка (TTS)",
    "archivist": "Ночной архивариус",
    "embedding": "Эмбеддинги памяти",
}


@dataclass(frozen=True, slots=True)
class ModelPricingRate:
    model: str
    modality: str
    input_per_1m_usd: Decimal
    cached_input_per_1m_usd: Decimal | None
    output_per_1m_usd: Decimal
    notes: str = ""


MODEL_PRICING_CATALOG: dict[tuple[str, str], ModelPricingRate] = {
    ("gemini-4-hydrogen", "text"): ModelPricingRate(
        model="gemini-4-hydrogen",
        modality="text",
        input_per_1m_usd=Decimal("1.50"),
        cached_input_per_1m_usd=Decimal("0.075"),
        output_per_1m_usd=Decimal("7.50"),
        notes="Standard paid tier; implicit/explicit cache read $0.075/1M",
    ),
    ("gemini-4-hydrogen", "multimodal"): ModelPricingRate(
        model="gemini-4-hydrogen",
        modality="multimodal",
        input_per_1m_usd=Decimal("1.50"),
        cached_input_per_1m_usd=Decimal("0.075"),
        output_per_1m_usd=Decimal("7.50"),
        notes="Unified input rate (text/image/video/audio)",
    ),
    ("gemini-3.8-flash-tts", "audio_tts"): ModelPricingRate(
        model="gemini-3.8-flash-tts",
        modality="audio_tts",
        input_per_1m_usd=Decimal("0.50"),
        cached_input_per_1m_usd=None,
        output_per_1m_usd=Decimal("9.00"),
        notes="Introductory TTS rate through 2026-12-31",
    ),
    ("gemini-3.8-live", "live_audio"): ModelPricingRate(
        model="gemini-3.8-live",
        modality="live_audio",
        input_per_1m_usd=Decimal("3.00"),
        cached_input_per_1m_usd=None,
        output_per_1m_usd=Decimal("12.00"),
        notes="Live API native audio rates",
    ),
    ("gemini-3.8-live", "text"): ModelPricingRate(
        model="gemini-3.8-live",
        modality="text",
        input_per_1m_usd=Decimal("0.75"),
        cached_input_per_1m_usd=None,
        output_per_1m_usd=Decimal("4.50"),
        notes="Live API text-only turn rates",
    ),
    ("gemini-embedding-001", "embedding"): ModelPricingRate(
        model="gemini-embedding-001",
        modality="embedding",
        input_per_1m_usd=Decimal("0.15"),
        cached_input_per_1m_usd=None,
        output_per_1m_usd=Decimal("0.00"),
        notes="Standard paid tier embedding input rate",
    ),
}


@dataclass(frozen=True, slots=True)
class CostEstimate:
    estimated_cost_usd: Decimal | None
    pricing_status: str
    price_version: str
    price_snapshot: dict[str, Any]


@dataclass(frozen=True, slots=True)
class UsageEventRecord:
    user_id: UUID
    purpose: str
    endpoint: str
    configured_model: str
    reported_model: str | None = None
    modality: str = "text"
    outcome: str = "completed"
    latency_ms: int | None = None
    tools_invoked: tuple[str, ...] = ()
    request_id: str | None = None
    session_id: str | None = None
    round_index: int = 1
    input_tokens: int | None = None
    cached_tokens: int | None = None
    output_tokens: int | None = None
    estimated_cost_usd: Decimal | None = None
    pricing_status: str = "unknown_model_price"
    price_version: str = PRICE_CATALOG_VERSION
    price_snapshot: dict[str, Any] = field(default_factory=dict)
    input_preview: str | None = None
    output_preview: str | None = None
    tool_details: tuple[dict[str, Any], ...] = ()
    id: UUID = field(default_factory=uuid4)
    created_at: datetime = field(default_factory=lambda: datetime.now(timezone.utc))


_SECRET_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"AIza[0-9A-Za-z_\-]{12,}"), "[REDACTED_KEY]"),
    (re.compile(r"\bBearer\s+[A-Za-z0-9._\-+/=]{8,}", re.IGNORECASE), "Bearer [REDACTED]"),
    (re.compile(r"\bsk-[A-Za-z0-9_\-]{12,}"), "[REDACTED_KEY]"),
    (re.compile(r"(?i)\b(api[_-]?key|token|secret|password)\s*[:=]\s*[^\s,;]+"), r"\1=[REDACTED]"),
)
_BINARY_OR_SECRET_KEYS = frozenset(
    {
        "image_base64",
        "data_base64",
        "attachments",
        "audio_base64",
        "base64",
        "data",
        "embedding",
        "token",
        "secret",
        "password",
        "authorization",
        "api_key",
    }
)
_TURN_PURPOSE_PRIORITY: dict[str, int] = {
    "live_voice": 0,
    "orchestrator": 0,
    "assistant_question": 0,
    "study_start": 0,
    "study_turn": 0,
    "homework_worker": 0,
    "archivist": 0,
    "place_lookup": 1,
    "web_search": 1,
    "tts": 2,
    "embedding": 2,
}


def sanitize_preview(text: str | None, *, max_len: int = 500) -> str | None:
    if text is None:
        return None
    cleaned = " ".join(str(text).split())
    if not cleaned:
        return None
    for pattern, repl in _SECRET_PATTERNS:
        cleaned = pattern.sub(repl, cleaned)
    if len(cleaned) <= max_len:
        return cleaned
    return cleaned[: max(1, max_len - 1)].rstrip() + "…"


def _strip_sensitive_value(value: Any, depth: int = 0) -> Any:
    if depth >= 4:
        return "…"
    if isinstance(value, dict):
        out: dict[str, Any] = {}
        for k, v in list(value.items())[:12]:
            key = str(k)
            if key.lower() in _BINARY_OR_SECRET_KEYS:
                out[key] = "[omitted]"
            else:
                out[key] = _strip_sensitive_value(v, depth + 1)
        return out
    if isinstance(value, (list, tuple)):
        return [_strip_sensitive_value(item, depth + 1) for item in list(value)[:6]]
    if isinstance(value, str):
        return sanitize_preview(value, max_len=160)
    return value


def sanitize_tool_args(args: Any, *, max_len: int = 240) -> str | None:
    if args is None or args == {} or args == "":
        return None
    if isinstance(args, str):
        try:
            args = json.loads(args)
        except ValueError:
            return sanitize_preview(args, max_len=max_len)
    stripped = _strip_sensitive_value(args)
    if stripped == {} or stripped == []:
        return None
    raw = json.dumps(stripped, ensure_ascii=False, separators=(", ", ": "))
    return sanitize_preview(raw, max_len=max_len)


def sanitize_tool_result(payload: Any, *, max_len: int = 320) -> str | None:
    if payload is None or payload == {} or payload == "":
        return None
    if isinstance(payload, str):
        return sanitize_preview(payload, max_len=max_len)
    stripped = _strip_sensitive_value(payload)
    if stripped == {} or stripped == []:
        return None
    if isinstance(stripped, dict):
        preferred: list[str] = []
        for field_name in ("status", "title", "message", "error", "summary", "answer"):
            val = stripped.get(field_name)
            if isinstance(val, str) and val.strip():
                preferred.append(f"{field_name}: {val.strip()}" if field_name != "message" else val.strip())
        if preferred and len(stripped) > 4:
            return sanitize_preview("; ".join(preferred[:3]), max_len=max_len)
    raw = json.dumps(stripped, ensure_ascii=False, separators=(", ", ": "))
    return sanitize_preview(raw, max_len=max_len)


def build_tool_detail(
    name: str,
    args: Any = None,
    *,
    payload: Any = None,
    is_error: bool = False,
    status: str | None = None,
    duration_ms: int | None = None,
) -> dict[str, Any]:
    clean_name = " ".join(str(name or "").split())[:64] or "tool"
    if status:
        eff_status = str(status).strip()[:32]
    elif is_error:
        eff_status = "error"
    elif isinstance(payload, dict) and payload.get("status"):
        eff_status = str(payload["status"]).strip()[:32]
    else:
        eff_status = "ok"
    return {
        "name": clean_name,
        "status": eff_status,
        "duration_ms": max(0, int(duration_ms)) if duration_ms is not None else None,
        "args_summary": sanitize_tool_args(args),
        "result_summary": sanitize_tool_result(payload),
    }


def normalize_tool_details(raw: Any) -> list[dict[str, Any]]:
    if not raw:
        return []
    parsed: Any = raw
    if isinstance(raw, str):
        try:
            parsed = json.loads(raw)
        except ValueError:
            return []
    if not isinstance(parsed, (list, tuple)):
        return []
    items: list[dict[str, Any]] = []
    for entry in parsed[:16]:
        if not isinstance(entry, dict):
            continue
        name = " ".join(str(entry.get("name") or "").split())[:64]
        if not name:
            continue
        dur = entry.get("duration_ms")
        items.append(
            {
                "name": name,
                "status": str(entry.get("status") or "ok").strip()[:32],
                "duration_ms": max(0, int(dur)) if isinstance(dur, int) and not isinstance(dur, bool) and dur >= 0 else None,
                "args_summary": sanitize_preview(entry.get("args_summary"), max_len=240)
                if entry.get("args_summary") is not None
                else None,
                "result_summary": sanitize_preview(entry.get("result_summary"), max_len=320)
                if entry.get("result_summary") is not None
                else None,
            }
        )
    return items


def _non_neg_int(value: Any) -> int | None:
    if isinstance(value, int) and not isinstance(value, bool) and value >= 0:
        return value
    return None


def _normalize_model_id(model: str) -> str:
    cleaned = (model or "").strip().lower()
    if cleaned.startswith("models/"):
        cleaned = cleaned[len("models/") :]
    return cleaned


def extract_interactions_usage(usage: Any) -> tuple[int | None, int | None, int | None]:
    if usage is None:
        return None, None, None
    return (
        _non_neg_int(getattr(usage, "total_input_tokens", None)),
        _non_neg_int(getattr(usage, "total_cached_tokens", None)),
        _non_neg_int(getattr(usage, "total_output_tokens", None)),
    )


def extract_live_usage(usage_metadata: Any) -> tuple[int | None, int | None, int | None]:
    if usage_metadata is None:
        return None, None, None
    prompt_tok = _non_neg_int(getattr(usage_metadata, "prompt_token_count", None))
    tool_prompt_tok = _non_neg_int(getattr(usage_metadata, "tool_use_prompt_token_count", None))
    cached_tok = _non_neg_int(getattr(usage_metadata, "cached_content_token_count", None))
    response_tok = _non_neg_int(getattr(usage_metadata, "response_token_count", None))
    thoughts_tok = _non_neg_int(getattr(usage_metadata, "thoughts_token_count", None))

    input_tok = (prompt_tok + (tool_prompt_tok or 0)) if prompt_tok is not None else None
    output_tok = (response_tok + (thoughts_tok or 0)) if response_tok is not None else None
    if cached_tok is None and input_tok is not None and output_tok is not None:
        cached_tok = 0
    return input_tok, cached_tok, output_tok


def extract_generate_content_usage(usage_metadata: Any) -> tuple[int | None, int | None, int | None]:
    if usage_metadata is None:
        return None, None, None
    prompt_tok = _non_neg_int(getattr(usage_metadata, "prompt_token_count", None))
    tool_prompt_tok = _non_neg_int(getattr(usage_metadata, "tool_use_prompt_token_count", None))
    cached_tok = _non_neg_int(getattr(usage_metadata, "cached_content_token_count", None))
    candidates_tok = _non_neg_int(getattr(usage_metadata, "candidates_token_count", None))
    thoughts_tok = _non_neg_int(getattr(usage_metadata, "thoughts_token_count", None))

    input_tok = (prompt_tok + (tool_prompt_tok or 0)) if prompt_tok is not None else None
    if candidates_tok is not None:
        output_tok = candidates_tok + (thoughts_tok or 0)
    else:
        output_tok = thoughts_tok
    if cached_tok is None and input_tok is not None and output_tok is not None:
        cached_tok = 0
    return input_tok, cached_tok, output_tok


def extract_embedding_usage(response: Any) -> tuple[int | None, int | None, int | None]:
    if response is None:
        return None, None, None
    embeddings = getattr(response, "embeddings", None)
    if not embeddings:
        return None, None, None
    total = 0
    saw_count = False
    for item in embeddings:
        stats = getattr(item, "statistics", None)
        tok = _non_neg_int(getattr(stats, "token_count", None)) if stats is not None else None
        if tok is not None:
            total += tok
            saw_count = True
    if not saw_count:
        return None, None, None
    return total, None, 0


def estimate_call_cost(
    *,
    model: str,
    modality: str,
    input_tokens: int | None,
    cached_tokens: int | None,
    output_tokens: int | None,
    outcome: str = "completed",
) -> CostEstimate:
    clean_model = _normalize_model_id(model)
    clean_modality = (modality or "text").strip().lower()
    rate = MODEL_PRICING_CATALOG.get((clean_model, clean_modality))
    base_snapshot: dict[str, Any] = {
        "price_version": PRICE_CATALOG_VERSION,
        "source_url": PRICE_SOURCE_URL,
        "model": clean_model,
        "modality": clean_modality,
        "outcome": outcome,
    }
    if rate is None:
        return CostEstimate(
            estimated_cost_usd=None,
            pricing_status="unknown_model_price",
            price_version=PRICE_CATALOG_VERSION,
            price_snapshot=base_snapshot,
        )

    snapshot = {
        **base_snapshot,
        "input_per_1m_usd": str(rate.input_per_1m_usd),
        "cached_input_per_1m_usd": str(rate.cached_input_per_1m_usd) if rate.cached_input_per_1m_usd is not None else None,
        "output_per_1m_usd": str(rate.output_per_1m_usd),
        "notes": rate.notes,
    }

    if input_tokens is None or (clean_modality != "embedding" and (cached_tokens is None or output_tokens is None)):
        return CostEstimate(
            estimated_cost_usd=None,
            pricing_status="missing_usage_counters",
            price_version=PRICE_CATALOG_VERSION,
            price_snapshot=snapshot,
        )

    eff_cached = cached_tokens or 0
    eff_output = output_tokens or 0
    if outcome != "completed" and (input_tokens + eff_output) == 0:
        return CostEstimate(
            estimated_cost_usd=None,
            pricing_status="missing_usage_counters",
            price_version=PRICE_CATALOG_VERSION,
            price_snapshot=snapshot,
        )

    if eff_cached > 0 and rate.cached_input_per_1m_usd is None:
        return CostEstimate(
            estimated_cost_usd=None,
            pricing_status="unknown_cached_price",
            price_version=PRICE_CATALOG_VERSION,
            price_snapshot=snapshot,
        )

    billable_cached = min(input_tokens, eff_cached)
    uncached = max(0, input_tokens - billable_cached)
    million = Decimal("1000000")
    raw_usd = (
        Decimal(uncached) * rate.input_per_1m_usd
        + (Decimal(billable_cached) * rate.cached_input_per_1m_usd if rate.cached_input_per_1m_usd is not None else Decimal("0"))
        + Decimal(eff_output) * rate.output_per_1m_usd
    ) / million
    quantized = raw_usd.quantize(Decimal("0.00000001"), rounding=ROUND_HALF_UP)
    return CostEstimate(
        estimated_cost_usd=quantized,
        pricing_status="priced",
        price_version=PRICE_CATALOG_VERSION,
        price_snapshot=snapshot,
    )


def _resolve_pool(state_or_pool: Any) -> Any:
    if state_or_pool is None:
        return None
    if hasattr(state_or_pool, "db_pool"):
        return getattr(state_or_pool, "db_pool", None)
    return state_or_pool


async def write_usage_event(pool: Any, record: UsageEventRecord) -> None:
    """Persist one provider usage event to Postgres without affecting request control flow."""
    if pool is None or isinstance(pool, NonCallableMock) or not callable(getattr(pool, "acquire", None)):
        return
    try:
        acquire = pool.acquire()
        if not hasattr(acquire, "__aenter__"):
            return

        async with acquire as conn:
            if not callable(getattr(conn, "execute", None)):
                return
            await conn.execute(
                """
                INSERT INTO llm_usage_events(
                    id, user_id, created_at, purpose, endpoint, configured_model, reported_model,
                    modality, outcome, latency_ms, tools_invoked, request_id, session_id, round_index,
                    input_tokens, cached_tokens, output_tokens, estimated_cost_usd,
                    pricing_status, price_version, price_snapshot,
                    input_preview, output_preview, tool_details
                )
                VALUES (
                    $1, $2, $3, $4, $5, $6, $7,
                    $8, $9, $10, $11::text[], $12, $13, $14,
                    $15, $16, $17, $18,
                    $19, $20, $21::jsonb,
                    $22, $23, $24::jsonb
                )
                """,
                record.id,
                record.user_id,
                record.created_at,
                record.purpose[:48],
                record.endpoint[:96],
                record.configured_model[:80],
                record.reported_model[:80] if record.reported_model else None,
                record.modality[:32],
                record.outcome[:24],
                record.latency_ms,
                list(record.tools_invoked),
                record.request_id[:128] if record.request_id else None,
                record.session_id[:128] if record.session_id else None,
                max(1, int(record.round_index)),
                record.input_tokens,
                record.cached_tokens,
                record.output_tokens,
                record.estimated_cost_usd,
                record.pricing_status[:32],
                record.price_version[:32],
                json.dumps(record.price_snapshot, ensure_ascii=False),
                record.input_preview,
                record.output_preview,
                json.dumps(list(record.tool_details), ensure_ascii=False),
            )
    except Exception as exc:
        logger.warning("usage_ledger_write_failed error=%s", type(exc).__name__)


async def update_usage_event_details(
    state_or_pool: Any,
    *,
    user_id: UUID | None,
    event_id: UUID | None,
    tool_details: list[dict[str, Any]] | tuple[dict[str, Any], ...] | None = None,
    output_preview: str | None = None,
) -> None:
    """Attach executed tool summaries or final turn preview to an existing usage event."""
    if user_id is None or event_id is None:
        return
    pool = _resolve_pool(state_or_pool)
    if pool is None or isinstance(pool, NonCallableMock) or not callable(getattr(pool, "acquire", None)):
        return
    try:
        acquire = pool.acquire()
        if not hasattr(acquire, "__aenter__"):
            return
        norm_tools = normalize_tool_details(tool_details) if tool_details is not None else None
        clean_out = sanitize_preview(output_preview, max_len=600) if output_preview is not None else None
        if norm_tools is None and clean_out is None:
            return
        async with acquire as conn:
            if not callable(getattr(conn, "execute", None)):
                return
            await conn.execute(
                """
                UPDATE llm_usage_events
                SET tool_details = COALESCE($3::jsonb, tool_details),
                    output_preview = COALESCE($4, output_preview)
                WHERE id = $1 AND user_id = $2
                """,
                event_id,
                user_id,
                json.dumps(norm_tools, ensure_ascii=False) if norm_tools is not None else None,
                clean_out,
            )
    except Exception as exc:
        logger.warning("usage_ledger_update_failed error=%s", type(exc).__name__)


async def record_usage_event(
    state_or_pool: Any,
    *,
    user_id: UUID | None,
    purpose: str,
    endpoint: str,
    configured_model: str,
    reported_model: str | None = None,
    modality: str = "text",
    outcome: str = "completed",
    latency_ms: int | None = None,
    tools_invoked: tuple[str, ...] | list[str] = (),
    request_id: str | None = None,
    session_id: str | None = None,
    round_index: int = 1,
    input_tokens: int | None = None,
    cached_tokens: int | None = None,
    output_tokens: int | None = None,
    input_preview: str | None = None,
    output_preview: str | None = None,
    tool_details: list[dict[str, Any]] | tuple[dict[str, Any], ...] = (),
    background_tasks: Any | None = None,
) -> UsageEventRecord | None:
    if user_id is None:
        return None
    pricing_model = _normalize_model_id(reported_model or "")
    est = estimate_call_cost(
        model=pricing_model or configured_model,
        modality=modality,
        input_tokens=input_tokens,
        cached_tokens=cached_tokens,
        output_tokens=output_tokens,
        outcome=outcome,
    )
    if est.pricing_status == "unknown_model_price" and pricing_model and pricing_model != _normalize_model_id(configured_model):
        est = estimate_call_cost(
            model=configured_model,
            modality=modality,
            input_tokens=input_tokens,
            cached_tokens=cached_tokens,
            output_tokens=output_tokens,
            outcome=outcome,
        )
    dedup_tools = tuple(dict.fromkeys(str(t).strip() for t in tools_invoked if str(t).strip()))
    clean_input_preview = sanitize_preview(input_preview, max_len=500)
    clean_output_preview = sanitize_preview(output_preview, max_len=600)
    norm_tool_details = tuple(normalize_tool_details(tool_details))
    record = UsageEventRecord(
        user_id=user_id,
        purpose=purpose,
        endpoint=endpoint,
        configured_model=configured_model,
        reported_model=reported_model,
        modality=modality,
        outcome=outcome,
        latency_ms=max(0, int(latency_ms)) if latency_ms is not None else None,
        tools_invoked=dedup_tools,
        request_id=request_id,
        session_id=session_id,
        round_index=max(1, int(round_index)),
        input_tokens=input_tokens,
        cached_tokens=cached_tokens,
        output_tokens=output_tokens,
        estimated_cost_usd=est.estimated_cost_usd,
        pricing_status=est.pricing_status,
        price_version=est.price_version,
        price_snapshot=est.price_snapshot,
        input_preview=clean_input_preview,
        output_preview=clean_output_preview,
        tool_details=norm_tool_details,
    )
    pool = _resolve_pool(state_or_pool)
    if background_tasks is not None and callable(getattr(background_tasks, "add_task", None)):
        background_tasks.add_task(write_usage_event, pool, record)
    else:
        await write_usage_event(pool, record)
    return record


def resolve_analytics_window(
    *,
    range_key: str,
    now_utc: datetime,
    owner_tz: ZoneInfo,
    start_iso: str | None = None,
    end_iso: str | None = None,
) -> tuple[datetime, datetime, str]:
    """Resolve time window (UTC bounds) and automatic bucket granularity ('5m' | '1h' | '1d')."""
    if range_key == "1h":
        return now_utc - timedelta(hours=1), now_utc, "5m"
    if range_key == "24h":
        return now_utc - timedelta(hours=24), now_utc, "1h"
    if range_key == "7d":
        return now_utc - timedelta(days=7), now_utc, "1d"
    if range_key == "30d":
        return now_utc - timedelta(days=30), now_utc, "1d"
    if range_key == "custom":
        if not start_iso or not end_iso:
            raise ValueError("start_iso и end_iso обязательны для произвольного периода.")
        s_dt = _parse_bound_iso(start_iso, owner_tz, end_of_day=False)
        e_dt = _parse_bound_iso(end_iso, owner_tz, end_of_day=True)
        if e_dt <= s_dt:
            raise ValueError("Конец периода должен быть позже начала.")
        span = e_dt - s_dt
        if span > timedelta(days=366):
            raise ValueError("Произвольный период не может превышать 366 дней.")
        if span <= timedelta(hours=3):
            bucket = "5m"
        elif span <= timedelta(days=3):
            bucket = "1h"
        else:
            bucket = "1d"
        return s_dt, e_dt, bucket
    raise ValueError(f"Unsupported range: {range_key}")


def _parse_bound_iso(raw: str, owner_tz: ZoneInfo, *, end_of_day: bool) -> datetime:
    s = raw.strip()
    if len(s) == 10:
        from datetime import date as _date, time as _time

        d = _date.fromisoformat(s)
        local_dt = datetime.combine(d, _time(23, 59, 59) if end_of_day else _time(0, 0, 0), tzinfo=owner_tz)
        return local_dt.astimezone(timezone.utc)
    dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=owner_tz)
    return dt.astimezone(timezone.utc)


def _percentile(sorted_vals: list[int], q: float) -> int | None:
    if not sorted_vals:
        return None
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    idx = max(0, min(len(sorted_vals) - 1, math.ceil(q * len(sorted_vals)) - 1))
    return sorted_vals[idx]


def _bucket_floor(dt_local: datetime, bucket_size: str) -> datetime:
    if bucket_size == "5m":
        return dt_local.replace(minute=(dt_local.minute // 5) * 5, second=0, microsecond=0)
    if bucket_size == "1h":
        return dt_local.replace(minute=0, second=0, microsecond=0)
    return dt_local.replace(hour=0, minute=0, second=0, microsecond=0)


def _bucket_step(bucket_size: str) -> timedelta:
    if bucket_size == "5m":
        return timedelta(minutes=5)
    if bucket_size == "1h":
        return timedelta(hours=1)
    return timedelta(days=1)


def _bucket_label(dt_local: datetime, bucket_size: str) -> str:
    if bucket_size == "1d":
        return dt_local.strftime("%d.%m")
    return dt_local.strftime("%H:%M")


def _summarize_group(events: list[dict[str, Any]]) -> dict[str, Any]:
    total = len(events)
    if total == 0:
        return {
            "requests_total": 0,
            "requests_completed": 0,
            "requests_failed": 0,
            "error_rate_pct": None,
            "latency_p50_ms": None,
            "latency_p95_ms": None,
            "latency_avg_ms": None,
            "input_tokens": None,
            "cached_tokens": None,
            "output_tokens": None,
            "missing_counter_requests": 0,
            "cache_hit_ratio_pct": None,
            "estimated_cost_usd": None,
            "cost_completeness": "empty",
            "unpriced_requests": 0,
        }

    completed = sum(1 for e in events if e.get("outcome") == "completed")
    failed = total - completed
    error_rate_pct = round((failed / total) * 100.0, 2)

    latencies = sorted(
        int(e["latency_ms"])
        for e in events
        if isinstance(e.get("latency_ms"), int) and e["latency_ms"] >= 0
    )
    latency_p50 = _percentile(latencies, 0.50)
    latency_p95 = _percentile(latencies, 0.95)
    latency_avg = round(sum(latencies) / len(latencies)) if latencies else None

    inp_vals = [e["input_tokens"] for e in events if isinstance(e.get("input_tokens"), int)]
    cached_vals = [e["cached_tokens"] for e in events if isinstance(e.get("cached_tokens"), int)]
    out_vals = [e["output_tokens"] for e in events if isinstance(e.get("output_tokens"), int)]
    missing_counters = sum(1 for e in events if e.get("pricing_status") == "missing_usage_counters")

    input_sum = sum(inp_vals) if inp_vals else None
    cached_sum = sum(cached_vals) if cached_vals else (0 if inp_vals and missing_counters == 0 else None)
    output_sum = sum(out_vals) if out_vals else None
    cache_hit_ratio_pct = (
        round((cached_sum / input_sum) * 100.0, 2)
        if input_sum is not None and input_sum > 0 and cached_sum is not None
        else None
    )

    priced_costs = [
        Decimal(str(e["estimated_cost_usd"]))
        for e in events
        if e.get("pricing_status") == "priced" and e.get("estimated_cost_usd") is not None
    ]
    unpriced = total - len(priced_costs)
    if len(priced_costs) == 0:
        cost_completeness = "unknown"
        estimated_cost_usd: float | None = None
    elif unpriced == 0:
        cost_completeness = "complete"
        estimated_cost_usd = float(sum(priced_costs, Decimal("0")).quantize(Decimal("0.000001"), rounding=ROUND_HALF_UP))
    else:
        cost_completeness = "partial"
        estimated_cost_usd = float(sum(priced_costs, Decimal("0")).quantize(Decimal("0.000001"), rounding=ROUND_HALF_UP))

    return {
        "requests_total": total,
        "requests_completed": completed,
        "requests_failed": failed,
        "error_rate_pct": error_rate_pct,
        "latency_p50_ms": latency_p50,
        "latency_p95_ms": latency_p95,
        "latency_avg_ms": latency_avg,
        "input_tokens": input_sum,
        "cached_tokens": cached_sum,
        "output_tokens": output_sum,
        "missing_counter_requests": missing_counters,
        "cache_hit_ratio_pct": cache_hit_ratio_pct,
        "estimated_cost_usd": estimated_cost_usd,
        "cost_completeness": cost_completeness,
        "unpriced_requests": unpriced,
    }


def _period_total(events: list[dict[str, Any]]) -> dict[str, Any]:
    s = _summarize_group(events)
    return {
        "requests": s["requests_total"],
        "errors": s["requests_failed"],
        "input_tokens": s["input_tokens"],
        "cached_tokens": s["cached_tokens"],
        "output_tokens": s["output_tokens"],
        "estimated_cost_usd": s["estimated_cost_usd"],
        "cost_completeness": s["cost_completeness"],
        "unpriced_requests": s["unpriced_requests"],
    }


def aggregate_usage_analytics(
    window_events: list[dict[str, Any]],
    *,
    today_events: list[dict[str, Any]],
    month_events: list[dict[str, Any]],
    range_key: str,
    start_utc: datetime,
    end_utc: datetime,
    bucket_size: str,
    owner_tz: ZoneInfo,
) -> dict[str, Any]:
    summary = _summarize_group(window_events)

    start_local = _bucket_floor(start_utc.astimezone(owner_tz), bucket_size)
    end_local = _bucket_floor(end_utc.astimezone(owner_tz), bucket_size)
    step = _bucket_step(bucket_size)

    grouped_buckets: dict[datetime, list[dict[str, Any]]] = {}
    for ev in window_events:
        created = ev["created_at"]
        if isinstance(created, str):
            created = datetime.fromisoformat(created.replace("Z", "+00:00"))
        key = _bucket_floor(created.astimezone(owner_tz), bucket_size)
        grouped_buckets.setdefault(key, []).append(ev)

    buckets: list[dict[str, Any]] = []
    # Keep timeline continuous up to 96 buckets; for very wide custom spans keep populated days sorted.
    estimated_steps = int((end_local - start_local).total_seconds() // step.total_seconds()) + 1
    if estimated_steps <= 96:
        cur = start_local
        while cur <= end_local:
            b_summary = _summarize_group(grouped_buckets.get(cur, []))
            buckets.append(
                {
                    "bucket_start_iso": cur.isoformat(timespec="minutes"),
                    "label": _bucket_label(cur, bucket_size),
                    "requests": b_summary["requests_total"],
                    "errors": b_summary["requests_failed"],
                    "latency_p50_ms": b_summary["latency_p50_ms"],
                    "latency_p95_ms": b_summary["latency_p95_ms"],
                    "input_tokens": b_summary["input_tokens"],
                    "cached_tokens": b_summary["cached_tokens"],
                    "output_tokens": b_summary["output_tokens"],
                    "cache_hit_ratio_pct": b_summary["cache_hit_ratio_pct"],
                    "estimated_cost_usd": b_summary["estimated_cost_usd"],
                    "cost_completeness": b_summary["cost_completeness"],
                }
            )
            cur += step
    else:
        for cur in sorted(grouped_buckets):
            b_summary = _summarize_group(grouped_buckets[cur])
            buckets.append(
                {
                    "bucket_start_iso": cur.isoformat(timespec="minutes"),
                    "label": _bucket_label(cur, bucket_size),
                    "requests": b_summary["requests_total"],
                    "errors": b_summary["requests_failed"],
                    "latency_p50_ms": b_summary["latency_p50_ms"],
                    "latency_p95_ms": b_summary["latency_p95_ms"],
                    "input_tokens": b_summary["input_tokens"],
                    "cached_tokens": b_summary["cached_tokens"],
                    "output_tokens": b_summary["output_tokens"],
                    "cache_hit_ratio_pct": b_summary["cache_hit_ratio_pct"],
                    "estimated_cost_usd": b_summary["estimated_cost_usd"],
                    "cost_completeness": b_summary["cost_completeness"],
                }
            )

    by_model_map: dict[str, list[dict[str, Any]]] = {}
    by_purpose_map: dict[str, list[dict[str, Any]]] = {}
    by_tool_map: dict[str, list[dict[str, Any]]] = {}
    for ev in window_events:
        by_model_map.setdefault(str(ev["configured_model"]), []).append(ev)
        by_purpose_map.setdefault(str(ev["purpose"]), []).append(ev)
        for tool_name in ev.get("tools_invoked") or ():
            by_tool_map.setdefault(str(tool_name), []).append(ev)

    by_model = []
    for key, grp in sorted(by_model_map.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        gs = _summarize_group(grp)
        by_model.append(
            {
                "key": key,
                "label": key,
                "requests": gs["requests_total"],
                "errors": gs["requests_failed"],
                "latency_p50_ms": gs["latency_p50_ms"],
                "input_tokens": gs["input_tokens"],
                "cached_tokens": gs["cached_tokens"],
                "output_tokens": gs["output_tokens"],
                "estimated_cost_usd": gs["estimated_cost_usd"],
                "cost_completeness": gs["cost_completeness"],
                "unpriced_requests": gs["unpriced_requests"],
            }
        )

    by_purpose = []
    for key, grp in sorted(by_purpose_map.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        gs = _summarize_group(grp)
        by_purpose.append(
            {
                "key": key,
                "label": PURPOSE_LABELS_RU.get(key, key),
                "requests": gs["requests_total"],
                "errors": gs["requests_failed"],
                "latency_p50_ms": gs["latency_p50_ms"],
                "input_tokens": gs["input_tokens"],
                "cached_tokens": gs["cached_tokens"],
                "output_tokens": gs["output_tokens"],
                "estimated_cost_usd": gs["estimated_cost_usd"],
                "cost_completeness": gs["cost_completeness"],
                "unpriced_requests": gs["unpriced_requests"],
            }
        )

    by_tool = []
    for tool_name, grp in sorted(by_tool_map.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        gs = _summarize_group(grp)
        by_tool.append(
            {
                "tool": tool_name,
                "calls": gs["requests_total"],
                "errors": gs["requests_failed"],
                "avg_turn_latency_ms": gs["latency_avg_ms"],
            }
        )

    return {
        "timezone": owner_tz.key,
        "range": range_key,
        "start_iso": start_utc.astimezone(owner_tz).isoformat(timespec="minutes"),
        "end_iso": end_utc.astimezone(owner_tz).isoformat(timespec="minutes"),
        "bucket_size": bucket_size,
        "price_version": PRICE_CATALOG_VERSION,
        "price_source_url": PRICE_SOURCE_URL,
        "billing_disclaimer": BILLING_DISCLAIMER_RU,
        "summary": summary,
        "today_total": _period_total(today_events),
        "month_total": _period_total(month_events),
        "buckets": buckets,
        "by_model": by_model,
        "by_purpose": by_purpose,
        "by_tool": by_tool,
    }


def _parse_utc_dt(value: Any) -> datetime:
    if isinstance(value, str):
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    elif isinstance(value, datetime):
        parsed = value
    else:
        parsed = datetime.now(timezone.utc)
    if parsed.tzinfo is None:
        return parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone(timezone.utc)


def serialize_usage_event_api(row: dict[str, Any], owner_tz: ZoneInfo) -> dict[str, Any]:
    """Format one raw repository usage row for `/history` and grouped turn `steps`."""
    created_utc = _parse_utc_dt(row.get("created_at"))
    created_local = created_utc.astimezone(owner_tz)
    purpose_key = str(row["purpose"])
    return {
        "id": str(row["id"]),
        "created_at_utc": created_utc.isoformat(timespec="seconds"),
        "created_at_local": created_local.isoformat(timespec="seconds"),
        "purpose": purpose_key,
        "purpose_label": PURPOSE_LABELS_RU.get(purpose_key, purpose_key),
        "endpoint": str(row["endpoint"]),
        "configured_model": str(row["configured_model"]),
        "reported_model": row.get("reported_model"),
        "modality": str(row["modality"]),
        "outcome": str(row["outcome"]),
        "latency_ms": row.get("latency_ms"),
        "tools_invoked": list(row.get("tools_invoked") or []),
        "request_id": row.get("request_id"),
        "session_id": row.get("session_id"),
        "round_index": int(row.get("round_index") or 1),
        "input_tokens": row.get("input_tokens"),
        "cached_tokens": row.get("cached_tokens"),
        "output_tokens": row.get("output_tokens"),
        "estimated_cost_usd": row.get("estimated_cost_usd"),
        "pricing_status": str(row["pricing_status"]),
        "price_version": str(row["price_version"]),
        "input_preview": row.get("input_preview"),
        "output_preview": row.get("output_preview"),
        "tool_details": normalize_tool_details(row.get("tool_details")),
    }


def group_usage_turns(events: list[dict[str, Any]], *, owner_tz: ZoneInfo) -> list[dict[str, Any]]:
    """Group related rounds/sub-calls/embeddings/TTS by request_id into user-level turns."""
    grouped: dict[str, list[tuple[datetime, dict[str, Any]]]] = {}
    for ev in events:
        dt_utc = _parse_utc_dt(ev.get("created_at"))
        req_id = ev.get("request_id")
        turn_id = f"req:{req_id.strip()}" if isinstance(req_id, str) and req_id.strip() else f"ev:{ev['id']}"
        grouped.setdefault(turn_id, []).append((dt_utc, ev))

    turns: list[tuple[datetime, str, dict[str, Any]]] = []
    for turn_id, pairs in grouped.items():
        ordered = sorted(
            pairs,
            key=lambda pair: (
                pair[0],
                _TURN_PURPOSE_PRIORITY.get(str(pair[1].get("purpose")), 3),
                int(pair[1].get("round_index") or 1),
                str(pair[1]["id"]),
            ),
        )
        step_dicts = [ev for _, ev in ordered]
        primary_step = min(
            ordered,
            key=lambda pair: (
                _TURN_PURPOSE_PRIORITY.get(str(pair[1].get("purpose")), 3),
                pair[0],
                int(pair[1].get("round_index") or 1),
                str(pair[1]["id"]),
            ),
        )[1]
        started_utc = ordered[0][0]
        finished_utc = ordered[-1][0]
        primary_purpose = str(primary_step["purpose"])
        summary = _summarize_group(step_dicts)

        outcomes = {str(e.get("outcome") or "completed") for e in step_dicts}
        if "error" in outcomes:
            outcome = "error"
        elif "timeout" in outcomes:
            outcome = "timeout"
        elif "cancelled" in outcomes:
            outcome = "cancelled"
        else:
            outcome = "completed"

        latencies = [int(e["latency_ms"]) for e in step_dicts if isinstance(e.get("latency_ms"), int) and e["latency_ms"] >= 0]
        total_latency_ms = sum(latencies) if latencies else None

        primary_steps = [e for e in step_dicts if str(e.get("purpose")) == primary_purpose]
        input_preview = next((str(e["input_preview"]) for e in primary_steps if e.get("input_preview")), None)
        if input_preview is None:
            input_preview = next((str(e["input_preview"]) for e in step_dicts if e.get("input_preview")), None)

        output_preview = next((str(e["output_preview"]) for e in reversed(primary_steps) if e.get("output_preview")), None)
        if output_preview is None:
            output_preview = next((str(e["output_preview"]) for e in reversed(step_dicts) if e.get("output_preview")), None)

        tools_invoked = list(
            dict.fromkeys(str(t).strip() for e in step_dicts for t in (e.get("tools_invoked") or []) if str(t).strip())
        )
        merged_tool_details: list[dict[str, Any]] = []
        for e in step_dicts:
            merged_tool_details.extend(normalize_tool_details(e.get("tool_details")))

        turn_payload = {
            "turn_id": turn_id,
            "started_at_utc": started_utc.isoformat(timespec="seconds"),
            "started_at_local": started_utc.astimezone(owner_tz).isoformat(timespec="seconds"),
            "finished_at_utc": finished_utc.isoformat(timespec="seconds"),
            "finished_at_local": finished_utc.astimezone(owner_tz).isoformat(timespec="seconds"),
            "primary_purpose": primary_purpose,
            "primary_purpose_label": PURPOSE_LABELS_RU.get(primary_purpose, primary_purpose),
            "endpoint": str(primary_step["endpoint"]),
            "models": list(dict.fromkeys(str(e["configured_model"]) for e in step_dicts if e.get("configured_model"))),
            "modality": str(primary_step["modality"]),
            "outcome": outcome,
            "step_count": len(step_dicts),
            "total_latency_ms": total_latency_ms,
            "input_tokens": summary["input_tokens"],
            "cached_tokens": summary["cached_tokens"],
            "output_tokens": summary["output_tokens"],
            "missing_counter_steps": summary["missing_counter_requests"],
            "estimated_cost_usd": summary["estimated_cost_usd"],
            "cost_completeness": summary["cost_completeness"],
            "unpriced_steps": summary["unpriced_requests"],
            "input_preview": input_preview,
            "output_preview": output_preview,
            "tools_invoked": tools_invoked,
            "tool_details": merged_tool_details[:24],
            "steps": [serialize_usage_event_api(e, owner_tz) for e in step_dicts],
        }
        turns.append((finished_utc, turn_id, turn_payload))

    turns.sort(key=lambda item: (item[0], item[1]), reverse=True)
    return [item[2] for item in turns]
