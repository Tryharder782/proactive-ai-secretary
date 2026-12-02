# BACKLOG — work queue

> How to use: take the **first `todo` ticket in the lowest open phase** whose dependencies are `done`.
> Statuses: `todo` · `doing` · `done` · `blocked` (write why) · `owner` (needs the human: accounts, installs, decisions).
> Line references point to the code as imported in commit `9417ff3` and may drift — search by symbol.
> When you finish a ticket: set status, tick criteria, add a line to **Session log** at the bottom.
> Start a new agent/session with `docs/CHECKPOINT.md`. Problem descriptions and dated rollout blocks may
> describe the initial audit; current state is in the checkpoint, checkboxes and latest evidence.

## Overview

| ID | Title | Status | Depends on |
|---|---|---|---|
| F-00 | Repo setup, agent docs, verified SDK reference | done | — |
| F-01 | Minimal boot fixes (import path, pg_cron, unused imports) + smoke tests + CI | done | F-00 |
| **Phase 0 — owner environment** ||||
| O-01 | Install Python 3.12+ (or `uv`) | done | — |
| O-02 | Install Docker Desktop (Postgres + pgvector) | done | — |
| O-03 | Gemini API key in `.env` | done | — |
| O-04 | Android Studio + SDK Platform 37 + emulator/device | done | — |
| O-05 | Replenish Gemini project prepaid credits | done | O-03 |
| O-06 | Isolate local database port from native Windows PostgreSQL | done | O-02 |
| **Phase 1 — backend foundation** ||||
| B-01 | Dev environment green (`pip install -e .[dev]`, ruff, pytest) | done | O-01 |
| B-02 | Settings module, `.env`, no fake API key, model IDs centralized | done | B-01 |
| B-03 | Split `main.py` monolith into modules (no behaviour change) | done | B-02 |
| B-04 | LLM gateway + migrate all Interactions calls to the real API | done | B-03 |
| B-05 | Gemini-compatible tool schemas (inline `$defs`/`$ref`) | done | B-03 |
| B-06 | Shared tool dispatcher, bounded loop, tool errors as results | done | B-04, B-05 |
| B-07 | TTS: WAV output, base64, latency | done | B-04 |
| B-08 | Verify model IDs with a real key (archivist, live, embeddings) | done | B-02, O-03, O-05 |
| B-09 | DB: migration runner, idempotent schema, persona default fix, pgvector codec | done | B-01, O-02 |
| **Phase 2 — backend completeness** ||||
| B-10 | Live WS bridge rewrite (real Live API, server-side tool execution) | done | B-06, B-08 |
| B-11 | Integration tests on real Postgres | done | B-09 |
| B-12 | Auth: per-device bearer token, protect `/internal/*` | done | B-03 |
| B-13 | Archivist scheduler (all users, local 03:00) | done | B-04, B-09 |
| B-14 | Homework worker: artifact storage, failure status, fetch endpoint | done | B-06 |
| B-15 | Backend Dockerfile + compose service + `/healthz` | done | B-02 |
| B-16 | Token-budget telemetry (usage logging + budget test) | done | B-04 |
| B-17 | Include tool declarations in total input-token budget | done | B-05, B-16 |
| B-18 | Handle provider Live tool-call cancellation notifications | done | B-10 |
| B-19 | Purge expired orchestrator session ownership records | done | B-12, B-13 |
| B-20 | Handle concurrent study turns and state changes | done | B-12 |
| B-21 | Recover queued/running homework after process interruption | done | B-14 |
| B-22 | Collect unreferenced homework files | done | B-14 |
| B-23 | Validate study start success and completion reports | done | B-20 |
| **Phase 3 — Android builds** ||||
| A-01 | Gradle bootstrap: wrapper, properties, AGP/Kotlin for API 37, resources | done | O-04 |
| A-02 | Manifest ↔ code consistency | done | A-01 |
| A-03 | Split Kotlin files, one class per file | done | A-02 |
| A-04 | `BuildConfig` for backend URLs / token; debug network config | done | A-01 |
| A-05 | Networking layer: OkHttp 4 API, typed DTOs, error handling | done | A-03, A-04 |
| A-06 | ComposeView lifecycle inside `VoiceInteractionSession` | done | A-03 |
| A-07 | Onboarding + runtime permissions + Assistant role | done | A-02 |
| **Phase 4 — Android correctness & integration** ||||
| A-08 | Escalation reliability (persisted alarms, boot, FGS rules, auto-escalation) | done | A-05 |
| A-09 | Live voice contract with backend; lock release only on confirmed results | done | A-05, B-10 |
| A-10 | Study sprint UI (answer tutor, finish sprint) | done | A-05 |
| A-11 | AppFunctions aligned with the real `androidx.appfunctions` + KSP | done | A-03 |
| A-12 | Fence late Live callbacks after connection shutdown | done | A-09 |
| A-13 | Handle queued and stale full-screen alarm intents | done | A-08, A-09 |
| A-14 | Recover study sessions after lost responses or fresh activity entry | done | A-10 |
| A-15 | Refresh setup test accessibility state before scrolling | done | A-07 |
| **Phase 5 — product gaps (need owner decisions first)** ||||
| P-01 | Identity & auth design | done | — |
| P-02 | Timezone model | done | — |
| P-03 | Study materials ingestion | done | B-09 |
| P-04 | "Today" task screen in the app | done | A-05 |
| P-05 | Review homework drafts on the phone | done | B-14, A-05 |
| P-06 | Backend deployment target (public HTTPS/WSS) | done | B-15 |
| P-07 | Remote client & server diagnostics telemetry | done | B-12, P-06 |
| P-08 | Low-latency Live settings and timer handling | done | B-10, A-09, P-07 |
| **Phase 6 — real assistant beta readiness (2026-11-10 audit)** ||||
| P-09 | Match deployed API and installed APK to a verifiable release | done | P-06, P-07 |
| P-10 | Reliable typed timers and truthful device execution receipts | todo | P-10a, P-17 |
| P-11 | Measure and fix real voice end-of-speech responsiveness | doing | P-09 |
| P-22 | Preserve speech spoken during assistant connection | done | P-09 |
| P-23 | Prevent ordinary Live playback aborts | done | P-09 |
| P-24 | Keep the assistant microphone eligible and detect OS silencing | done | P-09 |
| P-25 | Cancel obsolete read-only question work on Live interruption | done | P-12a |
| P-26 | Account for slow cold API startup in deployment readiness | todo | P-06 |
| P-27 | Resolve Russian weather city aliases and geocoder duplicates | done | P-12a |
| P-28 | Owner-authorized recognized speech diagnostics | done | P-09 |
| P-29 | Recognize rare city names and spelled corrections reliably | doing | P-28 |
| P-12 | Ordinary Flash questions with grounded current weather | done | B-04, P-09 |
| P-12a | Read-only Flash question API and bounded weather source | done | B-04, P-09 |
| P-13 | Editable assistant input and screenshot questions | doing | P-12 |
| P-14 | Working assistant entry points and everyday home screen | doing | A-07, A-09 |
| P-10a | Typed timer contract and transport implementation | done | P-09 |
| P-15a | Device-feedback implementation checkpoint | done | P-09, A-09, B-18 |
| P-15 | Device feedback before spoken tool confirmation | todo | P-15a |
| P-16 | Cancel the correct running timer | todo | P-10a, P-15a |
| P-17 | Ordinary timer expiry screen and background acceptance | todo | P-10a, A-13 |
| P-21 | Preserve spoken timer labels and ground named cancellation | todo | P-10a, P-15a |
| P-19 | Separate graceful-close delivery from forced-close test timing | done | A-12 |
| P-20 | Capability-send failure is a transport failure, not microphone denial | done | A-12, P-15a |
| P-18 | Detailed token usage and USD cost history | done | B-16, P-07 |
| **Phase 7 — Personalized Profile & Secretary Planning** ||||
| P-31 | demo owner's real `UserPersonaState`, editable profile API/tool & supportive prompts | done | B-09, P-02 |
| P-32 | Full task lifecycle (`complete_task`, `update_task`, `cancel_task`) & actual durations | done | P-31 |
| P-33 | Smart AI secretary scheduler, conflict checks & history-based duration estimates | done | P-32 |
| P-34 | Recurring schedules, weekly anchors & proactive Nudge briefings | done | P-33 |
| **Phase 8 — UX/UI overhaul (after planning & profile)** ||||
| P-30 | UI/UX overhaul: clean minimal assistant home, overlay, and settings | done | P-14, P-34 |
| P-35 | Live VAD pause tolerance & split-utterance task deduplication | done | P-30 |
| P-49 | Three switchable full UI styles (`Обсидиан` / `Фокус` / `Бумага`) | done | P-30, P-48 |
| P-50 | Full-duration initial check-ins, separate `check_in_at` & canonical recurring anchor identity | done | P-34, P-39 |
| P-51 | Unify text/tool/subagent/archivist roles on `gemini-4-hydrogen` (`medium`) & single-hop REST routing | done | P-45, P-50 |
| P-52 | Split Plan tasks vs routine, continuous outer timeline & traveling beacon animation | done | P-48, P-49 |
| P-53 | Declutter tab headers, Plan-first view with hidden History sheet, pull-to-refresh & distinct Calendar vs Scope controls | done | P-49, P-52 |
| P-54 | Fix 120Hz Plan scroll jank & eliminate phantom scroll-back-to-top shimmer | done | P-52, P-53 |
| P-55 | Auto-anchor assistant routines in `recurring_schedules`, `every:Nd` intervals & series cancel | done | P-34, P-50 |
| P-56 | Cleanly reschedule already-started (`in_progress`), overdue & recently missed tasks | done | P-50, P-55 |
| P-57 | Dedicated Ideas inbox ("Идеи"): Postgres CRUD, `save_idea` tool & 4-tab Android UI | done | P-49, P-54 |
| P-58 | Focus-only Android UI lock, Task/Routine detail sheet (`notes`, `agent_notes`, `created_at`) & manual rescheduling | done | P-55, P-56, P-57 |
| P-59 | Pauseable hybrid voice/text input with manual confirm & overlay double-IME inset fix | done | P-58 |
| P-60 | Transit-aware commute planner (JR Sakaori ⇄ Kofu cache + ODPT + OSM + saved places) | done | P-59 |
| P-61 | Core AI information & foresight tools (`lookup_place_info`, `search_web`, `read_webpage`, `list_schedule`, `manage_ideas`, commute weather) | done | P-60 |
| P-62 | Turn-grouped analytics history with sanitized prompt/reply previews & tool execution details | done | P-18, P-61 |
| P-63 | Opt-in Android screen time / app usage statistics with revocable consent & full erase | done | P-18, P-58 |
| P-64 | Friend tester build, isolated GCP user provisioning, durable crash/error telemetry & remote report CLI | done | P-63 |
| P-65 | Local task note attachments & inline media previews (`FileProvider`, `ImageDecoder`, `MediaMetadataRetriever`) | done | P-58, P-64 |
| P-72 | Sub-5s LLM latency optimization, PC Windows tray server (Tailscale Funnel + GCP DB SSH tunnel) & Android adaptive router (`PC -> GCP`) | done | P-70 |
| P-73 | Migrate Orchestrator & Questions to `models.generate_content`, add 7-day `<UPCOMING_WEEK>` preview & 1-RTT SQL | done | P-72 |
| P-74 | Custom multimodal attachments (photos, PDF, DOCX, text) across power-button overlay, QuickAssist, and in-app assistant | done | P-73 |

---

## Done

### F-00 — Repo setup · done
Git repo, `.gitignore`/`.gitattributes`/`.editorconfig`, `AGENTS.md` (single source of rules), `GEMINI.md` pointer,
`.agent/` → `.agents/` (duplicate rules file removed), `docs/` (this backlog, architecture, decisions,
`sdk-reference/google-genai-interactions.md` verified against `google-genai==2.34.0`).

### F-01 — Minimal boot fixes · done
- `main.py` imported `stage1_persona_and_tools` as a top-level module → `uvicorn app.main:app` crashed with `ModuleNotFoundError`. Now package-relative imports.
- `001_init_schema.sql` did `CREATE EXTENSION pg_cron` — not present in `pgvector/pgvector:pg16`; docker init runs with `ON_ERROR_STOP`, so **no tables were created at all**. Line removed (scheduler → B-13).
- Removed 5 unused imports (ruff F401).
- `backend/tests/`: smoke tests + `xfail(strict=True)` tests for known bugs. `.github/workflows/backend-ci.yml`.

---

## Phase 0 — owner

### O-01 — Python 3.12+ · done
Installed Python 3.12.10 for the current user via `winget install --id Python.Python.3.12 --exact --source winget --scope user`.
Verified `py -3.12 --version` and created `backend/.venv` with `py -3.12 -m venv .venv`.
The stale Python 3.13 launcher registration still exists; use the explicit `py -3.12` command.

### O-02 — Docker Desktop · done
Needed for `docker compose up -d db` (Postgres 16 + pgvector). Alternative: a hosted Postgres with pgvector
(Supabase/Neon) → put its URL in `DATABASE_URL`.

2026-11-04: installed Docker Desktop 4.98.0 and Microsoft WSL 2.7.14 via winget (installer hashes verified).
Verified Docker CLI 29.9.2 and Compose v5.6.1. WSL optional-component setup completed successfully and
explicitly requires a Windows restart; the OS also reports a pending component restart.
**Owner action:** save work and restart Windows. Then start Docker Desktop, verify `docker info` and
`docker compose up -d db`. Keep O-02 open until the container engine/database can actually start.
B-09 implementation has not started because this prerequisite is not yet done. No database volumes reset.
After the owner's restart, Docker Engine 29.9.2 responded and `docker compose up -d db` started
PostgreSQL 16 + pgvector. `pg_isready` confirms connections are accepted (2026-11-04). O-02 is complete.

### O-03 — Gemini API key · done
Owner supplied `GEMINI_API_KEY` in the ignored repository-root `.env`. Settings loading verified
without displaying the key. Never commit `.env`; API access/model verification is tracked in B-08.

### O-06 — Local PostgreSQL port isolation · done
Discovered during B-09: Windows already runs a native `postgres` process on port 5432. Docker's published
port collided with it, so Windows clients reached the wrong server and connections failed. Bind only
the project container to `127.0.0.1:55432`, align default/example/local configuration, and verify access.
Preserve the native PostgreSQL process and all existing volumes.
Verified an asyncpg connection from Windows to the project database `life_manager`, PostgreSQL 16.15,
through port 55432. The ignored local `.env` was updated only for the old default DATABASE_URL.

### O-04 — Android toolchain · done
Android Studio, SDK Platform **37**, build-tools, and an API 37 emulator or physical Android 17 device.

2026-11-05: installed Android Studio Rabbit 2 2026.2.2.8 (build AI-262.10968.63.2622.16730706)
from the official ZIP, with its SHA-256 verified against the official download page. WinGet refuses
in-place upgrade of this package; the new IDE is installed side by side under
`%LOCALAPPDATA%/Programs/AndroidStudio-2026.2.2.8/android-studio`, with a versioned Start Menu shortcut.
The previous IDE and its Java 21.0.9 runtime remain available.

