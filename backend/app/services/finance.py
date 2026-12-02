"""Personal Wallet & Finance domain helpers, categorization, FX cache & period aggregation (P-70)."""

from __future__ import annotations

import calendar
import logging
import re
from datetime import date, datetime, timedelta, timezone
from typing import Any, Awaitable, Callable, Literal
from zoneinfo import ZoneInfo

import httpx

logger = logging.getLogger("proactive_ai_backend.finance")

DEBIT_CATEGORIES: dict[str, str] = {
    "food": "Еда и кофе",
    "transport": "Транспорт",
    "housing": "Жильё и счета",
    "study_work": "Учёба и работа",
    "health_sport": "Здоровье и спорт",
    "fun_social": "Досуг и друзья",
    "shopping": "Покупки",
    "travel": "Поездки и планы",
    "other": "Другое",
}

CREDIT_CATEGORIES: dict[str, str] = {
    "work_freelance": "Фриланс и работа",
    "salary_stipend": "Зарплата и стипендия",
    "transfer_gift": "Перевод и подарок",
    "refund_other": "Возврат и прочее",
}

ALL_FINANCE_CATEGORIES: dict[str, str] = {**DEBIT_CATEGORIES, **CREDIT_CATEGORIES}

SUPPORTED_POPULAR_CURRENCIES: tuple[str, ...] = (
    "JPY",
    "USD",
    "EUR",
    "KGS",
    "KZT",
    "RUB",
    "KRW",
    "GBP",
    "CNY",
)

ZERO_DECIMAL_CURRENCIES: frozenset[str] = frozenset({"JPY", "KRW"})

# Approximate emergency static USD cross-rates used ONLY when both live free FX APIs and DB cache fail.
FALLBACK_USD_RATES: dict[str, float] = {
    "USD": 1.0,
    "JPY": 150.0,
    "EUR": 0.92,
    "KGS": 87.0,
    "KZT": 510.0,
    "RUB": 95.0,
    "KRW": 1380.0,
    "GBP": 0.79,
    "CNY": 7.25,
    "UAH": 41.5,
}

_CURRENCY_ALIASES: dict[str, str] = {
    "¥": "JPY",
    "￥": "JPY",
    "jpy": "JPY",
    "yen": "JPY",
    "иен": "JPY",
    "иена": "JPY",
    "иены": "JPY",
    "йен": "JPY",
    "йена": "JPY",
    "йены": "JPY",
    "$": "USD",
    "usd": "USD",
    "usdt": "USD",
    "dollar": "USD",
    "dollars": "USD",
    "долл": "USD",
    "доллар": "USD",
    "доллара": "USD",
    "долларов": "USD",
    "бакс": "USD",
    "баксов": "USD",
    "€": "EUR",
    "eur": "EUR",
    "euro": "EUR",
    "евро": "EUR",
    "kgs": "KGS",
    "som": "KGS",
    "сом": "KGS",
    "сома": "KGS",
    "сомов": "KGS",
    "kzt": "KZT",
    "tenge": "KZT",
    "тенге": "KZT",
    "₸": "KZT",
    "₽": "RUB",
    "rub": "RUB",
    "rur": "RUB",
    "руб": "RUB",
    "рубль": "RUB",
    "рубля": "RUB",
    "рублей": "RUB",
    "₩": "KRW",
    "krw": "KRW",
    "won": "KRW",
    "вон": "KRW",
    "вона": "KRW",
    "воны": "KRW",
    "£": "GBP",
    "gbp": "GBP",
    "фунт": "GBP",
    "фунтов": "GBP",
    "cny": "CNY",
    "rmb": "CNY",
    "юань": "CNY",
    "юаня": "CNY",
    "юаней": "CNY",
}

_RUSSIAN_MONTHS_NOM: dict[int, str] = {
    1: "Январь",
    2: "Февраль",
    3: "Март",
    4: "Апрель",
    5: "Май",
    6: "Июнь",
    7: "Июль",
    8: "Август",
    9: "Сентябрь",
    10: "Октябрь",
    11: "Ноябрь",
    12: "Декабрь",
}

FxFetcher = Callable[[str], Awaitable[tuple[dict[str, float], str] | None]]


def normalize_currency(raw: str | None, fallback: str = "JPY") -> str:
    """Normalizes spoken or ISO currency codes (e.g. '¥', 'долларов', 'jpy') to 3-letter uppercase ISO."""
    fb = fallback.strip().upper() if isinstance(fallback, str) and fallback.strip() else "JPY"
    if not isinstance(raw, str):
        return fb
    cleaned = raw.strip().rstrip(".").lower()
    if not cleaned:
        return fb
    if cleaned in _CURRENCY_ALIASES:
        return _CURRENCY_ALIASES[cleaned]
    if re.fullmatch(r"[a-z]{3}", cleaned):
        return cleaned.upper()
    return fb


