"""Tests for P-31: demo owner's persona schema compatibility, profile API, tool updates, and prompt alignment."""

from datetime import datetime, timedelta, timezone
from uuid import UUID, uuid4

import asyncpg
import httpx
import pytest
from starlette.routing import Mount

from app.api.auth import get_user_id
from app.db.repository import MemoryRepository
from app.main import create_app
from app.prompts import (
    HOMEWORK_WORKER_SYSTEM_PROMPT,
    ORCHESTRATOR_STATIC_SYSTEM_HEADER,
    SUBAGENT_TUTOR_STATIC_HEADER,
    build_tts_kick_instruction,
)
from app.runtime import AppState, get_db, get_runtime
from app.schemas.persona import UserPersonaState
from app.schemas.tools import CreateTaskArgs, DelegateHomeworkWorkerArgs
from app.services.artifacts import LocalArtifactStore
from app.services.tools import ToolContext, dispatch
from app.workers.homework import run_homework_generation
from tests.fakes import FakeLLMClient
from tests.test_interactions import completed, state  # noqa: F401

DatabaseRepo = tuple[MemoryRepository, asyncpg.Connection]


def test_legacy_persona_json_loads_with_new_defaults_and_compact_serialization() -> None:
    legacy_payload = {
        "identity_summary": {
            "archetype": "Legacy archetype",
            "communication_style": "Legacy style",
            "language": "ru",
            "study_style": "Pareto",
            "timezone": "Asia/Tokyo",
        },
        "priority_matrix": {
            "study_routine": "delegate",
            "study_exam": "sprint",
            "project": "work",
            "life": "chores",
        },
        "energy_and_procrastination_patterns": {
            "peak_focus_windows": ["11:00-14:00"],
            "danger_zones": ["late night"],
            "excuse_triggers": [],
        },
        "current_resistance_level": 3,
    }
    persona = UserPersonaState.model_validate(legacy_payload)
    assert persona.identity_summary.preferred_name == "Алекс"
    assert persona.identity_summary.study_language == "en"
    assert persona.daily_routine.sleep_window == "00:00-08:00"
    assert persona.daily_routine.typical_durations_min["gym_total"] == 75
    assert persona.nudge_preferences.ordinary_tasks == "soft_nudge"
    assert persona.nudge_preferences.critical_commitments == "fullscreen_lock"
    assert persona.to_compact_prompt_block() == persona.to_compact_prompt_block()
    assert "\n" not in persona.to_compact_prompt_block()
    assert "STUDY_LANG: en" in persona.extract_subagent_tutor_slice()


def test_supportive_prompts_remove_sarcastic_default_and_preserve_language_split() -> None:
    assert "саркастичн" not in ORCHESTRATOR_STATIC_SYSTEM_HEADER.lower()
    assert "update_persona_profile" in ORCHESTRATOR_STATIC_SYSTEM_HEADER
    assert "STUDY_LANG: en" in SUBAGENT_TUTOR_STATIC_HEADER
    assert "Язык черновика" in HOMEWORK_WORKER_SYSTEM_PROMPT
    tts_line = build_tts_kick_instruction("Дружеский", "Лаба", "soft_push", 0, None)
    assert "саркастичн" not in tts_line.lower()
    assert "поддерживающ" in tts_line.lower()


