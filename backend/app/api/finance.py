"""P-70: Owner-scoped Personal Wallet & Finance endpoints (0 prompt tokens at rest)."""

from typing import Literal
from uuid import UUID

import asyncpg
from fastapi import APIRouter, Depends, HTTPException, Query

from app.api.auth import get_user_id
from app.api.contracts import (
    FinanceDeleteResponse,
    FinanceOverviewResponse,
    FinanceSettingsResponse,
    FinanceSettingsUpdateRequest,
    FinanceTransactionCreateRequest,
    FinanceTransactionItem,
    FinanceTransactionUpdateRequest,
)
from app.db.repository import MemoryRepository
from app.runtime import get_db
from app.services import finance as finance_service

router = APIRouter()


async def _owner_timezone(repo: MemoryRepository, user_id: UUID):
    return await repo.get_question_timezone(user_id)


def _serialize_tx_item(row: dict, tz) -> FinanceTransactionItem:
    occurred_local_iso = row["occurred_at"].astimezone(tz).isoformat(timespec="minutes")
    return FinanceTransactionItem(
        id=str(row["id"]),
        kind=row["kind"],
        category=row["category"],
        category_label_ru=finance_service.category_label_ru(str(row["category"])),
        title=row["title"],
        amount=round(float(row["amount"]), 2),
        currency=row["currency"],
        base_amount=round(float(row["base_amount"]), 2),
        base_currency=row["base_currency"],
        fx_rate=float(row["fx_rate"]),
        fx_source=row["fx_source"],
        note=row.get("note") or "",
        source=row.get("source") or "manual",
        occurred_at_local_iso=occurred_local_iso,
    )