def infer_kind_from_category(category: str | None, explicit_kind: str | None) -> str:
    """Infers debit/credit kind safely, trusting explicit_kind when valid."""
    if explicit_kind in ("debit", "credit"):
        return explicit_kind
    if category in CREDIT_CATEGORIES:
        return "credit"
    return "debit"


def normalize_category(kind: str, raw: str | None) -> str:
    """Clamps category codes into the fixed debit/credit category set so stats never fragment."""
    code = (raw or "").strip().lower()
    if kind == "credit":
        return code if code in CREDIT_CATEGORIES else "refund_other"
    return code if code in DEBIT_CATEGORIES else "other"


def category_label_ru(category: str) -> str:
    return ALL_FINANCE_CATEGORIES.get(category, "Другое")


def parse_occurred_at_iso(
    raw: str | None,
    tz: ZoneInfo,
    now_utc: datetime | None = None,
) -> datetime:
    """Parses ISO date or datetime in the user's timezone; bare YYYY-MM-DD defaults to 12:00 local time."""
    now = now_utc or datetime.now(timezone.utc)
    if not isinstance(raw, str) or not raw.strip():
        return now
    cleaned = raw.strip()
    if re.fullmatch(r"\d{4}-\d{2}-\d{2}", cleaned):
        parsed_date = date.fromisoformat(cleaned)
        if parsed_date == now.astimezone(tz).date():
            return now
        return datetime.combine(parsed_date, datetime.min.time(), tzinfo=tz).replace(hour=12).astimezone(timezone.utc)
    if cleaned.endswith("Z"):
        cleaned = f"{cleaned[:-1]}+00:00"
    dt = datetime.fromisoformat(cleaned)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=tz)
    return dt.astimezone(timezone.utc)


def round_currency_amount(amount: float, currency: str) -> float:
    """Rounds monetary amounts cleanly while enforcing the positive SQL CHECK constraint."""
    value = float(amount)
    if currency.upper() in ZERO_DECIMAL_CURRENCIES and abs(value) >= 1.0:
        rounded = float(round(value))
    else:
        rounded = round(value, 2)
    if rounded <= 0.0:
        return 1.0 if currency.upper() in ZERO_DECIMAL_CURRENCIES else 0.01
    return rounded


def _sanitize_rates_map(raw: Any) -> dict[str, float]:
    if not isinstance(raw, dict):
        return {}
    clean: dict[str, float] = {}
    for code, rate in raw.items():
        if not isinstance(code, str) or not re.fullmatch(r"[A-Za-z]{3}", code.strip()):
            continue
        if isinstance(rate, (int, float)) and not isinstance(rate, bool) and rate > 0:
            clean[code.strip().upper()] = float(rate)
    return clean


async def fetch_daily_fx_rates(
    base_currency: str,
    *,
    client: httpx.AsyncClient | None = None,
) -> tuple[dict[str, float], str] | None:
    """Fetches free, keyless daily FX rates (1 unit of base_currency -> N units of target)."""
    base = normalize_currency(base_currency)
    base_lower = base.lower()
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=httpx.Timeout(5.0, connect=3.0))
    try:
        try:
            resp = await http.get(f"https://open.er-api.com/v6/latest/{base}")
            if resp.status_code == 200:
                payload = resp.json()
                rates = _sanitize_rates_map(payload.get("rates"))
                if rates:
                    rates.setdefault(base, 1.0)
                    return rates, "open_er_api"
        except Exception as exc:
            logger.debug("Primary FX endpoint failed for %s: %s", base, type(exc).__name__)

        try:
            resp = await http.get(
                f"https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/{base_lower}.json"
            )
            if resp.status_code == 200:
                payload = resp.json()
                rates = _sanitize_rates_map(payload.get(base_lower))
                if rates:
                    rates.setdefault(base, 1.0)
                    return rates, "fawaz_cdn"
        except Exception as exc:
            logger.debug("Fallback FX CDN endpoint failed for %s: %s", base, type(exc).__name__)

        return None
    finally:
        if owns_client:
            await http.aclose()


def _fallback_rate(currency: str, base_currency: str) -> float | None:
    src_per_usd = FALLBACK_USD_RATES.get(currency)
    dst_per_usd = FALLBACK_USD_RATES.get(base_currency)
    if src_per_usd and dst_per_usd and src_per_usd > 0 and dst_per_usd > 0:
        return dst_per_usd / src_per_usd
    return None


