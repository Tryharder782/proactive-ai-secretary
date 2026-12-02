"""Unit & REST tests for Personal Wallet & Finance (P-70); never calls real external FX or LLM APIs."""

from datetime import datetime, timezone
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import UUID
from zoneinfo import ZoneInfo

import httpx
import pytest

from app import main
from app.api import finance as finance_api
from app.db.repository import MemoryRepository
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.services import finance as finance_service
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import USER_ID, state  # noqa: F401

TX_UUID = UUID("00000000-0000-0000-0000-000000000777")
TOKYO_TZ = ZoneInfo("Asia/Tokyo")


def test_currency_and_category_normalization() -> None:
    assert finance_service.normalize_currency("¥") == "JPY"
    assert finance_service.normalize_currency("долларов") == "USD"
    assert finance_service.normalize_currency("сомов") == "KGS"
    assert finance_service.normalize_currency("тенге") == "KZT"
    assert finance_service.normalize_currency("руб.") == "RUB"
    assert finance_service.normalize_currency("евро") == "EUR"
    assert finance_service.normalize_currency(None, fallback="USD") == "USD"

    assert finance_service.infer_kind_from_category("work_freelance", None) == "credit"
    assert finance_service.infer_kind_from_category("food", None) == "debit"
    assert finance_service.infer_kind_from_category("food", "credit") == "credit"
    assert finance_service.normalize_category("credit", "food") == "refund_other"
    assert finance_service.normalize_category("debit", "work_freelance") == "other"
    assert finance_service.normalize_category("debit", "food") == "food"


async def test_resolve_fx_conversion_uses_fresh_db_cache_and_mocked_fetcher() -> None:
    now = datetime(2026, 12, 2, 12, 0, tzinfo=timezone.utc)
    repo = Mock(
        get_fx_rates=AsyncMock(
            return_value={
                "base_currency": "JPY",
                "rates_json": {"USD": 0.00666667},
                "provider": "open_er_api",
                "fetched_at": datetime(2026, 12, 2, 1, 0, tzinfo=timezone.utc),
            }
        ),
        upsert_fx_rates=AsyncMock(),
    )
    fetcher = AsyncMock()
    base_amt, rate, src = await finance_service.resolve_fx_conversion(
        repo,
        amount=10.0,
        currency="USD",
        base_currency="JPY",
        now_utc=now,
        fetcher=fetcher,
    )
    fetcher.assert_not_awaited()
    assert base_amt == 1500.0
    assert src == "open_er_api"
    assert rate == pytest.approx(150.0, rel=1e-3)

    # Expired cache refreshes once via fetcher and persists rates into DB
    repo.get_fx_rates = AsyncMock(return_value=None)
    fetcher = AsyncMock(return_value=({"USD": 0.00625, "JPY": 1.0}, "open_er_api"))
    base_amt2, _, src2 = await finance_service.resolve_fx_conversion(
        repo,
        amount=10.0,
        currency="USD",
        base_currency="JPY",
        now_utc=now,
        fetcher=fetcher,
    )
    fetcher.assert_awaited_once_with("JPY")
    repo.upsert_fx_rates.assert_awaited_once()
    assert base_amt2 == 1600.0
    assert src2 == "open_er_api"

    # Offline API + empty cache falls back deterministically without error
    offline_repo = Mock(get_fx_rates=AsyncMock(return_value=None), upsert_fx_rates=AsyncMock())
    offline_amt, _, offline_src = await finance_service.resolve_fx_conversion(
        offline_repo,
        amount=10.0,
        currency="USD",
        base_currency="JPY",
        now_utc=now,
        fetcher=AsyncMock(return_value=None),
    )
    assert offline_amt == 1500.0
    assert offline_src == "fallback_static"