Installed command-line tools 23 (bootstrap SHA-1 verified against Google's package catalog) and
Android CLI 1.1.16717390. Using the existing `%LOCALAPPDATA%/Android/Sdk` root, installed
`platforms/android-37.0` revision 2, Build Tools 37.0.0, Emulator 37.2.13 and
`system-images/android-37.0/google_apis/x86_64` revision 8. Existing API 36.1 packages/AVD are preserved.
WHPX is installed and usable. Created `AssistantSecretary_API_37` and booted it headlessly on
`emulator-5580`: ADB reports device ready, boot_completed=1, SDK 37, release 17, x86_64.

The official API compatibility table requires AGP >=9.1.1 for API 37; A-01 will choose and pin the
compatible build stack and add the Gradle wrapper. This environment ticket does not claim that the
existing app compiles. Android Studio/package sources: [downloads](https://developer.android.com/studio),
[API compatibility](https://developer.android.com/build/releases/about-agp),
[Android CLI](https://developer.android.com/tools/agents/android-cli).

### O-05 — Gemini prepaid credits · done
Discovered during B-08 real API probes on 2026-11-04. The key can list models, but Interactions and
embedding requests return HTTP 402 / `RESOURCE_EXHAUSTED` with depleted prepaid-credit diagnostics.
Owner must restore credits for the key's project in Google AI Studio; then rerun the model probes.
Google's [Prepay rules](https://aistudio.google.com/docs/billing#buy-credits) require a positive purchased
Prepay balance before eligible GCP promotional credits can be used; eligible GCP credits are then consumed
first. The owner's screenshot shows eligible GCP credits, so this is an activation/balance requirement,
not evidence that those promotional credits are unavailable. No account/billing changes are performed by the agent.
Owner supplied a positive Prepay balance (screenshot: JPY 800); real Interactions, TTS, Live setup and
768-d embedding requests succeeded on 2026-11-04. The HTTP 402 blocker is resolved.

---

## Phase 1 — backend foundation


### B-01 — Dev environment green · done
- [x] `cd backend; py -3.12 -m venv .venv` (or `uv venv -p 3.12`), `.venv\Scripts\python -m pip install -e ".[dev]"`
- [x] `python -m ruff check .` and `python -m pytest -q` pass (xfails allowed)
- [x] README "Быстрый старт" commands confirmed working on Windows; fix README if not

Verified environment creation, pip upgrade, editable dev install, Ruff and pytest on Windows with Python 3.12.10.
Ruff: all checks passed. Pytest: 6 passed, 4 expected failures. README now includes the Python install command
and verification results; server startup requires the separately tracked database/key setup (O-02/O-03).

### B-02 — Settings module · done
Problem: `main.py:59-68` reads env directly; `GEMINI_API_KEY` has a fake default (`"AIzaSy_NOV2026_PRODUCTION_KEY"`)
so a missing key fails late with a confusing API error; nothing loads `.env`; model IDs are module constants.
- [x] `app/config.py` with `pydantic-settings` `Settings` (`database_url`, `gemini_api_key: SecretStr` **required**, all model IDs, `max_tool_rounds`, `enable_reply_tts`), reads `.env`
- [x] App fails at startup with a clear message if the key is missing
- [x] `.env.example` lists every setting with comments
- [x] Record the `pydantic-settings` dependency in `DECISIONS.md`

Settings load before network resources, from repository-root `.env` with environment overrides. Runtime model
selection uses settings; missing/blank keys fail clearly without leaking secrets. Tool-round/TTS enforcement
remains scoped to B-06/B-07. Tests cover dotenv loading across working directories, precedence, redaction,
invalid limits, early startup failure, configured resources/model selection and example completeness.

### B-03 — Split the monolith · done
`main.py` is 880 lines mixing API models, repository, LLM calls, workers and WS. Pure move, **no behaviour change**.
Suggested layout:
```
app/
  main.py            # create_app(), lifespan, router include only
  config.py          # (B-02)
  schemas/persona.py, schemas/tools.py      # from stage1_persona_and_tools.py
  prompts.py                                # from stage2_prompts.py
  api/contracts.py                          # VoiceTurnRequest/Response, Subagent*, AndroidAlarmDirective
  api/orchestrator.py, api/subagent.py, api/live.py, api/internal.py
  db/repository.py                          # MemoryRepository
  services/llm.py (B-04), services/tools.py (B-06), services/tts.py, services/embeddings.py
  workers/homework.py, workers/archivist.py
```
- [x] Old `stage1_*`/`stage2_*` modules removed (update imports, tests, `AGENTS.md` repo map, skills)
- [x] `state` global replaced by `app.state` + FastAPI dependencies
- [x] All tests still pass; OpenAPI (`/openapi.json`) unchanged except titles

Implemented `create_app()`, separate routers/contracts, persona/tool schemas, prompt module, repository,
TTS/embedding/tutor services and homework/archivist workers. Resources live in `app.state.runtime`;
REST/WS dependencies and explicit helper/job arguments replace the module-global state. OpenAPI matches
the pre-refactor fixture exactly. Prompt text and persona/tool definitions were verified unchanged.
Known SDK, tool-loop and Live bridge defects remain assigned to B-04/B-06/B-10.

### B-04 — LLM gateway + real Interactions API · done
Problem: every LLM call uses non-existent `types.InteractionConfig` / `types.ThinkingConfig` (`main.py:331, 386, 471, 538, 604, 708, 763`),
reads non-existent `interaction.tool_calls` (`:616`) and `interaction.outputs` (`:341`). It will crash on the first request.
Spec: `docs/sdk-reference/google-genai-interactions.md` §1–5.
- [x] `services/llm.py`: thin async wrapper (`create_interaction(...)`, `extract_function_calls(interaction)`, `function_result(...)`) — the only module that touches `client.aio.interactions`
- [x] Orchestrator, subagent spawn/turn, homework worker, archivist migrated (`generation_config={"thinking_level", "temperature"}`, `response_format` for JSON)
- [x] `FakeLLMClient` in `tests/` that returns scripted `Interaction`-like objects; unit tests for the orchestrator loop with 0, 1 and 2 rounds of tool calls
- [x] xfail test `test_no_nonexistent_sdk_symbols` flips to pass (remove the marker)
- [x] Docs updated if any runtime behaviour differs from the reference (mark ⚠ items as ✅)

All Interactions consumers, including TTS, now use the injected gateway and verified SDK shapes. Pending
calls come from `steps`; results carry `function_result`, call identity and JSON payload. Handled call ids
are deduplicated. Tests cover REST orchestration, chaining, isolated tutor/homework sessions, structured
reports, archivist schema and base64 audio using SDK-validated scripted responses. Real API behavior and
model availability remain unverified (B-08); WAV output/reply gating remain B-07, dispatch hardening B-06.

### B-05 — Gemini-compatible tool schemas · done
Problem: `stage1_persona_and_tools.py:270-316` uses `Model.model_json_schema()` which emits `$defs` + `$ref`
(enums `TaskCategoryEnum`, `EscalationLevelEnum`) and `title` noise. Function declarations may reject `$ref`, and titles waste tokens.
- [x] Helper `to_function_parameters(model)` that inlines refs and strips `title`; used for all tools
- [x] xfail test `test_tool_schemas_have_no_refs` flips to pass
- [x] Unit test: total serialized size of all tool declarations reported (keep an eye on prompt tokens)

All six declarations use `schemas/function_parameters.py`. Local acyclic references are expanded;
schema titles are removed while property names (including the `title` argument), default data,
descriptions, enum values, required fields and bounds are preserved. Recursive schemas fail clearly.
Compact declarations measure 7204 UTF-8 bytes / 7056 characters, down from 8417 bytes; the size test
prints the measurement and records it as a pytest property. Real Gemini acceptance remains unverified.

### B-06 — Tool dispatcher & loop hardening · done
Problems (`main.py:616-712`): unbounded `while` loop; unknown tool name silently returns `{}`; any exception
(e.g. `ValueError` from `reschedule_task_record`, Pydantic validation) becomes HTTP 500 mid-negotiation;
`search_memory.category_filter` is ignored; dispatch logic is inline so the Live bridge can't reuse it.
- [x] `services/tools.py`: `async def dispatch(name, args, ctx) -> ToolOutcome` (payload + side effects like `alarm_directive`, `subagent_session`, background jobs)
- [x] Loop capped by `settings.max_tool_rounds`; on cap → graceful spoken fallback
- [x] Validation/DB errors returned to the model as `is_error=True` results
- [x] Unit tests per tool with fake repo; test for unknown tool and for the cap

All six tools share a transport-independent dispatcher. Validation, unknown-tool, database and execution
errors are structured results; failed calls produce no successful action/directive/session/job in the response.
REST preserves successful actions and continues other calls in a batch. The cap limits executed rounds;
one final no-tools request rejects excess calls, followed by a fixed Russian spoken fallback.
Memory category filtering now precedes the final top-k limit via the existing SQL search function.
Unit/API tests cover every tool, errors, missing embeddings, queued jobs, duplicate ids, filter parameters
and round limits. Live integration remains B-10; real Postgres validation remains B-11.

### B-07 — TTS · done
Problems: `synthesize_tts_kick` (`main.py:323-347`) would return raw bytes into a `str` field; the format is PCM
while Android saves it as `.wav` and plays it with `MediaPlayer` (`EscalationEngineAndFullScreenLock.kt:79`) — no WAV header, no sound.
Reply TTS runs synchronously on every voice turn (`main.py:715`), adding latency.
- [x] Request `response_format={"type":"audio","mime_type":"audio/wav"}`; return `interaction.output_audio.data` (base64 str)
- [x] Reply TTS behind `settings.enable_reply_tts` and run concurrently with episodic logging
- [x] Test with fake client that the directive carries base64 WAV

TTS now requests WAV and returns the SDK base64 payload unchanged. Reply speech obeys its setting;
alarm kicks remain enabled. Archive work overlaps reply synthesis and is joined after response delivery
if still running; cancellation before delivery cancels and awaits the task. TTS/archive failures retain
the text reply. Tests verify a real WAV fixture through the REST alarm directive, enabled/disabled SDK
calls, overlap without waiting for slow archive work, failure fallback and cancellation cleanup.
Actual provider speech generation and Android playback remain unverified until environment/device setup.

### B-08 — Verify model IDs · done
- [x] `backend/scripts/check_models.py`: lists models via the API and checks every configured ID; prints a table
- [x] Archivist: `gemini-3.6-flash-lite` is **not** in the SDK enum → pick from `gemini-3.5-flash-lite` / `gemini-3.1-flash-lite` / `gemini-flash-lite-latest`
- [x] Live model id (`gemini-3.8-live`?) and embeddings (`text-embedding-004` vs `gemini-embedding-001` with `output_dimensionality=768`) confirmed
- [x] Update `AGENTS.md` §3 table + `DECISIONS.md`

Initial probes were blocked by O-05 (HTTP 402 / depleted prepaid credits; Live setup returned 1011).
After the owner restored Prepay, `python -m scripts.check_models --probe` passed all six roles on 2026-11-04:
orchestrator/tutor/archivist Interactions, nonempty WAV TTS, Live setup handshake and 768-d embeddings.
The diagnostic text-response limit was raised from 32 to 256 tokens (orchestrator uses low thinking)
after a valid initial response hit the old limit with `incomplete` status. Live audio streaming remains B-10;
these probes do not establish complete application behavior or tool-schema acceptance.
Catalog confirms all selected model IDs/capabilities. Selected `gemini-3.5-flash-lite` and
`gemini-embedding-001`; configured runtime embeddings to request 768 dimensions. Updated the ignored local
`.env` entries only where they matched the obsolete defaults. Unit tests use fakes and never call the API.

### B-09 — Database hygiene · done
Problems in `001_init_schema.sql`: non-idempotent `CREATE INDEX` (lines 122, 138, 157, 161) and `CREATE TRIGGER` (244-250);
persona default JSON uses key `Study_style` (line 56) while the model expects `study_style`; typo "reviewsfor" (line 59);
no migration tracking (compose only runs it on an empty volume). In `main.py:304-308, 681` vectors are passed as text strings without a pgvector codec.
- [x] Tiny migration runner (`python -m app.db.migrate`) with a `schema_migrations` table, applies `migrations/*.sql` in order
- [x] `001` is never edited again after this ticket; fixes go to `002_*.sql` (idempotent indexes/triggers, default persona fix)
- [x] `pgvector` Python package; `register_vector` in pool `init`; pass `numpy`/list vectors directly
- [x] Document DB reset/migrate commands in README

Added a transactional/advisory-locked migration runner with normalized checksums, append-only validation
and explicit verified legacy adoption. `001` is unchanged; `002` repairs defaults, existing profiles,
indexes and triggers idempotently. Applied it to the project DB without deleting data; the second run is a no-op.
Pool connections register pgvector and repository vector parameters are lists. Real disposable-DB tests
cover fresh/legacy/repeated application, failed-batch rollback, changed-migration rejection, incomplete
baseline rejection and 768-d vector round trips/search. README covers migration/baseline/reset commands.
The discovered local port collision was registered and fixed separately as O-06.

## Phase 2 — backend completeness

### B-10 — Live voice bridge · done
Problems (`main.py:810-870`): tool calls are only forwarded to the phone, never executed nor answered with
`send_tool_response` → the model stalls; uses legacy `session.send(input=LiveClientRealtimeInput(...))`;
passes Interactions-style tool dicts to `LiveConnectConfig.tools` (wrong format); puts the dynamic task slice into `system_instruction`;
Android then treats raw tool *args* as success and releases the lock (see A-09).
- [x] Use `send_realtime_input(audio=...)`, convert tools to `types.Tool(function_declarations=...)`
- [x] Execute via B-06 dispatcher, reply with `send_tool_response`, then push `{"type":"tool_result","name","ok","result"}` to the phone
- [x] Write the WS message contract into `docs/ARCHITECTURE.md` (server→client: binary PCM 24k, `transcript`, `tool_result`, `error`, `session_end`)
- [x] Test with a fake live session

Live now executes shared tools server-side, returns model responses before device acknowledgments,
supports audio/transcriptions across multiple model turns, keeps dynamic state out of the cached system
instruction, rejects excessive tool rounds and suppresses replayed writes/jobs. Session teardown owns
and awaits both pumps and jobs. Fake-session coverage includes errors, serialization, side effects,
disconnect/cancellation and round resets. Real setup with all six tools returned PCM 24 kHz audio.
Android lock-release changes remain A-09; provider tool-call cancellation handling is newly tracked in B-18.

### B-11 — Integration tests · done
- [x] `pytest -m integration` against a disposable Postgres (compose service or testcontainers) — migrations, `get_active_tasks_slice`, `search_episodic_memory`, reschedule transaction
- [x] CI job runs them with a `services: postgres` container (`pgvector/pgvector:pg16`)

Shared fixtures create/drop only uniquely named `as_test_*` databases and initialize migrations/vector codecs.
14 real-Postgres tests cover migration replay/adoption/rollback/checksum protection/concurrent runners,
task slice owner/status/36-hour boundaries, compact output, persona provisioning, semantic/category/top-k
memory filtering, reschedule commit/rollback/ownership and concurrent history/counter preservation.
CI separates unit tests from a PostgreSQL service-backed integration job with health checks and an explicit
test DSN. Workflow YAML was parsed locally; hosted GitHub Actions execution was not triggered in this session.

### B-12 — Auth · done (production identity/provisioning remains P-01)
- [x] `Authorization: Bearer <device token>` → `user_id` on every endpoint; client no longer sends `user_id`
- [x] `/internal/*` protected by a separate secret; WS auth via header or first message

Settings maps owner UUIDs to distinct device secrets; blank configuration denies access, secret values
are redacted, duplicate/reused internal credentials are rejected. REST bodies forbid supplied identity;
Live uses the upgrade header at `/ws/v1/live-voice`. Invalid credentials fail before database/model work.
Migration `003` binds returned voice Interactions IDs to the owner with a one-hour expiry; tutor turns
require the owner's matching active task/session and advance the stored interaction ID after each reply.
Android REST/Live now send the device credential from BuildConfig, sourced from ignored local.properties.
Local device/internal secrets were generated in ignored files without displaying or committing values.
Production provisioning/storage remains P-01/A-04; APK compilation awaits O-04/A-01.
Ruff passed; pytest: 139 passed, including 16 real PostgreSQL tests. Local migration applied successfully.
No real Gemini API calls in tests. OpenAPI regression permits only the intentional identity/security changes.
Follow-ups discovered: expired registry cleanup (B-19) and concurrent tutor updates (B-20).

### B-13 — Archivist scheduler · done
- [x] Runs for **all** users at their local 03:00 (depends on P-02 for tz; default to one configured tz)
- [x] Idempotent; failures logged, don't block other users

Application-owned asyncio polling scans database users after 03:00 in ARCHIVIST_TIMEZONE (Asia/Tokyo
default until P-02); startup catches up today's run and each cycle is followed by a 60-second wait.
Migration 004 adds durable per-user/day completion receipts. Per-user nonblocking advisory transaction
locks coordinate API instances/manual calls; persona, selected logs and receipt commit together.
No-activity receipts avoid model calls. A concurrent persona edit is preserved and retried.
Each user's work has a configurable 120-second timeout; failures are sanitized in logs, remain retryable
and do not abort processing of other users. Shutdown cancels/awaits the scheduler before closing the pool.
Task windows follow local calendar 03:00 boundaries (DST tested); events after cutoff remain untouched.
Documented startup catch-up, sequential processing, existing 100-event batch cap and provider billing limits.
ADR-015 records the scheduler choice and tzdata dependency for Windows IANA support.
Ruff passed; pytest: 169 passed, including 27 PostgreSQL tests; migration 004 applied locally.

### B-14 — Homework worker · done
Problems (`main.py:366-417`): no error handling (failure leaves task `delegated` forever); artifact URI is fake
`local://...`; draft is truncated into `description`.
- [x] Store full markdown (file under `backend/artifacts/` for now, behind a storage interface)
- [x] On failure: status + episodic log `homework_failed`; retry policy
- [x] `GET /api/v1/tasks/{id}/artifact`

Migration 005 records queued/running/ready/failed jobs, generation IDs, attempts, sanitized errors and
private artifact keys. Shared REST/Live dispatch verifies owner, routine category and active task before
queueing; duplicate jobs/ready work are rejected, failed jobs can be explicitly redelegated.
The worker claims one generation, uses fresh Interactions, retries at most 3 times by default (max 5),
with per-attempt timeout and exponential delay. Valid generated text/files are reused for local retries.
UTF-8 Markdown is atomically stored behind ArtifactStore in ignored backend/artifacts; task descriptions
remain intact. Publication and success log commit together. Exhaustion/cancellation records homework_failed
and resets only delegated tasks to pending, preserving concurrent reschedules/completions.
Authenticated GET returns full Markdown with no-store/nosniff and attachment headers; foreign/missing tasks
return 404, unfinished/failed jobs 409, missing files 503. No filesystem keys/paths are exposed.
Ruff passed; pytest: 210 passed, including 41 PostgreSQL tests. Local migration 005 applied.
ADR-016 documents storage/retry semantics; abrupt-restart recovery and orphan cleanup remain B-21/B-22.

### B-15 — Containerize backend · done
- [x] `backend/Dockerfile` (python:3.12-slim, non-root), compose service `api` depending on `db` healthcheck
- [x] `GET /healthz` (DB ping)
- [x] Persist the configured artifact directory in a compose volume (B-14 Markdown must survive container recreation)

Built and started the real image on Docker Desktop. API runs as UID/GID 10001, applies checksummed
migrations before exec-ing uvicorn, waits for PostgreSQL readiness and binds host loopback port 8000.
Whitelist build context excludes dotenv/keys, development environments/tests and runtime files.
Named artifact volume is writable by the app user and survived forced API recreation; test probe removed.
Public healthz performs a bounded SELECT 1, returns 200/503 without private diagnostics or Gemini calls.
Ruff passed; pytest: 214 passed (41 PostgreSQL). Real compose reports healthy db/api; HTTP healthz is 200.

### B-16 — Token-budget telemetry · done
- [x] Log `usage.total_input_tokens`, `total_cached_tokens`, `total_output_tokens` per Orchestrator turn
- [x] Test a built prompt (persona + 10 tasks) against an explicit size regression baseline

Owner decision 2026-11-05: accepts the measured 4435-token request and asks to keep current prompts/tools.
The former 300–600 ceiling is an optimization target, not a beta blocker; AGENTS.md reflects this override.
UsageMeter sums all Orchestrator gateway calls in a logical REST turn and logs numeric-only totals on
success/error/cancellation. Missing/failed-call usage stays null, not zero. TTS/subagents remain separate.
The synthetic 10-task fixture has bounded prompt/full serialized-size regression guards; char/4 is a
heuristic, not a tokenizer or a cost guarantee. check_token_budget prints the report; optional --probe
makes three short fresh-session requests without executing tools. Full measured accounting is B-17.
Ruff passed; pytest: 219 passed (41 PostgreSQL), including aggregate/unknown/error-path telemetry tests.

### B-17 — Full input budget including tool declarations · done
Discovered in B-05: declarations alone contain 7056 characters after compaction. B-16's proposed
prompt-only test omits these schemas, so it cannot establish the 300–600 total input-token invariant.
Character counts are not a verified tokenizer measurement; confirm actual accounting before changing the design.
- [x] Include tool declarations alongside system/input text in budget measurements and regression checks
- [x] Compare total/cached input usage for real calls once credentials are available (O-03)
- [x] Document whether the 300–600 ceiling includes cached declarations; record any required budget or routing decision in `DECISIONS.md`

TOKEN_BUDGET.md records real prompt-only/full/repeat comparisons: 2404/4435/4435 input tokens and
0 cached in all three. Declaration overhead in this sample is 2031 tokens; initial_input_tokens=2402
omits that overhead and must not replace total_input_tokens. Character/4 underestimates real tokens.
Owner explicitly retains current prompts/tools and accepts the baseline (ADR-018/019); 300–600 is an
optimization target covering the full request, not a beta gate or a count with cached declarations excluded.
The reproducible probe and full serialized-size regression guards are tested with fakes; no extra real
calls were made after the three recorded diagnostics. Ruff/pytest remain green (219 passed, 41 PostgreSQL).

### B-18 — Provider Live tool-call cancellation · done
Discovered while introspecting Live for B-10: the SDK exposes `tool_call_cancellation` notifications.
The bridge currently reports audio interruption but does not consume this separate cancellation event.
- [x] Track cancelled call ids and prevent pending, unexecuted work from starting
- [x] Define behavior for cancellation arriving during dispatch versus after a committed action
- [x] Test interruption/cancellation races without falsely reporting an action as undone

Live receives frames independently of its serialized dispatcher queue. Explicit cancelled ids never
start queued work or receive late model responses; queued replays do not consume another round.
Running dispatch finishes and reports its actual outcome to the device with cancel_requested=true;
already-finished actions are not undone/repeated. Cancellation metadata distinguishes not_started,
running and finished and cannot authorize a lock release. Audio interruption alone leaves tools intact.
All three pumps are cancelled/awaited on shutdown; normal provider EOF drains queued work.
SDK fields rechecked locally; deterministic before/during/after/same-frame/replay/disconnect tests pass.
Ruff passed; pytest: 228 passed (41 PostgreSQL). No real provider cancellation or Android end-to-end claim.

### B-19 — Expired orchestrator session cleanup · done
Discovered in B-12: expiry checks deny access immediately, but ownership records remain physically stored.
- [x] Add periodic bounded deletion of expired `orchestrator_sessions` rows via the B-13 scheduler
- [x] Test that live records remain and cleanup is safe across scheduler instances

Each scheduler poll removes at most 500 expired rows in one statement with FOR UPDATE SKIP LOCKED.
Live/locked records are preserved and concurrent instances process disjoint batches. Cleanup has a
5-second timeout and isolated sanitized error logging, so failures do not suppress nightly processing.
It runs before the 03:00 due check; ARCHIVIST_ENABLED=false disables this shared scheduler and cleanup.
No schema or prompt changes. Ruff passed; pytest: 234 passed (44 PostgreSQL), including locked/concurrent batches.

### B-20 — Concurrent study turns and state changes · done
Discovered in B-12: study ownership is checked before the model call; another request may advance/finish
or reschedule the same task while that call is running. A stale reply can currently report success
without advancing the session, or a finishing reply can overwrite the newer state.
- [x] Serialize/conditionally commit study turns with explicit conflict handling
- [x] Test overlapping answers, finish-vs-answer and reschedule-vs-finish without incorrect success

Tutor turns hold a nonblocking per-task advisory transaction lock, recheck current ownership/session
after acquisition and conditionally publish only to the same in-progress session. Contention/state
changes return 409; stale/unowned requests remain 403. Different tasks can proceed concurrently.
The lock does not block user rescheduling while the model runs; failed writes roll back before a response.
STUDY_TIMEOUT_SECONDS (120 default) bounds the whole turn, returns 504 and releases the lock; external
cancellation propagates and permits retry. Existing report parsing remains unchanged (validation is B-23).
Ruff passed; pytest: 249 passed (57 PostgreSQL), including answer/finish races, reschedule/replacement/
deletion, independent tasks, timeout/cancellation and database rollback. No migrations/dependencies.

### B-21 — Interrupted homework recovery · done
Discovered in B-14: jobs/requests are persisted, but execution still uses in-process REST/Live background
tasks. A crash before launch or during generation, or an outage preventing failure recording, can leave
queued/running jobs without a worker. Graceful cancellation is already recorded by B-14.
- [x] Claim persisted requests with leases/heartbeats and recover expired work after restart
- [x] Preserve bounded attempts/generation ownership; test crashes without duplicate publication

Migration 006 adds leased claim tokens/expiry, a stored per-generation attempt limit and model/file
checkpoints. Claims/discovery skip locked rows; heartbeats renew while work runs. All writes require the
current unexpired token and generation; files use claim-specific UUIDs so stale writes cannot replace
the current result. Attempts increment atomically before work and survive restarts/config changes.
A separate bounded recovery loop runs at startup/every 5 seconds independently of ARCHIVIST_ENABLED;
it validates persisted requests and recovers queued/expired-running work. Default lease is 60 seconds,
heartbeat every lease/3, recovery concurrency 2 per process. REST/Live still launch immediately through
the same claim path. A saved checkpoint can publish without another model call, even at the attempt cap.
Lost heartbeat stops the old executor without downgrading a newer claim. Recovery shutdown requeues
owned work before pool closure; explicit REST/Live job cancellation retains the prior failure behavior.
Ruff passed; pytest: 274 passed (75 PostgreSQL), including two recovery loops, stale-owner fencing,
last-attempt checkpoint publication, repeated crashes, heartbeat/DB loss, lost commit ack and shutdown.
No new dependencies or prompts. Local API was stopped before the lease-aware upgrade; migration 006
is applied, the rebuilt non-root container is healthy with recovery enabled, and old volumes are intact.
B-22 remains responsible for collecting unreferenced private files.

### B-22 — Unreferenced homework file cleanup · done
Discovered in B-14: filesystem writes cannot share the PostgreSQL publication transaction. A failed
publication, deleted task or cancelled thread-backed write can leave a private unreferenced file.
- [x] Collect old unreferenced generation/temporary files with a grace period, preserving active/ready work
- [x] Test cleanup racing publication, cancelled writes and task deletion

B-21 adds running/failed checkpoints and claim-specific filenames: preserve every referenced checkpoint
and the current live lease's file while collecting unreferenced files; ready files may use legacy generation names.

Implemented an independent startup/hourly collector with a configurable 24-hour grace. Each deletion
rechecks references/live leases under a job-row lock and file identity/mtime immediately before unlink.
Keep checkpoints in every status and live temporary work; drain cancelled filesystem operations before
releasing the guard. Ignore links/junctions and foreign names; retry locked/open files on later passes.
Verified publication after scanning and uncommitted checkpoints, concurrent collectors, lease expiry,
task deletion, late cancelled writes, repeated cancellation and shutdown. ADR-024 records the design;
no migration, dependency, model or prompt changes. Ruff passed; 296 tests passed (87 PostgreSQL).
Rebuilt/restarted the API; Docker health and HTTP readiness passed with cleanup enabled.

### B-23 — Validate study outcomes before reporting success · done
Discovered while reviewing B-20: invalid finish JSON currently fabricates mastery_score=75 and completes
the sprint; other JSON shapes can fail inconsistently. The start helper returns a spawned session even
when its task UPDATE affects no row, and does not precheck the owner's active exam task before the API call.
- [x] Validate ownership/category/state before starting a tutor, and require a committed task update before success
- [x] Validate complete structured mastery reports; reject malformed/invalid/incomplete output without invented scores or completion
- [x] Test missing/foreign/non-exam starts, lost update races and invalid final reports without false lock-release signals

Start now requires an owned pending/snoozed exam task before material/model access, shares the study
advisory lock/deadline, and publishes only against its original row version after a valid opening.
Materials reuse the transaction connection, including with a one-connection pool. Success is returned
only after commit. Strict four-field mastery validation and a response schema replace fabricated scores;
malformed/incomplete replies return 502 without advancing the session, allowing retry. No successful
action/session/completion is returned after lost updates or failed commits. Tests cover task changes,
contention, timeouts/cancellation, all report fields/types/bounds and real deferred commit failures.
ADR-025 documents the design; no migration, dependency or prompt/tool changes. Ruff passed;
381 tests passed (117 PostgreSQL).

## Phase 3 — Android builds


> A-01 produced the first debug APK. Component wiring and runtime correctness remain in the following tickets.

### A-01 — Gradle bootstrap · done
Missing: Gradle wrapper (`gradlew`, `gradle/wrapper/*`), `gradle.properties` (`android.useAndroidX=true` is mandatory),
`res/values` (strings, theme), launcher icon. AGP `8.9.0` likely doesn't support `compileSdk = 37` — use the AGP version that does.
Kotlin `jvmToolchain`/`jvmTarget` not set (Java 21 vs Kotlin default mismatch). Manifest `package=` attribute (line 9) conflicts with `namespace`.
Theme `@style/Theme.Material3.Dark.NoActionBar` (line 43) needs the Material Components library — use a platform theme + Compose `MaterialTheme`.
- [x] Open `android-app/` in Android Studio once to generate the wrapper, or `gradle wrapper`; commit wrapper files
- [x] `.\gradlew.bat assembleDebug` succeeds (temporarily stub missing classes from A-02 if needed)
- [x] Versions recorded in `gradle/libs.versions.toml` (version catalog)

Added the Gradle 9.4.1 wrapper with distribution SHA-256 and a verified official wrapper JAR,
AGP 9.2.1 / built-in Kotlin 2.2.10 / matching Compose plugin, JVM 21, AndroidX properties and
Build Tools 37.0.0. Centralized dependency versions, added Russian app/service labels, a platform
theme and vector icon, and removed the manifest package attribute. Kept local SDK/token properties ignored.

The first build also required the real alpha01 AppFunctions service-side annotation artifact and
plain provider class with @AppFunction(isEnabled=true), plus OkHttp 4 extension/property syntax.
These are compilation prerequisites; KSP/discovery and current AppFunctions migration remain A-11.
No fake SDK classes or source exclusions were added. Manifest component wiring remains A-02.
Verified assembleDebug, refreshed wrapper launch, APK v2 signature and package/SDK 37/Russian label.
ADR-026 records the toolchain/dependency choices. Ruff passed; 381 backend tests passed (117 PostgreSQL).

### A-02 — Manifest ↔ code · done
- [x] `.LifeManagerApp` (manifest line 39) does not exist → create `Application` class or remove attribute
- [x] `.voice.QuickAssistOverlayActivity` (line 69) does not exist → implement minimal activity or remove
- [x] Manifest registers `.mcp.ProactiveMcpAppFunctionService` (line 86) but the class is in package `...voice` → move class to `mcp/`
- [x] `res/xml/voice_interaction_service.xml`: `recognitionService` must point to a `RecognitionService` (not the VoiceInteractionService) — implement a stub or follow current Android docs; add `settingsActivity` if required
- [x] Remove the commented duplicate XML block at the end of the manifest

Removed the nonexistent Application override and duplicate XML. Added a minimal Russian Assist/settings
Activity, moved the unchanged plain provider into mcp/, and removed its invalid Service declaration.
The legacy alpha01 library service also fails class loading on the API 37 Google APIs image because
com.android.extensions.appfunctions.AppFunctionService is absent; remove that merged entry until A-11
registers a compatible implementation with generated handlers. No functions are advertised as ready.

Voice metadata now resolves a real, non-default-selectable RecognitionService adapter that explicitly
returns ERROR_CLIENT without microphone/model access. The session service is exported for framework
binding behind BIND_VOICE_INTERACTION, and both services retain their protected binding permissions.
settingsActivity resolves the Assist screen. This adapter is a declared bootstrap stub, not a native
speech implementation; the Live transport/Compose session lifecycle remain A-09/A-06.

Verified assembleDebug and four instrumented tests on API 37: all component base classes, actual attached
XML metadata and permissions, Assist launch/recreation, and real SpeechRecognizer error callbacks.
Installed the APK and visually checked the cold-started Assist screen. Ruff passed; 381 backend tests
passed (117 PostgreSQL). ADR-027 records component choices and test-only dependencies.

### A-03 — File structure · done
Split the two mega-files into one class per file: `live/GeminiLiveAudioClient.kt`, `net/BackendOrchestratorRestClient.kt`,
`voice/*Service.kt`, `voice/ui/PowerButtonVoiceOverlaySheet.kt`, `mcp/ProactiveMcpAppFunctionService.kt`,
`escalation/{EscalationAlarmScheduler,EscalationAlarmReceiver,EscalationForegroundService,FullScreenLockActivity}.kt`,
`escalation/ui/FullScreenEscalationLockScreen.kt`. No behaviour change.

A-02 already moved the AppFunctions provider into its own mcp/ file; preserve its current namespace.

Extracted all 11 declarations from the two monoliths into the requested live/net/voice/UI/escalation
files and removed the old files. Kept Android component/provider namespaces and Manifest unchanged;
only internal transport/UI namespaces and their imports moved. Every main Kotlin file now has at most
one top-level class/object with a matching filename. Compared all extracted bodies/comments against
their originals by SHA-256, including FullScreenLockActivity and its exit guards. No behavior,
dependency or resource changes. assembleDebug and the 4 API 37 instrumented tests passed; backend
verification and the session log are recorded below. ADR-028 documents the structural boundaries.

### A-04 — Build config · done
URL `https://api.lifemanager.ai` / `wss://...` is hardcoded in 4 places in `ProactivePowerButtonSession.kt`,
`FullScreenLockActivity.kt` and `mcp/ProactiveMcpAppFunctionService.kt`; B-12 removed client-supplied user IDs.
- [x] `buildFeatures { buildConfig = true }`; `BACKEND_BASE_URL`, `BACKEND_WS_URL` per build type (debug → `http://10.0.2.2:8000`); values from `local.properties`
- [x] Debug-only `network_security_config` allowing cleartext to 10.0.2.2 / LAN
- [x] Single `AppConfig` object used everywhere

B-12 already enables BuildConfig and reads the development device token from local.properties.
Keep that credential wiring while adding build-specific URLs and the eventual provisioning/storage design.

All four hardcoded backend bases now use AppConfig/variant BuildConfig; preserve the existing bearer
token field. Debug defaults to emulator host port 8000, supports LAN/proxy-prefix overrides and derives
WS unless supplied independently. Release requires explicit HTTPS/WSS settings; reject malformed URLs,
credentials/query/fragment and invalid ports. Generate exact-host cleartext exceptions only for debug;
the packaged release policy stays strict. API 37 local-network permission is declared only in debug;
its interactive flow is tracked in A-07 after a real device timeout exposed the requirement.

Verified 6 API 37 instrumented tests including actual policy enforcement and a public DB-only health
request to the host backend, plus LAN/TLS configuration changes, negative release configuration checks,
and an unsigned synthetic-HTTPS release's packaged policy/permission. Test properties were restored
byte-for-byte, and the final debug artifact was rebuilt/retested with normal settings. Ruff passed;
381 backend tests passed (117 PostgreSQL). ADR-029 records the configuration/network decisions.

### A-05 — Networking layer · done
`BackendOrchestratorRestClient` originally used OkHttp 3 Java APIs
(`RequestBody.create(MediaType.parse())`, `resp.body()`). A-01 fixed the syntax required for compilation.
Coroutines calling it (`FullScreenLockActivity.startStudySubagentSprint`) had no error handling → crash on network failure.
- [x] OkHttp 4 idioms (`toRequestBody`, `toMediaType`, `body?.string()`), HTTP error → typed result
- [x] DTOs (kotlinx.serialization) mirroring backend contracts (`VoiceTurnResponse`, `AndroidAlarmDirective`, `SubagentTurn*`)
- [x] All callers handle failure with a user-visible message; no crash in airplane mode

Added serializable request/response DTOs, cancellable HTTP callbacks, typed HTTP/network/timeout/invalid-response
failures and shared Russian result messages across all four AppFunctions and the study-start activity.
Only valid 2xx responses can schedule alarms; a local scheduler exception preserves server success with a visible
warning. Disable automatic redirects/recovery and mark mutation bodies one-shot, including 503/Retry-After handling.
Study-turn transport is ready for A-10; no new lock exit or Live protocol change is introduced.
Verified 15 JVM tests against MockWebServer, assembleDebug and 7 API 37 instrumented tests (including host health
and opt-in airplane-mode UI/Back checks with restored network/audio settings). Ruff passed; 381 backend tests
passed (117 PostgreSQL). No Gemini calls. ADR-030 records the dependencies and transport boundary.

### A-06 — Compose in VoiceInteractionSession · done
`ProactivePowerButtonSession.onCreateContentView` (`voice/ProactivePowerButtonSession.kt`) returns a `ComposeView`
without `ViewTreeLifecycleOwner` / `SavedStateRegistryOwner` → runtime crash. Implemented a session-scoped owner
with attached/restored SavedStateRegistry, installed on both the ComposeView and its window decor before composition.
Show resumes the lifecycle, hide returns it to CREATED without disposing UI state, and destroy disposes composition
and cancels lifecycle coroutines. Replaced content is explicitly disposed. A small injectable voice-connection boundary
closes resources on hide/destroy and prevents duplicate connections on repeated onShow callbacks.

Three new API 37 tests render the actual overlay in a test Activity host, verify both tree owners and show/hide/destroy
events, exercise rememberSaveable, composition disposal/coroutine cancellation and independent unshown sessions.
They inject silent voice connections; native assistant selection and real Live streaming remain A-07/A-09.
assembleDebug, all 10 API 37 tests and 15 JVM tests passed; Ruff and 381 backend tests passed (117 PostgreSQL).
ADR-031 records ownership and explicit existing AndroidX dependencies. Existing transport shutdown races were
recorded separately as A-12, without changing the Live protocol here.

### A-07 — Onboarding & permissions · done
Previously there was no launcher activity.
- [x] `MainActivity` (launcher) with a checklist: `RECORD_AUDIO`, `POST_NOTIFICATIONS`, exact alarms (`canScheduleExactAlarms`),
  full-screen intents (`NotificationManager.canUseFullScreenIntent`, Android 14+), Assistant role (`RoleManager.ROLE_ASSISTANT`), battery-optimization exemption
- [x] Each item shows status and deep-links to the right settings screen

A-04 verified Android 17's ACCESS_LOCAL_NETWORK runtime requirement for the debug/LAN backend.
Include that permission in onboarding when declared (debug builds, API 37+), and handle denial/revocation;
instrumented health checks grant it only for testing. Public release endpoints remain HTTPS-only.

Added a scrollable Russian setup checklist, per-item explicit runtime requests, denial/rationale/settings handling,
and fresh platform reads on resume/results/manual refresh. Local-network access is requested only on API 37+
when actually declared. Notification status includes app-wide notification enablement. Assistant selection uses
the supported system picker and reads RoleManager ownership after return; the generic role request silently
cancelled on the prepared API 37 image. Voice service settings and the fallback Assist screen open MainActivity.
Battery setup opens Android's optimization list without adding an exemption-request permission.

Five new API 37 tests cover launcher/recreation, actual capability states, package-scoped settings intents,
assistant-picker cancellation and battery settings/status refresh with restored exemption state. Manual emulator
checks covered microphone denial/rationale/second denial/app settings, native notification and local-network grants,
local-network denial/revocation, microphone grant/revocation, exact/full-screen settings, full-screen revocation and
actual assistant selection; restored the original Google role and full-screen access. Final assembleDebug,
all 15 device tests and 15 JVM tests passed; Ruff and 381 backend tests passed (117 PostgreSQL). No Gemini calls
or audio recording. ADR-032 records the system picker and permission handling decisions.

## Phase 4 — Android correctness & integration

### A-08 — Escalation reliability · done
Original gaps:
- `EscalationAlarmReceiver` lists `BOOT_COMPLETED` but returns early for it → all alarms lost after reboot; alarms are not persisted anywhere.
- `soft_push` → `voice_nag` auto-escalation uses a coroutine `delay(10 min)` inside the FGS (`:219-232`) — killed with the process.
- Starting a `microphone`-type FGS from a background receiver is restricted on Android 14+ (while-in-use rule); manifest also claims `systemExempted`.
- `directBootAware` components read TTS audio from `cacheDir` (credential-encrypted) — unavailable before first unlock.
- [x] Persist armed alarms (DataStore/Room) and re-arm on boot
- [x] Auto-escalation via a second exact alarm
- [x] FGS type `mediaPlayback` for the kick; microphone only while `FullScreenLockActivity` is visible
- [x] Decide on direct boot (likely drop `directBootAware`)

Added typed JSON DataStore metadata/progress and persistent private WAV files, a serial coordinator, generation/stage
PendingIntent identities and pre-registered soft/voice deadlines. Re-arm pending stages after unlocked boot, package
replacement, exact-alarm permission grant and setup resume; coalesce overdue stages, reject duplicate/stale events
and retain durable intent on registration/presentation errors. Bad optional audio falls back to a text reminder.
Confirmed REST study sessions cancel only pre-request generations; reschedules cannot be erased by stale acknowledgements.

The bounded async receiver posts notifications and only starts a mediaPlayback FGS for real saved audio. Full-screen
entry is mediated by notification PendingIntents; the service never launches activities or records audio. Playback has
a wake lock and 45-second bound; visible activity waits for playback/RESUMED, checks microphone access and stops
voice on pause. Dropped directBootAware and microphone/systemExempted FGS claims; recovery deliberately begins
after first unlock. Existing lock wake/Back guarantees and exit paths remain; Live result/late-callback work stays
A-09/A-12, and the discovered singleTask/stale-notification UI gap is recorded as A-13.

Verified 13 new coordinator JVM tests (28 total), 8 new device tests (23 ordinary API 37 tests total), and an explicit
seed → actual emulator reboot → verify probe. The probe verified both restored PendingIntent tokens and WAV without
calling restore/opening MainActivity; it cleans up afterward and is intentionally skipped in ordinary Gradle runs.
assembleDebug and Android lint passed (17 non-blocking warnings); escaped the ignored local SDK property for lint.
Ruff passed; 381 backend tests passed (117 PostgreSQL). No Gemini calls or microphone recording. ADR-033 documented.

### A-09 — Live contract & lock release · done
`FullScreenLockActivity` releases the lock as soon as a `reschedule_task` tool call *appears* (`:375-382`), before the
server executed it, and reads `opening_question` from tool *args* (`:384`) where it never exists.
- [x] Consume B-10 `tool_result` messages; release only on `ok=true` for `reschedule_task`/`sync_android_alarm_state` with `fallback_action`
- [x] Reconnect/backoff and visible error state

Replaced legacy raw-call handling with shared typed Live events, strict confirmation validation and local effects
for the assistant overlay and lock activity. A reschedule must match the locked task, include a nonblank fallback
and a timezone-aware timestamp, and persist its replacement reminder before release. The actual sync payload has
no fallback_action, so sync alone never unlocks. Confirmed nested study sessions show their opening question;
cancellation notifications alone cannot unlock or claim rollback. Generation checks protect intervening alarms.
Added bounded 1/2/4-second reconnects without replaying audio/commands, terminal authentication/protocol/server
errors, visible connection/tool status and manual retry. Microphone acquisition is injectable and visibility-gated.
Thirteen new JVM tests cover JSON/tool policy and actual local WebSocket framing, auth, retry limits and errors;
four new API 37 tests exercise actual lock/overlay UI with silent injected connections, replacement alarms, stale
generations and study confirmation. All 41 JVM and 27 ordinary device tests pass; the separate reboot probe remains
intentionally skipped. assembleDebug, Android lint (0 errors, 17 existing warnings), Ruff and 381 backend tests
pass (117 PostgreSQL). No Gemini calls or microphone recording. ADR-034 documents the contract and fallback.
Detailed shutdown/audio races remain A-12; concurrent/stale activity intents remain A-13.

### A-10 — Study sprint UI · done
The lock screen shows the tutor's opening question but there is no way to answer or finish the sprint.
- [x] Voice/text answer → `POST /api/v1/subagent/study-turn`; timer; finish → report → `releaseLockAndFinish()`

Added a dedicated scrollable study screen for confirmed REST/Live sessions of the locked task. Text answers go
directly to study-turn with the latest interaction ID; system dictation appends editable text for explicit sending.
One retained ViewModel owns start/turn requests, prevents duplicate mutations and preserves pending work across
activity recreation. Persist the compact session, draft and original timer deadlines in system saved state.
Errors keep the draft/session; no request is automatically replayed and timer expiry never unlocks. Finish
requires an empty draft and a literal completed flag with a complete strict report. Display score/weak spots/summary,
then the confirmed Close action uses releaseLockAndFinish. Wake flags and Back blocking remain intact.
Eight controller/timer tests and one transport test with malformed-report cases added; all 50 JVM tests pass.
Four added API 37 tests cover answers/ID chaining, invalid finish and report/close, draft/failure retry, recreation
during a pending request and after completion, and intercepted dictation/cancellation. All 31 ordinary device tests
pass after the separate A-15 test-cache repair (one reboot probe intentionally skipped). assembleDebug, Android
lint (0 errors, 18 non-blocking warnings; the additional warning is a newer ViewModel version notice), Ruff and 381 backend tests pass (117 PostgreSQL). Study/report layouts
visually checked. No Gemini calls, recognizer service calls or microphone recording. ADR-035 documented.
Authoritative recovery after a committed-but-lost response and fresh-entry/overlay handoff is tracked as A-14.

### A-11 — AppFunctions · done
The original `ProactiveMcpAppFunctionService` extended a nonexistent `AppFunctionService` and used
unsupported annotation arguments. A-01 retained alpha01 and made the plain provider compile with
`appfunctions-service` / `@AppFunction(isEnabled=true)` after inspecting the published sources.
KSP is still absent; the real Jetpack API/discovery must be checked against current releases.
The alpha01 sidecar Service entry is removed in A-02 because its superclass cannot load on the test
image. Register the current platform-compatible implementation and generated inventory/invokers here.
- [x] Check current `androidx.appfunctions` docs/version, add `appfunctions-service` + KSP compiler as required
- [x] Functions compile and are discoverable (verify with `adb shell cmd app_function list-app-functions` or current equivalent)

Migrated to verified appfunctions/appfunctions-compiler 1.0.0-rc01 and KSP 2.3.13 with the existing
AGP/Kotlin/Gradle/JDK stack. The current runtime replaces the separate obsolete service artifact.
An abstract AppFunctionServiceEntryPoint uses AppFunctionDeclaration and service applicationContext;
KSP generates the protected concrete service, IDs, inventory and v2 XML. Registered schema/app metadata
and an API-qualified enabled resource, with no legacy sidecar service or committed generated stubs.
All four functions have parameter descriptions and pre-network validation. Nullable minute parameters
preserve an actual 45-minute default through the generated dispatcher; ordinary non-null primitive
Kotlin defaults are not honored by the rc01 runtime. Shared REST forwarding/confirmed alarm effects remain.
Verified the APK schema/XML assets and all four OS-indexed IDs through cmd app_function list-app-functions.
Native execution with missing required arguments returns code 1001 before network access. Five new device
tests exercise actual AppFunctionManager discovery/execution, all four forwarding paths/defaults, confirmed
alarm persistence/study acknowledgement, invalid input, backend failure without replay and caller cancellation
through HTTP without a late alarm. Use an injected HTTP client, never Gemini or microphone recording.
assembleDebug, Android lint (0 errors, 16 non-blocking warnings), 50 JVM tests and all 36 ordinary API 37
tests pass (one opt-in reboot probe intentionally skipped). Ruff and 381 backend tests pass (117 PostgreSQL).
ADR-036, architecture, repository map and docs/sdk-reference/android-appfunctions.md updated.
External assistant tool selection is not implied by OS discovery; study UI recovery remains A-14.

### A-12 — Late Live callbacks after shutdown · done
Discovered during A-06 lifecycle review. `GeminiLiveAudioClient.stopFullDuplexStream()` queues WebSocket.close,
clears fields and releases audio, but its onOpen callback unconditionally starts microphone capture. A close queued
while the handshake is pending does not prevent OkHttp 4.12.0 from later delivering onOpen. Late transcript/tool/audio
callbacks also lack a terminal-session fence. Session owners now invoke close correctly, but the transport must make
that close terminal. [Verified OkHttp handshake/close ordering](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/ws/RealWebSocket.kt).
A-09 added basic terminal flags, serialized events, attempt generations and UI-owner tokens as part of reconnects.
Audit the remaining close-versus-audio-acquisition and in-flight device-effect races, blocked reads/writes, partial
AudioTrack writes and sockets whose peers never complete graceful close. These require dedicated deterministic
race tests before this ticket can close.
- [x] Cancel a pending connection and fence all callbacks after stop; old clients cannot restart audio, mutate UI or schedule alarms
- [x] Release audio/jobs exactly once across connect/stop/failure races; each reconnect uses a fresh connection generation
- [x] Deterministic delayed-handshake/late-callback tests with local fake transport/audio, never the real Gemini API

Made Live clients/conversations terminal and single-use, with attempt-owned sockets/audio, immediate admission
fences, cancelled callback jobs/queues/backoff and a one-second bounded graceful close. Late factory returns are
disposed without startup; stale attempts cannot publish connected state, deliver PCM or touch a new connection.
Added ManagedLiveAudio/PcmResource ownership around the native adapter: partial acquisition, nonblocking PCM,
zero/partial writes, interrupt epochs, stop-before-release and awaiting outstanding native operations/workers.
Permission revocation closes audio independently of the socket actor. LiveLifetime cancels suspended tool work
and gates UI callbacks; real alarm replacements/cancellations recheck admission inside the DataStore transform.
Writes admitted before close remain valid and may finish; no new commit is admitted after close and no late UI
result is delivered. Cancelled preparation collects unreferenced WAVs without deleting a committed reminder.
Added 22 JVM tests (9 transport races, 10 PCM ownership cases, 3 lifetime/commit-admission cases) and two API 37
tests for pause/reconnect/stale callbacks and a confirmed tool waiting on actual alarm storage. All 72 JVM and
38 ordinary device tests pass (one opt-in reboot probe intentionally skipped), along with assembleDebug,
Android lint (0 errors, 16 existing warnings), Ruff and 381 backend tests (117 PostgreSQL). No Gemini calls or
microphone recording; native timing is exercised through injected endpoints. No dependencies added. ADR-037
and architecture updated. Concurrent/stale activity intents remain A-13; study session recovery remains A-14.

### A-13 — Queued/stale full-screen alarm intents · done
Discovered during A-08 integration review. FullScreenLockActivity is singleTask, captures task/level in onCreate,
and has no onNewIntent handler. A second notification can therefore reuse the existing activity while its controls
still operate on the previous task. Old notification PendingIntents may also race a reschedule. A-08 fences alarm
delivery and cancellation by generation; the UI needs the same ownership rules without opening a new lock exit.
- [x] Validate task/generation on notification entry and process onNewIntent without mixing tutor/voice state between tasks
- [x] Queue concurrent interventions; preserve an unresolved current lock and show the next valid task after server-confirmed resolution
- [x] Ignore stale intents and isolate cancellation/playback so resolving one task cannot dismiss another task's intervention
- [x] Device tests for concurrent tasks, reused activity, stale notification taps and reschedules during an active lock

Added LockIntervention and LockInterventionQueue to validate cold entry and onNewIntent against the current
StoredAlarm generation in EscalationAlarmScheduler, serialize active/queued task interventions across activity
recreation, and preserve unresolved tutor/voice state when concurrent task notifications or full-screen intents
arrive. EscalationNotifications now includes stage index extras and finishes playback by generation prefix via
EscalationPlayback.finishGeneration; resolving a lock cancels only its owned task/generation and transitions
in-place to the next still-valid queued task instead of calling blanket stopService or finish(). LiveToolAction,
LiveToolHandler, LiveConversation, AndroidVoiceTurnClient and StudySprintController/StudySprintViewModel now
fence task/generation ownership across tasks and reset cleanly between queued interventions. Added 5 JVM unit
tests and 3 API 37 device tests covering stale cold entry, concurrent tasks across a reused singleTask activity
and recreation, stale notification taps, and reschedules during an active lock. All 77 JVM and 41 ordinary API 37
device tests pass (3 opt-in probes skipped), along with assembleDebug, lintDebug, Ruff and 381 backend tests.

### A-14 — Recover active study sessions and committed reports · done
Discovered during A-10: each accepted answer advances active_interaction_id, but there is no owner-scoped
read endpoint for the current tutor session or completed report. A response lost after commit, process death
after the last saved-state snapshot, or a fresh activity entry can leave the phone with an obsolete/missing ID.
The server correctly rejects that ID; blindly retrying or restarting must not imply success or unlock.
A-10 retains state and in-flight requests across recreation and restores the last system snapshot without replay,
but authoritative recovery requires a backend contract. This also needs to cover returning to a sprint started
from the assistant overlay, whose current UI only displays its opening question.
- [x] Add owner-scoped recovery of active session/current question/time and committed completion report
- [x] Restore Android study UI from server state after ambiguous failures and fresh entry; never unlock from a local timeout
- [x] Tests for commit-then-disconnect, process/state loss, completed-report recovery and cross-owner rejection

Added migration `007_study_session_recovery.sql` (`tasks_state_machine.study_session_state` JSONB) and updated
`spawn_isolated_study_subagent` and `_run_study_turn` to atomically persist active tutor metadata (`model`,
`opening_question`, `last_answer`, `time_limit_min`, `deadline_epoch_ms`) on start/answer turns and clear it on
completion without touching Orchestrator prompts (0 token impact). Added owner-scoped recovery endpoints
`GET /api/v1/subagent/study-session/{task_id}` and `GET /api/v1/subagent/study-session` returning
`StudySessionRecoveryResponse` for `in_progress` sessions (current `ActiveSubagentSession`, `last_answer`,
`deadline_epoch_ms`, non-negative `remaining_seconds`) or `completed` sprints (strictly validated
`StudyMasteryReport`), with indistinguishable 404s for missing/foreign/non-`study_exam` tasks and 409 for
unstarted/snoozed/corrupt states. On Android, added `StudyRecoveryResponse`, `StudyRecoveryContract`, and
`BackendOrchestratorRestClient.fetchStudySession`, wired `StudySprintController` and `StudySprintViewModel` to
recover authoritative server state after ambiguous turn/start failures, process/saved-state restoration, manual
refresh (`Обновить состояние спринта`), and fresh non-alarm `FullScreenLockActivity` entry (including a new
`Открыть учебный спринт` handoff from `ProactivePowerButtonSession` / `PowerButtonVoiceOverlaySheet`), while
never unlocking on local or recovered timer expiry (`remaining_seconds == 0`). Added 18 backend tests (15 unit,
3 PostgreSQL integration), 4 Android JVM unit tests, and 2 API 37 instrumented UI tests. All 81 JVM tests, 44
ordinary API 37 device tests (3 opt-in probes skipped), `assembleDebug`, `lintDebug`, Ruff and 399 backend tests
(120 PostgreSQL) pass; local migration `007` applied.

### A-15 — Setup test navigation after other device scenarios · done
Discovered while verifying A-10: full API 37 runs intermittently fail to locate assistant/battery setup buttons,
while isolated setup tests pass. The failure tree remains at an earlier list viewport after repeated scrolls.
Keep production setup unchanged; refresh the UiAutomation accessibility cache and await the actual setup screen
before scrolling so preceding lock/network scenarios cannot leave test navigation on cached content.
- [x] Test helper refreshes accessibility state and waits for setup readiness
- [x] Full API 37 suite passes with real local-health and airplane-mode checks enabled

UiAutomation.clearCache() now precedes each text lookup, and scrolling waits for the setup title first.
No production changes, skipped assertions or test retries added. After repeated full-suite failures and isolated
success, the final complete API 37 run passes all 31 ordinary tests (one opt-in reboot probe intentionally skipped),
including system assistant/battery round trips, local backend health and temporary airplane mode. Temporary tree
diagnostics were removed. Final assembleDebug, lint and all 50 JVM tests pass; Ruff and 381 backend tests pass.

## Phase 5 — product gaps

### P-01 — Identity & auth design · done
- **Depends on:** —
- **Decision (owner, 2026-11-07):** Retain the single-user / per-device static bearer authentication scheme implemented in `B-12` (`DEVICE_TOKENS` mapping constant-time verified bearer tokens to owner UUIDs, `INTERNAL_API_TOKEN` for `/internal/*`, and `BuildConfig.DEVICE_API_TOKEN` on Android) as the permanent authentication model. No OAuth / Google Sign-In or in-app login screen is required (`ADR-044`).

### P-02 — Timezone model · done
- **Depends on:** —
- **Scope:**
  - Store user IANA timezone in Layer 1 (`IdentitySummary.timezone`, default `"Asia/Tokyo"`) with `ZoneInfo` validation and migration `008_user_timezones.sql` backfilling existing rows.
  - Render `<ACTIVE_TASKS_36H>` (`get_active_tasks_slice(p_user_id, p_now, p_tz)` via `format_local_iso_minute`) and Orchestrator `<RUNTIME_STATE now="...">` (REST + Live) in the user's local timezone while keeping the 2-argument `get_active_tasks_slice(p_user_id, p_now)` overload backward-compatible.
  - Evaluate Nightly Archivist 03:00 due dates (`user_archivist_due_date` in `run_archivist_cycle`) and local 03:00-to-03:00 consolidation windows (`run_nightly_archivist_consolidation`) in each user's configured timezone with fallback to `ARCHIVIST_TIMEZONE`.
- **Acceptance:**
  - `IdentitySummary.timezone` validates IANA zones and preserves byte-deterministic `UserPersonaState.to_compact_prompt_block()`.
  - `MemoryRepository.get_persona_and_active_slice` and `build_orchestrator_turn_input` format task `at` and runtime `now` in the user's local timezone across DST and non-hour offsets.
  - Multi-timezone users are consolidated only after local 03:00 in their own timezone.

### P-03 — Study materials ingestion · done
- **Depends on:** B-09
- **Scope:**
  - Owner-authenticated `POST /api/v1/study-materials` and `GET /api/v1/study-materials` endpoints (`backend/app/api/materials.py`) with line-ending/trailing-whitespace canonicalization (`canonicalize_study_material_content`) and a 200,000-character limit (`MAX_STUDY_MATERIAL_CHARS`) plus `token_estimate` and `cache_eligible` (`>= 1024` tokens) metadata.
  - Migration `009_study_materials_ingestion.sql` normalizing `subject_tag`/`title` and adding unique index `idx_study_materials_owner_subject_title_unique` for idempotent upserts; `MemoryRepository.fetch_study_material_prefix` updated to wildcard-safe exact-first, longest-match-second, newest-third `subject_tag` matching.
  - Android `Intent.ACTION_SEND` (`text/plain`, `text/markdown`) share target on `MainActivity` + `SharedStudyMaterialDraft` + `StudyMaterialsScreen` for viewing and uploading study materials.
- **Acceptance:**
  - Uploading or re-sharing a study material normalizes line endings for byte-deterministic `gemini-4-argon` prefix caching and updates existing `(user_id, lower(subject_tag), lower(title))` rows in place.
  - `fetch_study_material_prefix` prioritizes exact tag matches over shorter substrings and never treats `%`/`_` in `subject_tag` as SQL wildcards.
  - Sharing text to the Android app opens `StudyMaterialsScreen` pre-populated with the shared subject/title/text and saves it via `/api/v1/study-materials`.

### P-04 — "Today" task screen in the app · done
- **Depends on:** A-05
- **Scope:**
  - Owner-authenticated `GET /api/v1/tasks/today` endpoint (`backend/app/api/tasks.py`) returning the user's configured `timezone`, `current_resistance_level`, and active 36-hour tasks with local ISO times (`scheduled_at_local_iso`, `deadline_local_iso`), `escalation_level`, `snooze_count`, full `excuse_history`, `fallback_action`, and `homework_ready` (0 prompt token cost).
  - Android `TodayTasksScreen` + DTOs (`TodayTasksResponse`, `TodayTaskItem`, `TaskExcuseEntry`) + `BackendOrchestratorRestClient.fetchTodayTasks()` wired into `MainActivity` and `SetupScreen` (`Задачи на сегодня`).
- **Acceptance:**
  - `GET /api/v1/tasks/today` selects only explicit UI fields (never `SELECT *` into a prompt) and formats timestamps in the user's local timezone.
  - Android `TodayTasksScreen` renders active tasks, Russian category/status/escalation badges, fallback action, and full snooze/excuse history.

### P-05 — Review homework drafts on the phone · done
- **Depends on:** B-14, A-05
- **Scope:**
  - Owner-authenticated `POST /api/v1/tasks/{task_id}/artifact/review` (`backend/app/api/artifacts.py`, `MemoryRepository.review_homework_artifact`) that verifies a `ready` homework draft, transitions the task to `completed`, and appends a `homework_reviewed` entry to `episodic_logs` (idempotent on repeat calls).
  - Android `BackendOrchestratorRestClient.fetchHomeworkArtifact(taskId)` (`GET /api/v1/tasks/{task_id}/artifact`) and `markHomeworkReviewed(taskId)` (`POST /api/v1/tasks/{task_id}/artifact/review`), plus draft viewer and review actions (`Открыть черновик`, `Отметить проверенным`, `Закрыть черновик`) inside `TodayTasksScreen` and `MainActivity`.
- **Acceptance:**
  - Ready homework drafts can be opened and read directly on the phone inside `TodayTasksScreen`.
  - Marking a draft reviewed transitions the task to `completed`, logs `homework_reviewed`, and removes it from the active Today list while preserving the stored artifact file.

### P-06 — Backend deployment target (public HTTPS/WSS) · done
- **Depends on:** B-15
- **Decision & Scope (owner, 2026-11-07):**
  - Target **Google Cloud Free Tier (`e2-micro` VM in `us-west1` / `us-central1` / `us-east1` with 30 GB Standard Persistent Disk)** running 24/7 via Docker Compose (`ADR-045`).
  - Added `docker-compose.prod.yml` (internal-only `db` and `api` with `e2-micro` memory bounds and PostgreSQL 16 tuning, plus `caddy:2-alpine` terminating ports 80/443), `deploy/gcp/Caddyfile` (automatic Let's Encrypt/ZeroSSL HTTPS & unbuffered WSS `/ws/v1/live-voice` over free `<IP>.sslip.io`, DuckDNS, or custom domains), and `deploy/gcp/bootstrap-e2-micro.sh` (idempotent 2 GiB `/swapfile`, Docker installation, and external IP `.sslip.io` detection).
- **Acceptance:**
  - `docker compose -f docker-compose.prod.yml config` and `caddy validate` pass with zero warnings; `db` and `api` do not bind public host ports.
  - `backend/tests/test_deployment_config.py` verifies compose memory/port invariants, Caddy TLS/WebSocket proxy config, and LF-normalized bootstrap script.

### P-07 — Remote client & server diagnostics telemetry · done
- **Depends on:** B-12, P-06
- **Scope:**
  - Bounded in-memory ring buffer (`DiagnosticsStore` in `backend/app/services/diagnostics.py`, max 200 entries) with automatic bearer/API-key redaction, capturing backend errors/warnings (including `live.py` WebSocket failure causes) and Android client telemetry.
  - Owner-authenticated `POST /api/v1/diagnostics/client-events` (`backend/app/api/diagnostics.py`) and internal-authenticated `GET /internal/diagnostics/recent` (`backend/app/api/internal.py`) returning `server_logs`, `client_events`, and `recent_episodic_logs` (0 LLM token cost).
  - Android `ClientDiagnosticsReporter` + `ClientDiagnosticEventPayload` automatically reporting Live connection/tool errors (`ProactivePowerButtonSession`, `FullScreenLockActivity`), REST failures (`BackendOrchestratorRestClient`), and uncaught crashes (`installCrashHandler`).
- **Acceptance:**
  - Client diagnostic events and server logs redact secrets and are retrievable via `GET /internal/diagnostics/recent` with `INTERNAL_API_TOKEN`.
  - Android `ClientDiagnosticsReporter` skips loopback test hosts (`127.0.0.1`, `localhost`, `10.0.2.2`) during automated tests and reports real cloud errors asynchronously on a daemon thread.

### P-08 — Low-latency Live VAD, transcript accumulation, and guaranteed timer/alarm arming on `create_task` · done
- **Depends on:** B-10, A-09, P-07
- **Scope:**
  - Configure `thinking_config=types.ThinkingConfig(include_thoughts=False)` and `realtime_input_config` (`AutomaticActivityDetection` with `START_SENSITIVITY_HIGH`, `END_SENSITIVITY_HIGH`, `prefix_padding_ms=80`, `silence_duration_ms=400`) in `backend/app/api/live.py`, and filter `part.thought` parts from assistant transcripts.
  - Enrich `create_task` in `backend/app/services/tools.py` to accept 1–240 minute timers, advance `scheduled_at_iso` to `now + duration_min` when a countdown timer is created with `scheduled_at <= now + 60s`, and return `title`, `scheduled_at`, `duration_min`, `escalation_level`, and `timer_seconds`.
  - Parse `create_task` on Android (`LiveToolAction.TaskCreated`, `LiveToolHandler`) to arm `EscalationAlarmScheduler` (`AlarmManager.setAlarmClock`) and start the native Android Clock timer (`AlarmClock.ACTION_SET_TIMER` with `EXTRA_SKIP_UI = true` and `com.android.alarm.permission.SET_ALARM`).
  - Accumulate streaming transcript fragments per turn in `LiveConversation.kt`, add `finishUserTurn()` (`audio_stream_end`) + `"Сказал — ответить сейчас"` button in `PowerButtonVoiceOverlaySheet`, and raise `ManagedLiveAudio`/`GeminiLiveAudioClient` channel capacities to 512.
- **Acceptance:**
  - `create_task` for timers and tasks immediately arms the local Android reminder and native Clock timer without requiring a second LLM tool round.
  - Live voice VAD silence window is 400ms, internal thought parts are suppressed, and Android accumulates streaming user/assistant transcript chunks cleanly.

---

## Phase 6 — real assistant beta readiness

Audit evidence and limits: [2026-11-10 readiness review](audits/2026-11-10-beta-readiness.md).
The owner's observed failures concern speech recognition/response time, end-of-speech detection, an uncreated
timer, ordinary Flash questions such as tomorrow's weather, and missing text/screenshot input. Closed earlier
implementation tickets do not establish acceptance of these complete user flows.

### P-09 — Verifiable deployed release · done
The configured cloud returns healthy DB status but its OpenAPI lacks both P-07 diagnostic routes; the internal
diagnostics GET returns 404. Current source registers them. Exact cloud SHA/SDK and installed phone APK revision
are unknown; API version 2026.11.1 is reused across commits.
- **2026-11-10 implementation progress:** Added an image-baked full revision, authenticated
  `/api/v1/system/status`, build/SDK fields in internal diagnostics, APK HEAD/dirty/build-type
  identification, manual in-app server inspection, and APK identity in telemetry (ADR-048).
  Release procedure: `deploy/gcp/RELEASE.md`. The existing VM now serves image revision
  `875c95a361ffe72c370da300b3e9439a25609c8c` with SDK 2.34.0. External HTTPS health/status/diagnostics
  checks pass, including 401 without credentials. Explicit Live `setup_complete` passed inside the
  deployed container. API source/image backups and the original artifact volume were preserved.
  A clean APK of the same revision was installed with `adb install -r` after matching certificate
  SHA-256 fingerprints; the owner's phone runs Android 16 / API 36, not the API 37 emulator baseline.
  Physical interaction acceptance remains pending; no device data was reset.
- [x] Expose safe app/server build identifiers and verify the configured endpoint serves the intended release
- [x] Confirm protected diagnostics and SDK version on the real deployment; never expose credentials
- [x] Check a real installed phone against that server, including provider readiness and a complete command
- **Physical result (2026-11-10):** Matching app/server identities observed in the phone UI. Owner
  reports voice responses work and a five-minute timer was created. Initial French recognition belongs
  to P-11; false cancellation success and the Clock chooser are recorded in P-15/P-16, not accepted
  as working cancellation or beta readiness.

### P-10a — Typed timer contract and transport implementation · done
- **Depends on:** P-09
- **Dependency clarification (2026-11-10):** P-10 retains physical-phone acceptance. Its implementation
  is tracked separately so P-17 can implement the expiry UI before the combined phone test; P-16/P-17
  depend on the implemented contracts rather than a phone gate that itself needs those screens.
- [x] Add explicit timer intent/seconds, timezone normalization, persistent timer identity and matching validation
- [x] Produce one server-authoritative alarm directive for REST/AppFunctions/Live on create_task itself
- [x] Preserve typed timer metadata on Android, keep device receipts truthful, and avoid external Clock launches for new timers
- [x] Cover seconds/minutes/renamed timers, validation/timezones, persistence and replay behavior with automated tests
- [x] Pass backend lint/full PostgreSQL tests, Android build/JVM checks and a real SDK schema/routing probe
- Phone ringing/cancellation/expiry acceptance remains in P-10/P-16/P-17; do not deploy this implementation alone.
- **Evidence (2026-11-10):** Ruff/full backend suite: 455 passed with real PostgreSQL; strengthened
  timer/idempotent-migration tests also pass separately. Android assembleDebug, assembleDebugAndroidTest,
  lintDebug and all 92 JVM tests pass. All eight selected API 37 AppFunctions/device-receipt tests pass,
  including actual system execution of start_timer and injected Clock failure/no Clock dependency.
  Real Live routing validated 30/180/30 seconds without executing functions. Actual Interactions
  input: 2569 without tools, 4617 with/repeated; cached=0. No cloud rollout, phone update or real ringing.

### P-10 — Typed timers and truthful receipts · todo
- **Depends on:** P-10a, P-17
**Initial audit below; implementation is now P-10a done. Remaining physical gates are the unchecked criteria.**
The tool schema still requires >=5 minute durations, dispatch bypasses this for 1-4, timers depend on title
keywords and have no seconds argument. Naive timer timestamps fail. REST create_task does not itself produce
alarm_directive; the native Clock launch swallows errors while the UI claims Clock+alarm success.
- A real synthetic Live request on 2026-11-10 also refused an ordinary five-minute timer as outside
  task reminders and made no tool call; one successful owner request does not establish reliable routing.
- [x] Define explicit timer intent/seconds and timezone handling with matching model schemas and dispatch validation
- [x] Make required alarm effects consistent for REST/AppFunctions/Live without relying on a second model call
- [x] Report DB/reminder/native Clock outcomes separately; no success claim for a failed/unconfirmed device action
- [ ] Verify 30-second, 3-minute and renamed timers, unavailable Clock handling, retries and actual ringing on a phone

### P-11 — Real voice responsiveness · doing
**Initial findings below predate P-22/P-23/P-24. Use latest evidence/checkpoint for current capture/playback.**
A 400ms VAD setting is not an end-to-end measurement. finishUserTurn leaves PCM capture running; channel sizes
were increased to 512 without time-based playback limits or latency evidence. App-server CONNECTED precedes
provider setup readiness. Current error telemetry cannot identify the owner's recognition/end-of-speech delay.
- [x] Implementation: versioned provider-ready acknowledgement gates transmission; readiness timeout and late-frame fencing. Initial capture-after-ready policy is superseded by P-22's early local capture.
- [x] Implementation: manual EOS fences PCM and pauses native recording; explicit resume restores capture without reconnecting
- [x] Implementation: bound outgoing socket backlog and incoming PCM; native playback's initial 4s cap is superseded by P-23's generation-ahead budget/stall watchdog. Interruption discards queued old epochs.
- [x] Implementation: numeric monotonic diagnostics distinguish receipt/write/playback-head progress; offline per-release p50/p95 report preserves missing samples
- [x] Automated: 111 JVM tests, 23 selected API 37 tests (including native silence playback and manual button states); APK builds/lint and 493 PostgreSQL tests pass
- [ ] Measure provider readiness, speech end, model response, tool result and audible playback on the physical phone
- [ ] Implement coherent automatic/manual turn boundaries and visible listening/thinking/speaking/error states
- [ ] Bound queued audio by age/duration and verify interruption, quiet/noisy speech and repeated conversations
- [ ] Record measured p50/p95 and an owner-accepted responsiveness budget; settings-only tests cannot close this ticket

Phone acceptance is still required; do not infer acoustic EOS, Russian recognition quality or heard sound from
provider VAD settings, transcription receipt, AudioTrack writes or emulator silence. ADR-054 and
`docs/audits/P-11-voice-measurement.md` define the remaining measurement and compatible rollout.
- **Next acceptance (2026-11-13):** P-22/P-23/P-24 fixes are installed and physically confirmed. Follow
  the owner's short phone-run repeated-turn/interruption scenario and inspect numeric logs; no emulator
  rerun is needed for this acceptance-only step. Keep quiet/noisy and acoustic timing gates explicitly open
  until measured; do not substitute two successful responses for a p95 or an agreed responsiveness budget.
- **Owner batch result (2026-11-13):** Repeated questions and interruption seem normal; perceived interruption
  delay is about 0.5–1s and currently acceptable. Saved numeric trace has 38 events/four turn groups,
  one interruption and no capture/playback error; incomplete best-effort telemetry is not a count of all
  utterances. Quiet/noisy acoustic distributions remain unmeasured; no emulator rerun or provider probe.

### P-22 — Preserve speech spoken during assistant connection · done
- **Depends on:** P-09
- **Owner report (2026-11-12):** Manual finish/resume seems normal, but speaking immediately after invocation
  loses the beginning and may leave only the last fragment. P-11's microphone-after-provider-ready policy is
  a confirmed capture gap: initial phone microphone starts were 1311–2822ms after client startup.
- [x] Start visible, permission-gated local capture independently of socket/provider setup
- [x] Preserve the complete initial PCM prefix in a bounded RAM-only queue; transmit only after provider readiness
- [x] Preserve PCM/EOS order, manual pause/resume and steady-state backlog limits; fail visibly on startup overflow/expiry
- [x] Discard buffered audio on close/auth failure/retry, with no cross-attempt replay or transcript logging
- [x] Cover delayed setup, immediate speech, EOS, overflow, closure/acquisition races and native/UI behavior
- [x] Run required checks and verify immediate speech on the owner's phone; P-11's broader latency gates remain separate
- **Implementation evidence (2026-11-12):** Ruff/493 PostgreSQL-backed tests, 124 JVM tests, APK/test APK
  builds and lint pass. Twenty-three selected API 37 tests pass, including real native capture/playback and
  manual finish during connection. New fake-clock/race tests cover exact initial bytes/EOS, native acquisition
  while socket setup is blocked, expiry/overflow, stale attempts, jitter and paced EOS after an empty queue.
  Real paced synthetic create/cancel preserves both full Russian phrases without real effects. ADR-055 records
  failed fast-burst probes and why original PCM timing is retained. Phone update/acceptance is pending.
- **Phone result (2026-11-12):** Installed clean matching 1baaaf2 API/APK with the same certificate and retained
  first-install timestamp/data. Owner spoke immediately after invocation; screenshot shows the complete
  «Распознано: Сколько будет 42 + 17?» and the correct 59 reply. Capture started at 324ms, before app socket
  open=1301ms/provider-ready=1747ms. Prefix preservation passes. Speech then aborted with a playback error;
  that separately discovered defect is P-23 and prevents complete assistant/P-11 acceptance.

### P-23 — Diagnose and prevent ordinary Live playback aborts · done
- **Depends on:** P-09
- **Owner report (2026-11-12):** On the P-22 phone build, the immediate 42+17 question received a reply,
  then speech stopped with «Не удалось воспроизвести голос». Initial capture now starts at 324ms,
  before socket open (1301ms) and provider ready (1747ms), but physical acceptance cannot pass with this abort.
- [x] Reproduce and identify the precise playback failure rather than guessing from a generic error
- [x] Keep bounded, interruptible audio while accepting normal provider generation ahead of playback
- [x] Add regression coverage and numeric failure diagnostics without recording speech content
- [x] Pass required checks and verify complete audible playback on the owner's phone
- **Reproduction:** A side-effect-free real Live text probe produced a 6.51s ordinary spoken phrase, with
  5.728s generated ahead of realtime playback (312480 PCM bytes, 16 even-sized chunks). This exceeds the
  four-second native queue even after the small hardware buffer; the generic playback catch hides its cause.
- **Implementation:** Replay of that burst explicitly reproduces playback_duration_limit with the old 4s
  setting and completes with the new bounded 30s/32s packet-age policy (1.44MB PCM, 1600 queued packets).
  A separate 2.5s playback-head/write-progress stall watchdog catches stuck output rather than treating
  normally queued future speech as stale. Typed fixed-code diagnostics distinguish admission/age/alignment,
  native write/progress and stall failures; playback errors are excluded from latency success samples.
  The old phone build recorded only a generic error, so its historical exact exception cannot be proven.
  Physical complete-playback acceptance remains required, independently of the reproduced defect.
- **Verification (2026-11-12):** Ruff/494 PostgreSQL-backed tests, 131 JVM tests, APK/test APK builds and
  lint pass. Twenty-four selected API 37 tests pass, including complete native 6.51s silent playback and
  discarding a second long reply for a 1s replacement. Old-budget rejection, new-budget completion,
  zero-progress stalls, fault classification, UI-independent first playback and latency exclusions are covered.
- **Phone acceptance (2026-11-13):** On matching clean 2c6b004 API/APK after P-24's foreground correction,
  the owner confirms recognition and the complete audible 42+17 answer without cutoff/warning. Numeric
  diagnostics show recognition, native first render, provider completion and drained audio for two turns;
  no capture/playback error is recorded. This closes the reported abort, not P-11's broader latency/noise gate.

### P-24 — Foreground microphone ownership and silencing feedback · done
- **Depends on:** P-09
- **Phone evidence (2026-11-12):** On d9c27d4 three connections reached provider readiness but no speech events.
  AudioService marks all three app recordings silenced; RECORD_AUDIO remains granted, global mute=false and
  AppOps foreground-only UID mode records a rejection. The selected assistant/voice service still belongs
  to this app. A visible custom session lifecycle alone does not establish usable microphone capability.
- [x] Own microphone foreground capability for the lifetime of the user-invoked system-bound voice session
- [x] Release ownership on hide/destroy, handle duplicate/overlapping sessions and promotion failures
- [x] Detect AudioRecord client silencing instead of feeding silence indefinitely or claiming usable capture
- [x] Preserve early PCM buffering and normal runtime permission/privacy controls; no AppOps permission workaround
- [x] Verify lifecycle/policy tests, required checks and physical capture/full heard response
- **Implementation/checks (2026-11-12):** The existing system-bound VoiceInteractionSessionService owns a
  microphone-type foreground notification before capture; ownership is released on hide/destroy/terminal
  connection states. AudioRecord recording callbacks detect OS client silencing; a 500ms transition grace
  precedes a fixed capture_error/input_silenced failure, with no muted PCM forwarded. Ruff/495 PostgreSQL
  tests, 138 JVM tests, APK/test APK builds and lint pass. All 27 selected API 37 tests pass. A real system
  ASSIST-key window without an Activity host verifies foreground promotion, non-silenced native capture,
  AudioTrack rendering and demotion/release on close, without provider calls. Physical verification remains
  pending; ADB currently sees only the emulator. ADR-057 records foreground/notification/privacy policy.
- **Release (2026-11-13):** Clean 2c6b004ffd938082799785f31452bb327865a78b API deployed with private
  source/image/database rollback retained. Public health/auth/status and real WSS provider readiness pass,
  SDK 2.34.0. Matching clean APK is built and its existing signing certificate verified. No physical device
  is currently listed by ADB; APK installation and physical capture/heard-response checks remain pending.
- **Phone acceptance (2026-11-13):** Installed the prepared APK with matching old/new certificate and exact
  installed-file SHA-256; firstInstallTime remains 2026-11-08 01:29:39 and RECORD_AUDIO is retained. In the
  user-invoked voice window the actual service isForeground=true, microphone type=0x80, notification=7003;
  AudioService reports not silenced and AppOps capture is running without a new rejection. Capture starts
  at 140ms, socket=2071ms, provider-ready=2599ms. Owner confirms recognized 42+17 and complete heard answer
  without interruption/warning. Two turns have recognition/render/model-complete/audio-drained milestones,
  no capture/playback error. After owner closes the overlay, AudioService records stop, AppOps is no longer
  running and the session service is no longer foreground. No role/AppOps workaround or data reset used.
  Two diagnostic EOS-notice-to-render values are 568/1090ms; these are not acoustic EOS or P-11 acceptance.

### P-12 — Ordinary assistant questions through Flash · done
**Initial audit below predates the implemented P-12a/P-12 route. Now verified on GCP + phone (`d88a56d`).**
- **Implementation split (2026-11-13):** P-12a delivers the separate backend question/weather route;
  this parent remained open for Live/AppFunctions/UI wiring and physical ordinary-question acceptance.
The voice overlay only opens the Live task dispatcher. There is no separate ordinary-question Flash UI route,
and the tool set has no current-weather/web data. The task disciplinarian prompt is also used for general voice.
- **Phone evidence (2026-11-12):** The correct 42+17 answer included an unsolicited reprimand about needing AI.
  Ordinary-question responses must be neutral/helpful; keep study-discipline behavior scoped to study flows.
- [x] Route ordinary questions to a supported Flash interaction flow while preserving isolated study/homework rules
- [x] Provide current weather with an explicit city/location policy, user-local date, source and retrieval time
- [x] Test ordinary factual questions, tomorrow's weather, missing location/data and tool-versus-answer routing with fakes
- [x] Deploy compatible API/APK and verify ordinary voice, explicit-city weather and missing-location clarification on the phone
- **Integration implementation (2026-11-13):** New shared answer_question dispatch is available in REST/Live,
  uses the P-12a Flash flow and is exposed as an Android AppFunction with a direct question HTTP path.
  Action/study requests from that AppFunction fall back to the existing confirmed-effects/task flow.
  Default router tone is neutral, ordinary voice questions must use Flash and read its answer. Nested Flash
  usage is included in outer REST turn accounting. No emulator run. Deployment/phone acceptance pending.
  Character-only guards become 1850/3900 (actual char/4=1824/3879); these are not a new measured token baseline.
- **Phone verification (`d88a56d`, 2026-11-13):** Deployed API and matching debug APK (`device-serial`) verified live:
  ordinary voice queries (`Сколько будет 22 * 145?`, `Каков первый закон термодинамики?`, `Сколько будет 10 x 25.000?`)
  completed cleanly via `answer_question` (`is_error=False`); explicit-city weather (`Какая сегодня погода в Кофу?`)
  and missing-city clarification (`Какая сегодня погода?` -> `для Кофу`) both resolved via MET Norway fallback
  with `weather_statuses=["ok"]` and no timezone-to-Tokyo guessing.

### P-25 — Cancel stale read-only work after Live interruption · done
- **Depends on:** P-12a
- Existing Live cancellation suppresses stale results but deliberately does not abort dispatch because task
  mutations may have committed. The new read-only question branch can safely support earlier cancellation;
  today it may keep working until completion/deadline and delay the next queued request.
- [x] Cancel only read-only question execution; preserve committed mutation/receipt/background-job fences
- [x] Count already-issued/unknown provider usage honestly; do not infer refunds from cancellation
- [x] Verify interrupt-then-question without stale speech, duplicate work or lost task effects

### P-26 — Cold API deployment readiness · todo
- **Depends on:** P-06
- **Observed 2026-11-13:** P-12 docker compose up --wait returned unhealthy during cold replacement. A later
  read-only inspection found the same container healthy, restart count=0 and successful application startup.
  Public health/auth/version checks passed; no rollback/restart or phone update happened before readiness.
  Exact cold-start resource/health-window cause is not established.
- [ ] Measure cold startup and inspect health timing without repeating model inference
- [ ] Allow a bounded legitimate startup window while preserving a real failure deadline and safe rollback
- [ ] Distinguish temporary readiness from failed startup in the release workflow/log

### P-27 — Russian city aliases in weather lookup · done
- **Depends on:** P-12a
- **Owner report 2026-11-13:** Speech recognized Кофу but weather lookup reported no city. Direct source
  reproduction: Кофу/JP returns no result, Kofu/JP returns the actual Yamanashi city plus administrative
  duplicates and fuzzy alternatives. Russian source localization even names one Кофе. This is geocoding,
  not evidence of an ASR regression; P-12 weather phone acceptance has not passed.
- [x] Add bounded spelling fallback for explicit Russian city names; never infer a different city from timezone
- [x] Use canonical source names and distinguish close administrative duplicates from genuinely ambiguous cities
- [x] Cover Kofu aliases, countries/regions, no-match and HTTP limits with fake source tests
- [x] Deploy and verify the owner's Kofu request on the phone
- **Checks:** Ruff and all 532 PostgreSQL-backed backend tests pass. A real free weather-only lookup of
  Кофу/JP resolves Kofu, Yamanashi, Japan and returns the requested forecast day/source. No Gemini generation,
  ASR change or emulator run; existing 24 P-12 Android HTTP tests cover the unchanged client contract.
- **Rollout:** Clean 22b4c58e55670d0e725523c31b018bf43aa48cb4 API/APK are deployed/installed. Public
  health/auth/version and exact installed-file hash/certificate pass, data/mic permission retained.
  A weather-only lookup inside the actual GCP container also returns Kofu/Yamanashi and the expected day.
  Runtime question model is gemini-3.8-flash. Owner's two-question voice recheck is pending; do not mark
  P-27/P-12 done from the source-only smoke test. No emulator or extra model-generation probe.
- **Owner follow-up:** Ordinary sky explanation is neutral/helpful. Weather recognition produced Офу,
  Тофу, then Гофу twice, even with spelling. This is a separate ASR defect (P-29); no fuzzy replacement
  of those words with Кофу is authorized. Existing numeric logs cannot reconstruct past recognition text.
- **Phone result after P-29 hints:** Owner confirms the Kofu-weather/tofu-food scenario is normal. The
  authorized ASR journal now records the full Russian Kofu/Japan weather question and a separate Кофу
  clarification correctly; the source-side lookup is already verified on GCP. Geocoding acceptance passes.
  Spelled correction and broader recognition quality remain separate P-29/P-11 gates.

### P-28 — Recognized speech diagnostics · done
- **Depends on:** P-09
- Owner explicitly requests recognized text in logs (2026-11-13) after Офу/Тофу/Гофу recognition failures.
- [x] Capture exact user-ASR fragments and bounded current text, connection/turn/sequence, completion flag and model/build
- [x] Keep text out of prompts/SQL/audio files/stdout; use a separate bounded memory ring with expiry and secret redaction
- [x] Default off; allowlist authorized users, with access through existing internal authentication
- [x] Cover fragmentation, limits, expiry, access control and default-off behavior without Gemini/emulator
- [x] Deploy and verify enabled configuration and diagnostics endpoint; exact rare-name ASR remains P-29
- Ruff and all 536 PostgreSQL-backed tests pass. No emulator, Android source edit or real Gemini generation.
  ADR-059 records explicit owner consent, retention/access rules and compatibility with APK 22b4c58.
- **Deployment:** API 04647986c29176004bac5b3ca08df686fba5f88e is healthy; verified installed APK
  22b4c58 is retained with unchanged Android source/protocol. Existing production environment bytes and
  permissions were preserved while appending only the consent allowlist; private original-env/image/source/DB
  rollback retained. Runtime confirms exactly the authenticated owner's UUID is enabled. Journal exists,
  internal auth succeeds, unauthenticated/device-token access returns 401. Zero real entries at deployment
  is expected; old recognition cannot be recovered and no fake speech event was inserted. Future real
  invocations will populate it without extra SDK calls. No emulator or APK reinstall.

### P-29 — Rare city names in voice input · doing
- **Depends on:** P-28
- Owner reports Кофу becomes Офу/Тофу/Гофу even after spelling; ordinary neutral answer works.
- **ASR evidence before the hint fix:** Enabled journal captured «Jaka jest jutro pogoda w Kofu?» and
  «Какая завтра погода в Коofu?» from separate connections. The then-empty transcription config enabled
  automatic language detection. SDK 2.34.0 exposes language_codes and custom_vocabulary; official Live
  documentation explicitly lists speech biasing on the configured native voice model. Prefer supported
  input-ASR hints, with provider setup verification, over post-hoc city substitution.
- [x] Use actual ASR evidence to identify language/script confusion rather than guessing from the final reply
- [x] Implement supported input-language and owner vocabulary hints without automatic city substitution
- [x] Verify the owner's normal city request and distinct tofu-food negative control on the phone
- [ ] Verify spelled correction and broader recognition repeatability; preserve ordinary answers and timer effects
- **Implementation/checks:** Configurable Russian input hint plus user-scoped, bounded proper-name vocabulary;
  [] restores automatic language detection. Owner terms belong in setup, not system_instruction or a default
  weather location. Ruff/544 PostgreSQL-backed tests pass. One minimal real native setup accepts both fields,
  without audio/generation input. No emulator, synthetic speech matrix or Android source change. Deploy and
  verify Kofu plus a tofu-food negative control before claiming success. ADR-060 and SDK reference updated.
- **Deployed/observed:** API 8a8177d2d66766a199da3d29c810dbfdc9a668e5 is healthy, with existing APK 22b4c58
  unchanged. Runtime verifies ru-RU, exactly the owner's Кофу/Kofu terms and continued consent-gated logging.
  Owner reports the two requested replies normal. Three exact journal records are «Какая завтра погода в Кофу,
  Япония?», «Кофу», «Что такое тофу?»: Russian text, correct city, no food-to-city substitution. Numeric trace
  has no recorded client error and one interruption; two non-interrupted EOS-notice-to-render proxies are
  743/6286ms (small sample, not acoustic p95). Do not claim spelled correction/noisy stability tested.

### P-12a — Read-only Flash question API and weather source · done
- **Depends on:** B-04, P-09
- [x] Add an authenticated, bounded single-question Flash Interactions route with neutral Russian answers
- [x] Allow only read-only weather lookup; no task mutation, study tutoring or homework execution in this flow
- [x] Resolve explicit city/ambiguity and user-local today/tomorrow; return source/retrieval time and visible missing-data errors
- [x] Record actual optional input/cached/output counters; cover SDK contracts, weather failures and auth with fakes
- [x] Run required backend checks once, document limits and commit; no emulator or phone rebuild for backend-only work
- This is backend delivery, not proof that ordinary voice already routes through Flash. P-12 retains that gate.
- **Verification (2026-11-13):** 29 new tests include SDK-backed fake answers/weather results, auth and bounds,
  model/config identity, missing counters, finite source data, ambiguity/errors, user-local midnight and real
  PostgreSQL owner timezone isolation. Ruff passes. One full run: 523 passed and the additive OpenAPI baseline
  check failed as expected for the new route; after explicitly documenting its auth/schema, all 36 affected
  question/structure/usage tests pass. No broad rerun, emulator or real Gemini generation. A direct free HTTP
  smoke check succeeds for Tokyo/JP and identified/fixed non-city geocoding prefixes. ADR-058 records limits.
  At the original P-12a checkpoint this was not deployed/wired yet. P-12/P-27/P-29 subsequently shipped it;
  current API/APK identities are in CHECKPOINT.md, not this historical implementation paragraph.

### P-13 — Text and screenshot input · doing
The assistant overlay contains no editable question field, image attachment UI or screenshot/assist callbacks.
The existing text material share target is a separate feature.
- [x] Add editable text submission and an explicit screenshot attachment/preview action
- [x] Support permitted assist screenshots and handle unavailable/protected screen content visibly
- [x] Send one current multimodal input through the verified SDK and server-owned session IDs, without messages history
- [ ] Test text-only, screenshot question, cancellation, image limits and denied/unavailable capture on a phone
  (2026-11-22: text+screenshot submit passed on `d08a130` -> `assistant_question_completed`, `has_image=true`; awaiting confirmation of `P-44` Markdown rendering & Live Voice screenshot flow)

### P-14 — Usable invocation and home screen · done
QuickAssistOverlayActivity handles ACTION_ASSIST/VOICE_COMMAND but only opens setup. MainActivity also defaults
to the setup checklist. The supported invocation path must lead to an actual assistant once setup is complete.
- [x] Make both session and fallback entry routes usable, preserving permission/lifecycle/audio ownership checks
- [x] Provide a normal assistant home after setup, with access to text, voice, tasks and screen questions
- [x] Test the owner's actual invocation gesture/device, cancellation and reopen; avoid permanent setup loops
  (2026-11-22: owner confirmed on `d08a130` / `device-serial`; telemetry logs 3 `main_opened` launches straight to `assistant_home` with `core_setup_complete=true`, `entered_home_before=true`, `granted_count=7/7`)

### P-15a — Device-feedback implementation checkpoint · done
- **Depends on:** P-09, A-09, B-18
- **Acceptance evidence:** Implementation commits 20db7fd/8b423c3, 435 passing backend tests with
  PostgreSQL, 89 passing JVM tests, build/lint, one isolated real-scheduler instrumentation test on API 37,
  and a real BLOCKING Live synthetic tool/failure-response probe. Cloud 8b423c3 is verified healthy.
  This checkpoint covers implementation only; physical acceptance remains open in P-15.

### P-15 — Device feedback before spoken tool confirmation · todo
- **Depends on:** P-15a
- **Owner priority (2026-11-10):** Receive device feedback and base the spoken result on it. A claimed
  timer/alarm cancellation did not happen; a chooser appeared, and selecting Clock did not stop it.
- [x] Return typed device receipts to the Live server before the model receives its function result
- [x] Separate committed database state, confirmed local reminder state, and an unconfirmed external Clock request
- [x] Bound receipt waits; handle failures, no handler, late/duplicate receipts, cancellation and disconnect without replay
- [x] Remove unsupported success claims from UI/prompts; preserve escalation lock exit rules
- [ ] Verify failed effects and successful reminder receipts in automated tests and on the owner's phone
- **Implementation progress (2026-11-10):** 435 backend tests and 89 JVM tests pass; assembleDebug,
  assembleDebugAndroidTest and lintDebug pass. An isolated API 37 device test confirms a real persisted
  reminder, failed external Clock launch, identical replay receipt without a repeated lock action,
  shutdown fencing and cleanup of only the test's own alarm. Physical update/check is pending after
  the owner disconnected the phone. Current measured ten-task baseline: 4581 input, 0 cached on repeat.
  Cloud revision 20db7fd is healthy and exposes the expected authenticated status/diagnostics.
  A follow-up explicitly selects Live `BLOCKING` tool behavior (ADR-049); real SDK probe with all
  six blocking declarations returned audio and a Russian acknowledgement of the injected device
  failure after one synthetic create_task call. No real task, timer or audio playback was produced.
  Final cloud revision `8b423c34fdec22846d0012445790ea3b512704f5` is healthy; external HTTPS status,
  diagnostics and unauthenticated rejection pass. Runtime inspection confirms all six declarations
  are BLOCKING. A clean, same-certificate APK of that revision is built but has not been installed
  on the disconnected phone. The current phone APK is still the earlier P-09 revision 875c95a.

### P-16 — Cancel the correct running timer · todo
- **Depends on:** P-10a, P-15a
- [x] Persist a stable timer identity and expose a shared, owner-scoped cancellation tool and Android AppFunction
- [x] Cancel the exact timer and its local reminder; reconcile server/device state and report partial failures
- [x] Reconcile P-17's local expiry-stop action to the server with retry/offline handling, so a stopped signal does not leave a pending timer in active state
- [x] Replace P-15's temporary unsupported-cancellation instruction only after the tool and receipts actually work
- [x] Do not treat opening Clock, choosing an app, dismissing expired timers or a model sentence as cancellation
- [ ] Test immediate cancellation, multiple timers, retries, unknown/already-finished timers and actual silence on the phone
- **Implementation (2026-11-11):** Added cancel_timer to the shared REST/Live dispatcher and generated Android inventory,
  an authenticated idempotent timer-stop endpoint, typed cancellation effects and explicit cancelled device receipts.
  Multiple unnamed timers require clarification; unrelated owners/study tasks are not cancellable through this route.
  Durable local stop records retain cleanup/server retries and fence delayed create responses. Native JobScheduler
  reconciles expiry stops without model calls, with persisted network-constrained retries and periodic recovery.
  Automated PostgreSQL/JVM/API 37 coverage passes; actual phone silence/background acceptance and rollout remain pending.
  Measured synthetic ten-task input: 2584 without tools, 4710 with seven tools/repeated, 0 cached. Character-size
  guards deliberately updated from 1700/3500 to 1720/3600 for this added capability; they are not token estimates.
- **Paired rollout / partial phone result (2026-11-11):** APK and cloud API now run clean source revision
  258dc9a8c9a57396b6c54c17609558d3ba7a1c36 with SDK 2.34.0, seven BLOCKING tools and migration 011.
  APK update retained the original install/data and matching signing certificate. Cloud source/image and a private
  database dump are retained in rollback-P16-258dc9a; database/artifact volumes were preserved. HTTPS health,
  authenticated status/diagnostics, unauthenticated 401 checks and real provider setup pass.
  Owner confirmed cancellation of an unnamed two-minute timer; server reason=cancelled before due, local alarm
  removed with cleanup/serverPending=false and green device acknowledgement visible. Named cancellation failed
  because the created label did not retain "Тест" (P-21). Do not close the complete timer gate from this partial result.
  A subsequent background 30-second countdown audibly rang on the phone. The owner confirmed that the notification's
  stop action silenced it and removed the notification; local/server state both finished as elapsed with no pending
  cleanup or synchronization. No extra screen is expected from that notification action.

### P-17 — Ordinary timers must not open a study lock · todo
- **Depends on:** P-10a, A-13
- **Owner evidence (2026-11-10):** The five-minute timer notification opened FullScreenLockActivity
  at SOFT_PUSH with Pareto/fallback study buttons, although no study task was requested.
- [x] Route timer expiry to a dedicated, dismissible timer notification/screen with its title and stop action
- [x] Preserve FullScreenLockActivity exit invariants for actual study interventions; never route ordinary timers there
- [x] Keep timer/reminder effects coherent so one countdown does not create duplicate unrelated interventions
- [ ] Test ordinary timer expiry and cancellation on the owner's Android 16 phone, including background/reopen
- **Implementation (2026-11-10):** Added a single, durable ringing stage; private timer Activity/notification/stop receiver;
  a shared native alarm-audio foreground service with generation-fenced cleanup and recovery; separate task affinity,
  ordinary Back/Close and accessible scrolling. Twelve selected API 37 checks passed, including actual exact-alarm
  delivery, UI stop, service recovery, stale stop rejection, study-reminder protection, AppFunctions/receipts and an
  explicit opt-in native Ringtone/AudioFocus start/stop check. The test emulator has no audio output, so this proves
  the Android playback path, not audible delivery on the owner's phone. Physical acceptance remains pending.
  At this checkpoint local signal stop was not server cancellation; P-16 now adds its durable reconciliation.
  No deployment or phone update.
- **Physical progress (2026-11-11):** Paired 258dc9a rollout is installed. Owner confirmed actual sound from a
  30-second timer after closing the assistant and successful notification stop (sound ended, notification gone).
  Server/local stop state is reconciled. The owner used the notification stop action, which intentionally does
  not open an Activity; tapping the notification body to reopen TimerExpiryActivity remains unverified on API 36.
  Keep this ticket open for that remaining phone path; the API 37 Activity/Back tests are not substituted for it.

### P-21 — Preserve spoken timer labels and ground named cancellation · todo
- **Depends on:** P-10a, P-15a
- **Owner evidence (2026-11-11):** The requested named 30-second timer was persisted as
  "Таймер на 30 секунд"; cancelling "Тест" produced a spoken not-found response. Creation and
  expiry-stop synchronization worked, but named cancellation did not pass physical acceptance.
- **Diagnostic limit:** Controlled real Live text inputs retained title="Тест" and selected cancel_timer for
  both sole and correctly named synthetic timers, without executing any tool. The failed phone turn's original
  recognition was not captured, so ASR loss versus audio-turn parsing remains unproven.
- [x] Preserve an explicitly requested countdown label from recognition through create_task and device effect
- [x] Ground named timer lookup in owner-scoped server state; clarify missing/duplicate labels instead of guessing
- [ ] Verify a named create/cancel sequence through the real provider and on the phone; record actual recognition
- **Implementation (2026-11-11):** REST uses its current request transcript; Live snapshots one bounded (2048-char)
  transient recognition per queued tool batch and clears it at the turn boundary. Explicit completed names or names
  delimited by the countdown duration survive a generic model title; unfinished names cannot replace complete ones
  or authorize cancelling another sole timer. cancel_timer accepts title for fresh, owner-scoped, case/whitespace-insensitive
  exact lookup. Missing/duplicate names and UUID/name conflicts make no mutation and return bounded clarification candidates.
  The Android overlay retains the last recognized phrase beside the reply, clearing it when the session closes.
  Real synthetic audio preserved "тест" and selected title-based cancellation without phone/DB effects, including the
  original bare "таймер Тест" form. SDK finished may be absent at the call; final punctuation/duration delimiters are
  checked conservatively. Actual input usage: 2617 prompt-only, 4794 full/repeat, 0 cached. Character-only guards move
  1720/3600 to 1750/3700 (actual 1740/3679). Physical named acceptance remains open; this is not proof of the original
  phone utterance's recognition or of reliable ASR in noise.
- **Cloud rollout (2026-11-11):** Final API source 0f3224de755ab30f05fa9305cdbf5eba0e248080 is healthy.
  External HTTPS status/diagnostics/auth checks pass; runtime confirms SDK 2.34.0, seven BLOCKING tools and
  the title selector. Original volumes/secrets and private DB/source/image rollback copies are retained.
  Changes are compatible with the owner's existing 258dc9a APK. A clean same-certificate 0f3224d APK with
  the visible recognition line is built; it is not installed because the phone is disconnected.
- **Phone progress (2026-11-11):** Updated the API 36 phone to the matching clean 0f3224d APK with install -r;
  signing identity and original first-install timestamp/data are retained. Owner confirmed "Поставь таймер Тест
  на две минуты" followed by "Отмени таймер Тест". Server record 9c3d2797-0044-4301-8119-b1cb7852a0b1
  has title="тест", completed/cancelled before due; the same local directive retained "Таймер завершён: тест",
  active record is absent and cleanup/server acknowledgement are complete. Named create/cancel is physically
  verified. The overlay was already closed when captured, so the actual phone recognition line was not read;
  owner reports not having time to inspect that line. Its physical visual acceptance remains unverified;
  do not invent its text from the successful command/result. Capture it in the next planned phone QA session.

### P-19 — Separate graceful-close delivery from forced-close test timing · done
- **Depends on:** A-12
- **Evidence (2026-11-10):** LiveSocketClientTest's graceful-delivery assertion failed under concurrent
  build/emulator load: its production one-second forced-close watchdog may discard queued goodbye
  frames before MockWebServer consumes them. Forced close is allowed behavior, not guaranteed delivery.
- [x] Give only the graceful-path fixture a longer explicit watchdog; preserve production's one-second bound
- [x] Retain the dedicated stalled-peer race test's short forced-close verification and rerun all JVM checks
- **Verification:** all 95 JVM tests, assembleDebug and lintDebug pass; the separate fake-socket
  stalled-peer test still uses a 30ms forced-close deadline. Backend Ruff/455 PostgreSQL tests pass.

### P-20 — Capability-send failure is a transport failure, not microphone denial · done
- **Depends on:** A-12, P-15a
- **Evidence (2026-11-10):** Immediate peer close can reject the first capability frame before
  audio allocation. A generic check exception incorrectly ends the session with a microphone error.
- [x] Use the existing bounded reconnect path without allocating microphone resources for that failed attempt
- [x] Exercise rejected control writes explicitly; make the established-session fixture wait for actual negotiation
- [x] Verify all JVM/race checks and Android build/lint; keep production retry limits unchanged
- **Verification:** all 96 JVM tests, assembleDebug, assembleDebugAndroidTest and lintDebug pass.
  Rejected capability writes exhaust the configured retry budget with zero microphone allocations.

## Phase 7 — Post-beta observability

### P-18 — Detailed token usage and USD cost history · done
- **Depends on:** B-16, P-07
- **Owner request (2026-11-10):** A future in-app spending section showing when, for what, on which
  model and how many tokens/dollars were spent, with a detailed history rather than only server logs.
  This future feature is not a prerequisite for the first usable assistant beta.
- [ ] Persist per-request usage with UTC/user-local time, purpose, configured and reported model,
  modality, request/session identifiers, outcome, and actual input/cached/output counters when supplied
- [ ] Include Orchestrator/tool rounds, Live, tutor, homework, TTS, archivist and embeddings; avoid double-counting
- [ ] Keep unknown usage/cost explicit; never equate missing counters, failed requests or character estimates with zero cost
- [ ] Calculate USD using sourced, versioned per-model/modality prices and a price snapshot for each charge;
  distinguish estimated API cost from actual billed/debited money, prepaid balance and promotional GCP credits
- [ ] Provide authenticated paginated history, date/model/purpose filters, per-call breakdown and daily/monthly totals in Russian
- [ ] Preserve privacy and token invariants: this ledger does not add conversation history or raw screenshots/audio to prompts
- [ ] Verify cached/input/output pricing, unknown prices, multi-round turns, failed calls, session accounting and totals

## Phase 7 — Personalized Profile & Secretary Planning

### P-31 — demo owner's real `UserPersonaState`, editable profile API/tool & supportive prompts · done
- **Depends on:** B-09, P-02
- **Owner goal (2026-11-13):** Replace the generic "chronic procrastinator / sarcastic" defaults with demo owner's actual lifestyle, schedule anchors, values, study-language preference, and supportive communication style before building scheduling logic and UX/UI.
- [x] Extend `UserPersonaState` backward-compatibly with compact `identity_summary`, `priority_matrix`, `daily_routine`, `energy_and_procrastination_patterns`, and `nudge_preferences` keeping deterministic `indent=None` serialization for Prefix Caching
- [x] Seed demo owner's baseline profile via idempotent SQL migration `012_owner_persona_profile.sql` (Kofu `Asia/Tokyo`, 4th-year university (EN) + Russian summaries, freelance web-dev goal, close-ones/promises priority, Mon/Wed post-16:45 + Fri gym, 00:00–08:00 sleep, durations `gym_total=75m, meal=30m, shower=10m`, friendly/supportive tone, forgetfulness-while-busy pattern, soft Nudge default vs lock only for critical promises/deadlines)
- [x] Add authenticated `GET /api/v1/persona` and `PUT /api/v1/persona` routes plus Orchestrator tool `update_persona_profile` (shared dispatcher + `BaseProactiveMcpAppFunctionService`) so the owner can view and adjust preferences conversationally or from settings
- [x] Update Orchestrator, Homework (`study_language` English drafts with Russian 2-min summary), Study Subagent, TTS kick (warm encouraging friend instead of sarcastic nagging), and Archivist prompts cleanly while preserving token/test bounds
- **Verification (2026-11-13):** `ruff check .` clean, **574 backend tests passed** (0 failed, 0 skipped, including real local PostgreSQL migrations `001`–`012`, persona API/tool/homework language tests, and updated tool/contract tests), and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` passed. Not yet deployed to GCP or installed on the phone (`d88a56d` remains live).

### P-32 — Full task lifecycle (`complete_task`, `update_task`, `cancel_task`) & actual durations · done
- **Depends on:** P-31
- [x] Add SQL migration columns for `completed_at`, `actual_duration_min`, `completion_note`, `recurrence_rule`
- [x] Add `complete_task`, `update_task`, `cancel_task` tools, shared dispatcher, AppFunctions, HTTP endpoints, and a minimal completion action in Android Today UI
- [x] Persist actual task duration and outcomes into `tasks_state_machine` + `episodic_logs` for future estimation
- **Verification (2026-11-13):** `ruff check .` clean, **581 backend tests passed** (0 failed, 0 skipped, including migration `013_task_lifecycle_and_recurrence.sql`, PostgreSQL tool dispatch + REST ownership/validation tests, and Archivist `actual_duration_min` ingestion), and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` passed (`BUILD SUCCESSFUL`). Not yet deployed to GCP/phone (`d88a56d` remains live).

### P-33 — Smart AI secretary scheduler, conflict checks & history-based duration estimates · done
- **Depends on:** P-32
- [x] Split ordinary schedule shifts from critical procrastination bargaining in `reschedule_task` (`mode`: `shift` vs `bargain`) so normal shifts do not inflate resistance or force `fullscreen_lock`
- [x] Give the Orchestrator schedule conflict detection, history/routine duration estimation, slot recommendations, sleep-window protection (`00:00–08:00`), and proactive suggestions to delegate approaching routine university deadlines
- **Verification (2026-11-13):** `ruff check .` clean, **568 backend tests passed** (0 failed, 0 skipped, real local PostgreSQL including `test_scheduler.py` unit/DB/REST tests and updated tool/OpenAPI/size-guard checks), and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` passed (`BUILD SUCCESSFUL`). Not yet deployed to GCP/phone (`d88a56d` remains live).

### P-34 — Recurring schedules, weekly anchors & proactive Nudge briefings · done
- **Depends on:** P-33
- [x] Support recurring rules (`daily`, `weekdays`, custom weekday masks) and seed university Mon–Thu + Mon/Wed/Fri gym weekly anchors
- [x] Add proactive Nudge notifications/voice briefings ("what to do right now + what comes next") with soft follow-ups for normal tasks and `fullscreen_lock` reserved for critical commitments
- **Verification (2026-11-13):** `ruff check .` clean, **572 backend tests passed** (0 failed, 0 skipped, real local PostgreSQL migrations `001`–`014`), and `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --no-daemon` passed (`BUILD SUCCESSFUL`).

### P-30 — UI/UX overhaul: clean minimal assistant home, overlay, and settings · done
- **Depends on:** P-14, P-34
- **Owner feedback (2026-11-13):** Current overlay and home layouts look cluttered and overly verbose; tackle after P-31..P-34 functionality is ready, plus fix soft reminder Back-locking / Pareto buttons on non-exam reminders and cancel local `AlarmManager` alarms on task completion/cancellation.
- [x] Redesign home screen, quick-assist/power-button overlay, settings, and personal profile/schedule view into a concise, calm hierarchy (`AssistantTheme` / `AssistantPalette`, `AppIcons`, `GeminiMotion` fleeting animations, iOS × Google Gemini dark obsidian minimalism)
- [x] Remove redundant labels, excess chrome, and multi-line debug noise from primary user flows; expose explicit Live `VoiceTurnStage` (`input_ended` -> `THINKING`, `tool_running` -> `TOOL_RUNNING`) and text-turn loading states
- [x] Preserve all required accessibility labels, safety badges, lock guards, and core test expectations while separating `soft_push` / `voice_nag` reminders + non-exam tasks from exam `fullscreen_lock` / Pomodoro sprint UI and cancelling local `AlarmManager` deadlines via `cancelForTask`
- **Verification (2026-11-13):** `ruff check .` clean, **574 backend tests passed** (0 failed, 0 skipped, real local PostgreSQL), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` passed (`BUILD SUCCESSFUL`, **153 JVM unit tests passed**, 0 failed, 0 skipped). Live GCP redeploy and physical phone (`device-serial`) APK check pending rollout.

### P-35 — Live VAD pause tolerance & split-utterance task deduplication · done
- **Depends on:** P-30
- **Owner feedback (2026-11-13):** Asking to create a reminder with a brief mid-sentence pause (e.g., `"Напомни через 10 минут пойти ... выкидывать мусор"`) created two duplicate tasks. GCP Live diagnostics (`2705435`) confirmed a 2.68s pause split one sentence across `provider_turn=1` and `provider_turn=2`, firing two `create_task` calls.
- [x] Increase `AutomaticActivityDetection` pause tolerance in `backend/app/api/live.py` (`END_SENSITIVITY_LOW`, `silence_duration_ms=950`, `prefix_padding_ms=100`, keeping `START_SENSITIVITY_HIGH`)
- [x] Add compact prompt guidance under rule 2 (`backend/app/prompts.py`) keeping `prompt_char_div_4 <= 1850`
- [x] Add serialized server-side split-fragment merging & rapid near-duplicate deduplication (`backend/app/services/task_dedupe.py`, `tools.py`, `repository.py`) returning `"status": "created"` with the existing `task_id` and updated `AndroidAlarmDirective` for zero-rebuild APK `f41c3d1` compatibility
- **Verification (2026-11-13):** `ruff check .` clean (`All checks passed!`), **582 backend tests passed** (0 failed, 0 skipped, including real PostgreSQL integration tests in `test_task_lifecycle.py` and Live/tool tests in `test_live.py`, `test_tools.py`, `test_interactions.py`, `test_usage.py`). Android unchanged (`f41c3d1` remains compatible).

### P-36 — Sub-minute `fullscreen_lock` routing & immediate unlocked full-screen launch · done
- **Depends on:** P-35
- **Owner feedback (2026-11-14):** Testing `"жёсткий дедлайн через 15 секунд"` created a `soft_push` timer instead of `fullscreen_lock`, and owner requested that `fullscreen_lock` reminders open full-screen immediately without requiring a tap on the notification banner.
- [x] Clarify `create_task` tool description (`backend/app/schemas/tools.py`) so hard deadlines / lock reminders even `< 1m` ahead use `kind="task"` + `scheduled_at_iso` + `fullscreen_lock` (never `kind="timer"`), preserving `test_usage.py` `full_char_div_4 <= 5650`
- [x] Add sub-minute `fullscreen_lock` `create_task` regression test in `backend/tests/test_tools.py`
- [x] Call guarded `context.startActivity(launch, options)` after `notifications.notify(...)` for `FULLSCREEN_LOCK` in `EscalationNotifications.kt`, and expose `SetupCapability.OVERLAY` (`Settings.canDrawOverlays` -> `ACTION_MANAGE_OVERLAY_PERMISSION`) in `OnboardingSettings.kt` / `strings.xml` without changing `isCoreSetupComplete()`
- **Verification (2026-11-14):** `ruff check .` clean, `tests/test_usage.py` + `tests/test_tools.py` **39 passed**; non-DB backend `pytest -q` **440 passed, 143 skipped** (`TEST_DATABASE_URL` Docker engine stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-37 — Lock-screen Live context, Gemini-style mic toggle & speech acceptance gate · done
- **Depends on:** P-36
- [x] Forward `locked_task_id` from `FullScreenLockActivity` -> `/ws/v1/live-voice` and inject `<ACTIVE_LOCK_INTERVENTION>` in dynamic turn input (`51a806b`, deployed + verified on GCP)
- [x] Replace manual Stop / `"Сказал — ответить"` / `"Говорить дальше"` controls across Home, Assist Overlay, QuickAssist, and Lock screens with a microphone on/off toggle (`Mic`/`MicOff` + `LiveConnection.setMicrophoneEnabled`)
- [x] Add continuous-capture `SpeechStreamGate` (400 ms pre-roll, 1.4 s hangover) on Android and `has_intelligible_words` turn/tool gating (`ignored_noise`) in `backend/app/api/live.py`
- **Verification (2026-11-16):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **443 passed, 143 skipped** (25 passed in `tests/test_live.py`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`, all **157** JVM unit tests passed including `SpeechStreamGateTest` and `LiveSocketClientTest`). GCP rollout & physical phone install follow.

### P-38 — Delegated-task alarms, complexity duration & deadline safety windows · done
- **Depends on:** P-37
- [x] Always issue `AndroidAlarmDirective` on `create_task` and `update_task` even when `delegatable_to_ai=True` (`backend/app/services/tools.py`)
- [x] Add academic/task complexity duration estimation (`60–90m`), proportional deadline buffer (`deadline_safety_buffer_min`), `deadline_iso` validation (`deadline_window_insufficient` / `deadline_too_close_to_cutoff`) and `deadline_local_iso` planning slots (`scheduler.py`, `schemas/tools.py`, `prompts.py`) preserving `test_usage.py` bounds
- [x] Retain uncompleted tasks with open future deadlines in `get_briefing_snapshot` / `deadline_alerts` (`repository.py`, `briefing.py`) and sync Today alarms + one-time `"Черновик готов"` notifications on Android (`TodayTaskAlarmSync.kt`, `MainActivity.kt`)
- **Verification (2026-11-16):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **445 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-39 — Two-stage Start -> Check-in execution & deadline completion verification · done
- **Depends on:** P-38
- [x] Extend `AndroidAlarmDirective` (`duration_min`, `has_deadline`, `task_status`), add `alarm_directive` to `TaskLifecycleResponse`, and add `POST /api/v1/tasks/{task_id}/start` and `POST /api/v1/tasks/{task_id}/snooze` (`contracts.py`, `repository.py`, `tasks.py`, `tools.py`)
- [x] Implement deadline-clamped follow-up check-in scheduling (`MemoryRepository.compute_checkin_at`, `start_task_record`, `snooze_task_record`) and propagate `durationMin`, `hasDeadline`, `taskStatus` through `EscalationNotifications`, `LockIntervention`, and `TodayTaskAlarmSync`
- [x] Render stage-aware controls in `FullScreenEscalationLockScreen`/`FullScreenLockActivity` (`Начал` / `Перенести на 15 минут` / `Перенести голосом` -> `Сделал` / `Ещё нет — спросить через N мин` / `Ещё даже не начал — перенести голосом`) and add explicit deadline confirmation + optional `completion_note` on Lock Screen and `TodayTasksScreen`
- **Verification (2026-11-16):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **447 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-40 — Mandatory exam `fullscreen_lock`, advance prep guard, `VOICE_NAG` escalation & Live logging · done
- **Depends on:** P-39
- [x] Upgrade non-recurring `study_exam` / non-delegatable exam prep tasks to `fullscreen_lock` in `tools.py` (`is_critical_exam_task` in `scheduler.py`) and tighten `prompts.py` + `schemas/tools.py` within `test_usage.py` token bounds
- [x] Reject day-of last-hour exam scheduling (`exam_prep_too_close_to_exam`) when `deadline_dt` is on a future day and prior-day slots exist (`scheduler.py`, `tools.py`)
- [x] Add 10-minute `VOICE_NAG -> FULLSCREEN_LOCK` escalation for `hasDeadline` / `study_exam` alarms in `StoredAlarm.kt` (+ `AlarmCoordinatorTest.kt`)
- [x] Persist Live Voice tool turns (`raw_transcript`, `actions`, `task_id`, `source="live_voice"`) into `episodic_logs` cleanly in `live.py`
- **Verification (2026-11-18):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **449 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-41 — Beta focus cleanup & heads-up `soft_push` nudge banner · done
- **Depends on:** P-40
- [x] Upgrade `SOFT_CHANNEL` in `EscalationNotifications.kt` to `"task_reminders_v3"` (`IMPORTANCE_HIGH`) so `soft_push` shows a floating heads-up banner without launching full-screen; isolate quiet briefings onto `"task_briefing_v1"`
- [x] Remove `"Начать полный спринт"` / `"Fallback-блиц"` from `FullScreenEscalationLockScreen.kt`, hide `"Конспекты"` nav icons (`AssistantHomeScreen.kt`, `MainActivity.kt`), and remove draft chips/notifications (`TodayTasksScreen.kt`, `TodayTaskAlarmSync.kt`, `briefing.py`, `tools.py`)
- [x] Remove `spawn_study_subagent` & `delegate_homework_worker` from `ORCHESTRATOR_TOOL_DECLARATIONS` (`schemas/tools.py`) and focus `prompts.py` on planning, duration estimation, urgency tiers, and `answer_question`/weather (`tool_characters` down to `13087`, `full_char_div_4 = 5080`)
- **Verification (2026-11-18):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **449 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-42 — Unified Start -> Check-in lifecycle for all tasks & ringing timers/alarms · done
- **Depends on:** P-41
- [x] Require `"Начал" -> check-in -> "Сделал"` + snooze on ALL task reminders (`LockIntervention.kt`, `FullScreenEscalationLockScreen.kt`) and tune short-task check-ins (`compute_checkin_at` in `repository.py`: `max(5, duration_min)` for `< 20m`)
- [x] Add `"Начал"`, `"Перенести на 15 минут"`, `"Перенести голосом"` (and quiet `"Просто выключить сигнал"`) to `TimerExpiryActivity.kt`, backed by timer->follow-up task promotion in `MemoryRepository._resolve_lifecycle_target` / `start_task_record` / `snooze_task_record`
- [x] Clarify `create_task` & `prompts.py` so chore/errand alarms (`+N min` стирка/магазин) use `kind="task"` instead of pure `kind="timer"`
- **Verification (2026-11-18):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **449 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).

### P-43 — Accept `reschedule_task` `mode="shift"` in Android Live client · done
- **Depends on:** P-42
- [x] Accept `status="shifted"` with `snooze_count >= 0` and nullable `fallback_action` via `LiveToolAction.TaskShifted` when `lockedTaskId == null`, keeping `"shifted"` rejected when `lockedTaskId != null` (`RescheduleConfirmation.kt`, `LiveToolAction.kt`, `LiveProtocolTest.kt`)
- [x] Update local `AlarmManager` alarm via shared `applyRescheduledAlarm` helper preserving `category`, `durationMin`, and `hasDeadline`, emit `"armed"` `DeviceEffectReceipt`, and display `"Задача перенесена"` in `LiveActionFormatter.kt` (plus `FullScreenLockActivity` exhaustive `when`)
- **Verification (2026-11-18):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`).
- **Phone confirmation (2026-11-22, `d08a130`):** owner tested voice `create_task` + `reschedule_task` shifts (`is_error=False`, zero `tool_rejected`).

### P-44 — Markdown reply rendering & Live Voice screenshot support · done
- **Depends on:** P-43, P-13
- [x] Render Markdown replies (headings, bullet/ordered lists, `***`/`**`/`__`, `*`/`_`, inline `` `code` ``, fenced code blocks, escapes) in `AssistantComposerCard` via `MarkdownParser.kt` & `MarkdownText.kt` (`MarkdownParserTest.kt`)
- [x] Support attached screenshots/photos during Live Voice sessions via authenticated `POST` / `DELETE /api/v1/live-voice/{session_id}/image` (`live_session_id` in `session_ready`), `ToolContext.attached_image` forwarding into Flash `answer_question`, prompt/tool guidance, Android `GeminiLiveAudioClient` `imageSyncJob` + `LiveToolAction.QuestionAnswered` (`ADR-072`)
- **Verification (2026-11-22):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **452 passed, 143 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded (`BUILD SUCCESSFUL`, **166 passed, 0 failed, 0 skipped** across 16 JUnit files).

### P-45 — Unified Gemini-style voice dictation & keyboard composer · done
- **Depends on:** P-44, P-14
- [x] Backend REST parity: forward `attached_image` into `ToolContext` in `/api/v1/orchestrator/voice-turn` (`orchestrator.py`) and return `category`/`deadline` + `alarm_directive` in `reschedule_task` (`repository.py`, `tools.py`), covered by `test_tools.py` & `test_interactions.py`
- [x] Android external speech/TTS resolution & lifecycle: add `<queries>` for `RecognitionService`/`TTS_SERVICE` (`AndroidManifest.xml`), `VoiceDictationResolver` (filters own stub `ProactiveRecognitionService` and disabled services; `VoiceDictationResolverTest.kt`), streaming `AndroidVoiceDictationClient` (`DictationState`, `VoiceDictationClient`), and local Markdown-stripped `ReplySpeaker` (`ru-RU`)
- [x] Unified Gemini-style composer (`AssistantComposerCard.kt`, `AssistantTurnCoordinator.kt`) across `PowerButtonVoiceOverlaySheet`/`ProactivePowerButtonSession`, `QuickAssistOverlayActivity`, and `AssistantHomeScreen`/`MainActivity`: auto-start dictation on Power Button & Assist intents, idle start on Home, partial streaming into box + auto-send on final recognition, `"Спросить об экране"` chip mid-dictation, `"Озвучить"`/`"Остановить"` reply button, and removal of Gemini Live UI/transport everywhere except `FullScreenLockActivity` (`VoiceSessionLifecycleTest.kt`, `LiveContractTest.kt`; `ADR-073`)
- **Verification (2026-11-22):** `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **454 passed, 143 skipped** (local Docker Postgres stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **168 passed, 0 failed, 0 skipped** across 17 JUnit files).

### P-46 — Drag-to-fullscreen Gemini overlay sheet & unclipped scrollable replies · done
- **Depends on:** P-45
- [x] Add `SheetExpandLogic.kt` (`SheetExpandLogicTest.kt`) and shared `DraggableExpandableSheet` in `PowerButtonVoiceOverlaySheet.kt` supporting vertical drag/fling or handle-tap expansion from compact overlay to full screen (`0.dp <-> 28.dp` corner radius animation, `statusBarsPadding()` when expanded, drag-down collapse from expanded or swipe-down dismiss from compact, scroll/expand reset across session reopens)
- [x] Remove `340.dp` reply height cap and outer nested `.verticalScroll` conflict in `PowerButtonVoiceOverlaySheet.kt`, `QuickAssistOverlayActivity.kt`, and `AssistantComposerCard.kt`; clamp `AdaptiveMetrics.sheetMaxHeight` to IME-shrunk `maxHeight`; fill full available reply viewport in expanded overlays and on `AssistantHomeScreen.kt` (auto-resetting `replyScrollState` on new replies)
- **Verification (2026-11-22):** Android-only changes; `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **171 passed, 0 failed, 0 skipped** across 18 JUnit files).

### P-47 — Silence Android SpeechRecognizer dictation start/end beeps · done
- **Depends on:** P-45
- [x] Add `DictationBeepSuppressor.kt` (`DictationBeepSuppressorTest.kt`) muting only previously unmuted `STREAM_MUSIC`/`STREAM_SYSTEM`/`STREAM_NOTIFICATION` streams during STT start/stop (`450ms` restore grace delay, `30s` safety unmute timeout, per-stream DND `SecurityException` isolation, alarm/ring/voice streams untouched)
- [x] Wire `DictationBeepSuppressor` into `AndroidVoiceDictationClient.kt` (`startListening`, `onResults`, `onError`, `cancel`, `close`) and immediate restore into `ReplySpeaker.kt` (`speakPending`) (`ADR-074`)
- **Verification (2026-11-22):** Included in `P-47`/`P-48` Android run below (**176 passed, 0 failed, 0 skipped** across `20` JUnit files).

### P-48 — Auto-missed task expiry & structured weekly Tasks UI · done
- **Depends on:** P-42
- [x] Backend auto-expiry & weekly overview: add `expire_missed_tasks` / `expire_missed_tasks_all_users`, `list_tasks_overview`, `complete_task_record` recovery from `failed_abandoned`, and scheduler sweep `expire_missed_tasks_cycle` (`repository.py`, `scheduler.py`); expose `GET /api/v1/tasks/overview` (`TasksOverviewResponse`, `OverviewTaskItem`) in `tasks.py`/`contracts.py` (`test_today_tasks.py`, `test_session_cleanup.py`, `test_app_structure.py`; `ADR-074`)
- [x] Android weekly Tasks UI & alarm sync: add `TasksOverviewResponse.kt`, `fetchTasksOverview()`, `TodayTaskAlarmSync` terminal alarm cancellation & 48h lookahead cap, `TaskOverviewOrganizer.kt` (`TaskOverviewOrganizerTest.kt`), redesigned 3-tab (`План` / `Готово` / `Пропущено`) + 7-day weekday chips + active/upcoming split in `TodayTasksScreen.kt`, and `MainActivity.kt` overview reload/optimistic sync
- **Verification (2026-11-22):** Backend `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **458 passed, 144 skipped** (local Docker Postgres stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **176 passed, 0 failed, 0 skipped** across `20` JUnit files).

### P-49 — Three switchable full UI styles (`Обсидиан` / `Фокус` / `Бумага`) · done
- **Depends on:** P-30, P-48
- [x] Reactive multi-style token architecture (`AppUiStyle.kt`, `AppUiStyleStore.kt`, `AssistantThemeTokens.kt`, `AssistantColors.kt`, `AppIcons.kt`, `GeminiMotion.kt`) with dynamic light/dark system-bar appearance and preserved `OBSIDIAN` default
- [x] Add `FOCUS` (OLED `#000000`, docked bottom nav, Home Spotlight active-task card + quick commands, timeline-rail Tasks UI, `48dp` targets) and `PAPER` (warm daylight `#F5F2EB`, editorial serif headers, floating bottom capsule nav, left-checkbox Tasks checklist) plus live wireframe switcher in Settings (`StyleNavigationBar.kt`, `UiStylePickerSection.kt`, `HomeTaskSpotlight.kt`, `TaskCompletionConfirmDialog.kt`, `AssistantHomeScreen.kt`, `TodayTasksScreen.kt`, `SetupScreen.kt`, `AssistantComposerCard.kt`, `PowerButtonVoiceOverlaySheet.kt`, `QuickAssistOverlayActivity.kt`, `MainActivity.kt`, secondary lock/timer/study/materials contrast fixes) (`ADR-075`)
- **Verification (2026-11-26):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **182 passed, 0 failed, 0 skipped** across `22` JUnit files, including WCAG >= 4.5:1 contrast & token checks in `AssistantThemeTokensTest.kt` and `HomeTaskSpotlightTest.kt`); backend unchanged.

### P-50 — Full-duration initial check-ins, separate `check_in_at` & canonical recurring anchor identity · done
- **Depends on:** P-34, P-39
- [x] Add append-only migration `backend/migrations/015_task_checkin_and_anchor_identity.sql` (`check_in_at`, `recurring_anchor_id`, `occurrence_date`, safe single-row backfill, partial unique index `uq_tasks_recurring_anchor_day`) and update `backend/tests/test_migrations.py`
- [x] Preserve `scheduled_at` on `start_task_record` by writing check-in deadlines to `check_in_at`, switch `compute_checkin_at` to full duration (`scheduled_at + duration_min` for `is_fixed_schedule`, `now + max(5, duration_min)` otherwise; shorter check-ins only on explicit `requested_min`), link `recurring_anchor_id` + `occurrence_date` (`ON CONFLICT DO NOTHING`) in `ensure_recurring_tasks`, skip shifted next-occurrence spawning for `recurring_schedules` anchors in `complete_task_record`, expose `check_in_at_local_iso` / `check_in_at_iso` (`contracts.py`, `repository.py`), and stabilize night-run `test_create_task_accepts_subminute_fullscreen_lock_task` (`allow_sleep_window=True`)
- [x] Wire Android `TodayTaskItem.checkInAtLocalIso`, `TaskLifecycleResponse.checkInAtIso`, `TodayTaskAlarmSync.resolveAlarmTriggerIso`, `MainActivity.startTodayTask` toast, `"Проверка HH:MM"` badge in `TodayTasksScreen.kt`, and `TodayTaskAlarmSyncTest.kt` (`ADR-076`)
- **Verification (2026-11-27):** Backend `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **458 passed, 145 skipped** (Docker Postgres stopped locally); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **184 passed, 0 failed, 0 skipped** across `23` JUnit files).

### P-51 — Unify text/tool/subagent/archivist roles on `gemini-4-hydrogen` (`medium`) & single-hop REST routing · done
- **Depends on:** P-45, P-50
- [x] Switch `MODEL_ORCHESTRATOR`, `MODEL_SUBAGENT_TUTOR`, and `MODEL_ARCHIVIST_LITE` to `gemini-4-hydrogen` (`config.py`, `.env.example`, `.env`, GCP `.env`), keeping specialized audio/embedding models (`gemini-3.8-live`, `gemini-3.8-flash-tts`, `gemini-embedding-001`) intact after verifying live Interactions tool calling, `previous_interaction_id` chaining, and JSON `response_format`
- [x] Enforce `thinking_level="medium"` across `orchestrator.py`, `questions.py`, `archivist.py`, `check_models.py`, and `check_token_budget.py`, and tighten `prompts.py` rule 4 for direct 1-call factual/photo answers (`prompt_char_div_4=1828 <= 1850`, `full_char_div_4=5137 <= 5650`)
- [x] Eliminate redundant `restClient.answerQuestion(...)` pre-hop in `AssistantTurnCoordinator.kt` while keeping `answerQuestion` and AppFunctions intact; update `test_smoke_and_contracts.py`, `test_interactions.py`, `test_questions.py`, `test_check_models.py`, `test_app_structure.py`, `AGENTS.md`, and `ADR-077`
- **Verification (2026-11-27):** Backend `ruff check .` clean (`All checks passed!`), non-DB `pytest -q` **458 passed, 145 skipped** (Docker Postgres stopped locally); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **184 passed, 0 failed, 0 skipped** across `23` JUnit files).

### P-52 — Split Plan tasks vs routine, continuous outer timeline & traveling beacon animation · done
- **Depends on:** P-48, P-49
- [x] Extend `TaskOverviewOrganizer.kt` and `HomeTaskSpotlight.kt` to separate non-routine tasks vs routine anchors (`isRoutine`), expose `nonRoutinePlanCount` to `TodayTasksScreen.kt` / `AssistantHomeScreen.kt` / `MainActivity.kt` (`StyleNavigationBar`, Home header, `"План"` tab, `"Все"` chip), keep Today's completed tasks inline greyed out until midnight (`planDays`), and compute `todayBeaconTaskId`
- [x] Create `AppIcons.Repeat`, `TimelineBeaconStore.kt`, and `DayTimelineBlock.kt` for continuous outside-gutter timeline rails (`>= 2` items), visual Задача vs Рутина card styling, balanced `"Пропущено [N]"` tab width, and animated traveling orb + dim/ignite transitions on completion or app reopen (`ADR-078`)
- [x] Add/update `TaskOverviewOrganizerTest.kt`, `TimelineBeaconStoreTest.kt`, and `HomeTaskSpotlightTest.kt`
- **Verification (2026-11-27):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **187 passed, 0 failed, 0 skipped** across `24` JUnit files); backend unchanged.

### P-53 — Declutter tab headers, Plan-first view with hidden History sheet, pull-to-refresh & distinct Calendar vs Scope controls · done
- **Depends on:** P-49, P-52
- [x] Remove decorative overlines and duplicate summary subtitles across `TasksHeader` (`TodayTasksScreen.kt`), `ObsidianHomeHeader`/`FocusHomeHeader`/`PaperHomeHeader` (`AssistantHomeScreen.kt`), and `SetupScreen.kt` (preserving `setup_title` + `setup_progress` for `OnboardingTest`), and drop `[X зад · Y рут]` badges from `PlanDayHeader`
- [x] Remove `TaskTabBar` (`План / Готово / Пропущено`) from the main Plan view, add `AppIcons.History` (`AppIcons.kt`) and `TasksHistorySheet.kt` (`ModalBottomSheet` with `Готово` / `Пропущено` segmented toggle & missed-task recovery), and replace the manual Refresh button with Material3 `PullToRefreshBox` gated to pull gestures (`ADR-079`)
- [x] Redesign `WeekdayFilterStrip` into an open, borderless typographic calendar ribbon and `PlanScopeFilterRow` into an enclosed unified 3-way segmented control track across `OBSIDIAN`, `FOCUS`, and `PAPER`
- **Verification (2026-11-27):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **187 passed, 0 failed, 0 skipped** across `24` JUnit files); backend unchanged.

### P-54 — Fix 120Hz Plan scroll jank & eliminate phantom scroll-back-to-top shimmer · done
- **Depends on:** P-52, P-53
- [x] Move `FleetingThinkingBar` outside `LazyColumn` with `flareKey = null` in `TodayTasksScreen.kt` and `SetupScreen.kt` so scrolling down and back up never retriggers the shimmer animation without a real network request
- [x] Eliminate scroll/idle recomposition churn in `DayTimelineBlock.kt`: replace `onGloballyPositioned` + Snapshot coordinate maps with parent-relative `onPlaced`, gate `rememberInfiniteTransition` to active Today orbs only, and defer animated reads strictly to `Canvas` / actively transitioning cards
- [x] Flatten non-Today Plan days into lazy per-card `itemsIndexed` items (`StaticTimelineEntryRow` with `drawBehind` continuous rail & `contentType`), mark DTOs/organizer classes `@Immutable`, precompute formatted strings in `TaskOverviewOrganizer.kt` (`TaskOverviewOrganizerTest.kt`), simplify card pill/button composables, memoize `activeTasksCount`, and set `window.attributes.preferredRefreshRate` in `MainActivity.kt` (`ADR-080`)
- **Verification (2026-11-27):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **187 passed, 0 failed, 0 skipped** across `24` JUnit files); backend unchanged.

### P-55 — Auto-anchor assistant routines in `recurring_schedules`, `every:Nd` intervals & series cancel · done
- **Depends on:** P-34, P-50
- [x] Extend `recurrence.py` with `every:Nd` intervals (`1..365`, Russian/English aliases `"через день"`, `"каждые 3 дня"`, `"every 3 days"`), `parse_interval_days`, and `anchor_date` projection bounds
- [x] Add idempotent migration `016_recurring_anchor_intervals.sql` adding `recurring_schedules.anchor_date`, promoting existing active unlinked routines into `recurring_schedules`, and safely linking `tasks_state_machine` rows (`test_migrations.py`)
- [x] Auto-register recurring tasks into `recurring_schedules` + materialize 7-day window in `create_task_record` and `update_task_record`, allow unambiguous title lookup across single-anchor series in `_resolve_non_timer_task`, add `cancel_series: bool = False` across schemas/prompts/API/repository (`tools.py`, `prompts.py`, `contracts.py`, `tasks.py`, `repository.py`), and expand unit/integration tests (`test_recurrence_and_briefing.py`, `test_tools.py`, `ADR-081`)
- **Verification (2026-11-27):** Backend `ruff check .` clean (`All checks passed!`), `scripts.check_token_budget` within size guards (`1832 <= 1850`, `5191 <= 5650`), non-DB `pytest -q` **459 passed, 145 skipped** (local Docker Postgres stopped); Android unchanged (`P-54` APK compatible).

### P-56 — Cleanly reschedule already-started (`in_progress`), overdue & recently missed tasks · done
- **Depends on:** P-50, P-55
- [x] Allow `reschedule_task` (`RescheduleTaskArgs`) by `task_id` or exact `title` via shared `_validate_optional_task_selector` and update Orchestrator prompt/tool guidance within token-budget limits (`schemas/tools.py`, `prompts.py`)
- [x] Clear `check_in_at = NULL`, set `updated_at = NOW()`, reject closed (`completed`/`cancelled`) tasks and timers cleanly, support reviving recent (`<= 48h`) `failed_abandoned` tasks via `allow_recent_missed`, and reset `in_progress`/`failed_abandoned` → `pending` in `update_task_record` only when `scheduled_at` moves (`repository.py`, `services/tools.py`, `ADR-082`)
- [x] Add unit tests (`test_tools.py`) and PostgreSQL integration tests (`test_task_lifecycle.py`) covering `shift`, `bargain`, title-only `update_task`, time-move `update_task`, `failed_abandoned` revival, and timer/closed guards
- **Verification (2026-11-27):** Backend `ruff check .` clean (`All checks passed!`), `scripts.check_token_budget` within size guards (`1843 <= 1850`, `5257 <= 5650`), non-DB `pytest -q` **461 passed, 146 skipped** (local Docker Postgres stopped); Android unchanged (`P-54` APK `f670824` compatible).

### P-57 — Dedicated Ideas inbox ("Идеи"): Postgres CRUD, `save_idea` tool & 4-tab Android UI · done
- **Depends on:** P-49, P-54
- [x] Add append-only migration `backend/migrations/017_ideas_inbox.sql` (`ideas_inbox` table, feed index, update timestamp trigger; 0 prompt tokens at rest), owner-scoped REST endpoints `GET`/`POST /api/v1/ideas` and `PATCH`/`DELETE /api/v1/ideas/{idea_id}` (`contracts.py`, `repository.py`, `api/ideas.py`, `main.py`)
- [x] Add `SaveIdeaArgs` / `save_idea` to `ORCHESTRATOR_TOOL_DECLARATIONS` and shared dispatcher (`schemas/tools.py`, `services/tools.py`) staying strictly within token budget (`1843 <= 1850`, `5395 <= 5650`), plus `test_ideas.py`, `test_migrations.py`, `test_tools.py`, `test_function_parameters.py`, and `test_app_structure.py`
- [x] Add Android DTOs (`IdeaItem`, `IdeasListResponse`, `IdeaCreateRequest`, `IdeaUpdateRequest`, `IdeaDeleteResponse`), `BackendOrchestratorRestClient` CRUD methods (`patch`/`delete`), `save_idea` `@AppFunctionDeclaration` & Live/REST badge handlers (`AssistantTurnCoordinator.kt`, `LiveToolAction.kt`, `LiveActionFormatter.kt`, `FullScreenLockActivity.kt`)
- [x] Add `AppNavDestination.IDEAS` across all 3 UI styles (`OBSIDIAN`, `FOCUS`, `PAPER`), `IdeasOrganizer.kt` (`IdeasOrganizerTest.kt`), `IdeasScreen.kt`, `IdeaEditorSheet.kt`, and `MainActivity.kt` wiring (`ADR-083`)
- **Verification (2026-11-27):** Backend `ruff check .` clean (`All checks passed!`), `scripts.check_token_budget` within size guards (`1843 <= 1850`, `5395 <= 5650`), non-DB `pytest -q` **465 passed, 147 skipped** (local Docker Postgres stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **191 passed, 0 failed, 0 skipped** across `25` JUnit files).

### P-58 — Focus-only Android UI lock, Task/Routine detail sheet (`notes`, `agent_notes`, `created_at`) & manual rescheduling · done
- **Depends on:** P-55, P-56, P-57
- [x] Lock Android UI style strictly to `AppUiStyle.FOCUS` (`AppUiStyleStore`) and hide `UiStylePickerSection` in `SetupScreen`, updating `AssistantThemeTokensTest` (`ADR-084`)
- [x] Add append-only migration `backend/migrations/018_task_agent_notes.sql` (`agent_notes TEXT`; 0 prompt tokens at rest), extend `CreateTaskArgs`/`UpdateTaskArgs` with optional `notes` (`agent_notes`) staying within budget (`1843 <= 1850`, `5465 <= 5650`), and update `repository.py`/`contracts.py`/`api/tasks.py` (`_serialize_task_list_rows`, `LEFT JOIN recurring_schedules rs`, `UpdateTaskRequest` notes/clear flags, `AndroidAlarmDirective` on manual `schedule_changed`) plus `test_task_details.py`, `test_migrations.py`, `test_today_tasks.py`
- [x] Add Android `TaskUpdateRequest`, extend `TodayTaskItem` / `TaskLifecycleResponse` (`seriesCancelled`, `cancelledCount`) and `BackendOrchestratorRestClient` (`updateTask`, `cancelTask(..., cancelSeries)` + `BackendOrchestratorRestClientTest`)
- [x] Build `TaskDetailEditor` (`TaskDetailEditorTest`) and Focus-styled `TaskDetailSheet` (showing user notes, agent/routine notes, `!isRoutine`-only `Создано` timestamp, location/metadata, quick reschedule `+15м`/`+1ч`/`Завтра`, full editor with `DatePickerDialog`/`TimePicker`, and single-vs-series cancellation), wired into `TodayTasksScreen`, `TasksHistorySheet`, `AssistantHomeScreen` Spotlight, and `MainActivity`
- **Verification (2026-11-28):** Backend `ruff check .` clean (`All checks passed!`), `scripts.check_token_budget` within size guards (`1843 <= 1850`, `5465 <= 5650`), non-DB `pytest -q` **467 passed, 148 skipped** (local Docker Postgres stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **196 passed, 0 failed, 0 skipped** across `26` JUnit files).

### P-59 — Pauseable hybrid voice/text input with manual confirm & overlay double-IME inset fix · done
- **Depends on:** P-58
- [x] Add `DictationState.Phase.PAUSED` (`isPaused`), create pure `VoiceDraftComposer` state machine (`mergeSpeech`, pause/typing/voice transitions holding draft when `manualConfirmationRequired || pausePending` and auto-submitting only pure uninterrupted voice), and add `900L` ms `stopFinalizeFallback` in `AndroidVoiceDictationClient`
- [x] Eliminate overlay upward jump when opening IME (`ProactivePowerButtonSession.configureHostWindow` / `applySoftInputMode` forcing `SOFT_INPUT_ADJUST_NOTHING` after `dumpsys` revealed `sim={state=unchanged adjust=pan}` under `EDGE_TO_EDGE_ENFORCED`, `QuickAssistOverlayActivity.onCreate` `setDecorFitsSystemWindows(false)`, plus `SheetExpandLogic.computeOverlayBottomInsetsPx` / `computeOverlayTopInsetPx` and compact height clamping in `DraggableExpandableSheet`)
- [x] Add `AppIcons.Pause`, Focus composer Pause/Resume/Send affordances and focus-clearing on mic resume in `AssistantComposerCard` and `PowerButtonVoiceOverlaySheet`, and wire `VoiceDraftComposer` + `dictationToken` guards across `ProactivePowerButtonSession`, `MainActivity` (`AssistantHomeScreen`), and `QuickAssistOverlayActivity` (`ADR-085`)
- [x] Add `VoiceDraftComposerTest`, expand `SheetExpandLogicTest`, and update `VoiceSessionLifecycleTest`
- **Verification (2026-11-28):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **205 passed, 0 failed, 0 skipped** across `27` JUnit files). Backend unchanged (`P-58` `f575408`).

### P-60 — Transit-aware commute planner (JR Sakaori ⇄ Kofu cache + ODPT API + OSM routing & saved places) · done
- **Depends on:** P-58, P-59
- [x] Add append-only migration `backend/migrations/019_saved_places_and_transit.sql` (`saved_places` with single-default-origin partial unique index, `transit_timetable_cache`, `tasks_state_machine.location`, 0 prompt tokens at rest) and optional `ODPT_API_KEY`/`ODPT_API_BASE_URL`/`TRANSIT_HTTP_TIMEOUT_SECONDS` settings (`config.py`, `.env.example`, `test_config.py`, `test_migrations.py`)
- [x] Build `backend/app/services/transit.py` (`ADR-086`): verified official JR East Dec 2026 (`2612`) Sakaori ⇄ Kofu local timetables (Weekday vs Weekend/JP Holiday, excluding non-stopping `LimitedExpress`), optional live ODPT `StationTimetable` + `TrainInformation` with transparent fallback, OpenStreetMap Nominatim (`query_ja`-first) + OSRM foot routing with `haversine_fallback`, previous-task campus location inference (university room hints -> saved campus), missing-origin `origin_required` guard, and idle-wait window ranking recommending `leave_at_iso` + `total_trip_min` + `agent_notes` + `location`
- [x] Extend `CreateTaskArgs`/`UpdateTaskArgs` with optional `location`, add `PlanCommuteArgs`/`ManageSavedPlaceArgs` (`schemas/tools.py`, `services/tools.py`, `live.py`, `prompts.py`, `repository.py`), owner-scoped REST `/api/v1/places` + `/api/v1/commute/plan` (`api/places.py`, `contracts.py`, `main.py`), and Android `BaseProactiveMcpAppFunctionService.kt` (`plan_commute`, `manage_saved_place`) staying within updated token budget size guards (`1895 <= 1930`, `6100 <= 6150`)
- [x] Add `backend/tests/test_transit.py` and update `test_tools.py`, `test_function_parameters.py`, `test_app_structure.py`, `test_migrations.py`, `test_usage.py`
- **Verification (2026-11-28):** Backend `ruff check .` clean (`All checks passed!`), `check_token_budget` within size guards (`1895 <= 1930`, `6100 <= 6150`), non-DB `pytest -q` **478 passed, 149 skipped** (local Docker Postgres daemon stopped; `019_saved_places_and_transit.sql` verified live on GCP); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` succeeded (`BUILD SUCCESSFUL`, **205 passed, 0 failed, 0 skipped** across `27` JUnit files).

### P-61 — Core AI information & foresight tools (`lookup_place_info`, `search_web`, `read_webpage`, `list_schedule`, `manage_ideas`, commute weather & episodic log fix) · done
- **Depends on:** P-60
- [x] Fix 4-vs-6 parameter mismatch in `append_episodic_log` and add multi-day `list_schedule_range` + query/tag-filtered `list_ideas` in `backend/app/db/repository.py`
- [x] Create `backend/app/services/web_tools.py` (`ADR-087`) implementing `lookup_place_info` (`google_maps` grounding), `search_web` (`google_search` `web_search` with `max_output_tokens=1024` and leaked-directive guard), and SSRF-safe `read_webpage` (public IP + redirect host validation blocking localhost/RFC1918/metadata `169.254.169.254`)
- [x] Add zero-LLM `lookup_daily_weather_by_coords` (`weather.py`) plus `day_of_week_ru`, `is_weekend_or_holiday`, and destination daily weather forecast (`weather`) in `plan_commute_trip` (`transit.py`)
- [x] Replace `save_idea` declaration with `manage_ideas` (keeping `save_idea` server dispatcher + KDoc alias) and add `list_schedule`, `lookup_place_info`, `search_web`, `read_webpage` across `schemas/tools.py`, `services/tools.py`, `api/live.py` (`CANCELLABLE_READONLY_TOOLS`), `prompts.py`, and Android (`AssistantTurnCoordinator.kt`, `LiveToolAction.kt`, `BaseProactiveMcpAppFunctionService.kt`, `LiveProtocolTest.kt`)
- [x] Add `backend/tests/test_web_tools.py` and update `test_tools.py`, `test_function_parameters.py`, `test_transit.py`, `test_usage.py` (`1940 <= 1980`, `6546 <= 6650`), plus document verified `google_maps`/`google_search` Interactions findings in `docs/sdk-reference/google-genai-interactions.md`
- **Verification (2026-11-28):** Backend `ruff check .` clean, `check_token_budget` within size guards (`1940 <= 1980`, `6546 <= 6650`), non-DB `pytest -q` **498 passed, 149 skipped** (local Docker Postgres stopped); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (`BUILD SUCCESSFUL`).

### P-62 — Turn-grouped analytics history with sanitized prompt/reply previews & tool execution details · done
- **Depends on:** P-18, P-61
- **Owner request (2026-11-29):** Analytics History showed flat technical steps without conversation context or tool outcomes; group all rounds/sub-calls/embeddings/TTS per user turn with prompt/reply previews and tool execution summaries while keeping zero prompt tokens at rest.
- [x] Add append-only migration `backend/migrations/021_llm_usage_turn_details.sql` (`input_preview`, `output_preview`, `tool_details JSONB`, `idx_llm_usage_events_user_request`) and update `tests/test_migrations.py` (`21` migrations)
- [x] Extend `services/usage_ledger.py` (`sanitize_preview`, `sanitize_tool_args`, `sanitize_tool_result`, `build_tool_detail`, `update_usage_event_details`, `group_usage_turns`, `serialize_usage_event_api`), `db/repository.py`, `api/contracts.py`, and add `GET /api/v1/analytics/usage/turns` (`api/analytics.py`)
- [x] Instrument `llm.py`, `orchestrator.py`, `questions.py`, `web_tools.py`, `tts.py`, `embeddings.py`, `study.py`, `subagent.py`, `workers/archivist.py`, `workers/homework.py`, and per-turn `f"{live_session_id}:t{seq}"` scoping in `api/live.py`
- [x] Update Android `UsageAnalyticsDtos.kt`, `BackendOrchestratorRestClient.kt` (`getUsageAnalyticsTurns`), `UsageAnalyticsScreen.kt` (`UsageTurnCard` + `ToolDetailBox` + `StepDetailBox` + legacy row fallback), `MainActivity.kt`, and `BackendOrchestratorRestClientTest.kt` (`ADR-089`)
- **Verification (2026-11-29):** Backend `ruff check .` clean (`All checks passed!`), `check_token_budget` unchanged (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` **510 passed, 149 skipped** (`test_usage_analytics.py`, `test_app_structure.py`, `test_migrations.py`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**210 passed, 0 failed, 0 skipped**); live GCP deploy `49615e386909fdb57545b8da59dff1a8d06b5264` (`UP_ELAPSED_SEC=150`, `entrypoint_migrations_done duration_ms=45590`, `RESTARTS=0`, `verify_live.py` exit `0`, `/api/v1/analytics/usage/turns?range=30d` `[401, 200]` grouping `4` rows into `2` turns) verified.

### P-63 — Opt-in Android screen time / app usage statistics with revocable consent & full erase · done
- **Depends on:** P-18, P-58
- **Owner request (2026-11-29):** Collect per-app screen time & launch statistics strictly with explicit user consent (default off, revocable at any time with full erase) and store only timestamps/durations (no screen text, URLs, or content) outside LLM prompts (`0` tokens at rest).
- [x] Add append-only migration `backend/migrations/022_app_usage_activity.sql` (`app_usage_hourly` keyed by `(user_id, bucket_start_utc, package_name)` with `foreground_ms 0..3600000` and `launch_count 0..5000` checks) and update `tests/test_migrations.py` (`22` migrations) & `tests/test_app_structure.py`
- [x] Create `backend/app/services/app_usage.py` (`APP_USAGE_PRIVACY_NOTICE_RU`, `APP_USAGE_CATEGORY_LABELS_RU`, `resolve_app_usage_window`, `truncate_utc_hour`, `aggregate_app_usage`), add `upsert_app_usage_buckets`/`list_app_usage_in_range`/`delete_all_app_usage` in `repository.py`, strict `extra="forbid"` DTOs in `api/contracts.py`, and `POST /api/v1/analytics/app-usage/sync`, `GET /api/v1/analytics/app-usage/summary`, `DELETE /api/v1/analytics/app-usage` in `api/analytics.py` (`backend/tests/test_app_usage.py`)
- [x] Add Android `PACKAGE_USAGE_STATS` + `<queries>` launcher intent in `AndroidManifest.xml`, `AppIcons.ScreenTime`, `AppUsageDtos.kt`, `AppUsageConsentStore.kt` (`default=false`, `collectionFloorMs` replay guard), `AppUsageAggregator.kt` + `AndroidAppUsageCollector.kt`, Focus `AppUsageScreen.kt` ("Экранное время" under `SetupScreen` **Пульт**), `BackendOrchestratorRestClient.kt`, and `MainActivity.kt` wiring (`ADR-090`)
- [x] Add `AppUsageAggregatorTest.kt` and `appUsageSyncSummaryAndDeleteEncodeAndParseDtos` in `BackendOrchestratorRestClientTest.kt`
- **Verification (2026-11-29):** Backend `ruff check .` clean (`All checks passed!`), `check_token_budget` unchanged (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` **512 passed, 149 skipped** (`test_app_usage.py`, `test_migrations.py`, `test_app_structure.py`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**213 passed, 0 failed, 0 skipped** across `29` JUnit files); live GCP rollout `95e406b31a1d23fddc37322c0d848e038c2c5b1f` (`UP_ELAPSED_SEC=85`, `entrypoint_migrations_done duration_ms=3341`, `RESTARTS=0`, `verify_live.py` exit `0`, zero-LLM `/api/v1/analytics/app-usage/{sync,summary,DELETE}` verified `[401, 200]` sync `60000ms` -> delete `1` row -> `0ms`) and USB APK install (`SHA-256 5f7c91b5454bcc4b9a17ad5c2097e0996db8b44e7b8c14c4b4bb44d2ca5169e0`, `39512713` bytes, `lastUpdateTime=2026-11-29 23:12:35`) verified on an Android 17 test phone.

### P-64 — Friend tester build, isolated GCP user provisioning, durable crash/error telemetry & remote report CLI · done
- **Depends on:** P-63
- **Owner request (2026-11-29):** Provide an isolated APK build for a consented friend tester on the owner's GCP VM, collecting LLM usage/cost, screen time, voice diagnostics, and crash/error logs durably without exposing owner data.
- [x] Add append-only migration `backend/migrations/023_client_diagnostic_events.sql` (`client_diagnostic_events` table + `(user_id, created_at DESC)` and `(level, created_at DESC)` indexes), repo insert/list/count methods (`repository.py`), fail-open Postgres persistence in `POST /api/v1/diagnostics/client-events` (`diagnostics.py`), and `GET /internal/testers/{user_id}/report` (`contracts.py`, `internal.py`) (`ADR-091`)
- [x] Derive `lookup_place_info` default location hint/coords from `ctx.persona.identity_summary.location` (`services/tools.py`) and add `tests/test_tester_telemetry.py`, `tests/test_migrations.py`, `tests/test_app_structure.py`
- [x] Upgrade Android `ClientDiagnosticsReporter.kt` with `init(context)` + crash-safe `SharedPreferences` JSON pending queue (`commit()` synchronously on uncaught crash + `1500ms` bounded upload + retry via `flushPendingReports()` on next start), hook across `MainActivity`, `QuickAssistOverlayActivity`, `FullScreenLockActivity`, and `ProactivePowerButtonSession`, add optional `-PdevicePropertiesFile` override in `android-app/app/build.gradle.kts`, and add `ClientDiagnosticsReporterTest.kt`
- [x] Add `deploy/gcp/read_tester_report.py`, deploy `1420d9b` to GCP VM (`rollback-P64-1420d9b`), provision a beta tester device (`00000000-0000-0000-0000-000000000002`) in GCP `.env` (`DEVICE_TOKENS` + `VOICE_DIAGNOSTIC_USERS`) with neutral Kofu/`Asia/Tokyo` persona (`weekly_anchors=[]`), and build isolated tester APK (`proactive-ai-secretary-tester.apk`) while keeping `owner-debug.apk` configured for owner
- **Verification (2026-11-29):** Backend `ruff check .` clean (`All checks passed!`), `check_token_budget` unchanged (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` **515 passed, 149 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**216 passed, 0 failed, 0 skipped** across `30` JUnit files); live GCP rollout `1420d9bdd92a0f1972167bcbaeb22445152c48d7` (`UP_ELAPSED_SEC=89`, `entrypoint_migrations_done duration_ms=3221`, `verify_live.py` exit `0`), live tester isolation check (`preferred_name="Пользователь"`, `tasks=[]`, `POST /client-events` accepted), `read_tester_report.py --user-id 00000000-0000-0000-0000-000000000002 --summary`, and distinct friend APK (`SHA-256 e3720c37a241aa1f6593db15bc6d29b607f5ba548fa039277da6b41f6d6d281f`, `39512789` bytes, `apksigner` V2 the shared signing keystore) verified.

### P-65 — Local task note attachments & inline media previews · done
- **Depends on:** P-58, P-64
- **Owner request (2026-11-30):** Allow attaching files and media (photos/videos/audio/documents) directly inside task notes with inline visual previews inside task details while storing files locally on-device.
- [x] Register `androidx.core.content.FileProvider` (`android-app/app/src/main/res/xml/file_paths.xml`, `AndroidManifest.xml`) and add `AppIcons.Paperclip` / `AppIcons.FileDoc` (`AppIcons.kt`)
- [x] Implement `TaskAttachmentItem.kt`, `TaskAttachmentStore.kt` (private `filesDir/task_attachments` storage, atomic `index.json`, `50 MB` per file / `12` per task limits, canonical path-traversal guard, MIME/extension classification & lazy missing-file pruning), and `TaskAttachmentMedia.kt` (`ImageDecoder` software decode + `MediaMetadataRetriever` video frame/duration preview + `FileProvider` external viewer) (`ADR-092`)
- [x] Wire inline media thumbnails, document rows, `PickMultipleVisualMedia` / `OpenMultipleDocuments` pickers, fullscreen image viewer dialog, and delete/open actions across both Overview and Edit views in `TaskDetailSheet.kt`
- [x] Add `TaskAttachmentStoreTest.kt` and rebuild distinct `P-65` (`71b36b9`) friend tester & owner APKs
- **Verification (2026-11-30):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**220 passed, 0 failed, 0 skipped** across `31` JUnit files); distinct `P-65` (`71b36b9`) APKs built and `apksigner` V2 verified (the shared signing keystore): `proactive-ai-secretary-tester.apk` (`SHA-256 819601a63a6290dacb520d64697ce87383c52015e0f5ce9f50f3dc999a2761e4`, `39690265` bytes) and owner `owner-debug.apk` (`SHA-256 307de0d5f42f4bd140935c65ec305017dd322470c2f27a3b1d0771afcd5af771`, `39690265` bytes). Backend unchanged (`1420d9b`).

### P-66 — Fix lock-screen voice reschedule lock trap & Android opt-in app-usage backfill · done
- **Depends on:** P-43, P-63
- **Owner bug report (2026-11-30):** (1) Voice-rescheduling a locked critical task (`"на вечер"` -> `18:30`) moved the task on the server, yet `FullScreenLockActivity` stayed stuck and Back showed `"Смахнуть не выйдет"`; (2) `Экранное время` (`P-63`) showed `0м` despite OS `GET_USAGE_STATS: allow` on an Android 17 test phone.
- [x] Diagnose via `read_tester_report.py` (`2026-11-30T02:40:30Z` Live turn) + `adb shell` that (a) `live.py` did not pass `locked_task_id` into `ToolContext`, so `reschedule_task(mode="shift")` succeeded on Postgres while Android `LiveToolAction.parse` rejected `status="shifted"` on the lock screen (`ADR-071`), and (b) `app_usage_privacy.xml` was never created when only OS settings were granted, while `collectionFloorMs = nowMs` on enable blocked historical backfill and Xiaomi `com.mi.android.globallauncher`/`com.poco.launcher` were unexcluded (`ADR-093`)
- [x] Forward `locked_task_id` into `ToolContext` (`backend/app/api/live.py`), promote lock-targeted `reschedule_task` (`mode="shift"` or missing `fallback_action`/`next_escalation_level`, including title-only resolution) to `mode="bargain"` (`resistance_delta=0`, default `"Минимум 15 минут фокуса в HH:MM ..."`, `fullscreen_lock`), block lock-targeted `update_task(scheduled_at_iso=...)` (`use_reschedule_task_for_lock`) in `services/tools.py`, tighten `<ACTIVE_LOCK_INTERVENTION>` in `prompts.py`, and add regressions in `tests/test_tools.py` + `tests/test_live.py`
- [x] Add `AppUsageSyncPolicy.kt` (auto-enable consent if `osPermissionGranted && !hasExplicitPreference`, 7-day initial backfill when `collectionFloorMs == 0`, only advance `lastSyncedAtMs` on non-empty initial sync or incremental sync), update `AppUsageConsentStore.kt`, add `com.mi.android.globallauncher`/`com.poco.launcher` + `clampStartMs` in `AppUsageAggregator.kt`, handle `DEVICE_SHUTDOWN` + `clampStartMs` in `AndroidAppUsageCollector.kt`, surface prominent `"Выдать доступ"` / empty hint in `AppUsageScreen.kt`, isolate errors/auto-consent in `MainActivity.kt`, and add `AppUsageSyncPolicyTest.kt` + `AppUsageAggregatorTest.kt` cases
- **Verification (2026-11-30):** Backend `ruff check .` clean, non-DB `pytest -q` **517 passed, 149 skipped**, `check_token_budget` unchanged (`2000 <= 2040`, `6709 <= 6760`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**224 passed, 0 failed, 0 skipped** across `32` JUnit files); live GCP rollout `7920141c9aad3aa38b0d427edf717f01cc537ed5` (`rollback-P66-7920141`, `UP_ELAPSED_SEC=110`, `verify_live.py` exit `0`) and owner debug APK (`apksigner` V2 using the shared signing keystore) verified.

### P-67 — Auto-retry expired 403 session, 90s photo timeout, persistent per-device token & self-hosted manual APK updater · done
- **Scope:** Fix a beta tester device's `16:03 JST` `HTTP 403` error caused by expired `previous_interaction_id` sessions (distinguish `401` vs `403`, auto-retry once with `previousInteractionId = null`, and clear stale session state on persistent `403`), raise OkHttp `readTimeout` from `40s` to `90s` for multimodal turns, persist per-device `DEVICE_API_TOKEN` across universal tokenless OTA updates, and host manual in-app APK releases on the GCP backend with a Puльт update card + `deploy/gcp/publish_apk.ps1`.
- **Depends on:** `P-66`
- **Acceptance criteria:**
- [x] `backend/app/services/app_releases.py`, `backend/app/api/system.py` (`GET /api/v1/system/app-update`, streaming `FileResponse` `GET /api/v1/system/app-update/apk`), and `backend/app/api/internal.py` (streaming `PUT /internal/app-releases/android`, `401`/`413`/`422`/`200`) persist and serve `/app/artifacts/releases/android-latest.{apk,json}` with `MAX_APK_BYTES = 100MB`, ZIP `PK\x03\x04` validation, incremental SHA-256 check, and atomic `os.replace`
- [x] `DeviceTokenPolicy.kt`, `AppConfig.kt`, and `ProactiveApplication.kt` persist each device's `DEVICE_API_TOKEN` in `SharedPreferences("device_auth_v1")` and support `-PuniversalOta=true` tokenless OTA APKs (`versionCode = 2`, `versionName = "2026.11.2"`) without cross-user token leakage
- [x] `BackendOrchestratorRestClient.kt`, `AssistantTurnOutcome.kt`, `AssistantTurnCoordinator.kt`, `MainActivity.kt`, `ProactivePowerButtonSession.kt`, and `QuickAssistOverlayActivity.kt` raise `readTimeout` to `90s` (`writeTimeout = 30s`), separate `401` vs `403` errors, auto-retry `403` once with `previousInteractionId = null` (`session_expired_retry`), and clear stale `previousInteractionId` on persistent `403`
- [x] `AppUpdateInfoResponse.kt`, `AppUpdatePolicy.kt`, `AppUpdateInstaller.kt`, `SetupScreen.kt`, `MainActivity.kt`, `AndroidManifest.xml`, `res/xml/file_paths.xml`, and `deploy/gcp/publish_apk.ps1` deliver **Пульт -> Обновление приложения** (SHA-256 verification, `ACTION_MANAGE_UNKNOWN_APP_SOURCES` permission flow with auto-resume in `onResume()`, and `FileProvider` install intent)
- **Verification (2026-11-30):** Backend `ruff check .` clean, `pytest -q` **518 passed, 149 skipped** (`test_app_releases.py` + `test_app_structure.py`), `check_token_budget` unchanged (`2000 <= 2040`, `6709 <= 6760`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**228 passed, 0 failed, 0 skipped** across `34` JUnit files including `DeviceTokenPolicyTest`, `AppUpdatePolicyTest`, `BackendOrchestratorRestClientTest`); GCP rollout `530c192e6dd23ca015aa6563ddf1286316f0da17` (`rollback-P67-530c192`, `verify_live.py` exit `0`), universal OTA APK published (`64f2c4db39206294955fa276b07b39f8db91f675`, `39268105` bytes, `sha256=7f13734572541a730c64c3b7fdc9ec589555395332ea5bc8c7c52753cbbed9f3`, V2 cert the shared signing keystore), and final bootstrap APKs verified for a beta tester device (`39268157` bytes, `SHA-256 9F8DE54F6FB707360A453E51C055FF949100943125E82D7822546DF02D79F657`) and Owner (`39268157` bytes, `SHA-256 F2FF9C1DB7E0970E726D314F2703F5E11C615BE5988614C580C37FB5BC6FEDE5`).

### P-68 — Prune orphan/foreign local alarms on overview sync & token switch · done
- **Scope:** Stop stale/foreign task notifications (`Advanced Strategic Management`, `Derivatives`) from lingering in Android's `AlarmManager` / `AlarmLedger` after switching accounts or when server tasks are absent/terminal, and distribute via live GCP self-hosted OTA (`versionCode = 3`, `2026.11.3`).
- **Depends on:** `P-67`
- **Acceptance criteria:**
- [x] `AlarmCoordinator.listAlarms()` + `cancelAll()` and `EscalationAlarmScheduler.listAlarms()` + `cancelAll()` clear `AlarmLedger`, cancel all local alarm registrations, dismiss posted notifications (`NotificationManager.cancelAll()`), and clean orphaned audio files resiliently even if individual platform cancels throw
- [x] `TodayTaskAlarmSync.findOrphanTaskIds()` and `sync()` cancel any non-timer `StoredAlarm` (`timerSeconds == null`) absent from the active server `tasks/overview` list while preserving active/overdue server tasks and local countdown timers
- [x] `DeviceTokenPolicy.didTokenChange()` + `AppConfig.init()` detect switching from one non-blank `DEVICE_API_TOKEN` to another and trigger `EscalationAlarmScheduler.cancelAll()` asynchronously from `ProactiveApplication.onCreate()`
- [x] `versionCode = 3` / `versionName = "2026.11.3"` bumped, unit tests added across `DeviceTokenPolicyTest`, `TodayTaskAlarmSyncTest`, and `AlarmCoordinatorTest`, and universal OTA APK published to live GCP via `publish_apk.ps1`
- **Verification (2026-12-01):** a beta tester device Postgres DB verified clean (`ПЛАН 0`, zero owner tasks in `00000000-0000-0000-0000-000000000002`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**231 passed, 0 failed, 0 skipped** across `34` JUnit files, commit `b6a22be1bf05a76bfc5f05dc0bccd695df5e433e`); live universal OTA `versionCode = 3` (`2026.11.3`) published via `deploy/gcp/publish_apk.ps1` (`39284841` bytes, `sha256=f47a074af8498fc24918cec5dac41999a997e3fb1bed239b4025e70c258f28f2`, V2 cert the shared signing keystore, live `GET /api/v1/system/app-update` verified `available=true`).

### P-69 — Auto-release escalation lock on closed/expired server tasks & add custom typed snooze minutes · done
- **Scope:** Fix a beta tester device's lock-screen deadlock (`10:31–10:32 JST` `HTTP 409` when acting on an already closed/expired task inside `FullScreenLockActivity` where `Back` is blocked) and add a typed custom-minutes snooze (`1..240` min) option on `FullScreenEscalationLockScreen` (`versionCode = 4`, `2026.11.4`).
- **Depends on:** `P-68`
- **Acceptance criteria:**
  - [x] `LockScreenActionPolicy.kt` defines pure helpers for `MIN_SNOOZE_MINUTES = 1`..`MAX_SNOOZE_MINUTES = 240` parsing (`parseCustomSnoozeMinutes`), immediate `404` classification (`isImmediatelyMissingFailure`), `409` verification classification (`shouldVerifyClosureAfterFailure`), and server task closure checks (`isTaskStaleOrClosedOnServer`: task missing or in `completed`/`cancelled`/`failed_abandoned`)
  - [x] `FullScreenLockActivity.kt` runs `releaseIfClosedOnServer` on `404`/`409` action failures (`start`/`snooze`/`complete`) and silently in `onResume()` via `fetchTasksOverview()`, calling `releaseLockAndFinish(cancelActiveAlarm = true)` (and cancelling via `cancelForTask` when `generation == null`) once server absence/terminal status is confirmed while keeping `setShowWhenLocked`, `setTurnScreenOn`, and `OnBackPressedCallback` intact for active tasks; Live voice `TaskCompleted`/`TaskCancelled` also releases non-`study_exam` hard-lock tasks once server-confirmed
  - [x] `FullScreenEscalationLockScreen.kt` adds `.imePadding()` and an expandable `"Перенести на другое время"` custom minutes (`1–240`) input card (`SnoozeActionsBlock`) right below `"Перенести на 15 минут"`, generalized through `snoozeCurrentTask(minutes: Int)` -> `POST /api/v1/tasks/{id}/snooze`
  - [x] `versionCode = 4` / `versionName = "2026.11.4"` bumped, unit tests added in `LockScreenActionPolicyTest.kt`, and universal OTA APK published to live GCP via `publish_apk.ps1`
- **Verification (2026-12-02):** Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**236 passed, 0 failed, 0 skipped** across `35` JUnit XML files including `LockScreenActionPolicyTest`, commit `d6ad783ca94b69cffc6e5cd9a5340ea14abde275`); live universal OTA `versionCode = 4` (`2026.11.4`) published via `deploy/gcp/publish_apk.ps1` (`39317609` bytes, `sha256=a451748b1ce7cc4b218a86d85cae52c0dbaeeb96b60053105eaa2a22dfd5f9c2`, V2 cert the shared signing keystore, live `GET /api/v1/system/app-update` verified `available=true`). Backend unchanged (`530c192`; `SnoozeTaskRequest` already accepts `1..240`).

### P-70 — Personal Wallet & Expense Tracking Base (`manage_finance` tool, multi-currency FX & «Бюджет» tab) · done
- **Scope:** Stage 1 of owner's personal finance & expense tracker designed around zero-friction voice/receipt-photo capture, automatic debit/credit categorization by Gemini, free daily multi-currency FX conversion, and an uncluttered Focus **«Бюджет»** tab (`versionCode = 5`, `2026.11.5`).
- **Depends on:** `P-69`
- **Acceptance criteria:**
  - [x] Append-only migration `backend/migrations/024_finance_wallet.sql` (`finance_settings`, `finance_transactions`, `finance_fx_rates`) keeps `0` prompt tokens at rest; `MemoryRepository` adds owner-scoped wallet CRUD, FX cache, latest-tx voice lookup (`48h`), and historical `base_amount` reconversion on base-currency switch
  - [x] `backend/app/services/finance.py` implements fixed 9-debit / 4-credit category sets, spoken/ISO currency alias normalization, keyless daily FX (`open.er-api.com` -> `fawaz` CDN -> 24h DB cache -> static offline fallback), hybrid hero balance (`budget_limit` surplus/overspend + `daily_safe_pace_base` vs `net_balance`), and local week/month windows
  - [x] Single compact Orchestrator tool `manage_finance` (`log` incl. `receipt_photo` auto-source, `summary`, `set_limit`, `update`, `delete` by UUID or latest fallback) wired across `schemas/tools.py`, `prompts.py`, `services/tools.py`, `api/contracts.py`, `api/finance.py` (`/api/v1/finance/{overview,transactions,settings}`), `main.py`, Android `LiveToolAction` / `LiveActionFormatter` / `AssistantTurnCoordinator` / `FullScreenLockActivity`, and `BaseProactiveMcpAppFunctionService.manage_finance` (`ADR-097`)
  - [x] Android adds 5th bottom tab **«Бюджет»** (`AppNavDestination.WALLET`, `AppIcons.Wallet`, `StyleNavigationBar`), renames AI cost analytics to **«Расход ИИ / API»**, and ships `FinanceWalletScreen`, `FinanceTransactionSheet`, `FinanceSettingsSheet`, and `FinanceFormatter` (`versionCode = 5`, `2026.11.5`)
- **Verification (2026-12-02):** Backend `python -m scripts.check_token_budget` (`2040/7135`), `ruff check .` clean, non-DB `pytest -q` **525 passed, 149 skipped** (`test_finance.py`, `test_migrations.py`, `test_tools.py`, `test_function_parameters.py`, `test_app_structure.py`, `test_usage.py`); Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**241 passed, 0 failed, 0 skipped** across `36` JUnit XML files including `FinanceFormatterTest`, `LiveProtocolTest`, `BackendOrchestratorRestClientTest`); live GCP deploy `4ae03d660923024cf6addb9b50d5ef9ad188e5a6` (`rollback-P70-tz-4ae03d6`, `entrypoint_migrations_done duration_ms=2347`, `verify_live.py` exit `0`, zero-LLM live `401`/CRUD/FX smoke `open_er_api` `$10 -> ¥1604.0` cleaned to `0`), and live universal OTA `versionCode = 5` (`40075193` bytes, `sha256=eba285c1c045995e3a318cddfe3c623b5f72cacf17566d2632afdf0737e13a72`, V2 cert the shared signing keystore) verified cleanly via `publish_apk.ps1`.

### P-71 — Plan/Trip Budget Envelopes & 03:00 Nightly Archivist Financial Coach · todo
- **Scope:** Stage 2 of the Personal Wallet (`P-70` follow-up): dated **«Планы / Поездки»** budget envelopes optionally linked to tasks (`tasks_state_machine`), automatic header reserve deduction (`reserved_plans_base`), date/location auto-attribution when logging expenses during a trip, and an opt-in 03:00 Nightly Archivist short friendly financial coach card stored in 0-token `finance_insights` (controlled by `finance_settings.nightly_advice_enabled`).
- **Depends on:** `P-70`
- **Acceptance criteria:**
  - [ ] Append-only migration `025_finance_envelopes_and_insights.sql` (`finance_plan_budgets`, nullable `plan_budget_id` FK on `finance_transactions`, and 0-token `finance_insights`)
  - [ ] Plan/trip envelope CRUD (`/api/v1/finance/plans`) + `manage_finance` `plan_*` actions, automatic deduction of active future plan reserves into `reserved_plans_base` / `hero_amount_base`, and subtle budget pill inside `TaskDetailSheet` for linked tasks
  - [ ] Opt-in 03:00 step in `backend/app/workers/archivist.py` running `gemini-4-hydrogen` structured brief output ONLY when `nightly_advice_enabled = TRUE` and past-24h financial activity exists, surfaced as a dismissible card on `FinanceWalletScreen`

### P-72 — LLM Latency Reduction, PC Tray Primary Server (Tailscale Funnel + GCP DB SSH Tunnel) & Adaptive Routing · done
- **Scope:** Cut Orchestrator multi-round latency (`14.7–29.7s` -> single-round `6.4–8.5s`), add dual-instance `PC Primary -> GCP Fallback` infrastructure (`deploy/pc/`, Tailscale Funnel public HTTPS/WSS `https://your-pc.ts.net`, self-healing OpenSSH tunnel to single GCP PostgreSQL, Windows tray supervisor + logon autostart), and ship Android adaptive router + **Пульт** control card (`versionCode = 6`, `2026.11.6`, `ADR-098`).
- **Depends on:** `P-70`
- **Acceptance criteria:**
  - [x] `Settings` adds `server_node_id`, `orchestrator_thinking_level="low"`, `question_thinking_level="low"`, `orchestrator_fast_confirm_enabled=True`, and `db_pool_min_size`/`db_pool_max_size`; `/healthz` and `/api/v1/system/status` expose `node`
  - [x] `backend/app/services/fast_confirm.py`, `backend/app/api/orchestrator.py`, `backend/app/services/usage_ledger.py`, and `backend/app/services/tools.py` eliminate redundant Round 2/3 LLM hops via `fast:` deterministic confirmations & `answer_question` short-circuit, execute same-round calls via `asyncio.gather`, parallelize `manage_finance(log)` pre-reads, and defer usage ledger / fast-interaction writes to `BackgroundTasks`
  - [x] `deploy/pc/` implements `sync_env_from_gcp.ps1`, `pc_server_runner.py`, UTF-8 BOM WinForms `tray_app.ps1`, `start_tray_hidden.vbs`, and Startup `.lnk` autostart with `SERVER_NODE_ID=pc` and cron workers disabled on PC
  - [x] Android adds `BackendRoutePolicy`, `AdaptiveBackendRouter`, failover-safe `BackendOrchestratorRestClient`, WebSocket fallback in `GeminiLiveAudioClient` + `LiveClientProvider`, GCP-pinned OTA downloads, and **«Сервер и маршрутизация»** in `SetupScreen.kt` (`versionCode = 6`, `2026.11.6`)
- **Verification (2026-12-02):** `python -m scripts.check_token_budget` (`2062 <= 2090`, `7157 <= 7190`), `ruff check . ..\deploy\pc\pc_server_runner.py` clean, `pytest -q` **530 passed, 149 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**246 passed, 0 failed, 0 skipped** across `37` JUnit XML files including `BackendRoutePolicyTest`, `BackendOrchestratorRestClientTest`, `LiveSocketClientTest`); live GCP deploy `6d0a3e11879b0fe3380a7227ad9b685f849050e5` (`verify_live.py` exit `0`, `/healthz` `{"status":"ok","node":"gcp"}`, warm turn `6438 ms`); persistent PC tray running (`tunnel_ok=true`, `api_ok=true`, `funnel_ok=true`, external `https://your-pc.ts.net/healthz` -> `200 {"status":"ok","node":"pc"}`, warm turn `8484 ms` = `6579 ms` LLM + `1609 ms` DB tool); live universal OTA `versionCode = 6` (`2026.11.6`, `40564573` bytes, `sha256=3887cc1aa8b1ef8c4757a5b4022f8481197964315199d5d06221ab4947db5ba4`).

### P-73 — Migrate Orchestrator & Questions to `models.generate_content`, 7-day `<UPCOMING_WEEK>` Preview & 1-RTT SQL · done
- **Scope:** Eliminate the `Interactions API` `store=True` overhead (`4.5–5.8s` + `0` cached tokens per round) and unnecessary 2-round weekly schedule calls (`13.58s` measured on `"какие у меня планы на неделю"`) without template hacks (`ADR-099`): route Orchestrator and Questions through `client.aio.models.generate_content`, add a bounded `<= 4`-turn server session cache/DB column (`025_orchestrator_turn_memory.sql`), fetch `(persona, 36h slice, <UPCOMING_WEEK>)` in 1 SQL RTT, and collapse `list_schedule_range()` to 1 SQL RTT.
- **Depends on:** `P-72`
- **Acceptance criteria:**
  - [x] Append-only migration `025_orchestrator_turn_memory.sql` adds `turn_history JSONB` on `orchestrator_sessions`; `runtime.py` + `repository.py` store at most 4 compact `{u, a}` pairs (RAM + background DB upsert, 0 tool JSONs)
  - [x] `services/llm.py` + `usage_ledger.py` implement `create_generate_content_interaction`, `extract_generate_content_usage` (`None -> 0` cached normalization), `part.thought` filtering, verbatim `raw_model_content` (`thought_signature`) forwarding, and LRU-cached `FunctionDeclaration` conversion
  - [x] `repository.py` + `prompts.py` add 1-RTT `get_orchestrator_turn_context()` (`<UPCOMING_WEEK>` `(36h..7d]` recurring projection deduplicated against concrete/cancelled rows, capped at 45 lines) and 1-RTT `list_schedule_range()`
  - [x] `api/orchestrator.py` and `services/questions.py` execute through `create_generate_content_interaction`, unit/fake tests cover thought filtering, session capping, verbatim `thought_signature`, 7-day projection, and 1-RTT SQL
- **Verification (2026-12-02):** `python -m scripts.check_token_budget` (`2069 <= 2090`, `7165 <= 7190`), `ruff check . ..\deploy\pc\pc_server_runner.py` clean, `pytest -q` **536 passed, 149 skipped** (including `tests/test_generate_content_fast_path.py`).

### P-74 — Custom Multimodal Attachments (Photos, PDF, DOCX, Text) in Overlay & In-App Assistant · done
- **Scope:** Allow attaching custom user photos, PDFs, DOCX, and UTF-8 text documents (`<= 4` items, `<= 6 MB` total raw bytes) alongside or instead of the screen screenshot across all three assistant entry points (`ProactivePowerButtonSession`, `QuickAssistOverlayActivity`, and `MainActivity` `AssistantHomeScreen`), with full backward compatibility for legacy single-image `image_base64`/`image_mime_type` payloads (`ADR-100`).
- **Depends on:** `P-73`
- **Acceptance criteria:**
  - [x] `backend/app/schemas/attachments.py`, `contracts.py`, `api/questions.py`, `services/llm.py`, `services/questions.py`, `api/orchestrator.py`, `services/tools.py`, and `usage_ledger.py` support `attachments: list[TurnAttachmentRequest] | None` (images, `application/pdf` with `%PDF-` header check, strict UTF-8 text/md/csv/json), keep legacy single-image requests unchanged, pass PDFs/images via `Part.from_bytes` + decoded text via `<ATTACHED_FILE>` + optional `<ATTACHED_FILES>` manifest, mark PDF/image receipt logs in `manage_finance`, and keep session history and logs free of binary/file data
  - [x] `TurnAttachmentRequest`, `ComposerAttachment`, `AttachmentEncoder` (bounded image scaling + `<= 320px` UI thumbs, PDF header check, UTF-8 text validation, zip-bomb-bounded `word/document.xml` DOCX extraction -> `text/plain`), `AssistOverlayHandoff`, `AndroidVoiceTurnClient`, `BackendOrchestratorRestClient`, and `AssistantTurnCoordinator` handle up to 4 attachments cleanly
  - [x] Focus-only inline `AnimatedVisibility` attachment strip (`Фото`, `Файл / PDF`, `Экран`) and horizontal `LazyRow` preview/file tray work seamlessly across `MainActivity`, `QuickAssistOverlayActivity`, and `ProactivePowerButtonSession` (preserving draft text, captured screen screenshot, and session state across overlay -> picker handoff), bumped `versionCode = 7` (`2026.11.7`)
  - [x] Backend (`test_multimodal.py`, `test_app_structure.py`) and Android (`AttachmentEncoderTest.kt`, `BackendOrchestratorRestClientTest.kt`) unit tests verify validation, bounds, DOCX extraction, handoff lifecycle, REST serialization, and SDK part assembly
- **Verification (2026-12-03):** Backend `check_token_budget` (`2069 <= 2090`, `7165 <= 7190`), `ruff check .` clean, `pytest -q` **540 passed, 149 skipped**; Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` clean (**252 passed, 0 failed, 0 skipped** across `38` JUnit XML files including `AttachmentEncoderTest` and `BackendOrchestratorRestClientTest`).

## Session log

| 2026-12-03 | Antigravity | P-74 Add custom user attachments (photos, PDF, DOCX, text) across overlay & in-app assistant | Extended backend multimodal schema (`schemas/attachments.py`, `contracts.py`, `api/questions.py`, `services/llm.py`, `orchestrator.py`, `services/questions.py`, `tools.py`, `usage_ledger.py`) with backward-compatible `attachments` list (`<= 4` items, `<= 6 MB`, magic-byte/UTF-8 checks, zero binary logging or session bloat, `receipt_photo` PDF support; `ADR-100`). Added Android `ComposerAttachment`, `AttachmentEncoder` (bounded gallery compression, PDF, zip-guarded DOCX->text, UTF-8 text), `AssistOverlayHandoff` (`ProactivePowerButtonSession` <-> `QuickAssistOverlayActivity`), multi-picker (`PickMultipleVisualMedia(4)` + `OpenMultipleDocuments`), and Focus inline Paperclip strip + horizontal `LazyRow` tray in `AssistantComposerCard` (`MainActivity`, `QuickAssistOverlayActivity`, `PowerButtonVoiceOverlaySheet`), bumped `versionCode = 7` (`2026.11.7`). Fixed pre-existing midnight date assertion in `test_fast_confirm.py` and updated `test_app_structure.py` + `test_multimodal.py`. Verified backend `check_token_budget` (`2069/7165`), `ruff` clean, `pytest -q` (**540 passed, 149 skipped**), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**252 passed, 0 failed, 0 skipped** across `38` JUnit files). |
| 2026-12-02 | Antigravity | P-73 Migrate Orchestrator & Questions to `models.generate_content`, 7d preview & 1-RTT SQL | Diagnosed `13.58s` (`$0.0353`, `0` cached) weekly schedule turn via live `gemini-4-hydrogen (low)` probes (`Interactions` `4.5–5.8s`/round & `0%` cache vs `generate_content` `2.86–3.03s` & `74.6%` implicit cache). Migrated `orchestrator.py` & `questions.py` to `create_generate_content_interaction` (`llm.py`, `usage_ledger.py`) with `part.thought` filtering, verbatim `raw_model_content` preservation, bounded 4-turn server session history (`025_orchestrator_turn_memory.sql`, `runtime.py`, `repository.py`), 1-RTT `get_orchestrator_turn_context()` feeding `<UPCOMING_WEEK>` `(36h..7d]` into dynamic `input`, and 1-RTT `list_schedule_range()` (`ADR-099`). Updated `fakes.py` and 7 test files + added `test_generate_content_fast_path.py`. Verified `check_token_budget` (`2069/7165`), `ruff` clean, and `pytest -q` (**536 passed, 149 skipped**). |
| 2026-12-02 | Antigravity | P-72 Add LLM latency optimization, PC tray server & adaptive PC -> GCP routing | Eliminated 2-3x redundant Orchestrator rounds via `orchestrator_thinking_level="low"`, `question_thinking_level="low"`, `fast_confirm.py` (`fast:` prefix + `<PREVIOUS_TURN>` session carry-over, `answer_question` short-circuit, clean single-round mutation confirmations), `asyncio.gather` parallel tool calls, deferred `BackgroundTasks` usage-ledger persistence, and parallel `manage_finance(log)` pre-reads (`commits 1ba86b9`, `6d0a3e1`, `ADR-098`). Added `deploy/pc/` Windows tray supervisor (`pc_server_runner.py`, UTF-8 BOM WinForms `tray_app.ps1`, `start_tray_hidden.vbs`, `sync_env_from_gcp.ps1`, Startup `.lnk` autostart) running `SERVER_NODE_ID=pc` over self-healing OpenSSH GCP DB tunnel (`127.0.0.1:15432 -> 172.18.0.2:5432`) and Tailscale Funnel (`https://your-pc.ts.net`), plus Android `BackendRoutePolicy`, `AdaptiveBackendRouter`, `BackendOrchestratorRestClient` pre-connect failover (no duplicate POST replays on read timeout), `GeminiLiveAudioClient` WS fallback, and **«Сервер и маршрутизация»** card in `SetupScreen`. Verified backend `ruff` + `530 passed, 149 skipped`, `check_token_budget` (`2062/7157`), Android `246 passed, 0 failed` (`37` JUnit files), live GCP `6d0a3e1` (`verify_live.py` exit `0`, turn `6438 ms`), live external PC Funnel `https://your-pc.ts.net/healthz` `200 {"status":"ok","node":"pc"}` (`8484 ms` turn with `1609 ms` Tokyo->Oregon DB tool vs `14.7–29.7s` prior), and universal OTA `versionCode = 6` (`2026.11.6`, `40564573` bytes, `sha256=3887cc1aa8b1ef8c4757a5b4022f8481197964315199d5d06221ab4947db5ba4`). |
| 2026-12-02 | Antigravity | P-70 Add Personal Wallet & Expense Tracking Base (Stage 1) | Implemented owner's Personal Wallet Stage 1 (`ADR-097`, commits `e90bc8a`, `4ae03d6`): 0-token Postgres schema `024_finance_wallet.sql`, keyless daily multi-currency FX (`open.er-api.com` + `fawaz` CDN + 24h DB cache + offline static fallback) with historical base-currency reconversion, unified `manage_finance` tool (`log` with `receipt_photo` auto-detection, `summary`, `set_limit`, `update`/`delete` on explicit UUID or latest 48h entry), REST API `/api/v1/finance/{overview,transactions,settings}`, Android `manage_finance` AppFunction & Live parity, AI cost screen rename (`«Расход ИИ / API»`), and 5th Focus bottom tab **«Бюджет»** (`FinanceWalletScreen`, `FinanceTransactionSheet`, `FinanceSettingsSheet`, `FinanceFormatter`). Caught and fixed missing `get_question_timezone` call on live smoke test before final deploy. Verified `check_token_budget` (`2040 <= 2090`, `7135 <= 7190`), backend `ruff` + `pytest -q` (**525 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**241 passed, 0 failed, 0 skipped** across `36` JUnit files), live GCP deploy `4ae03d660923024cf6addb9b50d5ef9ad188e5a6` (`rollback-P70-tz-4ae03d6`, `duration_ms=2347`, `verify_live.py` exit `0`, zero-LLM FX smoke `$10 USD -> ¥1604.0 JPY` via `open_er_api`), and live universal OTA `versionCode = 5` (`2026.11.5`, `40075193` bytes, `sha256=eba285c1c045995e3a318cddfe3c623b5f72cacf17566d2632afdf0737e13a72`). Queued Stage 2 as `P-71`. |
| 2026-12-02 | Antigravity | P-69 Release escalation lock on closed server tasks & add custom snooze minutes | Diagnosed a beta tester device's lock-screen deadlock (`01:31–01:32 UTC` / `10:31–10:32 JST` `rest_client/http_409` on `"Будильник на 09:00"`): `start_task_record`/`snooze_task_record` returned `409 task_already_closed` after the task closed/expired, while `FullScreenLockActivity` only displayed the error and kept `OnBackPressedCallback` blocking exit. Added `LockScreenActionPolicy.kt`, `releaseIfClosedOnServer` closure checks in `start`/`snooze`/`complete` `404`/`409` failures and `onResume()` (`ADR-096`), non-`study_exam` voice `TaskCompleted`/`TaskCancelled` release, `snoozeCurrentTask(minutes: Int)`, and expandable `"Перенести на другое время"` (`1–240` min) Compose card with `.imePadding()` in `FullScreenEscalationLockScreen.kt`. Bumped `versionCode = 4` (`2026.11.4`), added `LockScreenActionPolicyTest.kt`, verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**236 passed, 0 failed, 0 skipped** across `35` JUnit files, `d6ad783`), and published universal OTA `versionCode = 4` (`39317609` bytes, `sha256=a451748b1ce7cc4b218a86d85cae52c0dbaeeb96b60053105eaa2a22dfd5f9c2`) live to GCP via `publish_apk.ps1`. |
| 2026-12-01 | Antigravity | P-68 Prune orphan local alarms on overview sync & token switch | Diagnosed leaked notifications on a beta tester device (`Advanced Strategic Management`, `Derivatives`): tester's Postgres DB contained zero owner tasks (`ПЛАН 0`), but yesterday's accidental `owner-debug.apk` run had scheduled owner alarms locally while `TodayTaskAlarmSync.sync()` never cancelled stored alarms missing from `tasks/overview`, and `AppConfig.init()` did not purge alarms when switching tokens. Added `listAlarms`/`cancelAll` (`AlarmCoordinator.kt`, `EscalationAlarmScheduler.kt`), orphan non-timer pruning (`TodayTaskAlarmSync.findOrphanTaskIds`), token-switch purge (`DeviceTokenPolicy.didTokenChange`, `AppConfig.init`, `ProactiveApplication`), bumped `versionCode = 3` (`2026.11.3`), added tests (`DeviceTokenPolicyTest`, `TodayTaskAlarmSyncTest`, `AlarmCoordinatorTest`), verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**231 passed, 0 failed, 0 skipped** across `34` JUnit files, `b6a22be`), and published universal OTA `versionCode = 3` (`39284841` bytes, `sha256=f47a074af8498fc24918cec5dac41999a997e3fb1bed239b4025e70c258f28f2`) directly to GCP via `publish_apk.ps1`. |
| 2026-11-30 | Antigravity | P-67 Fix expired 403 retry, 90s photo timeout, persistent device token & self-hosted manual APK updater | Diagnosed both live incidents (GCP API remained healthy with 0 OOMs: beta tester hit `HTTP 403` on expired `previous_interaction_id`, owner multimodal screenshot turn took `51s` against Android's `40s` `readTimeout`). Added streaming APK release storage/endpoints (`backend/app/services/app_releases.py`, `GET /api/v1/system/app-update{,/apk}`, `PUT /internal/app-releases/android`, `deploy/gcp/publish_apk.ps1`), persistent per-device `SharedPreferences("device_auth_v1")` token storage (`DeviceTokenPolicy.kt`, `-PuniversalOta=true`), `90s` `readTimeout` + `403` auto-retry in a fresh session, and **Пульт -> Обновление приложения** (`AppUpdatePolicy`, `AppUpdateInstaller`). Verified with backend `ruff` + `518 passed, 149 skipped`, Android `228 passed, 0 failed` (`34` JUnit files), live GCP deploy `530c192e6dd23ca015aa6563ddf1286316f0da17`, live universal OTA publish `64f2c4db39206294955fa276b07b39f8db91f675` (`version_code=2`), and rebuilt one-time bootstrap APKs. |
| 2026-11-30 | Antigravity | P-66 Lock-screen reschedule promotion & app-usage backfill | Fixed both live bugs reported on an Android 17 test phone (`ADR-093`, commit `7920141`): wired `locked_task_id` into Live `ToolContext`, auto-promoted lock-targeted `reschedule_task(mode="shift")` to `mode="bargain"` with default `"Минимум 15 минут фокуса в HH:MM"` (`fullscreen_lock`, `resistance_delta=0`) and blocked lock-targeted schedule `update_task`, while adding Android `AppUsageSyncPolicy` (`osGranted && !hasExplicitPreference` auto-consent, 7-day initial backfill, Xiaomi/POCO launcher exclusions, `clampStartMs`, isolated error handling, and prominent CTA/hint). Verified backend `ruff` clean, `check_token_budget` (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` (**517 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**224 passed, 0 failed, 0 skipped** across `32` JUnit files), live GCP rollout `7920141c9aad3aa38b0d427edf717f01cc537ed5` (`rollback-P66-7920141`, `UP_ELAPSED_SEC=110`, `verify_live.py` exit `0`), and rebuilt owner `owner-debug.apk` (`apksigner` V2 verified; beta tester APK left untouched at `71b36b9`). |
| 2026-11-30 | Antigravity | P-65 Local task note attachments & inline media previews | Added private on-device task attachment store (`TaskAttachmentItem.kt`, `TaskAttachmentStore.kt`, `50 MB`/`12` caps, atomic `index.json`, path-traversal protection), `FileProvider` (`file_paths.xml`, `AndroidManifest.xml`), `TaskAttachmentMedia.kt` (`ImageDecoder`/`MediaMetadataRetriever` previews + external viewer), `AppIcons.Paperclip`/`FileDoc`, inline gallery + `PickMultipleVisualMedia`/`OpenMultipleDocuments` + fullscreen image viewer in `TaskDetailSheet.kt`, and `TaskAttachmentStoreTest.kt` (`ADR-092`, commit `71b36b9`). Verified Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**220 passed, 0 failed, 0 skipped** across `31` JUnit files) and `apksigner` V2 verification. |
| 2026-11-29 | Antigravity | P-64 Friend tester build & durable telemetry | Added migration `023_client_diagnostic_events.sql`, fail-open Postgres persistence on `/api/v1/diagnostics/client-events`, `GET /internal/testers/{user_id}/report`, persona-aware `lookup_place_info` default (`tools.py`), `deploy/gcp/read_tester_report.py`, crash-safe Android `ClientDiagnosticsReporter` disk queue (`SharedPreferences` synchronous `commit()` + `1500ms` upload + launch retry), and `-PdevicePropertiesFile` Gradle override (`ADR-091`, commit `1420d9b`). Verified backend `ruff` clean, `check_token_budget` (`2000/6709`), `pytest -q` (**515 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**216 passed, 0 failed, 0 skipped** across `30` JUnit files), live GCP rollout `1420d9b` (`rollback-P64-1420d9b`, `UP_ELAPSED_SEC=89`, `duration_ms=3221`), isolated beta tester provisioning (`weekly_anchors=[]`), `read_tester_report.py --summary`, and distinct tester APK (`apksigner` V2 verified). |
| 2026-11-29 | Antigravity | P-63 Opt-in Android screen time / app usage statistics | Added zero-token migration `022_app_usage_activity.sql`, `services/app_usage.py`, `repository.py`, `extra="forbid"` schemas in `contracts.py`, and REST routes `/api/v1/analytics/app-usage/{sync,summary,DELETE}` (`analytics.py`, `test_app_usage.py`), plus Android `PACKAGE_USAGE_STATS` manifest/queries, `AppUsageConsentStore` (`default=false` + `collectionFloorMs` replay guard), `AppUsageAggregator` + `AndroidAppUsageCollector`, `AppUsageScreen` (`Экранное время` inside **Пульт**), `BackendOrchestratorRestClient`, `MainActivity` throttled auto-sync/controls, `AppUsageAggregatorTest`, and REST client test (`ADR-090`, commit `95e406b`). Verified backend `ruff` clean, `check_token_budget` (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` (**512 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**213 passed, 0 failed, 0 skipped** across `29` JUnit files), live GCP rollout `95e406b` (`rollback-P63-95e406b`, `UP_ELAPSED_SEC=85`, `duration_ms=3341`, `verify_live.py` exit `0`, zero-LLM live `sync -> summary -> delete -> summary` verified), and USB install on an Android 17 test phone. |
| 2026-11-29 | Antigravity | P-62 Turn-grouped analytics history with prompt/reply previews & tool details | Added migration `021_llm_usage_turn_details.sql` (`input_preview`, `output_preview`, `tool_details`, `idx_llm_usage_events_user_request`), sanitized/binary-stripped capture across `llm.py`/`orchestrator.py`/`questions.py`/`web_tools.py`/`tts.py`/`embeddings.py`/`study.py`/`subagent.py`/`archivist.py`/`homework.py` plus per-turn `f"{live_session_id}:t{seq}"` scoping in `live.py`, `group_usage_turns` + `GET /api/v1/analytics/usage/turns`, and Android `UsageTurnCard`/`ToolDetailBox`/`StepDetailBox` in `UsageAnalyticsScreen.kt` (`ADR-089`, commit `49615e3`). Verified backend `ruff` clean, `check_token_budget` (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` (**510 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**210 passed, 0 failed, 0 skipped**), and live GCP rollout `49615e3` (`rollback-P62-49615e3`, `UP_ELAPSED_SEC=150`, `duration_ms=45590`, `verify_live.py` exit `0`, `/api/v1/analytics/usage/turns` `[401, 200]`, `total_count=2`, `step_count=3`). |
| 2026-11-29 | Antigravity | P-18 GCP-style usage/cost ledger & Focus analytics screen | Implemented zero-token Postgres ledger (`020_llm_usage_ledger.sql`), versioned Gemini API USD pricing (`2026-11-28-v1`), non-double-counting instrumentation across Interactions/TTS/Embeddings/Live/workers, `/api/v1/analytics/usage/{summary,history}` endpoints, and Android `UsageAnalyticsScreen` (`1ч`/`24ч`/`7д`/`30д`/`Период` DatePicker, Today/Month spend cards, KPI grid, interactive Canvas time-series chart, `Модели`/`Назначение`/`Инструменты` filters, paginated request history) under **Пульт → Аналитика и затраты** (`ADR-088`, commit `1aeb36e`). Verified backend `ruff` clean, `check_token_budget` (`2000 <= 2040`, `6709 <= 6760`), non-DB `pytest -q` (**507 passed, 149 skipped**), Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**210 passed, 0 failed, 0 skipped**), and live GCP rollout `1aeb36e` (`rollback-P18-1aeb36e`, `verify_live.py` exit `0`, analytics `[401, 200]`, `0` model calls). |
| 2026-11-29 | Antigravity | P-26 Cold API deployment readiness | Standardized LF `backend/docker-entrypoint.sh` startup timing logs, raised `HEALTHCHECK` & `docker-compose.prod.yml` `start_period` to `60s` (`retries: 6`), and updated `deploy/gcp/deploy_api.ps1` + `deploy/gcp/RELEASE.md` for bounded slow-start handling without false failure (`09a32e1`). Verified `test_config.py` (`16 passed`), `ruff` clean, and live GCP cold start on `1aeb36e` (`UP_ELAPSED_SEC=81`, `entrypoint_migrations_done duration_ms=3551`, `RESTARTS=0`, `HEALTH=healthy`). |
| 2026-11-28 | Antigravity | P-61 (autonomy, ISO date normalization & MET Norway weather fallback) | Added automatic `MET Norway (api.met.no)` fallback to `lookup_daily_weather_by_coords` (`weather.py`, `transit.py`) after live GCP check showed Open-Meteo TLS handshake timeout from `us-west1-b`; enforced unhinted proactive hours/transit checks across `prompts.py`, `schemas/tools.py` tool declarations, and `plan_commute` `hours_check_hint`; added `normalize_date_only_iso` across `ListScheduleArgs`/`PlanCommuteArgs`/`CommutePlanRequest` (fixing real probe timestamp validation failure), raised `max_tool_rounds` default from `5` to `8` (`config.py`, `.env.example`), updated `test_web_tools.py`/`test_usage.py` (`2000 <= 2040`, `6709 <= 6760`), verified `ruff` clean, non-DB `pytest -q` (**501 passed, 149 skipped**), and unhinted `gemini-4-hydrogen` probe (`lookup_place_info` + `search_web` + `list_schedule` validated cleanly). |
| 2026-11-28 | Antigravity | P-61 Core AI information & foresight tools | Fixed 4-vs-6 SQL param bug in `append_episodic_log` and added `list_schedule_range` + filtered `list_ideas` (`repository.py`); created `services/web_tools.py` with verified `google_maps` (`lookup_place_info`), `google_search` `web_search` (`search_web` with `max_output_tokens=1024` and leaked-query guard), and SSRF/redirect-protected `read_webpage`; added zero-LLM `lookup_daily_weather_by_coords` (`weather.py`) plus `day_of_week_ru`/`is_weekend_or_holiday`/`weather` in `transit.py`; wired `manage_ideas`, `list_schedule`, `lookup_place_info`, `search_web`, `read_webpage` across `schemas/tools.py`, `services/tools.py`, `api/live.py`, `prompts.py` (checking place hours before trips), Android (`AssistantTurnCoordinator.kt`, `LiveToolAction.kt`, `BaseProactiveMcpAppFunctionService.kt`, `LiveProtocolTest.kt`), `test_web_tools.py`, and SDK docs (`ADR-087`). Verified Ruff clean, `check_token_budget` (`1940 <= 1980`, `6546 <= 6650`), non-DB `pytest -q` (**498 passed, 149 skipped**), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`. |
| 2026-11-28 | Antigravity | P-60 Transit-aware commute planner | Built free hybrid Japan commute planner (`services/transit.py`, `ADR-086`) combining verified official JR East Dec 2026 Sakaori ⇄ Kofu local timetables, optional live ODPT `StationTimetable`/`TrainInformation`, OpenStreetMap Nominatim (`query_ja`) + OSRM foot routing (`haversine_fallback`), 0-token Postgres `saved_places` + `transit_timetable_cache` + `tasks_state_machine.location` (`019_saved_places_and_transit.sql`), previous-task university campus inference, REST `/api/v1/places` & `/api/v1/commute/plan`, Orchestrator `plan_commute`/`manage_saved_place` tools (`1895 <= 1930`, `6100 <= 6150`), and Android `@AppFunctionDeclaration` parity (`BaseProactiveMcpAppFunctionService.kt`). Verified backend Ruff clean (`All checks passed!`), non-DB `pytest -q` (**478 passed, 149 skipped**), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**205 passed, 0 failed, 0 skipped** across `27` JUnit files). |
| 2026-11-28 | Antigravity | P-59 (overlay IME follow-up) | Confirmed via `adb shell dumpsys window windows` on an Android 17 device that `VoiceInteractionSession` ran with `sim={state=unchanged adjust=pan}` under `EDGE_TO_EDGE_ENFORCED`, causing `ViewRootImpl` to pan above Gboard on top of Compose `imePaddingDp`; enforced `SOFT_INPUT_ADJUST_NOTHING or SOFT_INPUT_STATE_UNCHANGED` in `ProactivePowerButtonSession.applySoftInputMode()` across window config/show/attach/focus/text-tap hooks with `detachHostWindowListeners()` cleanup on `onDestroy` (`ADR-085`). Verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`, **205 passed, 0 failed, 0 skipped** across `27` JUnit files). |
| 2026-11-28 | Antigravity | P-59 Pauseable hybrid voice/text input & overlay IME inset fix | Added `DictationState.Phase.PAUSED`, pure `VoiceDraftComposer` hybrid draft reducer (voice->pause->type->voice and typing->voice without auto-sending until manual confirmation), and `900L` ms `stopFinalizeFallback` in `AndroidVoiceDictationClient`; fixed double-IME upward jump in voice overlay (`setDecorFitsSystemWindows(false)` + `SheetExpandLogic.computeOverlayBottomInsetsPx`/`computeOverlayTopInsetPx`); added `AppIcons.Pause` and Focus controls in `AssistantComposerCard` & `PowerButtonVoiceOverlaySheet` wired across `ProactivePowerButtonSession`, `MainActivity`/`AssistantHomeScreen`, and `QuickAssistOverlayActivity` plus `VoiceDraftComposerTest`, `SheetExpandLogicTest`, and `VoiceSessionLifecycleTest` (`ADR-085`). Verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`, **205 passed, 0 failed, 0 skipped** across `27` JUnit files). |
| 2026-11-28 | Antigravity | P-58 Focus-only UI lock, Task/Routine detail sheet & manual rescheduling | Locked UI style to `AppUiStyle.FOCUS` and hid theme picker in `SetupScreen`; added migration `018_task_agent_notes.sql` (0 prompt tokens at rest), backend `notes`/`agent_notes`/`location`/`created_at_local_iso` serialization, `PATCH /api/v1/tasks/{task_id}` manual editing/rescheduling (`AndroidAlarmDirective`), `CreateTaskArgs`/`UpdateTaskArgs` optional `notes` (`1843 <= 1850`, `5465 <= 5650`), and Focus `TaskDetailSheet`/`TaskDetailEditor` with routine `!isRoutine`-only creation date, quick reschedule, M3 date/time editor, and series cancel prompt (`ADR-084`). Verified backend Ruff clean (`All checks passed!`), non-DB `pytest -q` (**467 passed, 148 skipped**), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**196 passed, 0 failed, 0 skipped** across `26` JUnit files). |
| 2026-11-27 | Antigravity | P-57 Dedicated Ideas inbox ("Идеи") | Added migration `017_ideas_inbox.sql`, owner-scoped CRUD API (`/api/v1/ideas`), `save_idea` Orchestrator tool (`0` prompt tokens at rest; `prompt_char_div_4=1843 <= 1850`, `full_char_div_4=5395 <= 5650`), AppFunction/Live parity, 4-tab navigation across `Обсидиан`/`Фокус`/`Бумага`, and Android `IdeasScreen`/`IdeaEditorSheet`/`IdeasOrganizer` (`ADR-083`). Verified backend Ruff clean (`All checks passed!`), non-DB `pytest -q` (**465 passed, 147 skipped**), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**191 passed, 0 failed, 0 skipped** across `25` JUnit files). |
| 2026-11-27 | Antigravity | P-56 Cleanly reschedule `in_progress`, overdue & recently missed tasks | Updated `RescheduleTaskArgs` to accept `task_id` or `title` (`schemas/tools.py`), updated `prompts.py` rule 2 (`1843 <= 1850` / `5257 <= 5650`), updated `reschedule_task_record` and `update_task_record` (`repository.py`) to clear `check_in_at`, reset `in_progress`/`failed_abandoned` to `pending`/`snoozed` when rescheduling while keeping `in_progress` + `check_in_at` intact on metadata-only `update_task` edits, added `<= 48h` `failed_abandoned` title lookup (`allow_recent_missed`) plus closed/timer guards, updated `tools.py` `reschedule_task` dispatch/directive output (`ADR-082`), and added tests in `test_tools.py` & `test_task_lifecycle.py`. Verified Ruff clean (`All checks passed!`), `check_token_budget` (`1843 <= 1850`, `5257 <= 5650`), and non-DB `pytest -q` (**461 passed, 146 skipped**; local Docker Postgres stopped). |
| 2026-11-10 | Owner / Codex | P-18 | Recorded the requested future token/USD spending section with detailed per-model/purpose/time history, totals, versioned rates and explicit unknown/billing-credit distinctions. Told owner the phone can be disconnected; the next physical install/check will be requested when a concrete build is ready. |

| 2026-11-27 | Antigravity | P-55 Auto-anchor assistant routines in `recurring_schedules`, `every:Nd` intervals & series cancel | Extended `recurrence.py` (`every:Nd` day intervals `1..365`, Russian/English aliases including `через день` / `каждые N дней`, `anchor_date` window bounds), added `016_recurring_anchor_intervals.sql` (`anchor_date` column + safe promotion of existing active recurring tasks into `recurring_schedules`), updated `create_task_record`/`update_task_record` to auto-upsert active templates and materialize the 7-day Plan immediately, enabled unambiguous single-anchor title lookup in `_resolve_non_timer_task`, and added `cancel_series` across schemas, prompts, REST contracts, and `cancel_task_record` (`ADR-081`). Verified Ruff clean (`All checks passed!`), `check_token_budget` (`1832 <= 1850`, `5191 <= 5650`), and non-DB `pytest -q` (**459 passed, 145 skipped**; migration `016` and 7-day projection verified on live GCP Postgres). |

| 2026-11-27 | Antigravity | P-54 Fix 120Hz Plan scroll jank & eliminate phantom scroll-back-to-top shimmer | Diagnosed phantom scroll-to-top shimmer (`FleetingThinkingBar` inside `LazyColumn` remounting with non-null `flareKey`) and 120Hz scroll jank (`DayTimelineBlock` 120fps `rememberInfiniteTransition` in composition on all days, per-pixel `onGloballyPositioned` Snapshot writes, non-lazy whole-day items, repeated date parsing, nested `Surface`s, and `MainActivity` refresh-rate/organizer caching). Moved `FleetingThinkingBar` outside `LazyColumn` (`TodayTasksScreen.kt`, `SetupScreen.kt`), rewrote `DayTimelineBlock.kt` with `onPlaced` (`positionInParent`) and draw-phase-only animation reads, flattened future Plan days into `StaticTimelineEntryRow` lazy items, added `@Immutable` + precomputed display fields (`TaskExcuseEntry`, `TodayTaskItem`, `TasksOverviewResponse`, `TaskOverviewOrganizer`), replaced inner card `Surface`s / unnecessary `FlowRow`s, and hinted max `preferredRefreshRate` in `MainActivity.kt` (`ADR-080`). Verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**187 passed, 0 failed, 0 skipped** across `24` JUnit files). |

| 2026-11-27 | Antigravity | P-53 Declutter tab headers, Plan-first view with hidden History sheet, pull-to-refresh & distinct Calendar vs Scope controls | Decluttered `TasksHeader`, `AssistantHomeScreen`, and `SetupScreen` headers (keeping `setup_progress` for `OnboardingTest`) and removed `[X зад · Y рут]` badges from `PlanDayHeader`. Removed `TaskTabBar` from the primary Plan screen, added `AppIcons.History` (`AppIcons.kt`) + `TasksHistorySheet.kt` (`ModalBottomSheet` hiding `Готово`/`Пропущено` behind a quiet header button with a missed-item dot), replaced the manual Refresh button with Material3 `PullToRefreshBox`, and separated the open borderless `WeekdayFilterStrip` calendar ribbon from the enclosed 3-way `PlanScopeFilterRow` segmented track (`ADR-079`). Verified Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**187 passed, 0 failed, 0 skipped** across `24` JUnit files). |

| 2026-11-27 | Antigravity | P-52 Split Plan tasks vs routine, continuous outer timeline & traveling beacon animation | Classified routine items via `!task.recurrenceRule.isNullOrBlank()` (`TaskOverviewOrganizer.kt`, `HomeTaskSpotlight.kt`) and updated `"План"` buttons, headers, tab badges, and `"Все"` chip (`MainActivity.kt`, `AssistantHomeScreen.kt`, `TodayTasksScreen.kt`) to display non-routine task counts only alongside a `PlanScopeFilterRow` (`Все` / `Задачи` / `Рутина`) and visually distinct Задача vs Рутина cards (`AppIcons.Repeat`). Fixed `"Пропущено [N]"` tab truncation, retained Today's completed items inline in greyed-out state until midnight, replaced per-card inner rail lines with continuous outside-gutter timelines (`DayTimelineBlock.kt`), and persisted settled beacon transitions (`TimelineBeaconStore.kt`) to animate the orb sliding downward with dim/ignite card highlights on in-app completion or external reopen (`ADR-078`). Verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**187 passed, 0 failed, 0 skipped** across `24` JUnit files). |

| 2026-11-27 | Antigravity | P-51 Unify text/tool/subagent/archivist roles on `gemini-4-hydrogen` (`medium`) & single-hop REST routing | Verified `gemini-4-hydrogen` (`thinking_level="medium"`) live with Interactions API tool calling, `previous_interaction_id` continuation, and JSON `response_format`, then switched `MODEL_ORCHESTRATOR`, `MODEL_SUBAGENT_TUTOR`, and `MODEL_ARCHIVIST_LITE` (`config.py`, `.env.example`, `.env`, GCP `.env`) away from `gemini-3.8-flash`/`gemini-4-argon`/`gemini-3.5-flash-lite` while keeping specialized Live/TTS/embedding models unchanged (`ADR-077`). Unified `thinking_level="medium"` across `orchestrator.py`, `questions.py`, `archivist.py`, `check_models.py`, and `check_token_budget.py`, updated `prompts.py` rule 4 so REST turns answer ordinary questions and attached images directly without nested sub-calls (`prompt_char_div_4=1828`, `full_char_div_4=5137`), removed the redundant `answerQuestion` pre-hop in `AssistantTurnCoordinator.kt`, and updated `AGENTS.md` + contract/unit tests. Verified backend Ruff clean, **458 passed, 145 skipped** non-DB pytest, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**184 passed, 0 failed, 0 skipped** across `23` JUnit files). |

