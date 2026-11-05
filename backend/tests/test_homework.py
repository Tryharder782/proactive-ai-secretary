"""B-14 private storage and bounded worker behavior; no PostgreSQL or real Gemini."""

import asyncio
from pathlib import Path
from unittest.mock import AsyncMock, Mock
from uuid import UUID, uuid4

import httpx
import pytest
from pydantic import ValidationError

from app.api import artifacts
from app.config import Settings
from app.main import create_app
from app.runtime import AppState
from app.schemas.tools import DelegateHomeworkWorkerArgs
from app.services import artifacts as storage
from app.services.artifacts import LocalArtifactStore
from app.workers import homework
from tests.fakes import FakeLLMClient
from tests.test_interactions import TASK_ID, USER_ID, completed
from tests.test_interactions import state as state


@pytest.fixture
def args() -> DelegateHomeworkWorkerArgs:
    return DelegateHomeworkWorkerArgs(
        task_id=TASK_ID, subject="История", assignment_prompt="Конспект", target_ready_by_iso="2026-11-06T00:00:00Z"
    )


@pytest.fixture
def worker_repo(monkeypatch: pytest.MonkeyPatch, args: DelegateHomeworkWorkerArgs) -> Mock:
    repo = Mock(
        claim_homework=AsyncMock(
            return_value={
                "lease_token": USER_ID,
                "attempts": 0,
                "attempt_limit": 3,
                "request_payload": args.model_dump_json(),
                "artifact_key": None,
                "model_interaction_id": None,
                "task_status": "delegated",
                "category": "study_routine",
            }
        ),
        record_homework_attempt=AsyncMock(side_effect=[1, 2, 3]),
        checkpoint_homework=AsyncMock(return_value=True),
        renew_homework=AsyncMock(return_value=True),
        complete_homework=AsyncMock(return_value=True),
        fail_homework=AsyncMock(),
    )
    monkeypatch.setattr(homework, "MemoryRepository", Mock(return_value=repo))
    return repo


async def test_storage_preserves_complete_unicode_and_uses_private_distinct_keys(tmp_path: Path) -> None:
    store = LocalArtifactStore(tmp_path)
    text = "# Конспект\n\n" + "Длинный текст🙂\n" * 1000
    first = await store.put(USER_ID, UUID(TASK_ID), uuid4(), text)
    second = await store.put(uuid4(), UUID(TASK_ID), uuid4(), "Other owner")
    assert await store.read(first) == text
    assert await store.read(second) == "Other owner"
    assert str(tmp_path) not in first
    assert len(list(tmp_path.rglob("*.md"))) == 2


@pytest.mark.parametrize(
    "key", ["../secret.md", "C:/secret.md", "/etc/passwd", "a/b/c.md", "../../x", f"{USER_ID}/{TASK_ID}/../secret.md"]
)
async def test_storage_rejects_paths_from_keys(tmp_path: Path, key: str) -> None:
    with pytest.raises(ValueError):
        await LocalArtifactStore(tmp_path).read(key)


async def test_failed_atomic_replace_preserves_previous_file_and_removes_temporary(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    store, generation = LocalArtifactStore(tmp_path), uuid4()
    key = await store.put(USER_ID, UUID(TASK_ID), generation, "original")
    monkeypatch.setattr(storage.os, "replace", Mock(side_effect=OSError("disk failure")))
    with pytest.raises(OSError):
        await store.put(USER_ID, UUID(TASK_ID), generation, "new")
    assert await store.read(key) == "original"
    assert len([p for p in tmp_path.rglob("*") if p.is_file()]) == 1


async def test_worker_retries_model_in_fresh_sessions_and_stops_after_success(
    state: AppState, args: DelegateHomeworkWorkerArgs, worker_repo: Mock, monkeypatch: pytest.MonkeyPatch
) -> None:
    state.genai_client = FakeLLMClient([completed("valid", "# Готово")])
    create = state.genai_client.create
    calls = 0

    async def flaky(**kwargs: object) -> object:
        nonlocal calls
        calls += 1
        if calls == 1:
            raise RuntimeError("provider secret detail")
        return await create(**kwargs)

    monkeypatch.setattr(state.genai_client, "create", flaky)
    await homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID)
    assert calls == 2
    assert worker_repo.record_homework_attempt.await_count == 2
    assert state.genai_client.requests[0]["previous_interaction_id"] is None
    worker_repo.complete_homework.assert_awaited_once()
    worker_repo.fail_homework.assert_not_awaited()


@pytest.mark.parametrize("phase", ["storage", "persistence"])
async def test_local_retries_reuse_generated_markdown(
    state: AppState, args: DelegateHomeworkWorkerArgs, worker_repo: Mock, monkeypatch: pytest.MonkeyPatch, phase: str
) -> None:
    state.genai_client = FakeLLMClient([completed("valid", "# Готово")])
    if phase == "storage":
        original = state.artifact_store.put
        calls = 0

        async def flaky(*values: object) -> str:
            nonlocal calls
            calls += 1
            if calls == 1:
                raise OSError("disk error")
            return await original(*values)

        monkeypatch.setattr(state.artifact_store, "put", flaky)
    else:
        worker_repo.complete_homework.side_effect = [OSError("db connection failed"), True]
    await homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID)
    assert len(state.genai_client.requests) == 1
    assert worker_repo.record_homework_attempt.await_count == 2
    worker_repo.fail_homework.assert_not_awaited()