def test_build_finance_overview_hybrid_hero_modes_and_categories() -> None:
    now = datetime(2026, 12, 16, 12, 0, tzinfo=TOKYO_TZ).astimezone(timezone.utc)
    txs = [
        {
            "id": str(TX_UUID),
            "kind": "debit",
            "category": "food",
            "title": "Рамен",
            "amount": 1200.0,
            "currency": "JPY",
            "base_amount": 1200.0,
            "base_currency": "JPY",
            "fx_rate": 1.0,
            "fx_source": "identity",
            "note": "",
            "source": "assistant",
            "occurred_at": now,
        },
        {
            "id": "00000000-0000-0000-0000-000000000778",
            "kind": "debit",
            "category": "transport",
            "title": "JR",
            "amount": 400.0,
            "currency": "JPY",
            "base_amount": 400.0,
            "base_currency": "JPY",
            "fx_rate": 1.0,
            "fx_source": "identity",
            "note": "",
            "source": "manual",
            "occurred_at": now,
        },
        {
            "id": "00000000-0000-0000-0000-000000000779",
            "kind": "credit",
            "category": "work_freelance",
            "title": "Фриланс",
            "amount": 100.0,
            "currency": "USD",
            "base_amount": 15000.0,
            "base_currency": "JPY",
            "fx_rate": 150.0,
            "fx_source": "open_er_api",
            "note": "",
            "source": "assistant",
            "occurred_at": now,
        },
    ]

    with_limit = finance_service.build_finance_overview(
        settings={"base_currency": "JPY", "monthly_spending_limit": 31000.0, "nightly_advice_enabled": True},
        transactions=txs,
        range_key="month",
        tz=TOKYO_TZ,
        now_utc=now,
    )
    assert with_limit["hero_mode"] == "budget_limit"
    assert with_limit["total_expense_base"] == 1600.0
    assert with_limit["total_income_base"] == 15000.0
    assert with_limit["hero_amount_base"] == 29400.0
    assert with_limit["daily_safe_pace_base"] == round(29400.0 / with_limit["days_left"])
    assert with_limit["expense_categories"][0]["category"] == "food"
    assert with_limit["expense_categories"][0]["share_pct"] == 75.0
    assert with_limit["income_categories"][0]["category"] == "work_freelance"

    no_limit = finance_service.build_finance_overview(
        settings={"base_currency": "JPY", "monthly_spending_limit": None, "nightly_advice_enabled": False},
        transactions=txs,
        range_key="month",
        tz=TOKYO_TZ,
        now_utc=now,
    )
    assert no_limit["hero_mode"] == "net_balance"
    assert no_limit["hero_amount_base"] == 13400.0
    assert no_limit["daily_safe_pace_base"] is None


async def test_manage_finance_tool_supports_photo_source_and_latest_update_delete() -> None:
    now = datetime(2026, 12, 2, 12, 0, tzinfo=timezone.utc)
    tx_row = {
        "id": str(TX_UUID),
        "user_id": str(USER_ID),
        "kind": "debit",
        "category": "food",
        "title": "Чек Lawson",
        "amount": 950.0,
        "currency": "JPY",
        "base_amount": 950.0,
        "base_currency": "JPY",
        "fx_rate": 1.0,
        "fx_source": "identity",
        "note": "",
        "source": "receipt_photo",
        "occurred_at": now,
        "created_at": now,
        "updated_at": now,
    }
    persona = UserPersonaState(identity_summary={}, priority_matrix={}, energy_and_procrastination_patterns={})
    repo = Mock(
        get_finance_settings=AsyncMock(
            return_value={
                "user_id": str(USER_ID),
                "base_currency": "JPY",
                "monthly_spending_limit": 60000.0,
                "nightly_advice_enabled": False,
            }
        ),
        get_fx_rates=AsyncMock(return_value=None),
        upsert_fx_rates=AsyncMock(),
        create_finance_transaction=AsyncMock(return_value=tx_row),
        list_finance_transactions=AsyncMock(return_value=[tx_row]),
        get_latest_finance_transaction=AsyncMock(return_value=tx_row),
        update_finance_transaction=AsyncMock(return_value={**tx_row, "amount": 480.0, "base_amount": 480.0}),
        delete_finance_transaction=AsyncMock(return_value=tx_row),
    )
    app_state = Mock(db_pool=None, settings=SimpleNamespace(max_tool_rounds=8))
    ctx = ToolContext(
        USER_ID,
        persona,
        repo,
        app_state,
        attached_image=SimpleNamespace(mime_type="image/jpeg", data_base64="abc"),
    )

    logged = await dispatch(
        "manage_finance",
        {"action": "log", "title": "Чек Lawson", "amount": 950, "category": "food"},
        ctx,
    )
    assert not logged.is_error
    assert logged.payload["source"] == "receipt_photo"
    assert logged.payload["hero_amount_base"] == 59050.0

    # Voice correction without specifying UUID updates the latest entry
    updated = await dispatch("manage_finance", {"action": "update", "amount": 480}, ctx)
    assert not updated.is_error
    assert updated.payload["status"] == "finance_updated"
    assert updated.payload["amount"] == 480.0

    deleted = await dispatch("manage_finance", {"action": "delete"}, ctx)
    assert not deleted.is_error
    assert deleted.payload["status"] == "finance_deleted"
    assert deleted.payload["transaction_id"] == str(TX_UUID)