@router.get("/api/v1/finance/overview", response_model=FinanceOverviewResponse)
async def handle_get_finance_overview(
    range: Literal["week", "month"] = Query(default="month"),
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceOverviewResponse:
    """Returns period KPIs, category shares, and transactions for the authenticated owner."""
    repo = MemoryRepository(pool)
    tz = await _owner_timezone(repo, user_id)
    settings_row = await repo.get_finance_settings(user_id)
    window = finance_service.resolve_finance_window(range, tz)
    transactions = await repo.list_finance_transactions(
        user_id,
        start_utc=window["start_utc"],
        end_utc=window["end_utc"],
    )
    payload = finance_service.build_finance_overview(
        settings=settings_row,
        transactions=transactions,
        range_key=range,
        tz=tz,
    )
    return FinanceOverviewResponse.model_validate(payload)


@router.post("/api/v1/finance/transactions", response_model=FinanceTransactionItem)
async def handle_create_finance_transaction(
    req: FinanceTransactionCreateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceTransactionItem:
    """Creates a manual wallet transaction with server-side category & FX normalization."""
    repo = MemoryRepository(pool)
    tz = await _owner_timezone(repo, user_id)
    settings_row = await repo.get_finance_settings(user_id)
    base_currency = str(settings_row["base_currency"])
    kind = finance_service.infer_kind_from_category(req.category, req.kind)
    category = finance_service.normalize_category(kind, req.category)
    currency = finance_service.normalize_currency(req.currency, fallback=base_currency)
    try:
        occurred_at = finance_service.parse_occurred_at_iso(req.occurred_at_iso, tz)
    except ValueError as exc:
        raise HTTPException(422, f"Некорректная дата операции: {exc}") from None
    base_amount, fx_rate, fx_source = await finance_service.resolve_fx_conversion(
        repo,
        amount=req.amount,
        currency=currency,
        base_currency=base_currency,
    )
    try:
        created = await repo.create_finance_transaction(
            user_id,
            kind=kind,
            category=category,
            title=req.title,
            amount=req.amount,
            currency=currency,
            base_amount=base_amount,
            base_currency=base_currency,
            fx_rate=fx_rate,
            fx_source=fx_source,
            note=req.note or "",
            source="manual",
            occurred_at=occurred_at,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    return _serialize_tx_item(created, tz)


@router.patch("/api/v1/finance/transactions/{tx_id}", response_model=FinanceTransactionItem)
async def handle_update_finance_transaction(
    tx_id: UUID,
    req: FinanceTransactionUpdateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceTransactionItem:
    """Updates an existing owner-scoped wallet transaction and recomputes FX if amount/currency changed."""
    repo = MemoryRepository(pool)
    existing = await repo.get_finance_transaction(user_id, tx_id)
    if existing is None:
        raise HTTPException(404, "Операция не найдена.")
    tz = await _owner_timezone(repo, user_id)
    settings_row = await repo.get_finance_settings(user_id)
    base_currency = str(settings_row["base_currency"])
    next_kind = finance_service.infer_kind_from_category(req.category, req.kind or existing["kind"])
    next_cat = (
        finance_service.normalize_category(next_kind, req.category)
        if req.category is not None
        else finance_service.normalize_category(next_kind, existing["category"])
    )
    next_amount = req.amount if req.amount is not None else float(existing["amount"])
    next_currency = (
        finance_service.normalize_currency(req.currency, fallback=existing["currency"])
        if req.currency is not None
        else str(existing["currency"])
    )
    try:
        next_occurred = finance_service.parse_occurred_at_iso(req.occurred_at_iso, tz) if req.occurred_at_iso else None
    except ValueError as exc:
        raise HTTPException(422, f"Некорректная дата операции: {exc}") from None

    base_amount, fx_rate, fx_source = await finance_service.resolve_fx_conversion(
        repo,
        amount=next_amount,
        currency=next_currency,
        base_currency=base_currency,
    )
    try:
        updated = await repo.update_finance_transaction(
            user_id,
            tx_id,
            kind=next_kind,
            category=next_cat,
            title=req.title,
            amount=next_amount,
            currency=next_currency,
            base_amount=base_amount,
            base_currency=base_currency,
            fx_rate=fx_rate,
            fx_source=fx_source,
            note=req.note,
            occurred_at=next_occurred,
        )
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from None
    if updated is None:
        raise HTTPException(404, "Операция не найдена.")
    return _serialize_tx_item(updated, tz)


@router.delete("/api/v1/finance/transactions/{tx_id}", response_model=FinanceDeleteResponse)
async def handle_delete_finance_transaction(
    tx_id: UUID,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceDeleteResponse:
    """Deletes an owner-scoped transaction."""
    repo = MemoryRepository(pool)
    deleted = await repo.delete_finance_transaction(user_id, tx_id)
    if deleted is None:
        raise HTTPException(404, "Операция не найдена.")
    return FinanceDeleteResponse(id=str(tx_id), deleted=True)


@router.get("/api/v1/finance/settings", response_model=FinanceSettingsResponse)
async def handle_get_finance_settings(
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceSettingsResponse:
    """Returns wallet settings (base currency, monthly limit, nightly coach opt-in)."""
    repo = MemoryRepository(pool)
    settings_row = await repo.get_finance_settings(user_id)
    return FinanceSettingsResponse.model_validate(settings_row)


@router.put("/api/v1/finance/settings", response_model=FinanceSettingsResponse)
async def handle_update_finance_settings(
    req: FinanceSettingsUpdateRequest,
    pool: asyncpg.Pool = Depends(get_db),
    user_id: UUID = Depends(get_user_id),
) -> FinanceSettingsResponse:
    """Updates wallet settings and re-converts historical base amounts when base currency changes."""
    repo = MemoryRepository(pool)
    previous = await repo.get_finance_settings(user_id)
    prev_currency = str(previous["base_currency"])
    next_currency = (
        finance_service.normalize_currency(req.base_currency, fallback=prev_currency)
        if req.base_currency is not None
        else prev_currency
    )
    clear_limit = req.clear_monthly_limit or (
        req.monthly_spending_limit is not None and req.monthly_spending_limit <= 0
    )
    limit_val = (
        req.monthly_spending_limit
        if (not clear_limit and req.monthly_spending_limit is not None and req.monthly_spending_limit > 0)
        else None
    )
    updated = await repo.upsert_finance_settings(
        user_id,
        base_currency=next_currency,
        monthly_spending_limit=limit_val,
        clear_monthly_limit=clear_limit,
        nightly_advice_enabled=req.nightly_advice_enabled,
    )
    if next_currency != prev_currency:
        await repo.reconvert_user_transactions_to_base(
            user_id,
            new_base_currency=next_currency,
            convert_fn=lambda amt, cur, target: finance_service.resolve_fx_conversion(
                repo, amount=amt, currency=cur, base_currency=target
            ),
        )
    return FinanceSettingsResponse.model_validate(updated)
