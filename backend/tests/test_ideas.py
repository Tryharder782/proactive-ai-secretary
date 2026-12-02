"""P-57 unit and PostgreSQL integration tests for Ideas inbox REST API, save_idea tool, and isolation."""

from unittest.mock import AsyncMock, Mock
from uuid import UUID, uuid4

import asyncpg
import httpx
import pytest
from pydantic import ValidationError

from app.api import ideas as ideas_api
from app.api.contracts import IdeaCreateRequest, IdeaUpdateRequest
from app.db.repository import MemoryRepository
from app.main import create_app
from app.runtime import AppState
from app.schemas.persona import UserPersonaState
from app.schemas.tools import SaveIdeaArgs
from app.services.tools import ToolContext, dispatch
from tests.test_interactions import USER_ID, persona, state  # noqa: F401


def test_idea_request_normalization_and_validation() -> None:
    created = IdeaCreateRequest(
        title="  Мини-бот   для   расходов  ",
        body="  Добавить экспорт в CSV\nИ графики  ",
        tag="  Проект   AI ",
        pinned=True,
    )
    assert created.title == "Мини-бот для расходов"
    assert created.body == "Добавить экспорт в CSV\nИ графики"
    assert created.tag == "Проект AI"
    assert created.pinned is True

    blank_tag = IdeaCreateRequest(title="Попробовать Svelte", tag="   ")
    assert blank_tag.tag is None

    with pytest.raises(ValidationError):
        IdeaCreateRequest(title="   ")
    with pytest.raises(ValidationError):
        IdeaCreateRequest(title="x", extra_field="forbidden")  # type: ignore[call-arg]

    empty_patch_via_blank_tag = IdeaUpdateRequest(tag="   ")
    assert empty_patch_via_blank_tag.clear_tag is True
    assert empty_patch_via_blank_tag.tag is None

    with pytest.raises(ValidationError):
        IdeaUpdateRequest()
    with pytest.raises(ValidationError):
        IdeaUpdateRequest(title="   ")
    with pytest.raises(ValidationError):
        SaveIdeaArgs(title="   ")


async def test_ideas_api_requires_bearer_and_supports_crud(
    state: AppState,  # noqa: F811
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    idea_id = UUID("11111111-2222-3333-4444-555555555555")
    sample = {
        "id": str(idea_id),
        "title": "Подкаст по экономике",
        "body": "Разобрать рынок труда",
        "tag": "Контент",
        "pinned": False,
        "archived": False,
        "created_at_iso": "2026-11-27T12:00:00+00:00",
        "updated_at_iso": "2026-11-27T12:00:00+00:00",
    }
    updated_sample = {**sample, "pinned": True, "tag": None}
    repo = Mock(
        list_ideas=AsyncMock(return_value=[sample]),
        create_idea_record=AsyncMock(return_value=sample),
        update_idea_record=AsyncMock(side_effect=[updated_sample, None]),
        delete_idea_record=AsyncMock(side_effect=[True, False]),
    )
    monkeypatch.setattr(ideas_api, "MemoryRepository", Mock(return_value=repo))

    app = create_app()
    app.state.runtime = state

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
    ) as unauth_http:
        assert (await unauth_http.get("/api/v1/ideas")).status_code == 401
        assert (await unauth_http.post("/api/v1/ideas", json={"title": "Test"})).status_code == 401
        assert (await unauth_http.patch(f"/api/v1/ideas/{idea_id}", json={"pinned": True})).status_code == 401
        assert (await unauth_http.delete(f"/api/v1/ideas/{idea_id}")).status_code == 401

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": "Bearer test-device-token"},
    ) as http:
        res_list = await http.get("/api/v1/ideas?include_archived=false")
        assert res_list.status_code == 200
        assert res_list.json() == {"items": [sample]}
        repo.list_ideas.assert_awaited_once_with(USER_ID, include_archived=False)

        res_create = await http.post(
            "/api/v1/ideas",
            json={"title": "  Подкаст  по   экономике ", "body": " Разобрать рынок труда ", "tag": " Контент "},
        )
        assert res_create.status_code == 200
        assert res_create.json() == sample
        repo.create_idea_record.assert_awaited_once_with(
            USER_ID,
            title="Подкаст по экономике",
            body="Разобрать рынок труда",
            tag="Контент",
            pinned=False,
        )

        res_patch = await http.patch(f"/api/v1/ideas/{idea_id}", json={"pinned": True, "clear_tag": True})
        assert res_patch.status_code == 200
        assert res_patch.json() == updated_sample

        res_patch_missing = await http.patch(f"/api/v1/ideas/{idea_id}", json={"archived": True})
        assert res_patch_missing.status_code == 404

        res_del = await http.delete(f"/api/v1/ideas/{idea_id}")
        assert res_del.status_code == 200
        assert res_del.json() == {"id": str(idea_id), "deleted": True}

        res_del_missing = await http.delete(f"/api/v1/ideas/{idea_id}")
        assert res_del_missing.status_code == 404


async def test_save_idea_tool_rejects_blank_title(
    state: AppState,  # noqa: F811
    persona: UserPersonaState,  # noqa: F811
) -> None:
    repo = Mock(create_idea_record=AsyncMock())
    ctx = ToolContext(USER_ID, persona, repo, state)
    outcome = await dispatch("save_idea", {"title": "   ", "tag": "Проект"}, ctx)
    assert outcome.is_error
    assert outcome.payload["error"] == "invalid_arguments"
    repo.create_idea_record.assert_not_called()


@pytest.mark.integration
async def test_ideas_inbox_crud_isolation_and_zero_prompt_leakage(
    database_repo: tuple[MemoryRepository, asyncpg.Connection],
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    other_owner = uuid4()

    first = await repo.create_idea_record(
        owner,
        title="  Сделать   трекер  идей ",
        body="Синхронизация и быстрый поиск",
        tag=" Проект ",
    )
    second = await repo.create_idea_record(
        owner,
        title="Закреплённая идея",
        pinned=True,
    )
    items = await repo.list_ideas(owner)
    assert [item["id"] for item in items] == [second["id"], first["id"]]

    # Cross-user isolation: other_owner cannot read, update, or delete owner's idea.
    assert await repo.list_ideas(other_owner) == []
    assert await repo.update_idea_record(other_owner, UUID(first["id"]), pinned=True) is None
    assert await repo.delete_idea_record(other_owner, UUID(first["id"])) is False

    # Ideas remain 0 tokens at rest in active task slices.
    _, active_slice = await repo.get_persona_and_active_slice(owner)
    assert "Сделать трекер идей" not in active_slice
    assert "Закреплённая идея" not in active_slice

    # Update + archive filtering + delete.
    patched = await repo.update_idea_record(
        owner,
        UUID(first["id"]),
        clear_tag=True,
        archived=True,
    )
    assert patched is not None
    assert patched["tag"] is None
    assert patched["archived"] is True

    active_only = await repo.list_ideas(owner, include_archived=False)
    assert [item["id"] for item in active_only] == [second["id"]]

    assert await repo.delete_idea_record(owner, UUID(first["id"])) is True
    assert await conn.fetchval("SELECT count(*) FROM ideas_inbox WHERE user_id = $1", owner) == 1
