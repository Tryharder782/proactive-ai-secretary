"""P-63: Opt-in app usage / screen-time aggregation (timestamps & foreground durations only, 0 prompt tokens)."""

from __future__ import annotations

from datetime import datetime, time, timedelta, timezone
from typing import Any
from zoneinfo import ZoneInfo

APP_USAGE_PRIVACY_NOTICE_RU = (
    "Собираются только названия приложений, время и длительность использования (без содержимого экрана). "
    "Доступ можно отозвать и полностью удалить данные в любой момент."
)

APP_USAGE_CATEGORY_LABELS_RU: dict[str, str] = {
    "social": "Соцсети и мессенджеры",
    "video": "Видео и стриминг",
    "games": "Игры",
    "productivity": "Работа и учёба",
    "audio": "Музыка и аудио",
    "news": "Новости и чтение",
    "maps": "Карты и транспорт",
    "browser": "Браузеры",
    "other": "Другое",
}


def resolve_app_usage_window(
    *,
    range_key: str,
    now_utc: datetime,
    owner_tz: ZoneInfo,
    start_iso: str | None = None,
    end_iso: str | None = None,
) -> tuple[datetime, datetime, str]:
    """Resolve app-usage UTC bounds and bucket granularity ('1h' or '1d')."""
    now_local = now_utc.astimezone(owner_tz)
    if range_key == "today":
        start_local = datetime.combine(now_local.date(), time(0, 0, 0), tzinfo=owner_tz)
        return start_local.astimezone(timezone.utc), now_utc, "1h"
    if range_key == "24h":
        cur_hour_local = now_local.replace(minute=0, second=0, microsecond=0)
        return (cur_hour_local - timedelta(hours=23)).astimezone(timezone.utc), now_utc, "1h"
    if range_key == "7d":
        start_local = datetime.combine(now_local.date() - timedelta(days=6), time(0, 0, 0), tzinfo=owner_tz)
        return start_local.astimezone(timezone.utc), now_utc, "1d"
    if range_key == "30d":
        start_local = datetime.combine(now_local.date() - timedelta(days=29), time(0, 0, 0), tzinfo=owner_tz)
        return start_local.astimezone(timezone.utc), now_utc, "1d"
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
        bucket = "1h" if span <= timedelta(days=3) else "1d"
        return s_dt, e_dt, bucket
    raise ValueError(f"Unsupported range: {range_key}")


def _parse_bound_iso(raw: str, owner_tz: ZoneInfo, *, end_of_day: bool) -> datetime:
    s = raw.strip()
    if len(s) == 10:
        from datetime import date as _date

        d = _date.fromisoformat(s)
        local_dt = datetime.combine(d, time(23, 59, 59) if end_of_day else time(0, 0, 0), tzinfo=owner_tz)
        return local_dt.astimezone(timezone.utc)
    dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=owner_tz)
    return dt.astimezone(timezone.utc)


def _parse_utc(value: Any) -> datetime:
    if isinstance(value, str):
        dt = datetime.fromisoformat(value.replace("Z", "+00:00"))
    elif isinstance(value, datetime):
        dt = value
    else:
        dt = datetime.now(timezone.utc)
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def truncate_utc_hour(raw: str) -> datetime:
    """Validate and floor an ISO timestamp to a UTC hour boundary."""
    dt = datetime.fromisoformat(raw.strip().replace("Z", "+00:00"))
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc).replace(minute=0, second=0, microsecond=0)


def _bucket_floor(dt_local: datetime, bucket_size: str) -> datetime:
    if bucket_size == "1h":
        return dt_local.replace(minute=0, second=0, microsecond=0)
    return dt_local.replace(hour=0, minute=0, second=0, microsecond=0)


def _bucket_step(bucket_size: str) -> timedelta:
    return timedelta(hours=1) if bucket_size == "1h" else timedelta(days=1)


def _bucket_label(dt_local: datetime, bucket_size: str) -> str:
    return dt_local.strftime("%H:%M") if bucket_size == "1h" else dt_local.strftime("%d.%m")


