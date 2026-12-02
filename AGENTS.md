# AGENTS.md — Rules for AI coding agents

> Harness-independent rules for every coding agent. Keep it short; details live in `docs/`.
> Owner speaks **Russian** — reply to the user in Russian;
> code, identifiers, comments and commit messages in English; user-facing app strings in Russian.

## 0. Session protocol (do this every time)

0. On a fresh session or "resume from the last checkpoint", read `docs/CHECKPOINT.md` first.
   Verify Git state against it; then use the backlog. Update the checkpoint before a handoff.
   Historical ticket descriptions/session logs are evidence, not the current deployment state.
1. Read `docs/BACKLOG.md` → take the **first `todo` ticket of the lowest open phase** (or the one the user names).
   Do not start a ticket whose `Depends on` is not `done`.
2. Read only the docs the ticket links to. Architecture: `docs/ARCHITECTURE.md`. Past decisions: `docs/DECISIONS.md`.
3. **Never write Gemini SDK code from memory.** Use `docs/sdk-reference/google-genai-interactions.md`
   (verified against the installed SDK). If something is missing there, introspect the installed package
   (`python -c "import google.genai, inspect; ..."`) and add what you learned to that file.
4. Implement → run verification (§5) → mark ticket `done` in `docs/BACKLOG.md` + append a line to its
   "Session log" → commit (one ticket = one commit, or a few small ones).
   Refresh `docs/CHECKPOINT.md` when deployed versions, verification or the next priority change.
5. If you discover a new bug or gap: add a ticket to `docs/BACKLOG.md`, do not silently widen scope.
   If you make an architectural choice: add an entry to `docs/DECISIONS.md`.

## 1. Architecture invariants (never violate)

1. **No chat-history bloat.** Clients never send `messages=[...]`. State lives in PostgreSQL
   (Layer 1 `user_persona_state`, Layer 2 `tasks_state_machine`, Layer 3 `episodic_logs`) plus short-lived
   server-side Interactions sessions via `previous_interaction_id`.
2. **Token budget: measure actual input/cached/output usage per Orchestrator turn.**
   - Owner decision (2026-11-05): keep current prompts/tools; 300–600 is an optimization target,
     not a beta release gate. Verified 10-task baseline: 4435 input tokens/request, 0 cached on repeat.
     Multi-round turns may cost more; do not silently treat caching or character estimates as measured savings.
   - `system_instruction` = static header + `UserPersonaState.to_compact_prompt_block()` — byte-deterministic,
     NO timestamps / UUIDs / task lists (implicit prefix caching).
   - Dynamic state (`now`, `<ACTIVE_TASKS_36H>` from SQL `get_active_tasks_slice()`) goes into `input` only.
   - Layer 3 is 0 tokens at rest: only via the `search_memory` tool → `search_episodic_memory()` SQL.
   - Never `SELECT *` from `tasks_state_machine` into a prompt.
3. **Zero-context subagents.** The Orchestrator never tutors or does homework itself.
   - `study_exam` → new `gemini-4-hydrogen` (`thinking_level="medium"`) session with **no `previous_interaction_id`**, only the ~80-token
     `extract_subagent_tutor_slice()` + `<CACHED_STUDY_MATERIAL>` right after the static header.
   - `study_routine` ("халтура") → `run_background_homework_worker` (async, fresh session).
4. **Escalation lock integrity (Android).** `FullScreenLockActivity` keeps `setShowWhenLocked(true)`,
   `setTurnScreenOn(true)` and the Back blocker. The only exit is `releaseLockAndFinish()`, and only after a
   **server-confirmed** reschedule with `fallback_action` or a started/finished study sprint.
5. **Tool parity.** A tool added to `ORCHESTRATOR_TOOL_DECLARATIONS` must also be handled in the shared
   backend tool dispatcher (REST + Live) and, if user-invocable, exposed as an Android AppFunction.

## 2. Gemini SDK rules (`google-genai` ≥ 2.34, verified; updated ADR-099)