async def resolve_fx_conversion(
    repo: Any,
    *,
    amount: float,
    currency: str,
    base_currency: str,
    now_utc: datetime | None = None,
    fetcher: FxFetcher = fetch_daily_fx_rates,
) -> tuple[float, float, str]:
    """Converts `amount` in `currency` into `base_currency` using 24h DB cache, free APIs, or safe fallback."""
    src = normalize_currency(currency)
    dst = normalize_currency(base_currency)
    if src == dst:
        return round_currency_amount(amount, dst), 1.0, "identity"

    now = now_utc or datetime.now(timezone.utc)
    cached = await repo.get_fx_rates(dst)
    if isinstance(cached, dict):
        fetched_at = cached.get("fetched_at")
        rates_map = _sanitize_rates_map(cached.get("rates_json"))
        provider = str(cached.get("provider") or "cache")
        if (
            isinstance(fetched_at, datetime)
            and fetched_at >= now - timedelta(hours=24)
            and src in rates_map
            and rates_map[src] > 0
        ):
            fx_rate = round(1.0 / rates_map[src], 8)
            return round_currency_amount(amount * fx_rate, dst), fx_rate, provider

    fresh = await fetcher(dst)
    if fresh is not None:
        fresh_rates, fresh_provider = fresh
        if src in fresh_rates and fresh_rates[src] > 0:
            try:
                await repo.upsert_fx_rates(dst, fresh_rates, fresh_provider)
            except Exception as exc:
                logger.warning("Could not persist FX cache for %s: %s", dst, type(exc).__name__)
            fx_rate = round(1.0 / fresh_rates[src], 8)
            return round_currency_amount(amount * fx_rate, dst), fx_rate, fresh_provider

    if isinstance(cached, dict):
        stale_rates = _sanitize_rates_map(cached.get("rates_json"))
        provider = str(cached.get("provider") or "cache")
        if src in stale_rates and stale_rates[src] > 0:
            fx_rate = round(1.0 / stale_rates[src], 8)
            return round_currency_amount(amount * fx_rate, dst), fx_rate, f"{provider}_stale"

    static_rate = _fallback_rate(src, dst)
    if static_rate is not None:
        fx_rate = round(static_rate, 8)
        return round_currency_amount(amount * fx_rate, dst), fx_rate, "fallback_static"

    return round_currency_amount(amount, dst), 1.0, "fallback_1to1"