| 2026-11-27 | Antigravity | P-50 Full-duration initial check-ins, separate `check_in_at` & recurring anchor identity | Fixed premature midpoint check-ins and started-class UI cloning (`ADR-076`): added `015_task_checkin_and_anchor_identity.sql` (`check_in_at`, `recurring_anchor_id`, `occurrence_date`, partial unique index `uq_tasks_recurring_anchor_day`), kept `scheduled_at` canonical in `start_task_record` while scheduling alarms at `check_in_at` (`full duration` / fixed class end unless explicitly postponed), skipped next-occurrence respawn for `recurring_schedules` anchors in `complete_task_record`, exposed `check_in_at_local_iso`/`check_in_at_iso` across REST/Android (`TodayTaskAlarmSync.resolveAlarmTriggerIso`, `"Проверка HH:MM"` badge, `TodayTaskAlarmSyncTest.kt`), and stabilized `test_tools.py` sleep-window flag. Verified backend Ruff clean (`All checks passed!`), **458 passed, 145 skipped** non-DB pytest, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**184 passed, 0 failed, 0 skipped** across `23` JUnit files). |

| 2026-11-26 | Antigravity | P-49 Three switchable full UI styles (`Обсидиан` / `Фокус` / `Бумага`) | Preserved the existing Gemini dark UI as `Обсидиан` and added two full, structurally distinct switchable UI styles (`Фокус` — OLED `#000000` thumb-first command cockpit with docked bottom nav, Home Spotlight actions, quick commands, and timeline-rail Tasks; `Бумага` — warm daylight `#F5F2EB` editorial minimalism with Serif headers, floating bottom capsule nav, daily progress pill, and left-checkbox Tasks checklist) backed by reactive `AppUiStyleStore` (`SharedPreferences` + `StateFlow`), `@Composable` `AssistantPalette` tokens (`LocalAssistantTokens`), `>=48dp` touch controls, and a live 3-style wireframe switcher at the top of `SetupScreen` (`ADR-075`). Preserved lock integrity and existing test accessibility strings. Verified Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`, **182 passed, 0 failed, 0 skipped** across `22` JUnit files). |
| 2026-11-22 | Antigravity | P-47 & P-48 Silence dictation beeps, auto-missed task expiry & weekly structured Tasks UI | Implemented `DictationBeepSuppressor.kt` (`DictationBeepSuppressorTest.kt`) wired into `AndroidVoiceDictationClient.kt` and `ReplySpeaker.kt` to mute Google STT start/end earcons cleanly without touching alarm/ring/call streams (`ADR-074`). Added backend `expire_missed_tasks` / `expire_missed_tasks_all_users` + periodic `expire_missed_tasks_cycle` (`repository.py`, `scheduler.py`), `GET /api/v1/tasks/overview` (`TasksOverviewResponse`, `OverviewTaskItem`), `failed_abandoned` completion recovery, `TodayTaskAlarmSync` terminal cleanup + 48h lookahead cap, and redesigned `TodayTasksScreen.kt` + `TaskOverviewOrganizer.kt` (`TaskOverviewOrganizerTest.kt`) + `MainActivity.kt` with `План`/`Готово`/`Пропущено` tabs, 7-day weekday chips, active vs upcoming sections, and compact 2-line task cards. Verified backend Ruff clean, **458 passed, 144 skipped**, and Android **176 passed, 0 failed, 0 skipped** across `20` JUnit files. |
| 2026-11-22 | Antigravity | P-46 Drag-to-fullscreen Gemini overlay sheet & unclipped scrollable replies | Added `SheetExpandLogic.kt` (`SheetExpandLogicTest.kt`) and shared `DraggableExpandableSheet` across `PowerButtonVoiceOverlaySheet` and `QuickAssistOverlayActivity` so dragging the top handle/header smoothly expands the overlay to full screen (or collapses/dismisses downwards; handle tap also toggles), while keeping `AssistantComposerCard` reply cards unclipped and smoothly scrollable without outer nested-scroll interference (`340.dp` cap removed, IME-safe `AdaptiveMetrics.sheetMaxHeight`, full-height replies on `AssistantHomeScreen`). Verified `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`, **171 passed, 0 failed, 0 skipped** across 18 JUnit files). |
| 2026-11-22 | Antigravity | P-45 Unified Gemini-style voice dictation & keyboard composer | Replaced Live Voice orb UI in Power Button overlay, fallback assist activity, and Home with a unified Google Gemini Assistant–style dual-mode composer (`AssistantComposerCard` + `AssistantTurnCoordinator`) while keeping Gemini Live solely on `FullScreenLockActivity` (`ADR-073`). Added `<queries>` for speech/TTS services, `VoiceDictationResolver` excluding our own stub `ProactiveRecognitionService` (`VoiceDictationResolverTest`), streaming `AndroidVoiceDictationClient` with auto-start on Power Button / `ACTION_ASSIST` and auto-send on final recognition, `"Спросить об экране"` chip usable during dictation, local Markdown-stripped `ReplySpeaker` (`"Озвучить"`/`"Остановить"`), plus backend REST `attached_image` forwarding and `reschedule_task` `alarm_directive` parity (`test_tools.py`, `test_interactions.py`). Verified backend Ruff clean (`All checks passed!`), **454 passed, 143 skipped**, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**168 passed, 0 failed, 0 skipped** across 17 JUnit files). |
| 2026-11-22 | Antigravity | P-44 Markdown reply rendering & Live Voice screenshot support; P-14 & P-43 phone verified | Confirmed `P-43` (voice shifts without `tool_rejected`), `P-41`/`P-42` heads-up nudge/start, and `P-14` (`done`, 3 `main_opened` launches straight to `assistant_home`) from `2026-11-22` phone telemetry (`d08a130`). Diagnosed two remaining gaps (`ADR-072`): plain-text display of Markdown in `AssistantComposerCard`, and `gemini-3.8-live` not seeing direct image frames in a live probe. Implemented zero-dependency `MarkdownParser.kt` + `MarkdownText.kt` (`MarkdownParserTest.kt`), added authenticated `POST`/`DELETE /api/v1/live-voice/{session_id}/image` + `AppState.live_sessions` + `ToolContext.attached_image` forwarding into Flash `answer_question` + prompt/tool updates, wired serialized `imageSyncJob` & `LiveToolAction.QuestionAnswered` across Android Live/REST/all 3 assistant entry points, and added backend/Android tests. Verified Ruff clean, **452 passed, 143 skipped** backend tests, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (**166 passed, 0 failed, 0 skipped**). |

| 2026-11-18 | Antigravity | P-43 Accept Live `mode="shift"` task reschedules | Investigated `19:56–19:57` JST `tool_rejected` screenshot (`"Забрать вещи со стирки"`): server `reschedule_task(mode="shift")` succeeded (`20:04`), returning `status="shifted"`, `snooze_count=0`, `fallback_action=null`, which Android `LiveToolAction.parse`/`RescheduleConfirmation` rejected because it only accepted `status="rescheduled"` + non-blank `fallback_action`. Added `LiveToolAction.TaskShifted` (only when `lockedTaskId == null`, preserving lock-screen bargain enforcement `ADR-071`), extracted `LiveToolHandler.applyRescheduledAlarm` to update `AlarmManager` while preserving `category`/`durationMin`/`hasDeadline`, updated `DeviceEffectReceipt`/`LiveActionFormatter`/`FullScreenLockActivity`, and added `LiveProtocolTest` cases. Verified Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`). |