- Import: `from google import genai`. **Forbidden:** legacy `google.generativeai`, `ChatSession`,
  direct SDK calls outside `backend/app/services/llm.py`, `types.InteractionConfig` (does not exist),
  and `interaction.tool_calls` (does not exist).
- Orchestrator & `/api/v1/assistant/question`: route through `create_generate_content_interaction(...)`
  (`client.aio.models.generate_content`) in `backend/app/services/llm.py` (`GenerateContentConfig`,
  `ThinkingConfig`, `FunctionDeclaration(parameters_json_schema=...)`, filter `part.thought == True` on text,
  forward `candidate.content` verbatim before `FunctionResponse` on multi-round tool loops) to get
  implicit prefix caching and fast Round-1 responses with a bounded `<= 4`-turn server session window.
- Tutor (`study_exam`), Homework Worker, Nightly Archivist, TTS (`gemini-3.8-flash-tts`), and Web/Maps
  grounding (`web_tools.py`): use `await client.aio.interactions.create(...)` via `services/llm.py`.
- Realtime voice uses the **Live API** (`client.aio.live.connect`, `send_realtime_input`, `send_tool_response`).
- Exact patterns: `docs/sdk-reference/google-genai-interactions.md`.

## 3. Model lineup (2026-11-27: text/tool roles unified on `gemini-4-hydrogen` `medium`)

| Role | Model ID | Status |
|---|---|---|
| Orchestrator / router (`thinking_level="medium"`) | `gemini-4-hydrogen` | ✅ real Interactions tool/chain probe (`gemini-3.8-flash` removed per owner 2026-11-27) |
| Study subagent (isolated, prefix cache, `thinking_level="medium"`) | `gemini-4-hydrogen` | ✅ real Interactions probe (`gemini-4-argon` removed per owner 2026-11-27) |
| Homework worker (`thinking_level="medium"`) | `gemini-4-hydrogen` | ✅ model verified via Interactions; worker flow untested |
| Nightly archivist (`thinking_level="medium"`) | `gemini-4-hydrogen` | ✅ real Interactions JSON schema probe |
| TTS kick | `gemini-3.8-flash-tts` | ✅ real nonempty WAV audio response; Fenrir accepted |
| Live voice | `gemini-3.8-live` | ✅ phone streaming; quality/remaining gates in CHECKPOINT.md |
| Embeddings (768-d) | `gemini-embedding-001` | ✅ real response with 768 dimensions |

Model IDs live **only** in backend config constants — never hardcode them elsewhere.

## 4. Engineering conventions

- **Python** 3.12+, FastAPI, asyncpg, Pydantic v2. Type hints everywhere. Lint/format: `ruff`. Tests: `pytest`
  (+ `pytest-asyncio`). LLM calls must go through one wrapper module so tests can inject a fake client —
  tests never hit the real API.
- **SQL**: numbered, append-only migrations in `backend/migrations/NNN_name.sql`; never edit an applied one.
  Must be idempotent (`IF NOT EXISTS`, `OR REPLACE`).
- **Kotlin**: Android 17 (API 37), Kotlin 2.x, Jetpack Compose, one top-level class per file, no hardcoded
  URLs/user IDs (use `BuildConfig`).
- **Commits**: Conventional Commits with ticket id, e.g. `fix(backend): B-02 migrate to real Interactions API`.
- **Dependencies**: add only with a reason in `docs/DECISIONS.md`. Never commit `.env` or keys.
- **Branches & workspace**: `origin/main`
  (`https://github.com/Tryharder782/proactive-ai-secretary.git`) is the public release branch — never push
  private branches or secrets (`.env`, `local.properties`, `pc.env`) to `origin/main`.
- Don't refactor code outside the current ticket. Preserve existing comments/docstrings.

## 5. Verification (Definition of Done)