def resolve_finance_window(
    range_key: Literal["week", "month"],
    tz: ZoneInfo,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    """Resolves inclusive-start / exclusive-end window bounds and pace fraction in the user's local timezone."""
    now_local = (now_utc or datetime.now(timezone.utc)).astimezone(tz)
    today_local = now_local.date()

    if range_key == "week":
        start_date = today_local - timedelta(days=today_local.weekday())
        end_date = start_date + timedelta(days=7)
        days_total = 7
        days_elapsed = min(days_total, max(1, (today_local - start_date).days + 1))
        period_label_ru = "Эта неделя"
    else:
        start_date = date(today_local.year, today_local.month, 1)
        days_total = calendar.monthrange(today_local.year, today_local.month)[1]
        end_date = start_date + timedelta(days=days_total)
        days_elapsed = min(days_total, max(1, today_local.day))
        period_label_ru = f"{_RUSSIAN_MONTHS_NOM[today_local.month]} {today_local.year}"

    start_local = datetime.combine(start_date, datetime.min.time(), tzinfo=tz)
    end_local = datetime.combine(end_date, datetime.min.time(), tzinfo=tz)
    days_left = max(1, days_total - days_elapsed + 1)
    elapsed_fraction = round(min(1.0, max(0.0, days_elapsed / float(days_total))), 4)

    return {
        "range": range_key,
        "period_label_ru": period_label_ru,
        "start_local": start_local,
        "end_local": end_local,
        "start_utc": start_local.astimezone(timezone.utc),
        "end_utc": end_local.astimezone(timezone.utc),
        "days_total": days_total,
        "days_in_month": calendar.monthrange(today_local.year, today_local.month)[1],
        "days_elapsed": days_elapsed,
        "days_left": days_left,
        "elapsed_fraction": elapsed_fraction,
    }


def _aggregate_categories(
    rows: list[dict[str, Any]],
    *,
    kind: Literal["debit", "credit"],
    total_base: float,
) -> list[dict[str, Any]]:
    buckets: dict[str, dict[str, Any]] = {}
    for row in rows:
        if row["kind"] != kind:
            continue
        code = str(row["category"])
        entry = buckets.get(code)
        amt = float(row["base_amount"])
        if entry is None:
            buckets[code] = {
                "category": code,
                "label_ru": category_label_ru(code),
                "amount_base": amt,
                "tx_count": 1,
            }
        else:
            entry["amount_base"] += amt
            entry["tx_count"] += 1

    ordered = sorted(buckets.values(), key=lambda item: (-item["amount_base"], item["category"]))
    for item in ordered:
        amt = round(item["amount_base"], 2)
        item["amount_base"] = amt
        item["share_pct"] = round(min(100.0, (amt / total_base) * 100.0), 1) if total_base > 0 else 0.0
    return ordered


def build_finance_overview(
    *,
    settings: dict[str, Any],
    transactions: list[dict[str, Any]],
    range_key: Literal["week", "month"],
    tz: ZoneInfo,
    now_utc: datetime | None = None,
) -> dict[str, Any]:
    """Aggregates raw finance rows into the uncluttered 3-second overview payload for Android and voice."""
    now = now_utc or datetime.now(timezone.utc)
    window = resolve_finance_window(range_key, tz, now)
    base_currency = normalize_currency(settings.get("base_currency"), "JPY")
    raw_limit = settings.get("monthly_spending_limit")
    monthly_limit = float(raw_limit) if isinstance(raw_limit, (int, float)) and raw_limit > 0 else None

    total_expense_base = round(
        sum(float(row["base_amount"]) for row in transactions if row["kind"] == "debit"),
        2,
    )
    total_income_base = round(
        sum(float(row["base_amount"]) for row in transactions if row["kind"] == "credit"),
        2,
    )
    net_balance_base = round(total_income_base - total_expense_base, 2)
    reserved_plans_base = 0.0

    if monthly_limit is not None:
        hero_mode = "budget_limit"
        effective_limit_base = (
            round_currency_amount(monthly_limit, base_currency)
            if range_key == "month"
            else round_currency_amount(monthly_limit * (7.0 / float(window["days_in_month"])), base_currency)
        )
        hero_amount_base = round(effective_limit_base - reserved_plans_base - total_expense_base, 2)
        spent_fraction: float | None = round(total_expense_base / effective_limit_base, 4)
        daily_safe_pace_base: float | None = (
            round_currency_amount(hero_amount_base / float(window["days_left"]), base_currency)
            if hero_amount_base > 0
            else 0.0
        )
    else:
        hero_mode = "net_balance"
        effective_limit_base = None
        hero_amount_base = net_balance_base
        spent_fraction = round(total_expense_base / total_income_base, 4) if total_income_base > 0 else None
        daily_safe_pace_base = None

    expense_categories = _aggregate_categories(transactions, kind="debit", total_base=total_expense_base)
    income_categories = _aggregate_categories(transactions, kind="credit", total_base=total_income_base)

    serialized_txs: list[dict[str, Any]] = []
    for row in transactions:
        occurred = row["occurred_at"]
        occurred_local_iso = (
            occurred.astimezone(tz).isoformat(timespec="minutes")
            if isinstance(occurred, datetime)
            else str(row.get("occurred_at_local_iso") or "")
        )
        serialized_txs.append(
            {
                "id": str(row["id"]),
                "kind": row["kind"],
                "category": row["category"],
                "category_label_ru": category_label_ru(str(row["category"])),
                "title": row["title"],
                "amount": round(float(row["amount"]), 2),
                "currency": row["currency"],
                "base_amount": round(float(row["base_amount"]), 2),
                "base_currency": row["base_currency"],
                "fx_rate": float(row["fx_rate"]),
                "fx_source": row["fx_source"],
                "note": row.get("note") or "",
                "source": row.get("source") or "assistant",
                "occurred_at_local_iso": occurred_local_iso,
            }
        )

    return {
        "timezone": tz.key,
        "range": range_key,
        "period_label_ru": window["period_label_ru"],
        "generated_at_local_iso": now.astimezone(tz).isoformat(timespec="minutes"),
        "base_currency": base_currency,
        "hero_mode": hero_mode,
        "hero_amount_base": hero_amount_base,
        "effective_limit_base": effective_limit_base,
        "reserved_plans_base": reserved_plans_base,
        "total_income_base": total_income_base,
        "total_expense_base": total_expense_base,
        "net_balance_base": net_balance_base,
        "spent_fraction": spent_fraction,
        "elapsed_fraction": window["elapsed_fraction"],
        "days_left": window["days_left"],
        "daily_safe_pace_base": daily_safe_pace_base,
        "settings": {
            "base_currency": base_currency,
            "monthly_spending_limit": monthly_limit,
            "nightly_advice_enabled": bool(settings.get("nightly_advice_enabled", False)),
        },
        "expense_categories": expense_categories,
        "income_categories": income_categories,
        "transactions": serialized_txs,
    }