| 2026-11-18 | Antigravity | P-42 Unified Start -> Check-in lifecycle for all tasks & timers | Applied `"Начал -> перепроверка -> выполнил"` + `+15m`/voice snooze across both short non-deadline tasks (`LockIntervention.kt`, `compute_checkin_at`) and ringing timers (`TimerExpiryActivity.kt` with atomic timer->follow-up task promotion in `repository.py` preserving `AlarmCoordinator` timer immutability, `ADR-070`), plus clearer prompt routing so chore alarms (`+N min` laundry/shopping) create `kind="task"` rather than countdown-only timers. Verified Ruff clean, 449 non-DB backend tests, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`). |

| 2026-11-18 | Antigravity | P-41 Beta focus cleanup & heads-up `soft_push` nudge banner | Focused the beta around core scheduling, AI duration estimation, urgency escalation, and general Q&A/weather (`ADR-069`): upgraded `SOFT_CHANNEL` (`task_reminders_v3`) to `IMPORTANCE_HIGH` for real heads-up nudge banners, removed sprint/blitz tutor buttons from `FullScreenEscalationLockScreen`, hid `"Конспекты"` and homework draft UI/notifications, dropped `spawn_study_subagent` & `delegate_homework_worker` from `ORCHESTRATOR_TOOL_DECLARATIONS` (`tool_characters: 14957 -> 13087`, `full_char_div_4: 5080`), and streamlined `prompts.py`/`briefing.py`. Verified Ruff clean, 449 non-DB backend tests, and Android debug/unit/androidTest builds (`BUILD SUCCESSFUL`). |

| 2026-11-18 | Antigravity | P-40 Mandatory exam `fullscreen_lock`, advance prep cutoff & Live logging | Fixed all root causes exposed by `Podготовка к экзамену: Derivatives` forensics (`ADR-068`): added `is_critical_exam_task` auto-upgrade to `fullscreen_lock` for one-off exams (`tools.py`, `scheduler.py`, preserving recurring weekly `soft_push` classes), `exam_prep_too_close_to_exam` rejection with earlier evening slots, `VOICE_NAG -> FULLSCREEN_LOCK` 10-min escalation for `study_exam`/deadline alarms in `StoredAlarm.kt`, and non-blocking `append_episodic_log` persistence for Live Voice tool turns in `live.py`. Verified Ruff clean (`All checks passed!`), 449 non-DB backend tests, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`). |

