# Secretary Backend — FastAPI Orchestrator, Memory Engine & Workers

Python 3.12+ FastAPI service powering the **Proactive AI Secretary** backend: 3-layer PostgreSQL + `pgvector` memory, hybrid `models.generate_content` + `interactions.create` LLM orchestration, authenticated realtime Live Voice WebSocket bridging, Personal Wallet & multi-currency FX, commute/web/Maps tools, analytics telemetry, and lease-fenced background workers.

## Key Modules (`app/`)

- **`main.py` & `runtime.py`:** `create_app()`, `pydantic-settings` startup validation (`config.py`), `asyncpg` pool lifecycle with vector codec registration (`db/pool.py`), bounded in-memory session history cache, and managed asyncio background loops (`nightly-archivist`, `homework-recovery`, `artifact-cleanup`).
- **`schemas/`:** `UserPersonaState` (`persona.py`), multi-attachment validation (`attachments.py`), and strict Pydantic tool contracts (`tools.py`), exposing **19 `ORCHESTRATOR_TOOL_DECLARATIONS`** (`answer_question`, `update_persona_profile`, `cancel_timer`, `create_task`, `reschedule_task`, `complete_task`, `update_task`, `cancel_task`, `plan_schedule`, `list_schedule`, `sync_android_alarm_state`, `search_memory`, `manage_ideas`, `lookup_place_info`, `search_web`, `read_webpage`, `plan_commute`, `manage_saved_place`, `manage_finance`) plus `QUESTION_TOOL_DECLARATIONS`.
- **`services/llm.py`:** Single Gemini SDK boundary (`google-genai==2.34.0`) routing Orchestrator & Q&A via `client.aio.models.generate_content` (with `part.thought` filtering, verbatim `raw_model_content` `thought_signature` forwarding, and implicit prefix caching), Study/Homework/Archivist/TTS/Web-Grounding via `client.aio.interactions.create`, realtime voice via `client.aio.live.connect`, plus injectable `FakeLLMClient` / fake Live sessions for offline tests.
- **`services/`:** Shared REST+Live tool dispatcher (`tools.py`), deterministic Round-2 bypass (`fast_confirm.py`), conflict/sleep scheduler (`scheduler.py`), recurring projections (`recurrence.py`), hybrid Japan commute + weather planner (`transit.py`, `weather.py`), isolated Google Search/Maps/webpage reader (`web_tools.py`), Personal Wallet & daily FX converter (`finance.py`), versioned USD token/turn usage ledger (`usage_ledger.py`), screen-time aggregation (`app_usage.py`), and streaming OTA APK store (`app_releases.py`).
- **`db/migrate.py` & `migrations/`:** Checksummed, idempotent SQL migrations `001_init_schema.sql` through `025_orchestrator_turn_memory.sql` (including 1-RTT CTE context queries `get_orchestrator_turn_context`).
- **`api/`:**
  - Orchestrator & Q&A: `POST /api/v1/orchestrator/voice-turn`, `POST /api/v1/assistant/question` (supports `attachments` + legacy `image_base64`)
  - Tasks, Schedule & Ideas: `/api/v1/tasks/{today,overview}`, lifecycle actions, `/api/v1/schedule/*`, `/api/v1/ideas/*`
  - Commute & Wallet: `/api/v1/places/*`, `POST /api/v1/commute/plan`, `/api/v1/finance/{overview,transactions,settings}`
  - Analytics, Screen Time & Diagnostics: `/api/v1/analytics/usage/{summary,history,turns}`, `/api/v1/analytics/app-usage/{sync,summary}`, `/api/v1/diagnostics/client-events`, `/api/v1/system/{status,app-update,app-update/apk}`, `GET /healthz`, and token-separated `/internal/*` admin/cron routes
  - Study & Live Voice: `/api/v1/study-materials`, `/api/v1/subagent/*`, `WS /ws/v1/live-voice`, `/api/v1/live-voice/{session_id}/image`

## Setup & Verification

```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install --upgrade pip
.\.venv\Scripts\python -m pip install -e ".[dev]"

# Apply migrations (001-025)
.\.venv\Scripts\python -m app.db.migrate

# Run dev server
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

Quality & token budget checks:

```powershell
.\.venv\Scripts\python -m ruff check . ..\deploy\pc\pc_server_runner.py ..\deploy\gcp\verify_live.py ..\deploy\gcp\read_tester_report.py
.\.venv\Scripts\python -m scripts.check_token_budget
.\.venv\Scripts\python -m pytest -q -m "not integration"

# With PostgreSQL 16 + pgvector running on localhost:55432:
$env:TEST_DATABASE_URL = 'postgresql://postgres:postgres@127.0.0.1:55432/life_manager'
.\.venv\Scripts\python -m pytest -q
```