async def test_finance_rest_endpoints_enforce_auth_and_crud(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    app = main.create_app()
    now = datetime(2026, 12, 2, 12, 0, tzinfo=timezone.utc)
    tx_row = {
        "id": str(TX_UUID),
        "user_id": str(USER_ID),
        "kind": "debit",
        "category": "food",
        "title": "Матча",
        "amount": 550.0,
        "currency": "JPY",
        "base_amount": 550.0,
        "base_currency": "JPY",
        "fx_rate": 1.0,
        "fx_source": "identity",
        "note": "",
        "source": "manual",
        "occurred_at": now,
        "created_at": now,
        "updated_at": now,
    }
    fake_repo = Mock(
        spec=MemoryRepository,
        get_question_timezone=AsyncMock(return_value=TOKYO_TZ),
        get_finance_settings=AsyncMock(
            return_value={
                "user_id": str(USER_ID),
                "base_currency": "JPY",
                "monthly_spending_limit": None,
                "nightly_advice_enabled": False,
            }
        ),
        upsert_finance_settings=AsyncMock(
            return_value={
                "user_id": str(USER_ID),
                "base_currency": "USD",
                "monthly_spending_limit": 1200.0,
                "nightly_advice_enabled": True,
            }
        ),
        reconvert_user_transactions_to_base=AsyncMock(return_value=1),
        get_fx_rates=AsyncMock(return_value=None),
        upsert_fx_rates=AsyncMock(),
        create_finance_transaction=AsyncMock(return_value=tx_row),
        list_finance_transactions=AsyncMock(return_value=[tx_row]),
        get_finance_transaction=AsyncMock(return_value=tx_row),
        update_finance_transaction=AsyncMock(return_value={**tx_row, "amount": 600.0, "base_amount": 600.0}),
        delete_finance_transaction=AsyncMock(return_value=tx_row),
    )

    app.state.runtime = state
    monkeypatch.setattr(finance_api, "MemoryRepository", Mock(return_value=fake_repo))

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        unauth = await client.get("/api/v1/finance/overview")
        assert unauth.status_code == 401

        headers = {"Authorization": "Bearer test-device-token"}
        overview = await client.get("/api/v1/finance/overview?range=month", headers=headers)
        assert overview.status_code == 200
        assert overview.json()["total_expense_base"] == 550.0

        created = await client.post(
            "/api/v1/finance/transactions",
            headers=headers,
            json={"kind": "debit", "category": "food", "title": "Матча", "amount": 550, "currency": "JPY"},
        )
        assert created.status_code == 200
        assert created.json()["title"] == "Матча"

        patched = await client.patch(
            f"/api/v1/finance/transactions/{TX_UUID}",
            headers=headers,
            json={"amount": 600},
        )
        assert patched.status_code == 200
        assert patched.json()["amount"] == 600.0

        settings_put = await client.put(
            "/api/v1/finance/settings",
            headers=headers,
            json={"base_currency": "USD", "monthly_spending_limit": 1200, "nightly_advice_enabled": True},
        )
        assert settings_put.status_code == 200
        assert settings_put.json()["base_currency"] == "USD"
        fake_repo.reconvert_user_transactions_to_base.assert_awaited_once()

        deleted = await client.delete(f"/api/v1/finance/transactions/{TX_UUID}", headers=headers)
        assert deleted.status_code == 200
        assert deleted.json()["deleted"] is True


async def test_repository_reconvert_updates_only_mismatching_base() -> None:
    from contextlib import asynccontextmanager

    conn = Mock(
        fetch=AsyncMock(return_value=[{"id": TX_UUID, "amount": 1500.0, "currency": "JPY"}]),
        executemany=AsyncMock(),
    )

    @asynccontextmanager
    async def fake_tx():
        yield None

    @asynccontextmanager
    async def fake_acquire():
        yield conn

    conn.transaction = fake_tx
    pool = Mock(acquire=fake_acquire)
    repo = MemoryRepository(pool)
    count = await repo.reconvert_user_transactions_to_base(
        USER_ID,
        new_base_currency="USD",
        convert_fn=AsyncMock(return_value=(10.0, 0.00666667, "open_er_api")),
    )
    assert count == 1
    conn.executemany.assert_awaited_once()