| 2026-11-16 | Antigravity | P-39 Two-stage Start -> Check-in & verified completion | Replaced single-step dismissal on sustained/deadline reminders with a two-stage flow (`ADR-067`): first trigger offers `"Начал"`, `"Перенести на 15 минут"`, `"Перенести голосом"`; `"Начал"` transitions to `in_progress` via `POST /api/v1/tasks/{id}/start` and schedules a deadline-clamped check-in alarm (`"Проверка выполнения..."`); check-in offers `"Сделал"`, `"Ещё нет — спросить через N мин"`, and `"Ещё даже не начал — перенести голосом"`; completing deadline tasks on Lock Screen or `TodayTasksScreen` asks `"Точно выполнено и сдано к дедлайну?"` with optional `completion_note` (preserving `study_exam` + `fullscreen_lock` exam sprints unchanged). Verified Ruff clean, 447 non-DB backend tests, and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`BUILD SUCCESSFUL`). |

| 2026-11-16 | Antigravity | P-38 Delegated-task alarms, complexity duration & deadline safety windows | Diagnosed production Postgres showing zero reminders for `Midterm: Anthropology of Japan` (`ready` draft) and `Закончить ассайнмент по риск-менеджменту` (`delegated`): `tools.py` suppressed `alarm_directive` when `delegatable_to_ai=True`, `scheduler.py` had no `deadline` safety cutoff, `briefing.py` dropped morning tasks after `scheduled_at` despite open `deadline`, and Android didn't sync Today tasks to `AlarmManager`. Fixed across backend + Android (`ADR-066`): always emit `alarm_directive` (`"Пора проверить черновик..."`), add complexity duration heuristics (`60-90m`) + deadline buffer rejections with safe earlier slots, surface open-deadline alerts in briefings, and sync Today alarms + `"Черновик готов"` notification in `TodayTaskAlarmSync.kt`. Verified Ruff clean, 445 non-DB backend tests, and Android debug/unit/androidTest compile (`BUILD SUCCESSFUL`). |

