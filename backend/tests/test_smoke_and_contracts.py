"""
Baseline unit & contract test suite for the Proactive AI Life-Manager backend.

- Passing tests guard core architectural invariants (Layer 1 deterministic serialization,
  token budget compactness, Implicit Prefix Caching separation, FastAPI app importability).
- `xfail(strict=True)` tests document known defects catalogued in `docs/BACKLOG.md`.
  When you fix the corresponding ticket (B-04, B-05, B-08, B-09), remove the `@pytest.mark.xfail`
  decorator so the test turns into a permanent regression guard.
"""

from __future__ import annotations

import json
import re
import typing
from pathlib import Path

import pytest
from google.genai import types
from google.genai._gaos.types import interactions as sdk_interactions

from app import main as app_main
from app.config import Settings
from app.prompts import (
    build_orchestrator_system_prompt,
    build_orchestrator_turn_input,
    build_subagent_tutor_cached_system_prompt,
)
from app.schemas.persona import (
    EnergyAndProcrastinationPatterns,
    IdentitySummary,
    PriorityMatrix,
    UserPersonaState,
)
from app.schemas.tools import ORCHESTRATOR_TOOL_DECLARATIONS

REPO_ROOT = Path(__file__).resolve().parents[2]
SQL_SCHEMA_PATH = REPO_ROOT / "backend" / "migrations" / "001_init_schema.sql"


def _make_default_persona() -> UserPersonaState:
    return UserPersonaState(
        identity_summary=IdentitySummary(),
        priority_matrix=PriorityMatrix(),
        energy_and_procrastination_patterns=EnergyAndProcrastinationPatterns(),
        current_resistance_level=3,
    )


def test_fastapi_app_imports_and_registers_routes() -> None:
    """F-01: `uvicorn app.main:app` must import cleanly and expose core routes."""
    paths = set(app_main.app.openapi()["paths"])
    assert "/api/v1/orchestrator/voice-turn" in paths
    assert "/api/v1/subagent/study-turn" in paths
    assert str(app_main.app.url_path_for("live_voice_negotiation_ws", user_id="example")) == "/ws/v1/live-voice/example"
    assert "/internal/cron/nightly-archivist/{user_id}" in paths


def test_persona_compact_serialization_is_byte_deterministic() -> None:
    """Invariant 2: Layer 1 persona block must be minified and byte-identical across calls."""
    persona = _make_default_persona()
    block_a = persona.to_compact_prompt_block()
    block_b = persona.to_compact_prompt_block()
    assert block_a == block_b
    assert "\n" not in block_a
    # Rough token budget check (~4 chars/token -> < 1400 chars for <= 350 tokens)
    assert len(block_a) < 1400


def test_subagent_tutor_slice_is_isolated_and_compact() -> None:
    """Invariant 3: Subagent tutor slice must stay under ~100 tokens and omit schedule/life details."""
    persona = _make_default_persona()
    tutor_slice = persona.extract_subagent_tutor_slice()
    assert "STYLE:" in tutor_slice
    assert "LEARNING_MODE:" in tutor_slice
    assert "STRICTNESS: 3/5" in tutor_slice
    assert len(tutor_slice) < 400


def test_orchestrator_prompt_separates_static_prefix_from_dynamic_input() -> None:
    """Invariant 2: Dynamic timestamps and active task slices must only appear in `input`, never `system_instruction`."""
    persona = _make_default_persona()
    sys_prompt = build_orchestrator_system_prompt(persona.to_compact_prompt_block())
    assert "<USER_PERSONA_STATE>" in sys_prompt
    assert "RUNTIME_STATE" not in sys_prompt
    assert "ACTIVE_TASKS_36H" not in sys_prompt

    turn_input = build_orchestrator_turn_input(
        current_time_iso="2026-11-03T19:00:00Z",
        active_tasks_slice_json='[{"id":"1","title":"Сети"}]',
        user_voice_transcript="Перенеси сети на два часа",
        trigger_source="alarm_negotiation",
    )
    assert 'now="2026-11-03T19:00:00Z"' in turn_input
    assert "<ACTIVE_TASKS_36H>" in turn_input
    assert "<USER_VOICE>Перенеси сети на два часа</USER_VOICE>" in turn_input


