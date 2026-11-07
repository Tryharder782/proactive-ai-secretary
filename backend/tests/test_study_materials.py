"""P-03 unit and PostgreSQL integration tests for study materials ingestion, canonicalization, and tag matching."""

from unittest.mock import AsyncMock, Mock
from uuid import uuid4

import asyncpg
import httpx
import pytest
from pydantic import ValidationError

from app.api import materials
from app.api.contracts import (
    MAX_STUDY_MATERIAL_CHARS,
    StudyMaterialUpsertRequest,
    canonicalize_study_material_content,
)
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from tests.test_interactions import USER_ID, state  # noqa: F401


def test_study_material_canonicalization_and_size_bounds() -> None:
    req = StudyMaterialUpsertRequest(
        subject_tag="  Компьютерные   сети  ",
        title="  Билеты   BGP / OSPF  ",
        content="  Строка 1   \r\nСтрока 2\t \rСтрока 3  \n\n",
    )
    assert req.subject_tag == "Компьютерные сети"
    assert req.title == "Билеты BGP / OSPF"
    assert req.content == "Строка 1\nСтрока 2\nСтрока 3"
    assert canonicalize_study_material_content("A  \r\nB") == canonicalize_study_material_content("A\nB  ")

    with pytest.raises(ValidationError):
        StudyMaterialUpsertRequest(subject_tag="   ", title="Конспект", content="Текст")
    with pytest.raises(ValidationError):
        StudyMaterialUpsertRequest(subject_tag="Сети", title="Конспект", content="   \r\n  ")
    with pytest.raises(ValidationError):
        StudyMaterialUpsertRequest(
            subject_tag="Сети",
            title="Конспект",
            content="x" * (MAX_STUDY_MATERIAL_CHARS + 1),
        )


async def test_study_materials_api_requires_bearer_and_upserts_and_lists(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    stored_item = {
        "id": "11111111-2222-3333-4444-555555555555",
        "subject_tag": "Компьютерные сети",
        "title": "BGP и OSPF",
        "char_count": 4800,
        "token_estimate": 1200,
        "cache_eligible": True,
        "created_at_iso": "2026-11-07T14:00:00+00:00",
    }
    repo = Mock(
        upsert_study_material=AsyncMock(return_value=stored_item),
        list_study_materials=AsyncMock(return_value=[stored_item]),
    )
    monkeypatch.setattr(materials, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
    ) as unauth_http:
        res_unauth = await unauth_http.get("/api/v1/study-materials")
        assert res_unauth.status_code == 401

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        post_res = await http.post(
            "/api/v1/study-materials",
            json={
                "subject_tag": "  Компьютерные   сети ",
                "title": " BGP и OSPF ",
                "content": "Протокол BGP использует TCP порт 179.\r\nOSPF работает поверх IP.",
            },
        )
        assert post_res.status_code == 200
        assert post_res.json() == stored_item
        repo.upsert_study_material.assert_awaited_once_with(
            USER_ID,
            subject_tag="Компьютерные сети",
            title="BGP и OSPF",
            content="Протокол BGP использует TCP порт 179.\nOSPF работает поверх IP.",
        )

        list_res = await http.get("/api/v1/study-materials")
        assert list_res.status_code == 200
        assert list_res.json() == {"items": [stored_item]}


@pytest.mark.integration
async def test_study_materials_upsert_auto_provisions_owner_and_resolves_tags_deterministically(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    other_owner = uuid4()

    # Upsert for a brand-new user who does not yet have a row in user_persona_state.
    first = await repo.upsert_study_material(
        owner,
        subject_tag="  Сети ",
        title="Общий обзор",
        content="Общий конспект по сетям.\r\nOSI 7 уровней.",
    )
    assert first["subject_tag"] == "Сети"
    assert first["cache_eligible"] is False

    # Upsert a more specific subject tag for the same user.
    specific = await repo.upsert_study_material(
        owner,
        subject_tag="Компьютерные сети",
        title="Билеты BGP",
        content="Детальный конспект BGP/OSPF. " * 200,
    )
    assert specific["cache_eligible"] is True

    # Re-uploading the same (subject_tag, title) case-insensitively updates in place rather than duplicating.
    updated = await repo.upsert_study_material(
        owner,
        subject_tag="компьютерные   сети",
        title="билеты bgp",
        content="Обновлённый конспект BGP/OSPF. " * 200,
    )
    assert updated["id"] == specific["id"]

    # Foreign user's material with % wildcard must never leak or match wildcard patterns.
    await repo.upsert_study_material(
        other_owner,
        subject_tag="%",
        title="Чужой конспект",
        content="Секретный чужой текст",
    )
    await repo.upsert_study_material(
        owner,
        subject_tag="100% практики",
        title="Лабораторная",
        content="Конспект со знаком процента",
    )

    items = await repo.list_study_materials(owner)
    assert len(items) == 3

    # Exact match wins over shorter substring match ("Сети").
    prefix_exact = await repo.fetch_study_material_prefix(owner, "Компьютерные сети")
    assert prefix_exact.startswith("Обновлённый конспект BGP/OSPF.")

    # Topic containing both "Компьютерные сети" and "Сети" picks the longer specific match ("Компьютерные сети").
    prefix_sub = await repo.fetch_study_material_prefix(owner, "Экзамен: Компьютерные сети и маршрутизация")
    assert prefix_sub.startswith("Обновлённый конспект BGP/OSPF.")

    # Literal '%' in subject_tag does not act as a SQL wildcard for unrelated topics.
    prefix_unmatched = await repo.fetch_study_material_prefix(owner, "Математический анализ")
    assert "Базовый конспект не загружен в реестр" in prefix_unmatched