| 2026-11-16 | Antigravity | P-37 Lock-screen Live context, Gemini-style mic toggle & two-stage speech gate | Deployed `51a806b` with `locked_task_id` forwarding for `FullScreenLockActivity` voice negotiation. Replaced Stop / `"Сказал — ответить"` / `"Говорить дальше"` buttons across Home, Assist Overlay, QuickAssist, and Lock Screen with a Gemini-style `Mic`/`MicOff` toggle (`LiveConnection.setMicrophoneEnabled`, stopping/restarting `AudioRecord` cleanly without empty `audio_stream_end`). Added client `SpeechStreamGate` (400 ms pre-roll, 1.4 s hangover) and server `has_intelligible_words` gating (`ignored_noise`) so silence/noise turns never trigger false answers or tool calls (`ADR-065`). Verified Ruff clean, 443 non-DB backend tests (143 DB skipped), Android builds + 157 JVM unit tests green. |

| 2026-11-14 | Antigravity | P-36 Sub-minute `fullscreen_lock` routing & immediate unlocked full-screen launch | Diagnosed `275e709` diagnostics where 15s hard deadline failed `timer`+`fullscreen_lock` validation and fell back to `soft_push` timer. Updated `create_task` description (`backend/app/schemas/tools.py`, preserving `full_char_div_4 <= 5650`), added sub-minute `fullscreen_lock` test in `test_tools.py`, added guarded direct `startActivity(launch, options)` for `FULLSCREEN_LOCK` in `EscalationNotifications.kt`, and added `SetupCapability.OVERLAY` (`Поверх других окон`) to `OnboardingSettings.kt`/`SetupCapability.kt`/`strings.xml` (`ADR-064`). Verified Ruff clean, 39 targeted backend tests (`test_usage.py` + `test_tools.py`), 440 non-DB unit tests (143 DB skipped), and Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`. |

| 2026-11-13 | Antigravity | P-35 Live VAD pause tolerance & split-utterance task deduplication | Diagnosed pause-split duplicate reminder creation from GCP `2705435` Live diagnostics (`"Напомни через 10 минут пойти"` -> 2.68s -> `"выкидывать мусор"`, two `create_task` calls). Fixed across 3 layers (`ADR-063`): tuned `AutomaticActivityDetection` (`END_SENSITIVITY_LOW`, `silence_duration_ms=950`, `prefix_padding_ms=100`), added compact prompt rule (`prompt_char_div_4 <= 1850` intact), and added serialized server-side stub merging & rapid duplicate suppression (`backend/app/services/task_dedupe.py`, `tools.py`, `repository.py`) preserving Turn 1's schedule on unanchored follow-ups, protecting numbered/distinct/cancelled tasks, and returning `"status": "created"` + existing `task_id` + updated `AndroidAlarmDirective` without needing an Android rebuild (`f41c3d1`). Verified `ruff check .` clean and **582 backend pytest passed** (0 failed, 0 skipped, with local PostgreSQL). |
| 2026-11-13 | Antigravity | P-30 responsive device sizing (`384x853 dp` / POCO `test-device`) | Measured phone display (`1440x3200 @ 600dpi` = `384x853 dp`, `fontScale 1.0`), added `AdaptiveMetrics` (`ui/theme/AdaptiveMetrics.kt`), replaced wrapping `SetupScreen` `OutlinedButton` pills with single-line horizontally scrollable `SetupNavChip` pills while keeping `setup_progress`/`setup_change` strings for `OnboardingTest`, centered the idle voice orb in `AssistantHomeScreen` with thumb-reachable bottom `AssistantComposerCard` + single-line placeholder, and applied `AdaptiveMetrics`/`maxLines = 1` across overlay, tasks, materials, sprint, and lock screens. Verified Android `:app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` (`153` JVM tests passed, `0` failed, `0` skipped); backend unchanged (`2705435`). |
| 2026-11-13 | Antigravity | P-30 dark minimalist UX/UI overhaul, Live thinking/tool-running feedback & alarm/lock lifecycle fixes | 574 backend pytest + ruff + Android `:app:assembleDebug`/`:app:compileDebugAndroidTestKotlin`/153 JVM tests green; added `AssistantColors`/`AppIcons`/`GeminiMotion`, `VoiceTurnStage` + backend `tool_running` turn state, `category` propagation to `AndroidAlarmDirective`/`LockIntervention` (hiding exam sprint/"Парето 20/80" buttons and unlocking Back on `soft_push`/`voice_nag`), and `EscalationAlarmScheduler.cancelForTask` on task complete/cancel/update (live GCP/phone still at `52f5537` until deployed) |
| 2026-11-13 | Antigravity | P-34 recurring schedules, owner university + gym weekly anchors & proactive Nudge briefings | 572 pytest + ruff + Android debug/unit green; added `014_recurring_schedules.sql`, `recurrence.py`, `briefing.py`, `/api/v1/schedule/briefing` & `/anchors`, non-locking soft follow-ups & Today briefing card |
| 2026-11-13 | Antigravity | P-33 smart scheduler, shift-vs-bargain mode & conflict protection | Added `backend/app/services/scheduler.py` (`evaluate_schedule_plan`, sleep/quiet overlap detection, interval conflict checks, 15-min free slot recommendations, and history/routine duration estimation across `actual_duration_min` -> `typical_durations_min` -> category defaults), split `RescheduleTaskArgs` into `mode="shift"` (reschedules cleanly, logs `task_shifted`, preserves `snooze_count`, `excuse_history`, `resistance_level`) vs `bargain`, added `allow_sleep_window` and `plan_schedule` across schemas/tools/shared dispatcher/`GET /api/v1/schedule/plan`/`BaseProactiveMcpAppFunctionService`, and wired approaching `study_routine` (`<= 48h`) delegation candidates. Verified `ruff check .` clean, 568 PostgreSQL-backed pytest tests passed, and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` succeeded (`BUILD SUCCESSFUL`). |
| 2026-11-13 | Antigravity | P-32 full task lifecycle (`complete_task`, `update_task`, `cancel_task`) & actual durations | Added idempotent migration `013_task_lifecycle_and_recurrence.sql` (`task_status` value `'cancelled'`, `completed_at`, `cancelled_at`, `actual_duration_min`, `completion_note`, `cancellation_reason`, `recurrence_rule`), shared non-timer title/UUID resolution and atomic completion/edit/cancellation persistence into `tasks_state_machine` + `episodic_logs`, `complete_task`/`update_task`/`cancel_task` Orchestrator declarations + dispatcher + `POST /api/v1/tasks/{id}/complete`, `PATCH /api/v1/tasks/{id}`, `POST /api/v1/tasks/{id}/cancel`, plus `BaseProactiveMcpAppFunctionService`, `BackendOrchestratorRestClient`, and minimal Today UI `Выполнено` / `Отменить` actions. Verified `ruff check .` clean, 581 PostgreSQL-backed pytest tests passed, and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` succeeded. |
| 2026-11-13 | Antigravity | P-31 personalized `UserPersonaState`, profile API/tool & supportive prompts | Extended `UserPersonaState` backward-compatibly (adding `preferred_name`, `location`, `study_language`, `core_values`, `daily_routine` with sorted `typical_durations_min` for byte-deterministic PostgreSQL JSONB round-trips, `nudge_preferences`, and forgetfulness-while-busy patterns), seeded demo owner's profile in migration `012_owner_persona_profile.sql`, added `GET/PUT /api/v1/persona`, Orchestrator tool `update_persona_profile` across shared dispatch and `BaseProactiveMcpAppFunctionService`, passed `study_language`/`summary_language` atomically in `claim_homework` SQL, and updated Orchestrator/Tutor/Homework/Archivist/TTS prompts to a warm supportive Russian tone with English academic drafts + 2-min Russian summaries (`<USER_LEARNING_PROFILE>` tag ordering preserved for tutor prefix caching). Verified `ruff check .` clean, 574 PostgreSQL-backed pytest tests passed, and Android `:app:assembleDebug :app:testDebugUnitTest --no-daemon` succeeded (`d88a56d` remains on GCP/phone until Phase 7 planning rollout). |

| 2026-11-13 | Owner / Antigravity | Deployed `d88a56d`, verified phone batch & closed `P-12` | Deployed clean `d88a56d6d656138994791529d5a605d5b7039098` to GCP (`proactive_ai_api` healthy, `/healthz` 200, unauth `/internal/diagnostics/recent` 401, live GCP MET Norway Kofu probe `status='ok'`), installed cleanly stamped `app-debug.apk` (`8F41052F...`, preserved `firstInstallTime=2026-11-08 01:29:39` and granted permissions) onto `device-serial`. Owner confirmed all 4 checks passed; diagnostics confirmed `answer_question` factual replies (`is_error=False`), Kofu explicit weather + missing-city clarification via MET Norway (`weather_statuses=["ok"]`), `assist_screenshot_protected_blackout` (`1440x3200`) in Incognito, clean reopen reset, and `speech_start` -> `response_interrupted` without `tool_rejected` errors (aside from one initial `Live voice session failed: APIError 1011`). Marked `P-12` `done`; `P-13`/`P-14` remain `doing` until HTTP text/screenshot submit and `MainActivity`/fallback entry routes are checked, with `P-30` UI/UX overhaul ready next. |
| 2026-11-13 | Antigravity | First `ca6bcd4` phone batch fixes (weather fallback, FLAG_SECURE blackout, reopen reset, Live speech_start/read-only cancel) | Deployed `ca6bcd4` to GCP and installed APK on owner's Xiaomi `test-device`; owner feedback & logs exposed Open-Meteo `api.open-meteo.com` TLS timeout from GCP `us-west1-b` VM, Chrome Incognito blacked-out non-null composited screenshots (`720x1600` ~13KB), persistent reopen state (`onHide`/`onShow`), false `Rejected` alerts on P-25 read-only cancellations, and UI clutter. Fixed with MET Norway `api.met.no` fallback on Open-Meteo timeout/network errors + explicit no-timezone city guess guard in `QUESTION_SYSTEM_PROMPT`, `ScreenshotBlackoutDetector` pixel + `AssistStructure` blackout detection, full close/reopen UI/session state reset (`openGeneration` counter), top-level `readonly_aborted_ids` + `LiveToolAction.ReadOnlyCancelled`, `speech_start` active-playback interruption without double flush, and logged `P-30` UI/UX overhaul ticket (`ADR-062`). Verified Ruff clean, 568 backend tests passed with local Postgres, Android `assembleDebug`, `compileDebugAndroidTestKotlin`, and 150 Android JVM unit tests (0 failures, 0 skipped). |
| 2026-11-13 | Antigravity | P-13 + P-14 implementation + diagnostic events | Implemented bounded single-image attachment validation and multimodal Interactions input across backend question and orchestrator turn routes (`synthesize_reply_audio=False` support, zero `messages` history, server `previous_interaction_id` chaining), plus non-PII backend telemetry and `deploy/gcp/read_diagnostics.py --kind events`. Built shared Android composer/home UI (`AssistantComposerCard`, `AssistantHomeScreen`, `AssistantTurnCoordinator`, `ImageEncoder`, `LiveActionFormatter`), updated `MainActivity` and `QuickAssistOverlayActivity` to route granted devices directly to the interactive assistant while preserving `OnboardingTest` and `VoiceSessionLifecycleTest` guards, and added explicit API 37 `onHandleScreenshot`/`onHandleAssist`/`FLAG_SECURE` handling in `ProactivePowerButtonSession` with in-flight HTTP cancellation. Verified Ruff (`All checks passed!`), 567 backend pytest tests with local Postgres, Android `assembleDebug`, and 145 Android JVM unit tests (0 failures, 0 skipped). P-13/P-14 marked `doing` pending GCP deploy, debug APK install, and owner phone checklist. |
| 2026-11-13 | Antigravity | P-25 read-only question cancellation | Cancelled only idempotent read-only answer_question tasks inside LiveToolQueue on provider tool_call_cancellation, keeping all mutating/receipt/subagent/memory tools non-abortable with existing B-18/P-15a commit fences. Cancelled calls report execution_state="running", suppress stale tool_result/FunctionResponse, unblock the queue immediately for follow-ups, and propagate disconnect cancellation cleanly. UsageMeter logs outcome="cancelled" on CancelledError and continues counting issued requests and unknown counters without inferring refunds. Verified with fake Live/Interactions clients (interrupt-then-question, mutation fence, disconnect, and three-stage usage cancellation); Ruff and full backend pytest with local PostgreSQL pass (550 passed). Deployment and real-device check pending. |
| 2026-11-13 | Codex | F-00 cross-harness handoff | Added tracked docs/CHECKPOINT.md with exact API/APK/signature identities, owner confirmations, unverified gates, P-25 next task, credentials locations, GCP runbook and test-cost preference. Made AGENTS.md agent-neutral and linked checkpoint from AGENTS/GEMINI/CLAUDE/README. Restored ten missing overview rows and corrected P-10 dependency; automated overview/detail audit now agrees and selects P-25 as first eligible todo. Labelled stale audit/rollout statements as historical. Promoted read-only diagnostics into deploy/gcp/read_diagnostics.py, removing reliance on ignored build helpers; Ruff/help and real numeric-only GET smoke pass without Gemini/emulator. Application unchanged; last application verification remains 544 backend tests, no full rerun for handoff. Git has no remote; same-folder continuation retains private configuration, while another machine needs separate credentials/signing/access setup. |

| 2026-11-13 | Owner / Codex | P-29 deployed; normal city/food check passes | Deployed API 8a8177d with private source/image/DB/env rollback, original environment bytes and consent logging preserved. Runtime verifies Russian input hint and exactly the owner's two supplied city terms; installed compatible APK 22b4c58 retained without rebuild/reinstall. Owner reports Kofu weather and tofu-food responses normal. Journal confirms full Russian weather question with Кофу/Japan, an additional Кофу clarification and exact Что такое тофу? with no substitution. No client error recorded; one interruption excluded, n=2 response proxies 743/6286ms remain small/unmeasured acoustic samples. P-27 geocoding done; P-29 spelling/repeatability and P-11/P-25 latency remain open. No emulator or synthetic speech matrix. |

| 2026-11-13 | Codex | P-29 input ASR hints implemented | Read two existing journal entries without asking for another test: a Polish weather sentence with Kofu and a mixed-script Коofu. Introspected SDK 2.34.0 and checked official native Live speech-bias support. Added bounded language/vocabulary settings, preferred Russian input and per-user proper-name terms in AudioTranscriptionConfig; no prompt/history/default-city change or post-hoc replacement. Fake tests cover scope, auto mode and limits; Ruff/544 backend tests pass. One minimal real provider setup accepts both fields without audio/generation input. No emulator or speech matrix. Native recognition quality still requires the owner city and food-word negative-control check; deployment pending. |

| 2026-11-13 | Codex | P-28 deployed and owner logging enabled | Deployed healthy API 0464798 with exact source revision and original artifact volume; retained compatible verified APK 22b4c58, without Android rebuild/reinstall. Added only the explicitly authorized owner UUID to production VOICE_DIAGNOSTIC_USERS, preserving existing environment bytes/permissions and a private pre-change backup; keys were not copied/transferred/printed. Runtime confirms one exact consenting owner enabled. Public health/version and protected journal checks pass; ordinary device and unauthenticated access are 401, internal access 200, initially zero real ASR entries. No fabricated production event, real provider probe or emulator. P-28 done; future input text is available after voice closes, while past ASR is unavailable. P-29 rare city recognition and P-11/P-25 latency remain open; neutral ordinary answer is owner-confirmed. |

| 2026-11-13 | Owner / Codex | P-28 recognized-text logging implemented | Owner clarifies Кофу was recognized as Офу/Тофу/Гофу and explicitly asks to log recognized text. Existing trace has interrupted attempts and 10–12s EOS-notice-to-render proxies but cannot reconstruct past text; tool_rejected was cancellation, not evidence of a missing city. Neutral sky answer is confirmed. Added default-off per-user ASR allowlist and separate 200-entry memory journal with lazy 24h expiry, exact fragments/bounded current text, sequence/provider-turn/session/model/build metadata and existing secret redaction. Existing internal-auth diagnostics exposes it; no audio, SQL, prompt/history, stdout or extra SDK request. Ruff/536 backend tests pass, including default-off/other-user, fragmentation, bounds/expiry and access control. No emulator/Android changes. P-29 tracks actual rare-name accuracy; P-28 deployment/owner enablement pending. |

| 2026-11-13 | Codex | P-27 rollout; owner recheck pending | Deployed clean 22b4c58 API with retained source/image/database rollback and original artifact volume; Compose and public health/version/auth pass, SDK 2.34.0. Installed same-revision APK with exact hash/signature, unchanged first-install time and mic grant. Weather-only smoke inside the GCP container resolves Кофу to Kofu/Yamanashi/Japan with the expected forecast day, without Gemini. Runtime question model verified as gemini-3.8-flash. Asked owner to check Kofu weather and a neutral factual question, then close voice; numeric logs can be read after closing. Extended AGENTS.md to avoid idle open voice during unrelated builds/deploys. P-27/P-12 still await physical results. No emulator, repeated Android suite or extra model-generation probe. |

| 2026-11-13 | Owner / Codex | P-27 geocoding fix implemented | Owner reports correctly recognized Кофу is not found, so P-12 phone acceptance fails. Reproduced source alias/localization defect and nearby PPLA/PPLA2 city duplicates. Added bounded Cyrillic-to-Latin query fallback, canonical source names, exact-match preference and conservative same-country/region/name administrative duplicate handling within 5km; genuinely ambiguous settlements remain a clarification. No ASR/model call/dependency change. Real free weather lookup now returns Kofu/Yamanashi/Japan and forecast metadata. Ruff and all 532 backend tests pass, including Kofu and cross-country/region/distant/same-level protections. No emulator or automated Gemini generation. Deployment/phone recheck pending; owner can close voice while waiting. |

| 2026-11-13 | Codex | P-12 rollout; owner scenario pending | Deployed clean d3545c9 API with source/image/private database rollback retained and original artifact volume. Initial Compose wait reported unhealthy; same container later healthy with zero restarts and successful startup. Verified external health=200, protected status/diagnostics=401/200, exact revision/SDK 2.34.0 and question-route 401 unauthenticated/422 invalid authenticated input without model generation. P-26 records cold-start readiness separately. Installed matching same-certificate APK with exact SHA-256 checked, retained first-install time and mic grant. Asked owner to check missing-city clarification, explicit Tokyo weather and a neutral ordinary question; no emulator or extra provider probe. P-12 remains doing pending actual voice/Flash/source evidence. |

| 2026-11-13 | Codex | P-12 voice integration implemented | Added shared answer_question dispatch and matching Android AppFunction/direct HTTP client; ordinary Live questions use the read-only Flash flow, action/study AppFunction requests retain the established confirmed-effects path. Neutral router tone replaces unsolicited discipline for ordinary questions. Child Flash counters aggregate into enclosing REST usage without treating missing counters as zero. Backend Ruff passes: 524 tests passed in the full run, two explicit seven-tool/schema expectations were updated for eight tools and passed separately, and a new timeout classification test passes. Android assembleDebug and 24 targeted HTTP JVM tests pass; generated KSP inventory includes answer_question. No emulator or real Gemini generation. ADR-058 integration notes and P-25 safe read-only cancellation follow-up recorded. Deployment and owner phone acceptance pending; P-12 remains doing. |

| 2026-11-13 | Codex | P-12a backend done; P-12 integration remains | Added authenticated bounded single-question Flash API, neutral static header, private read-only weather/routing tools and scoped optional token counters. Weather uses explicit city/ambiguity, inhabited-place filtering, user-local today/tomorrow frozen at request start, verified source units/date/ranges, source/UTC retrieval metadata and bounded HTTPS. Failures return deterministic clarification/error without another paid round. General questions load only owner timezone, never tasks/history; actions/exam/homework return routing metadata without executing. 29 new fake/DB tests; Ruff passes, 523 full-suite tests passed plus corrected additive OpenAPI baseline and all 36 affected tests passed on targeted verification. Free weather HTTP smoke succeeded; no emulator/Android rebuild/real Gemini generation. ADR-058 added. Ordinary voice integration, app UI and deployment are explicitly still P-12. |

| 2026-11-13 | Owner / Codex | P-11 acceptance and verification cost policy | Owner prefers doing phone scenarios personally, with agent diagnosis from logs, rather than spending time/context on repeated emulator work. Recorded this in AGENTS.md: targeted tests, required checks once after code changes, emulator only for a specific unresolved platform issue, compact outputs/bounded waits, fake LLMs in automated tests and concrete-purpose real-provider probes only. Resumed P-11 with one short repeated-turn/interruption scenario; updated the measurement document to current installed capture/playback policy and verified P-24 phone evidence. No application code, emulator run or provider generation for this documentation step; implementation checks remain those of 2c6b004. |

| 2026-11-13 | Owner / Codex | P-24 and P-23 phone acceptance | Installed clean 2c6b004 APK over d9c27d4 with matching signature, exact installed hash and unchanged first-install time/runtime mic grant. Actual user-invoked system voice service owns microphone foreground type 0x80 and Android now records not silenced, with running allowed AppOps and no new rejection. Owner confirms recognized 42+17 and complete audible answer without cutoff/warning. Two numeric turns reach native render, model completion and audio drain with no capture/playback fault. Owner closes overlay; actual recording stops, AppOps stops running and foreground ownership is removed. P-24/P-23 done; P-11 broader responsiveness/noise/p50/p95 and beta gates remain open. Existing implementation checks: Ruff/495 backend, 138 JVM, 27 selected API 37, builds/lint; no production code changes during physical acceptance. |

| 2026-11-13 | Codex | P-24 release prepared; physical acceptance pending | Resumed after interruption without changing tested implementation. Committed 2c6b004, built clean matching APK and verified existing certificate. Deployed API-only to the existing GCP installation with source/image/private database rollback and volumes retained. Public HTTPS health=200, protected status/diagnostics=401 without credentials and 200 with credentials, exact revision and SDK 2.34.0 confirmed. Real WSS session_ready protocol 1 completed in 1077ms without audio. ADB lists no physical device, so APK is not installed and P-24/P-23 remain doing; next step is USB update, actual Android microphone eligibility check, then a complete recognized/heard reply. |

| 2026-11-12 | Codex | P-24 implementation; P-23 phone failure diagnosed | Owner reports recognition completely stopped on d9c27d4. Three provider-ready phone sessions have no speech events; AudioService explicitly records silenced capture despite runtime permission, with foreground-only AppOps rejection. Added microphone foreground ownership to the existing system-bound voice service, bounded owner lifecycle and AudioRecord silencing feedback with fixed non-content error codes. No permission/AppOps bypass or provider change. Ruff/495 PostgreSQL tests, 138 JVM tests, builds/lint and 27 selected API 37 tests pass, including a real ASSIST-key session with native non-silenced capture, silent playback/rendering and close/demotion. Instrumentation diagnostics are disabled to isolate fixtures. ADR-057 added; phone update and heard-response acceptance pending because the phone is currently disconnected. |

| 2026-11-12 | Codex | P-23 implementation | Reproduced rejection of a real-probe-equivalent 6.51s burst under the old 4s output budget. Added a bounded 30s/1.44MB, 1600-packet native queue/32s age ceiling plus an independent 2.5s playback-progress watchdog, retaining immediate epoch flush. Added fixed non-content failure codes and error-level milestones; output faults cannot become microphone errors, first playback no longer waits for speaking UI, and known failed turns are excluded from latency statistics. Ruff/494 PostgreSQL tests, 131 JVM tests, APK/test APK builds/lint and 24 selected API 37 tests pass, including actual long silent playback/interruption. ADR-056/SDK reference updated. Historical exact phone exception remains unknown; new phone complete-playback acceptance pending. |

| 2026-11-12 | Owner / Codex | P-22 phone prefix verified; P-23 found | Deployed clean 1baaaf228ee14bef4147180826d9fb599d9ec9ea API-only with private source/image/DB rollback retained, then installed matching same-certificate APK with data retained and exact installed-file hash checked. Protected public endpoints and actual WSS readiness pass, SDK 2.34.0. Owner's immediate 42+17 phrase is fully visible in the captured recognition line and correct reply; microphone starts at 324ms before provider-ready=1747ms. P-22 prefix acceptance passes. Owner reports reply audio cuts out; screenshot confirms generic playback error. P-23 tracks the separate four-second output-queue assumption; a real no-effect ordinary 6.51s voice probe generates 5.728s ahead, reproducing an output burst that exceeds that cap. P-11/beta remain open. |

| 2026-11-12 | Codex | P-22 implementation | Moved visible permission-gated capture into an attempt-owned job independent of socket/provider setup, with a bounded RAM PCM/EOS FIFO and original-time monotonic sender pacing. Added early finish UI state, explicit retry-repeat notice, immediate close/late-acquisition cleanup and 20ms capture chunks. Wire transmission/CONNECTED still require provider readiness; no model, protocol, dependency or prompt change. Ruff/493 PostgreSQL tests, 124 JVM tests, Android builds/lint and 23 selected API 37 tests pass. Real paced synthetic create/cancel recognizes both complete phrases via fake task effects. Fast-burst probes timed out; host-measured nominal 16ms pacing was slower than realtime, so no faster-ingestion claim is made. ADR-055/SDK reference updated; phone acceptance pending. |

| 2026-11-12 | Owner / Codex | P-11 manual feedback; P-22 startup loss | Owner reports manual finish/resume and both replies seemed normal, but identifies initial speech truncation as the largest current problem. Same-connection trace confirms manual EOS, paused input, explicit resume and a second rendered reply. Manual button-to-render=1434ms (one response), provider EOS-notice-to-render=539/1235/604ms (three responses); these remain small diagnostic samples, not acoustic p50/p95 acceptance. Added P-22 for the confirmed capture-after-ready gap instead of declaring P-11 done. |

| 2026-11-12 | Owner / Codex | P-11 phone installation and initial automatic response | Connected owner's API 36 phone device-serial. Checked matching old/new certificate, installed retained clean ba8f516 APK with install -r, verified installed file SHA-256 against the release manifest and unchanged first-install timestamp/recording permission. Public API/status/diagnostics and real WSS readiness still pass on matching ba8f516/SDK 2.34.0. Owner reports the ordinary automatic 2+2 response was quick and seemed normal. Numeric phone trace shows provider EOS-notice receipt to playback-head progress=539ms (one response), PCM arrival to render=243ms; two app-to-provider-ready intervals=506/517ms. These are diagnostic intervals, not acoustic end-to-end p50/p95 or a beta gate. No matching client error was reported. Manual finish/resume check requested; remaining physical/measurement criteria stay open. |

| 2026-11-11 | Owner / Codex | P-11 rollout and pause | Deployed clean ba8f51673534c9f873822781fb37fdf0d939d936 API-only to the existing VM/project; kept .env, database/artifact volumes and private source/image/database rollback. External health=200, protected status/diagnostics=200, unauthenticated=401; SDK 2.34.0 and exact revision verified. Real authenticated WSS returned session_ready(protocol=1, setup_ms=962) and clean session_end without audio; this is setup evidence, not voice latency. Prepared matching clean APK in build/release-P11/assistant-P11.apk, certificate unchanged. Owner explicitly deferred phone installation and further work until later; no phone update performed. P-11 remains todo pending physical speech/hearing/latency/budget acceptance. |

| 2026-11-11 | Codex | P-11 implementation | Added additive provider readiness/turn markers, readiness-gated microphone allocation, native manual pause/resume and visible resume control; bounded PCM queues by duration/age and fenced interruption epochs before queued playback. Numeric monotonic telemetry distinguishes received/written/rendered/drained audio and tool/receipt markers without transcript storage. Added offline per-release nearest-rank p50/p95 reporting with missing/interrupted/insufficient-sample limitations. Ruff/493 PostgreSQL tests, 111 JVM tests, APK/test APK builds and lint pass; 23 selected API 37 tests pass, including native silence playback-head progress and manual UI states. SDK reference corrects an old settings-as-measurement claim; ADR-054 documents protocol and measurement limits. Physical phone is disconnected; real quiet/noisy speech, heard playback and owner budget remain open, so P-11 stays todo. |

| Date | Agent | Tickets | Notes |
|---|---|---|---|
| 2026-11-11 | Owner / Codex | P-21 recognition feedback | Owner did not inspect the recognition line before closing the overlay. Keep phone recognition-display acceptance unverified; named creation/cancellation remains independently verified by the owner and matching server/local records. No immediate repeat test requested. |
| 2026-11-11 | Owner / Codex | P-21 phone named sequence | Installed clean same-certificate 0f3224d APK over 258dc9a without resetting data; public server/auth checks confirm matching 0f3224d/SDK 2.34.0. Owner confirmed named 120s creation/cancellation. Verified exact server/local task ID: stored label тест, completed/cancelled before due, no local active entry, cleanup/serverPending=false. Phone screenshot shows MainActivity because the overlay was closed; asked for the recognition-line feedback instead of inferring raw ASR. Named effect acceptance passes; recognition feedback remains pending. |
| 2026-11-11 | Codex | P-21 (cloud rollout) | Deployed the tested compatible API and then the final mixed-command guard as 0f3224d, preserving database/artifact volumes, credentials and rollback source/images/private DB dumps. Public health=200, authenticated status/diagnostics=200, unauthenticated=401; runtime confirms final full revision, SDK 2.34.0, title lookup and seven BLOCKING declarations; real provider setup accepted. Prepared clean same-certificate matching APK; phone remains disconnected/currently on 258dc9a. Physical named-label acceptance is still pending. |
| 2026-11-11 | Codex | P-21 (mixed-command guard) | Final compound-command inspection reproduced an unquoted label spanning "Отмени таймер Тест. Поставь таймер Кофе…". Reject sentence/conjunction-boundary candidates rather than overriding the model with a combined name; quoted labels keep punctuation. Added regression coverage. Ruff/all 488 PostgreSQL tests pass; Android behavior is unchanged from the passing 100 JVM/21 selected API 37 tests. |
| 2026-11-11 | Codex | P-21 (implementation) | Added bounded current-utterance grounding and per-tool-batch Live snapshots; explicit timer names survive generic model arguments without treating partial names as final. Existing cancel_timer now supports exact case/whitespace-insensitive owner-scoped title lookup; missing/duplicate names and UUID/name conflicts return clarification without mutation. Android retains the last recognition beside the answer and clears it on session close. Ruff/all 487 PostgreSQL-backed tests, 100 JVM tests, APK/test APK builds and lint pass. Twenty-one selected API 37 tests pass, including visible caption retention/clearing and timer regressions; reviewed the screenshot. Real synthetic Live speech (bare and explicit named creation, then cancellation) preserves тест and routes title lookup using fake tasks/receipts, without DB/device effects or playback. SDK finished was absent at calls, so conservative punctuation/duration boundaries and partial-name protection were tested. Actual input 2617 prompt-only/4794 full/repeat, cached 0; character-only guards updated explicitly. ADR-053 and SDK reference updated. Original phone utterance cause and physical named acceptance remain open. |
| 2026-11-11 | Owner / Codex | P-16/P-17 paired rollout; P-21 | Installed clean same-certificate 258dc9a APK with install -r, retaining the 2026-11-08 first-install timestamp/data. Deployed matching API-only to the existing VM/project with private DB dump and source/image rollback retained; original artifact/database volumes and secrets preserved. HTTPS health=200, protected status/diagnostics=200, unauthenticated=401, SDK 2.34.0/seven BLOCKING tools/migration 011 verified; real Live setup accepted. First named 30s timer was created under a generic label and spoken named cancellation reported not found: P-21 records the unresolved recognition/label path. Its expiry stop reconciled to server as elapsed. Owner then confirmed cancellation of an unnamed 120s timer; DB reason=cancelled before due, no local active alarm and cached stop acknowledgement complete. A second 30s background timer audibly rang; owner confirmed notification stop silenced it and removed the notification, with server/local elapsed state reconciled. Tapping the notification body/reopening the dedicated Activity and named-label acceptance remain open; beta is not declared ready. Controlled Live text probes preserve the requested label/select cancel_timer without tool execution, so the audio failure's exact cause remains unproven. |
| 2026-11-11 | Codex | P-16 (implementation) | Added owner-scoped cancel_timer, typed REST/Live effects, cancelled receipts and exact native AppFunction cancellation without an LLM round. Migration 011 preserves the first terminal timer reason; ambiguity, foreign/study IDs and early expiry are rejected. Durable local tombstones/outbox keep cleanup and server retries, reject late rearming and reconcile expiry stops through persisted network-constrained JobScheduler with backoff/periodic recovery. Updated declared-tool/API/migration expectations and isolated instrumentation background HTTP. Ruff/all 464 PostgreSQL-backed tests, all 100 JVM tests, APK/test APK builds and lint pass. Seventeen selected API 37 checks pass, including native playback, immediate/multiple/repeated cancellation, REST/Live/AppFunctions, failed/mismatched sync and actual platform job completion with injected HTTP. Actual usage: 2584 input prompt-only, 4710 full/repeat, 0 cached; separately adjusted size guards for the new declaration. ADR-052 recorded. P-16/P-17 stay open for real API 36 phone signal/silence/background acceptance; cloud and phone are not updated. |
| 2026-11-10 | Codex | P-17 (implementation) | Separated app-owned countdown expiry from study escalation: one durable ringing stage, private dismissible timer UI/notification/stop receiver and one shared native alarm-audio foreground service. Generation fences protect replacement/other timers; persisted ringing supports recovery and admitted local stops finish cleanup despite UI closure. FullScreenLockActivity is unchanged. Ruff/455 PostgreSQL tests, all 96 JVM tests, APK/test APK builds and lint pass. Final 12 selected API 37 tests pass, including exact-alarm delivery, UI/notification stop, service recovery, stale actions, study protection, AppFunctions/receipts and opt-in native Ringtone/AudioFocus playback. Reviewed the final UI screenshot. Headless emulator audio is not a physical audible test. P-17 stays open for owner's API 36 phone; P-16 tracks server reconciliation of local stops. ADR-051 added; no deployment or phone update. |
| 2026-11-10 | Codex | P-20 | A second WebSocket test race exposed rejected capability writes being misclassified as microphone errors. Routed them through existing bounded transport retries before audio allocation. The established-session fixture now closes only after receiving negotiation; a fake-socket regression rejects both capability writes and verifies bounded retries/zero microphone allocations. All 96 JVM tests and Android build/lint pass; retry limits unchanged. Backend Ruff/455 PostgreSQL tests pass. |
| 2026-11-10 | Codex | P-19 | A full JVM run during P-17 exposed the graceful WebSocket test assuming goodbye delivery despite the one-second forced-close watchdog. Gave only that delivery fixture an explicit ten-second grace window/five-second assertion wait. Production remains one second; dedicated stalled-peer race coverage retains 30ms. All 95 JVM tests, Android build/lint and Ruff/455 PostgreSQL tests pass. No production source change for this ticket. |
| 2026-11-10 | Codex | P-10a | Added strict explicit countdown seconds (1-14400), server-computed exact UTC duration, task timezone/DST validation, append-only migration 010 and stable timer identity/second-precision compact SQL slice. create_task now returns its own local effect; REST includes every distinct directive, with per-effect Android application and partial-failure warnings. Typed timers persist metadata and never launch external Clock; added generated AppFunction start_timer and prevented timer-to-task identity downgrade. Kept physical P-10/P-15/P-16/P-17 acceptance open, using implementation checkpoints to remove dependency cycles without weakening phone gates. Ruff/455 PostgreSQL-backed tests, 92 JVM tests, APK/test APK builds and lint pass; eight API 37 AppFunctions/receipt tests pass. Fixed the test helper's stale four-function inventory wait. Real Live validates 30s/3m/named-30s calls without execution; actual input 4617 with tools, 0 cached. No deployment or phone update. ADR-050 and SDK/budget references updated. |
| 2026-11-10 | Codex | P-15 (final cloud rollout) | Deployed 8b423c3 API-only with rollback source/image preserved. Public health=200; authenticated status/diagnostics=200 and unauthenticated=401; runtime confirms SDK 2.34.0 and all six Live declarations BLOCKING. Prepared clean matching-revision APK with the same signing certificate; it is not installed on the disconnected phone, so physical P-15 acceptance remains open. Stopped the test emulator and local dev-API, retaining test PostgreSQL and all data; the cloud server remains running. |
| 2026-11-10 | Codex | P-15 (provider ordering) | Deployed 20db7fd API-only; public revision/SDK/auth checks pass, original artifact volume retained. Current Google docs revealed 3.8 Live defaults to nonblocking tools; verified Behavior.BLOCKING in installed SDK, made it explicit and reran Ruff/all 435 backend tests. A real synthetic blocking Live probe made one create_task call, accepted an injected device failure and returned 255840 PCM bytes plus a failure-acknowledging Russian transcript; no DB/device effects or playback. Kept P-15 open for physical APK/receipt acceptance; moved future cost tracking P-18 to post-beta. |
| 2026-11-10 | Codex | P-15 (implementation); P-17 | Added negotiated, same-WebSocket device receipts before Live function responses, a three-second supported-client timeout, immediate unknown for legacy APKs, strict receipt validation and cached receipts without replaying lock actions. Android separates persisted reminders from unconfirmed/failed Clock requests; removed unconditional timer-start UI claims. Added truthful unsupported-cancellation guidance while P-16 remains open. Ruff/435 PostgreSQL-backed tests, 89 JVM tests, APK/test APK builds and lint pass. One isolated API 37 instrumentation test passes with real scheduler storage and injected Clock failure; no provider/mic calls or global data reset. Final prompt probe: 2550 input without tools, 4581 with tools/repeated, 0 cached. Recorded the owner's inappropriate study-lock timer expiry as P-17. P-15 remains open for phone acceptance. |
| 2026-11-10 | Owner / Codex | P-18 | Recorded the requested future token/USD spending section with detailed per-model/purpose/time history, totals, versioned rates and explicit unknown/billing-credit distinctions. Told owner the phone can be disconnected; the next physical install/check will be requested when a concrete build is ready. |
| 2026-11-10 | Owner / Codex | P-09 acceptance; P-15/P-16 | Owner confirmed the updated app responds and creates a five-minute timer on the real phone. Its initial French recognition remains P-11. Immediate cancellation failed despite a spoken success claim; recorded a prioritized device-receipt ticket (P-15) and exact timer cancellation (P-16). P-09 release identity checks are complete; the beta remains unready. |
| 2026-11-10 | Codex | P-09 (deployment) | Deployed tested revision 875c95a to the existing GCP VM as an API-only update; preserved .env, DB/artifact volumes and rollback image/source. Public HTTPS health=200; device status/internal diagnostics=200 with their tokens and 401 without auth; SDK=2.34.0 and revision match. A manual provider probe confirmed non-null Live setup_complete with application config (no audio/tools). Android lint passes. Built a clean matching APK and installed on the owner's Android 16/API 36 phone after verifying the same signing certificate; retained data/default-assistant selection. Physical interaction check remains pending because this phone blocks shell input injection; asked owner to press the diagnostic action and try a harmless voice question. |
| 2026-11-10 | Codex | P-09 (in progress) | Implemented safe image/APK identity and authenticated status inspection without model calls; added contract/auth/invalid-stamp tests and release procedure (ADR-048). Ruff and all 427 backend tests pass with real local PostgreSQL; Android assembleDebug and all 87 JVM tests pass. Recovered Docker Desktop after a stale Secrets Engine socket failure by preserving its socket-only directory under a backup name; no data reset. Restored GCP access and identified the existing VM/deployment/volume; cloud update and physical-phone acceptance are still pending. |
| 2026-11-10 | Codex | Audit / P-09–P-14 | Reviewed 11 commits after 901c2eb through ca8e1bf and the owner's reported assistant failures. Read-only cloud health/tasks work, but diagnostic routes are missing from deployed OpenAPI and diagnostics GET returns 404. Reproduced timer contract/timezone issues with AsyncMock and traced missing ordinary Flash/text/screenshot flows and setup-only fallback. Added readiness report and six open beta acceptance tickets; no production code/deployment/model calls changed. Ruff passes; backend: 297 passed, 125 skipped without test DB; Android assembleDebug and a forced rerun of all 86 JVM tests pass. Physical voice behavior was not measured because no device is connected. |
| 2026-11-08 | Antigravity | P-08 | Added fast Live VAD (`silence_duration_ms=400`, `include_thoughts=False`) and `thought` part filtering in `live.py`; enriched `create_task` with timer schedule shifting and `timer_seconds`; added `LiveToolAction.TaskCreated` + `EscalationAlarmScheduler` + native `AlarmClock.ACTION_SET_TIMER` on Android, per-turn transcript accumulation in `LiveConversation`, manual `finishUserTurn()` button, and 512-packet audio buffers (`ADR-047`). |
| 2026-11-08 | Antigravity | P-07 | Pinned `google-genai==2.34.0` in `backend/pyproject.toml` to prevent `3.0.0` Live API 404s, and added `DiagnosticsStore`, `POST /api/v1/diagnostics/client-events`, `GET /internal/diagnostics/recent`, and Android `ClientDiagnosticsReporter` (`ADR-046`). |
| 2026-11-07 | Owner / Antigravity | P-06 | Owner selected Google Cloud Free Tier (`e2-micro` VM). Added `docker-compose.prod.yml` (`db` + `api` tuned for 1 GiB RAM + `caddy:2-alpine` TLS/WSS proxy), `deploy/gcp/Caddyfile` (validated with `caddy:2-alpine`), `deploy/gcp/bootstrap-e2-micro.sh` (2 GiB swap + Docker + free `.sslip.io` domain detection), and `test_deployment_config.py` (`ADR-045`). All 58 backlog tickets are now `done`. |
| 2026-11-07 | Owner / Antigravity | P-01 | Owner confirmed Option A: keep the static per-device bearer token authentication scheme from `B-12` (`DEVICE_TOKENS` in `.env` and `BuildConfig.DEVICE_API_TOKEN` on Android, plus `INTERNAL_API_TOKEN` for `/internal/*`) as the final identity and auth architecture; no OAuth/login UI required (`ADR-044`). |
| 2026-11-07 | Antigravity | P-05 | Added `POST /api/v1/tasks/{task_id}/artifact/review` (`MemoryRepository.review_homework_artifact`) marking ready homework tasks `completed` and logging `homework_reviewed`. Added `fetchHomeworkArtifact`, `markHomeworkReviewed`, and in-app draft reader/review controls in `TodayTasksScreen` and `MainActivity`. Added backend unit/PostgreSQL tests and Android JVM contract tests. |
| 2026-11-07 | Antigravity | P-04 | Added owner-scoped `GET /api/v1/tasks/today` (`MemoryRepository.list_today_tasks`) returning local timestamps, resistance level, escalation level, `snooze_count`, and `excuse_history` with 0 prompt token impact. Added Android `TodayTasksScreen`, DTOs, and `fetchTodayTasks()` in `MainActivity`. Added backend unit/PostgreSQL tests (`test_today_tasks.py`) and Android JVM contract test. |
| 2026-11-07 | Antigravity | P-03 | Added `009_study_materials_ingestion.sql`, `POST/GET /api/v1/study-materials` with deterministic prefix canonicalization, 200k-char cap, `cache_eligible` (`>=1024` tokens) metadata, and wildcard-safe exact-first `subject_tag` resolution in `fetch_study_material_prefix`. Added Android `ACTION_SEND` (`text/plain`, `text/markdown`) share target on `MainActivity`, `SharedStudyMaterialDraft`, and `StudyMaterialsScreen`. Added backend unit/PostgreSQL tests (`test_study_materials.py`), Android JVM test, and API 37 share-intent UI test. |
| 2026-11-07 | Antigravity | P-02 | Added `IdentitySummary.timezone` (IANA-validated, default `Asia/Tokyo`) and migration `008_user_timezones.sql` (`format_local_iso_minute`, 3-arg `get_active_tasks_slice`, `user_archivist_due_date`). Rendered `<ACTIVE_TASKS_36H>` and REST/Live `<RUNTIME_STATE now="...">` in each user's local timezone and updated Nightly Archivist polling/consolidation to run at each user's local 03:00 with fallback to `ARCHIVIST_TIMEZONE`. Added 10 unit/PostgreSQL tests in `test_timezones.py`; Ruff and 409 backend tests (122 PostgreSQL) pass. |
| 2026-11-06 | Antigravity | A-14 | Added migration `007_study_session_recovery.sql` and owner-scoped `GET /api/v1/subagent/study-session` (`/{task_id}`) recovery for active sessions (`opening_question`, `last_answer`, `deadline_epoch_ms`, `remaining_seconds`) and validated `StudyMasteryReport` completions with 0 prompt token impact. Restored Android `StudySprintScreen` after ambiguous failures, process/state loss, fresh entry, and assistant overlay handoff (`Открыть учебный спринт`) without unlocking on timer expiry. Added 18 backend, 4 JVM, and 2 API 37 tests; all 81 JVM, 44 ordinary API 37 tests, `assembleDebug`, `lintDebug`, Ruff and 399 backend tests (120 PostgreSQL) pass. |
| 2026-11-06 | Antigravity | A-13 | Validated task/generation on lock entry and `onNewIntent`, added FIFO `LockInterventionQueue` with saved-state persistence, isolated per-generation playback/alarm cancellation, and fenced Live/REST task/generation ownership across queued tasks. Added 5 JVM and 3 API 37 tests; all 77 JVM, 41 ordinary API 37 tests, `assembleDebug`, `lintDebug`, Ruff and 381 backend tests pass. |
| 2026-11-04 | Codex | B-11 | Added shared disposable DB fixtures and repository/transaction/concurrency coverage; CI now has a separate pgvector service-backed job. Workflow YAML validated locally. Ruff passed; pytest with PostgreSQL: 105 passed (14 integration). No API calls or hosted CI run. |
| 2026-11-04 | Codex | B-10 | Rewrote Live bridge with separate runtime input, Live declarations, shared dispatch/model responses and confirmed device results. Added full-duplex lifecycle/replay/error tests and wire contract; real setup with tools returned PCM 24k audio. B-18 records provider cancellation gap. Ruff passed; pytest with PostgreSQL: 96 passed. |
| 2026-11-04 | Codex | B-09 | Added immutable/checksummed migration runner, idempotent 002 repairs and asyncpg pgvector codec; adopted project legacy schema and verified repeat no-op. Real disposable-DB checks passed; Ruff passed, pytest with TEST_DATABASE_URL: 83 passed, no xfails. README and ADR-011 updated. |
| 2026-11-04 | Codex | O-06 | Found existing native PostgreSQL on 5432; isolated project Docker DB on 127.0.0.1:55432 and verified asyncpg access without stopping native services or resetting volumes. |
| 2026-11-04 | Codex | O-02 | After restart, verified Docker Engine and started PostgreSQL/pgvector via compose; pg_isready passed. Existing volumes were not reset. |
| 2026-11-04 | Codex | O-02 (partial) | Installed Docker Desktop 4.98.0 / WSL 2.7.14, verified CLI/Compose and enabled WSL components. Windows restart required before engine verification; O-02 remains owner and B-09 remains todo. |
| 2026-11-04 | Codex | O-05 | Owner replenished Prepay balance; successful real model requests confirm the billing blocker is resolved. |
| 2026-11-04 | Codex | O-03 | Confirmed required key loads from ignored root `.env`; no secret value printed or committed. |
| 2026-11-04 | Codex | O-01 | Installed user-scoped Python 3.12.10 with winget (installer hash verified); confirmed launcher selection and venv creation. |
| 2026-11-04 | Codex | B-01 | Installed editable backend with dev dependencies in `.venv`; Ruff passed, pytest: 6 passed / 4 xfailed; documented verified Windows setup. |
| 2026-11-04 | Codex | B-02 | Centralized typed settings and model defaults, loaded root `.env`, removed fake key, validated credentials before network startup; added ADR-004 and configuration tests. Ruff passed; pytest: 15 passed / 4 xfailed. |
| 2026-11-04 | Codex | B-03 | Split backend into modules, introduced app-scoped runtime dependencies, updated imports/rules/skills and ADR-005. Exact OpenAPI baseline and two-app resource isolation verified; Ruff passed, pytest: 17 passed / 4 xfailed. |
| 2026-11-04 | Codex | B-04 | Added injectable Interactions gateway, migrated all consumers to SDK-verified requests/results, guarded replayed call ids, added FakeLLMClient and API-flow tests, documented SDK output helpers and ADR-006. Ruff passed; pytest: 33 passed / 3 xfailed. |
| 2026-11-04 | Codex | B-05 | Expanded local tool-schema references and removed schema titles without losing parameter names/defaults/constraints; declarations: 7204 UTF-8 bytes (was 8417). Added B-17 for full input-budget accounting and ADR-007. Ruff passed; pytest: 38 passed / 2 xfailed. |
| 2026-11-04 | Codex | B-06 | Added shared dispatcher/outcomes/jobs, bounded REST tool rounds with explicit rejection/fallback, structured errors and memory category filtering. Added per-tool and API regression coverage; ADR-008 and SDK notes updated. Ruff passed; pytest: 63 passed / 2 xfailed. |
| 2026-11-04 | Codex | B-07 | Switched TTS to base64 WAV, gated ordinary reply speech, overlapped owned archive tasks with synthesis and added cancellation/error coverage. Valid WAV verified in REST alarm directive; ADR-009 and setup/SDK docs updated. Ruff passed; pytest: 70 passed / 2 xfailed. |
| 2026-11-04 | Codex | B-08 (partial), O-05 | Authenticated catalog confirms selected model IDs; added catalog/probe CLI, selected available archivist/embedding defaults and requested 768-d embeddings. Real probes blocked by depleted prepaid credits (HTTP 402); Live setup returned 1011. B-08 remains blocked. Ruff passed; pytest: 76 passed / 1 xfailed. |
| 2026-11-04 | Codex | B-08 | After owner restored Prepay, all six real model probes passed: Interactions, WAV TTS, Live setup and 768-d embeddings. Raised diagnostic text budget to avoid incomplete probe replies; updated verified model statuses. Ruff passed; pytest: 76 passed / 1 xfailed. |
| 2026-11-03 | Claude / Gemini 4 Argon (Antigravity) | F-00, F-01 | Imported Gemini monorepo, audited code, verified SDK `google-genai==2.34.0`, wrote backlog/ADRs, fixed boot blockers (`app.main` relative imports, `pg_cron` removal), added smoke + strict `xfail` contract tests and GitHub Actions CI. |
| 2026-11-04 | Codex | B-12 | Added device/internal bearer auth, removed client identity, authenticated Live upgrades, owner-bound expiring voice sessions and tutor session checks/rotation. Configured ignored local credentials, updated Android source and ADR-014; recorded B-19/B-20 follow-ups. Ruff passed; pytest: 139 passed (16 PostgreSQL); local migration 003 applied. Android build awaits O-04/A-01. |
| 2026-11-04 | Codex | B-13 | Added app-owned 03:00 scheduler (configurable Tokyo timezone), durable daily receipts and cross-process advisory locks, atomic consolidation, timeout/retry isolation and shutdown cleanup. Verified cutoff/DST behavior, concurrent profile edits and rollback; ADR-015/tzdata documented. Ruff passed; pytest: 169 passed (27 PostgreSQL); migration 004 applied locally. |
| 2026-11-04 | Codex | B-14 | Added owner-checked routine job queue/claims, bounded isolated generation retries, atomic full Markdown storage, failure/cancellation states and logs, transactional publication and authenticated artifact download. Added ADR-016 and B-21/B-22 recovery/cleanup follow-ups. Ruff passed; pytest: 210 passed (41 PostgreSQL); migration 005 applied locally. |
| 2026-11-05 | Codex | B-15 | Built/started non-root API Docker image with migration entrypoint, db health dependency, private persistent artifact volume and public bounded healthz. Verified healthy services, UID 10001, HTTP 200, no dotenv in image and volume persistence after recreation. Ruff passed; pytest: 214 passed (41 PostgreSQL). |
| 2026-11-05 | Codex | B-16 | Added per-turn numeric usage aggregation across tool rounds and unknown/error-path handling; synthetic prompt/full-size guards and reproducible real budget probe. Owner explicitly accepts 4435 input/request and keeps prompts/tools; updated AGENTS.md/ADR-018. Ruff passed; pytest: 219 passed (41 PostgreSQL). |
| 2026-11-05 | Codex | B-17 | Recorded full-tool/prompt-only/repeat API comparison (4435/2404/4435 input; cached 0), declaration overhead and char-estimate limitations in TOKEN_BUDGET.md/ADR-019. Owner retains current prompts/tools; full request remains the optimization target. Existing tested diagnostic and size guards cover all declarations; 219 tests remain green. |
| 2026-11-05 | Codex | B-15 (packaging follow-up) | Excluded legacy source bytecode from Docker context, rebuilt/restarted API with B-16 telemetry and verified UID 10001, no source pyc/dotenv, and healthy startup. Existing data volumes preserved. |
| 2026-11-05 | Codex | B-18 | Added responsive Live tool cancellation with a separate serialized dispatch queue, cancelled-id/replay guards and truthful running/finished result reporting. Verified pending/same-frame/in-flight/committed/interruption/disconnect races; SDK/architecture and ADR-020 updated. Restarted stopped Docker engine for DB checks; Ruff passed; pytest: 228 passed (41 PostgreSQL). |
| 2026-11-05 | Codex | B-19 | Added bounded expired-session cleanup to each shared scheduler poll, with SKIP LOCKED concurrency, live-record preservation, timeout and failure isolation. ADR-021/architecture updated. Ruff passed; pytest: 234 passed (44 PostgreSQL). |
| 2026-11-05 | Codex | B-20 | Serialized tutor turns per task with nonblocking advisory locks, rechecks, conditional publication and explicit 409/504 behavior. Preserved concurrent task changes and retryability on cancellation/write failures; added B-23 for existing study success/report validation gaps and ADR-022. Ruff passed; pytest: 249 passed (57 PostgreSQL). |
| 2026-11-05 | Codex | B-21 | Added durable homework claim leases/heartbeats, fenced writes/files, stored attempt limits and checkpoint-based recovery with bounded independent startup polling. Verified crashes, two pollers, heartbeat loss, stale owners, lost commit ack and shutdown. Ruff passed; pytest: 274 passed (75 PostgreSQL). Stopped old API, applied 006 through the rebuilt container and verified healthy non-root recovery-enabled startup; ADR-023 documented. |
| 2026-11-05 | Codex | B-22 | Added independent grace-based artifact collection with row-locked reference/live-lease checks, file identity rechecks and cancellation-drained unlink. Preserved all checkpoints, legacy ready files and active writes; tested publication/deletion races, late cancelled writes, concurrent collectors, contention, links and lifecycle. ADR-024 documented. Ruff passed; pytest: 296 passed (87 PostgreSQL). Rebuilt/restarted API; healthz returned 200 with cleanup enabled. |
| 2026-11-05 | Codex | B-23 | Authorized pending/snoozed exam starts before model access, serialized and version-fenced publication, reused the transaction connection for materials and required commit before success. Added strict complete mastery reports and rejected invalid/incomplete tutor replies without invented scores or session advancement. Verified concurrent changes, single-connection operation, retries and deferred commit failures; ADR-025 documented. Ruff passed; pytest: 381 passed (117 PostgreSQL). Rebuilt/restarted API; healthz returned 200. |
| 2026-11-05 | Codex | O-04 | Installed checksum-verified Android Studio Rabbit 2 2026.2.2.8 side by side, command-line tools 23/Android CLI 1.1.16717390, Platform 37.0 r2, Build Tools 37.0.0, Emulator 37.2.13 and Google APIs x86_64 image r8. Preserved existing IDE/SDK/AVD; added versioned Start Menu shortcut. Created AssistantSecretary_API_37 and verified WHPX, ADB device readiness, completed boot, SDK 37/release 17. Ruff passed; pytest: 381 passed (117 PostgreSQL). A-01 is now unblocked. |
| 2026-11-05 | Codex | A-01 | Added verified Gradle 9.4.1 wrapper, AGP 9.2.1/built-in Kotlin 2.2.10 catalog, JVM 21, AndroidX/build settings and native theme/Russian labels/vector icon. Fixed AppFunctions alpha01 annotation/provider and OkHttp 4 syntax needed to compile without fake SDK classes. assembleDebug passed with refreshed wrapper; verified APK v2 signature, package/API 37 and label. Ruff passed; pytest: 381 passed (117 PostgreSQL). ADR-026 documents the compatibility baseline; component wiring and function discovery remain A-02/A-11. |
| 2026-11-05 | Codex | A-02 | Fixed Application/Assist/voice-session/recognizer declarations, moved the plain AppFunctions provider to mcp and removed invalid provider/legacy sidecar Service entries. Added Russian Assist/settings UI and a protected non-default recognition adapter with explicit error responses. assembleDebug and 4 on-device instrumentation tests passed on API 37; installed APK cold-start and native assistant-settings shortcut visually verified. Ruff passed; pytest: 381 passed (117 PostgreSQL). ADR-027 records component decisions and test-only dependencies; AppFunctions registration remains A-11. |
| 2026-11-06 | Codex | A-03 | Extracted 11 unchanged Kotlin declarations into live/net/voice/UI/escalation files and updated imports, preserving all Manifest component/provider names and original bodies/comments (SHA-256 checked). Removed both monoliths; every main Kotlin class/object now has its own matching file. Updated repository map/current ticket pointers and ADR-028. assembleDebug and 4 API 37 instrumented tests passed. Ruff passed; pytest: 381 passed (117 PostgreSQL). Restarted the existing emulator/Docker engine for checks without resetting data. |
| 2026-11-06 | Codex | A-04 | Added variant BuildConfig backend bases and shared AppConfig, scoped generated debug cleartext policy and strict explicit HTTPS/WSS release settings. Preserved bearer wiring and restored temporary test properties byte-for-byte. Real API 37 host health probe exposed ACCESS_LOCAL_NETWORK; declared it only in debug, verified test grant and added onboarding handling to A-07. Final assembleDebug and 6 device tests passed, including host /healthz without Gemini; LAN/TLS/invalid-config and unsigned release policy checks passed. Ruff passed; pytest: 381 passed (117 PostgreSQL). ADR-029 documented. |
| 2026-11-06 | Codex | A-05 | Added kotlinx.serialization DTOs and typed cancellable REST results for voice/study turns. Updated all five voice-turn call sites to Russian failure messages; local alarm exceptions preserve committed server success with a warning. Protected mutations from redirects/replays, including 503/Retry-After: 0. Verified bearer/contracts, invalid responses, HTTP/network/timeouts and cancellation before headers/during body with 15 JVM tests; assembleDebug and all 7 API 37 tests passed, including actual airplane-mode sprint UI and Back retention with restored settings. Ruff passed; pytest: 381 passed (117 PostgreSQL). No Gemini calls; ADR-030 documented. |
| 2026-11-06 | Codex | A-06 | Added a per-session Lifecycle/SavedState owner on both window decor and ComposeView, with show/hide transitions, retained hidden composition and terminal destruction/disposal. Added an injectable voice resource boundary, duplicate-show protection and close on direct destruction. Three new API 37 tests render actual content in an Activity host, check owner/event isolation, rememberSaveable, effect disposal and lifecycle coroutine cancellation without audio/provider calls. assembleDebug, all 10 device tests and 15 JVM tests passed; Ruff passed; pytest: 381 passed (117 PostgreSQL). ADR-031 records existing explicit AndroidX dependencies and test limits; pre-existing Live late-callback races recorded as A-12. |
| 2026-11-06 | Codex | A-07 | Added launcher MainActivity and Russian permission/capability checklist with user-initiated requests, rationale/denial/settings handling and fresh system status on resume. Conditionally expose API 37 local-network access, read actual alarm/notification/full-screen/assistant/battery capabilities, and route Assist/settings entries to setup. Generic assistant-role requests cancelled on the emulator; verified the system picker, real selection and restored Google. Native grant/denial/revocation and alarm/full-screen settings smoke checks passed without audio/Gemini. Five new device tests added; final assembleDebug, all 15 API 37 tests and 15 JVM tests passed. Ruff passed; pytest: 381 passed (117 PostgreSQL). ADR-032 documented; no new dependencies/permissions. |
| 2026-11-06 | Codex | A-08 | Added generation-fenced DataStore alarm intent/progress, private atomic WAV storage and independent exact soft/voice deadlines. Recover pending alarms after unlocked boot/update/permission/UI return; ignore stale/duplicate delivery, preserve durable failures and fence confirmed study cancellation to pre-request generations. Replaced the long-lived microphone FGS/timer with notification-mediated entry and bounded mediaPlayback-only TTS, playback handoff and visible/resumed microphone gating. Removed direct boot and microphone/systemExempted FGS claims. Verified 28 JVM tests, 23 ordinary API 37 tests, assembleDebug and Android lint; reboot probe separately passed seed/actual reboot/verify without manual restoration (ordinary probe skip intentional). Ruff passed; pytest: 381 passed (117 PostgreSQL). No Gemini/audio capture; ADR-033 and architecture updated. Recorded existing multi-intent lock UI gap as A-13; preserved other local settings while escaping SDK path for lint. |
| 2026-11-06 | Codex | A-09 | Replaced raw Live call handling with shared typed server results, strict confirmation validation and generation-checked device effects. Preserve a replacement reminder before confirmed reschedule unlock; standalone sync, cancellation, malformed/wrong-task/failed results never unlock. Validated study sessions show their question. Added bounded reconnects without PCM/command replay, visible errors and manual retry in lock/overlay, injectable audio and local WebSocket tests. assembleDebug, Android lint, 41 JVM and 27 ordinary API 37 tests pass (reboot probe intentionally skipped); Ruff and 381 backend tests pass (117 PostgreSQL). No Gemini calls/audio capture. ADR-034 and architecture updated; detailed shutdown races remain A-12, queued/stale intents A-13. |
| 2026-11-06 | Codex | A-10 | Added retained study sprint state, direct answer/finish requests with latest session IDs, editable system dictation, original countdown deadlines and strict completed-report validation. Preserve drafts and pending work across errors/recreation, show the report before confirmed lock release, and never unlock on timer expiry. Added 8 controller tests, malformed HTTP report cases and 4 API 37 UI tests with local HTTP/recognizer interception. assembleDebug, lint, 50 JVM and 31 ordinary device tests pass after the separately tracked A-15 setup test-cache repair (reboot probe intentionally skipped); Ruff and 381 backend tests pass (117 PostgreSQL). Layouts visually checked; no Gemini, recognizer service or microphone calls. ADR-035 documented; authoritative lost-response/fresh-entry recovery recorded as A-14. |
| 2026-11-06 | Codex | A-15 | Fixed setup test navigation after repeated full-suite-only assistant/battery failures: clear UiAutomation node cache before text queries and await the setup title before scrolling. Removed temporary tree diagnostics; no production changes, retries or weakened assertions. Full API 37 suite passes all 31 ordinary tests with backendSmoke/networkFailureSmoke enabled (one intentional reboot-probe skip); final assembleDebug, lint and 50 JVM tests pass. Ruff and all 381 backend tests pass. |
| 2026-11-06 | Codex | A-11 | Migrated AppFunctions to verified rc01 runtime/compiler with KSP 2.3.13, generated platform service/inventory/v2 XML and protected manifest registration. Removed obsolete alpha01 service dependency/context API, added KDoc parameters and input validation, and preserved 45-minute defaults with nullable arguments. OS discovery lists all four functions; real platform executions with injected HTTP verify forwarding, confirmed alarms/study acknowledgement, rejection, failures and cancellation. assembleDebug, lint, 50 JVM and 36 ordinary API 37 tests pass (one intentional reboot-probe skip); Ruff and 381 backend tests pass (117 PostgreSQL). No Gemini/audio capture. ADR-036, architecture, map and verified AppFunctions SDK reference documented; external assistant selection and study UI recovery are not claimed. |
| 2026-11-06 | Codex | A-12 | Made Live shutdown terminal across delayed handshake/factory/audio/callback work, with attempt-owned close-once resources, cancelled actor/queues/backoff and a one-second forced socket-close deadline. Added leased PCM endpoints/nonblocking workers, exact partial writes, interrupt epochs, independent permission-loss shutdown and stop-before-release. Owner cancellation and DataStore commit-admission guards prevent queued stale effects/UI while preserving already admitted reminders; cancelled WAV preparation is collected. Added 22 JVM and 2 API 37 race tests. assembleDebug, lint, all 72 JVM and 38 ordinary device tests pass (one intentional reboot-probe skip); Ruff and 381 backend tests pass (117 PostgreSQL). No Gemini/audio capture or dependencies; ADR-037 and architecture updated. |