def test_subagent_prompt_places_study_material_immediately_after_header() -> None:
    """Invariant 3: Study material must precede user profile/config for 95% Implicit Prefix Caching."""
    prompt = build_subagent_tutor_cached_system_prompt(
        canonical_study_material_prefix="BGP FSM states: Idle, Connect, Active, OpenSent, OpenConfirm, Established.",
        user_tutor_slice="STYLE: Direct | LEARNING_MODE: Blitz | STRICTNESS: 4/5",
        mode="express_exam_prep",
        time_limit_min=45,
    )
    assert prompt.index("<CACHED_STUDY_MATERIAL>") < prompt.index("<USER_LEARNING_PROFILE>")
    assert prompt.index("<USER_LEARNING_PROFILE>") < prompt.index("<SESSION_CONFIG")


def test_sql_schema_does_not_require_pg_cron() -> None:
    """F-01 / ADR-003: pgvector/pgvector:pg16 does not ship pg_cron."""
    sql = SQL_SCHEMA_PATH.read_text(encoding="utf-8")
    active_lines = [
        line.strip()
        for line in sql.splitlines()
        if not line.strip().startswith("--")
    ]
    assert not any("pg_cron" in line for line in active_lines)


# =============================================================================
# KNOWN BUGS LOCKED IN BY `xfail(strict=True)` — FLIP WHEN FIXING EACH TICKET
# =============================================================================


@pytest.mark.xfail(
    strict=True,
    reason="Ticket B-04: service modules still reference non-existent types.InteractionConfig and interaction.tool_calls",
)
def test_no_nonexistent_sdk_symbols() -> None:
    src = "\n".join(path.read_text(encoding="utf-8") for path in (REPO_ROOT / "backend" / "app").rglob("*.py"))
    assert not hasattr(types, "InteractionConfig")
    assert "InteractionConfig" not in src
    assert ".tool_calls" not in src


@pytest.mark.xfail(
    strict=True,
    reason="Ticket B-05: ORCHESTRATOR_TOOL_DECLARATIONS still emit $defs/$ref from Pydantic model_json_schema()",
)
def test_tool_schemas_have_no_refs() -> None:
    for tool in ORCHESTRATOR_TOOL_DECLARATIONS:
        serialized = json.dumps(tool["parameters"])
        assert "$defs" not in serialized, f"{tool['name']} contains $defs"
        assert "$ref" not in serialized, f"{tool['name']} contains $ref"


@pytest.mark.xfail(
    strict=True,
    reason="Ticket B-08: MODEL_ARCHIVIST_LITE ('gemini-3.6-flash-lite') is not in google-genai==2.34.0 model enum",
)
def test_configured_interactions_models_exist_in_sdk_enum() -> None:
    ann = sdk_interactions.Interaction.model_fields["model"].annotation
    literals = [a for a in typing.get_args(ann) if typing.get_origin(a) is typing.Literal]
    allowed_models = {m for lit in literals for m in typing.get_args(lit)}
    assert Settings.model_fields["model_orchestrator"].default in allowed_models
    assert Settings.model_fields["model_subagent_tutor"].default in allowed_models
    assert Settings.model_fields["model_voice_tts"].default in allowed_models
    assert Settings.model_fields["model_archivist_lite"].default in allowed_models


@pytest.mark.xfail(
    strict=True,
    reason="Ticket B-09: 001_init_schema.sql default persona JSON uses 'Study_style' (capital S) instead of 'study_style'",
)
def test_sql_persona_default_matches_pydantic_fields() -> None:
    sql = SQL_SCHEMA_PATH.read_text(encoding="utf-8")
    match = re.search(r"persona_payload JSONB NOT NULL DEFAULT '(\{.*?\})'::jsonb", sql, re.DOTALL)
    assert match is not None
    default_json = json.loads(match.group(1))
    assert "study_style" in default_json["identity_summary"]
    assert "Study_style" not in default_json["identity_summary"]