@pytest.mark.integration
async def test_persona_api_get_and_put_roundtrip(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, _ = database_repo
    owner = uuid4()
    app = create_app()
    app.router.routes = [r for r in app.router.routes if not isinstance(r, Mount)]
    app.dependency_overrides[get_runtime] = lambda: state
    app.dependency_overrides[get_db] = lambda: repo.pool
    app.dependency_overrides[get_user_id] = lambda: owner

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://test") as client:
        initial = await client.get("/api/v1/persona")
        assert initial.status_code == 200
        body = initial.json()
        assert body["persona"]["identity_summary"]["preferred_name"] == "Алекс"
        assert body["persona"]["daily_routine"]["sleep_window"] == "00:00-08:00"
        expected_chars = len(UserPersonaState.model_validate(body["persona"]).to_compact_prompt_block())
        assert body["compact_char_count"] == expected_chars

        edited = body["persona"]
        edited["identity_summary"]["communication_style"] = "Спокойный, тёплый, по делу"
        edited["daily_routine"]["sleep_window"] = "23:30-07:30"
        edited["current_resistance_level"] = 2

        updated = await client.put("/api/v1/persona", json={"persona": edited})
        assert updated.status_code == 200
        updated_body = updated.json()
        assert updated_body["persona"]["identity_summary"]["communication_style"] == "Спокойный, тёплый, по делу"
        assert updated_body["persona"]["daily_routine"]["sleep_window"] == "23:30-07:30"
        assert updated_body["persona"]["current_resistance_level"] == 2


@pytest.mark.integration
async def test_update_persona_profile_tool_updates_state_and_rejects_bad_timezone(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
) -> None:
    repo, conn = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    ctx = ToolContext(owner, persona, repo, state, recognized_text="Поменяй режим сна")

    outcome = await dispatch(
        "update_persona_profile",
        {
            "sleep_window": "23:30-07:30",
            "duration_activity": "gym_total",
            "duration_min": 80,
            "weekly_anchor": "Fri: gym 17:00 + Project",
            "resistance_level": 2,
        },
        ctx,
    )
    assert not outcome.is_error
    assert outcome.payload["status"] == "updated"
    assert outcome.payload["resistance_level"] == 2
    assert ctx.persona.daily_routine.sleep_window == "23:30-07:30"
    assert ctx.persona.daily_routine.typical_durations_min["gym_total"] == 80
    assert "Fri: gym 17:00 + Project" in ctx.persona.daily_routine.weekly_anchors

    reread, _ = await repo.get_persona_and_active_slice(owner)
    assert reread.daily_routine.sleep_window == "23:30-07:30"
    logged = await conn.fetchrow(
        "SELECT event_type, raw_transcript FROM episodic_logs WHERE user_id = $1 ORDER BY created_at DESC LIMIT 1",
        owner,
    )
    assert logged["event_type"] == "persona_updated"
    assert logged["raw_transcript"] == "Поменяй режим сна"

    bad = await dispatch("update_persona_profile", {"timezone": "Mars/Olympus"}, ctx)
    assert bad.is_error
    assert bad.payload["error"] == "invalid_arguments"


@pytest.mark.integration
async def test_homework_worker_passes_persona_study_language(
    database_repo: DatabaseRepo,
    state: AppState,  # noqa: F811
    tmp_path,
) -> None:
    repo, _ = database_repo
    owner = uuid4()
    persona, _ = await repo.get_persona_and_active_slice(owner)
    assert persona.identity_summary.study_language == "en"
    assert persona.identity_summary.language == "ru"

    due = (datetime.now(timezone.utc) + timedelta(hours=3)).isoformat()
    task_id = await repo.create_task_record(
        owner,
        CreateTaskArgs(
            title="Anthropology Fieldwork Report",
            category="study_routine",
            scheduled_at_iso=due,
            duration_min=30,
            delegatable_to_ai=True,
        ),
    )
    gen = await repo.queue_homework(
        owner,
        DelegateHomeworkWorkerArgs(
            task_id=task_id,
            subject="The Anthropology of Japan",
            assignment_prompt="Draft fieldwork report",
            target_ready_by_iso=due,
        ),
    )
    state.db_pool = repo.pool
    state.artifact_store = LocalArtifactStore(tmp_path)
    state.genai_client = FakeLLMClient([completed("hw-1", "### Выжимка на 2 минуты\nEnglish draft")])

    await run_homework_generation(owner, UUID(task_id), gen, state=state)
    assert len(state.genai_client.requests) == 1
    sent_input = state.genai_client.requests[0]["input"]
    assert "Язык черновика: en" in sent_input
    assert "Язык выжимки: ru" in sent_input