def aggregate_app_usage(
    window_rows: list[dict[str, Any]],
    *,
    today_rows: list[dict[str, Any]],
    week_rows: list[dict[str, Any]],
    range_key: str,
    start_utc: datetime,
    end_utc: datetime,
    bucket_size: str,
    owner_tz: ZoneInfo,
) -> dict[str, Any]:
    start_local = _bucket_floor(start_utc.astimezone(owner_tz), bucket_size)
    end_local = _bucket_floor(end_utc.astimezone(owner_tz), bucket_size)
    step = _bucket_step(bucket_size)

    total_ms = 0
    total_launches = 0
    night_ms = 0
    distinct_days: set[Any] = set()
    hour_totals = [0] * 24
    hour_launches = [0] * 24
    bucket_totals: dict[datetime, tuple[int, int]] = {}
    app_acc: dict[str, dict[str, Any]] = {}
    cat_acc: dict[str, dict[str, Any]] = {}

    for row in window_rows:
        dt_utc = _parse_utc(row["bucket_start_utc"])
        dt_local = dt_utc.astimezone(owner_tz)
        fg_ms = max(0, int(row.get("foreground_ms") or 0))
        launches = max(0, int(row.get("launch_count") or 0))
        pkg = str(row["package_name"])
        label = str(row.get("app_label") or pkg)
        cat = str(row.get("category") or "other")
        if cat not in APP_USAGE_CATEGORY_LABELS_RU:
            cat = "other"

        total_ms += fg_ms
        total_launches += launches
        if fg_ms > 0 or launches > 0:
            distinct_days.add(dt_local.date())
        if 0 <= dt_local.hour < 6:
            night_ms += fg_ms

        hour_totals[dt_local.hour] += fg_ms
        hour_launches[dt_local.hour] += launches

        b_key = _bucket_floor(dt_local, bucket_size)
        prev_ms, prev_l = bucket_totals.get(b_key, (0, 0))
        bucket_totals[b_key] = (prev_ms + fg_ms, prev_l + launches)

        app_entry = app_acc.setdefault(
            pkg,
            {
                "package_name": pkg,
                "app_label": label,
                "category": cat,
                "foreground_ms": 0,
                "launch_count": 0,
                "last_dt": dt_local,
            },
        )
        app_entry["foreground_ms"] += fg_ms
        app_entry["launch_count"] += launches
        if dt_local >= app_entry["last_dt"]:
            app_entry["last_dt"] = dt_local
            app_entry["app_label"] = label
            app_entry["category"] = cat

        cat_entry = cat_acc.setdefault(
            cat,
            {
                "category": cat,
                "category_label": APP_USAGE_CATEGORY_LABELS_RU[cat],
                "foreground_ms": 0,
                "launch_count": 0,
                "packages": set(),
            },
        )
        cat_entry["foreground_ms"] += fg_ms
        cat_entry["launch_count"] += launches
        cat_entry["packages"].add(pkg)

    span_days = max(1, (end_local.date() - start_local.date()).days + 1)
    denom_days = min(span_days, max(1, len(distinct_days))) if window_rows else span_days
    daily_avg_ms = round(total_ms / denom_days) if total_ms > 0 else 0

    peak_hour_local: int | None = None
    if max(hour_totals) > 0:
        peak_hour_local = max(range(24), key=lambda h: hour_totals[h])

    by_app_sorted = sorted(app_acc.values(), key=lambda x: (-x["foreground_ms"], -x["launch_count"], x["app_label"]))
    top_app_label = by_app_sorted[0]["app_label"] if by_app_sorted and by_app_sorted[0]["foreground_ms"] > 0 else None

    by_app: list[dict[str, Any]] = []
    for item in by_app_sorted[:50]:
        fg = item["foreground_ms"]
        share_pct = round((fg / total_ms) * 100.0, 1) if total_ms > 0 else 0.0
        cat_key = item["category"]
        by_app.append(
            {
                "package_name": item["package_name"],
                "app_label": item["app_label"],
                "category": cat_key,
                "category_label": APP_USAGE_CATEGORY_LABELS_RU.get(cat_key, cat_key),
                "foreground_ms": fg,
                "launch_count": item["launch_count"],
                "share_pct": share_pct,
                "last_active_local": item["last_dt"].isoformat(timespec="minutes"),
            }
        )

    by_category_sorted = sorted(cat_acc.values(), key=lambda x: (-x["foreground_ms"], -x["launch_count"], x["category"]))
    by_category: list[dict[str, Any]] = []
    for item in by_category_sorted:
        fg = item["foreground_ms"]
        share_pct = round((fg / total_ms) * 100.0, 1) if total_ms > 0 else 0.0
        by_category.append(
            {
                "category": item["category"],
                "category_label": item["category_label"],
                "foreground_ms": fg,
                "launch_count": item["launch_count"],
                "apps_count": len(item["packages"]),
                "share_pct": share_pct,
            }
        )

    buckets: list[dict[str, Any]] = []
    estimated_steps = int((end_local - start_local).total_seconds() // step.total_seconds()) + 1
    if estimated_steps <= 96:
        cur = start_local
        while cur <= end_local:
            b_ms, b_l = bucket_totals.get(cur, (0, 0))
            buckets.append(
                {
                    "bucket_start_iso": cur.isoformat(timespec="minutes"),
                    "label": _bucket_label(cur, bucket_size),
                    "foreground_ms": b_ms,
                    "launch_count": b_l,
                }
            )
            cur += step
    else:
        for cur in sorted(bucket_totals):
            b_ms, b_l = bucket_totals[cur]
            buckets.append(
                {
                    "bucket_start_iso": cur.isoformat(timespec="minutes"),
                    "label": _bucket_label(cur, bucket_size),
                    "foreground_ms": b_ms,
                    "launch_count": b_l,
                }
            )

    hourly_profile = [
        {
            "hour": h,
            "label": f"{h:02d}:00",
            "foreground_ms": hour_totals[h],
            "launch_count": hour_launches[h],
        }
        for h in range(24)
    ]

    today_total_ms = sum(max(0, int(r.get("foreground_ms") or 0)) for r in today_rows)
    today_launches = sum(max(0, int(r.get("launch_count") or 0)) for r in today_rows)
    week_total_ms = sum(max(0, int(r.get("foreground_ms") or 0)) for r in week_rows)
    week_days = {
        _parse_utc(r["bucket_start_utc"]).astimezone(owner_tz).date()
        for r in week_rows
        if int(r.get("foreground_ms") or 0) > 0
    }
    week_daily_avg_ms = round(week_total_ms / max(1, len(week_days))) if week_total_ms > 0 else 0

    return {
        "timezone": owner_tz.key,
        "range": range_key,
        "start_iso": start_utc.astimezone(owner_tz).isoformat(timespec="minutes"),
        "end_iso": end_utc.astimezone(owner_tz).isoformat(timespec="minutes"),
        "bucket_size": bucket_size,
        "privacy_notice": APP_USAGE_PRIVACY_NOTICE_RU,
        "summary": {
            "total_foreground_ms": total_ms,
            "daily_avg_ms": daily_avg_ms,
            "total_launches": total_launches,
            "active_apps_count": len([a for a in app_acc.values() if a["foreground_ms"] > 0 or a["launch_count"] > 0]),
            "night_foreground_ms": night_ms,
            "peak_hour_local": peak_hour_local,
            "top_app_label": top_app_label,
        },
        "today_total_ms": today_total_ms,
        "today_launches": today_launches,
        "week_total_ms": week_total_ms,
        "week_daily_avg_ms": week_daily_avg_ms,
        "buckets": buckets,
        "hourly_profile": hourly_profile,
        "by_app": by_app,
        "by_category": by_category,
    }