```powershell
cd backend
.venv\Scripts\python -m ruff check .
.venv\Scripts\python -m pytest -q
```
A ticket is done only when: acceptance criteria in `docs/BACKLOG.md` are met, lint + tests pass,
new behaviour has tests (unless the ticket says otherwise), backlog status/session log updated.
Android tickets (from `android-app/` once ticket A-01 is done):
```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
cd android-app
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain
```

### Owner verification preference (2026-11-13)
- Prefer short owner-run phone scenarios plus agent-read logs for recognition, sound, UI and timing.
- Use emulator instrumentation only for a specific unresolved platform/lifecycle bug or when the owner asks;
  do not repeat broad emulator suites after routine changes or documentation/acceptance updates.
- Run targeted regression tests while developing and required checks once after code changes. Re-run only
  after relevant edits, a failure or an unresolved concern. Documentation-only updates reuse prior code checks.
- Keep tool output to useful summaries; use bounded waits rather than frequent unchanged polling.
- Keep owner phone batches short. Ask to close voice after the batch unless inspecting active capture;
  uploaded numeric logs remain readable after closing. Do not keep microphone/Live open during builds/deploys.
- Automated tests keep fake LLM clients. Real-provider probes must answer a concrete unresolved question;
  never repeat them merely to re-confirm an unchanged path. Report what remains physically unverified.

## 6. Repository map

- `backend/app/main.py` — `create_app()`, lifespan, router registration
- `backend/app/runtime.py` — application-scoped resources, `get_runtime` / `get_db` dependencies
- `backend/app/schemas/{persona,tools}.py` — `UserPersonaState`, tool args, `ORCHESTRATOR_TOOL_DECLARATIONS`
- `backend/app/prompts.py` — cache-aligned prompt builders (orchestrator, tutor, worker, archivist, TTS)
- `backend/app/api/` — Android contracts, orchestrator / study / Live / internal / tasks / ideas / places / analytics / finance / updates routes
- `backend/app/db/repository.py`, `services/`, `workers/` — persistence, TTS / embeddings / tutor / weather / transit / web_tools / finance / fast_confirm / usage_ledger, background jobs
- `backend/app/services/llm.py` — `models.generate_content` (Orchestrator/Questions) + `interactions.create` + Live API gateway, injectable Live sessions, call/result helpers
- `backend/app/services/tools.py` — shared tool dispatcher, outcomes and transport-independent background jobs
- `backend/migrations/001..025_*.sql` — idempotent append-only Postgres 16 + pgvector schema, functions, ideas/notes, saved places, analytics, screen time, diagnostics, Personal Wallet & bounded turn memory
- `backend/app/db/migrate.py`, `db/pool.py` — checksummed migrations/legacy adoption and asyncpg vector codec
- `deploy/gcp/` & `deploy/pc/` — GCP Always Free deployment/verification scripts and Windows PC tray supervisor (OpenSSH DB tunnel + Tailscale Funnel)
- `backend/tests/` — pytest suite (`xfail` tests mark known bugs; flip them when fixing the ticket)
- `android-app/.../live/GeminiLiveAudioClient.kt` — Live audio transport
- `android-app/.../config/AppConfig.kt` — variant-specific backend URLs and device token from BuildConfig
- `android-app/.../net/BackendOrchestratorRestClient.kt` — backend HTTP bridge
- `android-app/.../voice/` — assistant services, session and Assist entry point; `voice/ui/` contains the overlay
- `android-app/.../mcp/BaseProactiveMcpAppFunctionService.kt` — AppFunctions entry point; KSP generates the protected service/inventory (see `docs/sdk-reference/android-appfunctions.md`)
- `android-app/.../escalation/` — separate alarm scheduler, receiver, FGS and `FullScreenLockActivity`; lock UI in `escalation/ui/`
- `docs/` — `BACKLOG.md` (work queue), `ARCHITECTURE.md`, `DECISIONS.md`, `sdk-reference/`
- `.agents/skills/*/SKILL.md` — subsystem guides (`gemini-interactions-api`, `android17-escalation-mcp`, `token-budget-audit`); read the relevant skill before editing those subsystems in any harness
