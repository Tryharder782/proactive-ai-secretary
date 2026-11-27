# Secretary Backend — FastAPI Orchestrator, Memory Engine & Workers

Python 3.12+ FastAPI service powering the **Proactive AI Secretary** backend: 3-layer PostgreSQL + `pgvector` memory, server-chained Interactions API orchestration, authenticated realtime Live Voice WebSocket bridging, isolated study sprints, and lease-fenced background workers.

## Key Modules (`app/`)

- **`main.py` & `runtime.py`:** `create_app()`, `pydantic-settings` startup validation (`config.py`), `asyncpg` pool lifecycle with vector codec registration (`db/pool.py`), and managed asyncio background loops (`nightly-archivist`, `homework-recovery`, `artifact-cleanup`).
- **`schemas/`:** `UserPersonaState` (`persona.py`) and strict Pydantic tool contracts (`tools.py`), exposing `ORCHESTRATOR_TOOL_DECLARATIONS` (`answer_question`, `update_persona_profile`, `cancel_timer`, `create_task`, `reschedule_task`, `complete_task`, `update_task`, `cancel_task`, `plan_schedule`, `sync_android_alarm_state`, `search_memory`) plus `QUESTION_TOOL_DECLARATIONS` (`lookup_weather`, `route_request`).
- **`services/llm.py`:** Single Gemini SDK boundary (`google-genai==2.34.0`) enforcing `client.aio.interactions.create`, `previous_interaction_id` chaining, `client.aio.live.connect`, and injectable `FakeLLMClient` / fake Live sessions for offline unit tests.
- **`services/tools.py` & `services/recurrence.py`:** Shared tool dispatcher used by both REST and Live handlers, sleep/conflict scheduler (`services/scheduler.py`), grounded Open-Meteo/MET Norway weather (`services/questions.py`), recurring schedule parsing (`daily`, `weekdays`, `mon,wed,fri`, `every:Nd` for `1..365` days + Russian/English aliases), and 7-day rolling Plan projection with `anchor_date`.
- **`db/migrate.py` & `migrations/`:** Checksummed, idempotent SQL migrations `001_init_schema.sql` through `016_recurring_anchor_intervals.sql` covering 3-layer memory, orchestrator session registry, archivist idempotency runs, homework leases, study recovery, typed timers, check-in timestamps, and interval recurring schedules.
- **`api/`:**
  - Orchestrator & Q&A: `POST /api/v1/orchestrator/voice-turn`, `POST /api/v1/assistant/question`
  - Tasks & Schedule: `GET /api/v1/tasks/today`, `GET /api/v1/tasks/overview`, lifecycle actions (`/start`, `/snooze`, `/complete`, `/cancel`, `PATCH`), `GET /api/v1/schedule/plan`, `/briefing`, `/anchors`, `POST /api/v1/schedule/anchors/seed-default`
  - Study & Artifacts: `POST|GET /api/v1/study-materials`, `GET /api/v1/subagent/study-session`, `POST /api/v1/subagent/study-turn`, `GET /api/v1/tasks/{task_id}/artifact`, `/artifact/review`
  - Realtime Voice & Timers: `WS /ws/v1/live-voice`, `POST|DELETE /api/v1/live-voice/{session_id}/image`, `POST /api/v1/timers/{task_id}/stop`
  - Persona, Health & Diagnostics: `GET|PUT /api/v1/persona`, `POST /api/v1/diagnostics/client-events`, `GET /api/v1/system/status`, `GET /healthz`, and token-separated `/internal/*` routes

## Setup & Verification

```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install --upgrade pip
.\.venv\Scripts\python -m pip install -e ".[dev]"

# Apply migrations (001–016)
.\.venv\Scripts\python -m app.db.migrate

# Run dev server
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

Quality & token budget checks:

```powershell
.\.venv\Scripts\python -m ruff check .
.\.venv\Scripts\python -m scripts.check_token_budget
.\.venv\Scripts\python -m pytest -q -m "not integration"

# With PostgreSQL 16 + pgvector running on localhost:55432:
$env:TEST_DATABASE_URL = 'postgresql://postgres:postgres@127.0.0.1:55432/life_manager'
.\.venv\Scripts\python -m pytest -q
```