@pytest.mark.parametrize("status,text", [("completed", ""), ("incomplete", "partial")])
async def test_empty_or_incomplete_drafts_exhaust_bounded_attempts(
    state: AppState, args: DelegateHomeworkWorkerArgs, worker_repo: Mock, status: str, text: str
) -> None:
    response = completed("bad", text)
    response["status"] = status
    state.genai_client = FakeLLMClient([response] * 3)
    await homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID)
    assert len(state.genai_client.requests) == 3
    worker_repo.complete_homework.assert_not_awaited()
    worker_repo.fail_homework.assert_awaited_once_with(
        USER_ID, UUID(TASK_ID), USER_ID, "generation_failed", lease_token=USER_ID
    )


async def test_worker_cancellation_is_recorded_and_propagated(
    state: AppState, args: DelegateHomeworkWorkerArgs, worker_repo: Mock, monkeypatch: pytest.MonkeyPatch
) -> None:
    entered = asyncio.Event()
    state.genai_client = FakeLLMClient([])

    async def blocked(*values: object, **kwargs: object) -> None:
        entered.set()
        await asyncio.Event().wait()

    monkeypatch.setattr(homework, "create_interaction", blocked)
    task = asyncio.create_task(homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID))
    try:
        await asyncio.wait_for(entered.wait(), 1)
    finally:
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
    worker_repo.fail_homework.assert_awaited_once_with(
        USER_ID, UUID(TASK_ID), USER_ID, "cancelled", lease_token=USER_ID
    )


async def test_timeouts_are_bounded_and_provider_details_are_not_logged(
    state: AppState,
    args: DelegateHomeworkWorkerArgs,
    worker_repo: Mock,
    monkeypatch: pytest.MonkeyPatch,
    caplog: pytest.LogCaptureFixture,
) -> None:
    state.settings.homework_timeout_seconds = 0.01
    state.genai_client = FakeLLMClient([])
    fake = AsyncMock(side_effect=lambda **kwargs: None)

    async def blocked(*values: object, **kwargs: object) -> None:
        await asyncio.Event().wait()

    fake.side_effect = blocked
    monkeypatch.setattr(homework, "create_interaction", fake)
    await homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID)
    assert fake.await_count == 3
    assert "TimeoutError" in caplog.text
    worker_repo.fail_homework.assert_awaited_once()


async def test_lost_or_duplicate_claim_does_not_generate(
    state: AppState, args: DelegateHomeworkWorkerArgs, worker_repo: Mock
) -> None:
    worker_repo.claim_homework.return_value = False
    state.genai_client = FakeLLMClient([])
    await homework.run_background_homework_worker(USER_ID, args, state=state, generation=USER_ID)
    assert state.genai_client.requests == []
    worker_repo.fail_homework.assert_not_awaited()


@pytest.mark.parametrize("token", [None, "wrong", "test-internal-token"])
async def test_download_requires_device_token_before_storage_or_database(state: AppState, token: str | None) -> None:
    app = create_app()
    app.state.runtime = state
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.get(f"/api/v1/tasks/{TASK_ID}/artifact", headers=headers)
    assert response.status_code == 401
    state.db_pool.acquire.assert_not_called()


@pytest.mark.parametrize("status", [None, "queued", "running", "failed", "ready"])
async def test_download_reports_not_ready_and_missing_files_without_paths(
    state: AppState, monkeypatch: pytest.MonkeyPatch, status: str | None
) -> None:
    record = {
        "status": status,
        "attempts": 3,
        "error_code": "generation_failed",
        "artifact_key": f"{USER_ID}/{TASK_ID}/{USER_ID}.md",
    }
    repo = Mock(get_homework_artifact=AsyncMock(return_value=record))
    monkeypatch.setattr(artifacts, "MemoryRepository", Mock(return_value=repo))
    app = create_app()
    app.state.runtime = state
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        response = await client.get(
            f"/api/v1/tasks/{TASK_ID}/artifact", headers={"Authorization": "Bearer test-device-token"}
        )
    assert response.status_code == (503 if status == "ready" else 409)
    assert "artifact_key" not in response.text


@pytest.mark.parametrize("attempts", [0, 6])
def test_homework_attempt_limit_is_bounded(attempts: int) -> None:
    with pytest.raises(ValidationError):
        Settings(_env_file=None, gemini_api_key="test", homework_max_attempts=attempts)


def test_relative_artifact_directory_is_independent_of_cwd(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.chdir(tmp_path)
    settings = Settings(_env_file=None, gemini_api_key="test", artifact_directory="artifacts")
    assert settings.artifact_directory == Path(__file__).resolve().parents[1] / "artifacts"
