# Architectural Decision Log (DECISIONS.md)

> Append-only log of architectural and tooling choices.
> Before changing a library, database pattern, model ID, or client-server contract, read this file and add a new entry (`ADR-NNN`).

---

## ADR-001 — Single source of truth for agent rules (`AGENTS.md`) and `.agents/` layout
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** The imported archive contained three byte-identical 7.4 KB rule files (`AGENTS.md`, `GEMINI.md`, `.agent/rules/architecture-rules.md`). Antigravity loads all discovered rule files on every turn, which tripled context usage and risked drift if one file was edited without the others.
- **Decision:**
  1. Keep all always-on rules in root `AGENTS.md` (compact, <120 lines).
  2. Make `GEMINI.md` a short pointer to `AGENTS.md`.
  3. Rename `.agent/` → `.agents/` (standard Antigravity workspace folder) and delete the duplicate `.agents/rules/architecture-rules.md`.
  4. Move long-form architecture to `docs/ARCHITECTURE.md`, work queue to `docs/BACKLOG.md`, and verified SDK signatures to `docs/sdk-reference/google-genai-interactions.md`.

---

## ADR-002 — Pin `google-genai >= 2.34.0` and mandate verified SDK reference
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** The initial `backend/app/main.py` was generated against a hallucinated SDK surface (`types.InteractionConfig`, `types.ThinkingConfig` nested inside it, `interaction.tool_calls`, `interaction.outputs[*].inline_data`), and `pyproject.toml` specified `google-genai>=1.5.0` (which did not even have the `interactions` namespace). Introspection of `google-genai==2.34.0` confirmed the real `CreateModelInteraction`, `GenerationConfig`, and `Interaction.steps` schemas.
- **Decision:**
  1. Require `google-genai>=2.34.0` in `backend/pyproject.toml` and `backend/requirements.txt`.
  2. Document all verified request/response shapes in `docs/sdk-reference/google-genai-interactions.md`.
  3. Route all LLM calls through a single gateway module (ticket `B-04`) so unit tests can inject a fake client without network calls.

---

## ADR-003 — Remove `pg_cron` extension from `001_init_schema.sql`
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** `docker-compose.yml` uses `pgvector/pgvector:pg16`, which does not bundle the `pg_cron` extension. Because `docker-entrypoint-initdb.d` runs `psql` with `ON_ERROR_STOP=1`, `CREATE EXTENSION IF NOT EXISTS "pg_cron"` caused the entire init script to abort before creating any tables. Furthermore, `001_init_schema.sql` never created any `cron.schedule(...)` jobs anyway — it only exposed `POST /internal/cron/nightly-archivist/{user_id}` in FastAPI.
- **Decision:** Remove `CREATE EXTENSION IF NOT EXISTS "pg_cron"` from `001_init_schema.sql` so the database container initializes cleanly. Scheduling of the 03:00 AM archivist will be handled in ticket `B-13` (in-process scheduler or external cron trigger).

---

## ADR-004 — Typed startup settings with `pydantic-settings` (B-02)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Direct environment reads did not load `.env`, supplied a fake API key, and scattered model selection in `main.py`.
- **Decision:** Add `pydantic-settings>=2.7.0` to both dependency manifests for Pydantic v2 validation, environment parsing and dotenv loading. `app/config.py` owns model defaults and `Settings`; the repository-root `.env` path is absolute so launching from `backend/` works. Environment variables override dotenv values; unrelated dotenv entries are ignored. Load settings during lifespan startup, before network resources, keeping imports and unit tests independent of credentials. Require a nonblank `SecretStr` API key and report only invalid field names on startup errors. Runtime calls use loaded model settings. Keep current model defaults pending B-08; expose `max_tool_rounds` and `enable_reply_tts` now, with enforcement deferred to B-06/B-07 respectively.

---

## ADR-005 — Application-scoped resources and module boundaries (B-03)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** `main.py` mixed route contracts, persistence, prompts, SDK calls and workers around a mutable module-global state, preventing independent application instances.
- **Decision:** Keep application creation, lifespan and router registration in `main.py`. Store the typed `AppState` container at `app.state.runtime`; resolve it via `HTTPConnection` dependencies for both REST and WebSocket routes. Pass it explicitly to services and background jobs. Separate contracts/routes (`api/`), persona/tool schemas (`schemas/`), prompt builders (`prompts.py`), repository (`db/`), helpers (`services/`) and workers (`workers/`). Preserve the existing OpenAPI exactly and keep known SDK/dispatcher defects for B-04/B-06/B-10. No new dependencies.

---

## ADR-006 — Thin, injectable Interactions gateway (B-04)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Interactions consumers used nonexistent SDK config classes and tool-response fields. Tests need to validate real SDK contracts without credentials or network access.
- **Decision:** Only `services/llm.py` calls `client.aio.interactions.create`. Pass the application client explicitly, use dictionary `generation_config` and `response_format`, and retain raw interaction responses behind small structural protocols. Extract pending calls from `steps` only for `requires_action`; serialize results as `function_result` with original call ids, names and `is_error`. The orchestrator deduplicates handled call ids within each turn. Tutors and homework workers start fresh interactions; subsequent tutor turns and orchestrator results chain via `previous_interaction_id`. Scripted tests validate requests/responses against installed SDK types. Live and embeddings retain their separate APIs. WAV output, bounded dispatch and API model verification remain in B-07/B-06/B-08.

---

## ADR-007 — Inline function parameter schemas at the declaration boundary (B-05)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Pydantic emits local `$defs`/`$ref` links and schema titles that add payload size and may be rejected by Gemini function declarations.
- **Decision:** Generate every tool's parameters through `schemas/function_parameters.py::to_function_parameters`. Expand local acyclic references and remove schema title metadata without changing property names, literal default data or validation constraints. Reject recursive and unsupported references explicitly. Leave Pydantic models and REST/OpenAPI schema generation intact. No additional dependencies. Tests report the full serialized declaration size; total token-budget accounting is tracked in B-17. Actual provider acceptance still requires API verification.

---

## ADR-008 — Transport-independent tool outcomes and bounded execution (B-06)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** REST contained all tool logic, unknown tools looked successful, tool exceptions interrupted conversations, and memory search ignored its category filter.
- **Decision:** Put validation/execution in `services/tools.py::dispatch(name, args, ctx)`. Return a `ToolOutcome` with payload, error flag, successful action, optional alarm/tutor session and background-job descriptors. REST schedules returned jobs and exposes only successful side effects. Live will reuse this dispatcher in B-10. Recoverable failures become structured tool results without raw database exception text. Cap executed rounds using `max_tool_rounds`; close excess pending calls with an error result and one final request with no tools, then speak a fixed fallback. Keep previously completed actions and suppress duplicate call ids. Repository memory search wraps the existing SQL function, removing its inner limit only for category-filtered searches, applying the filter before the final top-k limit. This avoids changing the applied schema before B-09; real database coverage remains B-11. No new dependencies.

---

## ADR-009 — WAV speech and owned concurrent archive logging (B-07)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Android saves synthesized speech as `.wav`, while the backend requested raw PCM. Ordinary replies always waited for speech synthesis, and archive work started only after the response.
- **Decision:** Request WAV from Interactions and return the SDK's base64 audio unchanged. Apply `enable_reply_tts` only to ordinary replies, preserving alarm speech and the existing enabled default. Start archive embedding/logging as an owned task while reply TTS runs; attach its completion to response background work so slow logging does not delay delivery of the reply. Cancel and await it if the turn fails or is cancelled before delivery. With TTS disabled, keep archive logging in response background work. Archive errors are logged without losing the text reply; TTS errors retain the existing text-only fallback. Tests use valid WAV fixtures and event synchronization rather than timing estimates. No new dependencies.

---

## ADR-010 — Catalog-backed defaults and explicit real model probes (B-08, partial)
- **Date:** 2026-11-04
- **Status:** Accepted; runtime verification blocked by O-05
- **Context:** The authenticated Gemini catalog contains the configured orchestrator, tutor, TTS and Live IDs but not the old archivist or embedding IDs. Successful listing does not establish generation access.
- **Decision:** Select catalog-listed `gemini-3.5-flash-lite` for the archivist and `gemini-embedding-001` for embeddings, explicitly requesting 768 dimensions to match the database. Update only obsolete matching defaults in the ignored local `.env`. Remove the obsolete archivist identity from its prompt without altering Orchestrator prompts or persona serialization. Provide `python -m scripts.check_models` for catalog/capability checks and `--probe` for small real Interactions/TTS/Live/embedding probes. Keep tests offline and suppress credential-bearing exception text in CLI output. On this run generation/embedding probes returned HTTP 402 (depleted prepaid credits), and Live setup failed with 1011. Do not claim runtime compatibility until probes succeed after account credits are restored. No dependencies added.
- **Billing clarification:** The owner has eligible GCP credits. Google's [Prepay documentation](https://aistudio.google.com/docs/billing#buy-credits) requires a positive Prepay balance to activate usage; eligible GCP credits are consumed first thereafter. HTTP 402 does not establish that the promotional credits are ineligible. No payment/account changes were made.
- **Resolution (2026-11-04):** O-05 is resolved by the owner. All six configured roles passed real API probes: text Interactions for orchestrator/tutor/archivist, nonempty WAV TTS (Fenrir accepted), Live setup handshake, and exactly 768 embedding dimensions. B-08 is complete. The checker now permits 256 text output tokens with low thinking for the orchestrator because its initial 32-token diagnostic limit produced an incomplete response. These are availability probes, not full application/streaming verification.

---

## ADR-011 — Immutable migrations, explicit legacy baseline and vector codec (B-09)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Compose only initialized fresh volumes, the legacy schema could not be replayed safely, persona defaults contained a wrong key, and vector parameters were built as strings.
- **Decision:** Freeze `001` unchanged. Add idempotent `002` repairs for indexes, triggers, persona default and existing payloads; preserve a customized lowercase study style if both keys exist. A small runner applies numbered SQL under a transaction-scoped advisory lock, records filenames/checksums, rejects changed/missing/reordered applied migrations and rolls back a failed batch. Normalize newline encoding when hashing to support Windows/Linux checkouts. Require explicit `--baseline` to adopt a reviewed legacy schema; validate core tables/types/functions and never replay its `001`. Remove compose's init-SQL mount so new volumes also use the runner. Add `pgvector>=0.5.1` for the maintained asyncpg codec ([official integration](https://github.com/pgvector/pgvector-python#asyncpg)), register it through pool `init`, and pass lists directly. Layer 1 serialization and task-slice SQL remain unchanged. Real migration/codec tests use uniquely named disposable databases; broader repository integration and CI remain B-11. Local port collision with native PostgreSQL was resolved separately in O-06.

---

## ADR-012 — Server-confirmed Live commands and owned full-duplex tasks (B-10)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Live forwarded raw tool arguments to Android, never executed/responded to them, mixed task state into cached instructions, and did not distinguish a completed turn from the end of the session.
- **Decision:** Convert declarations to Live `FunctionDeclaration.parameters_json_schema`, open sessions through an injectable gateway, and send dynamic context separately as user content. Execute shared dispatcher outcomes before sending `FunctionResponse`, then deliver device `tool_result` frames with explicit success and optional alarm/tutor data. Keep audio out of model tool results and JSON-encode database values. Reuse outcomes for repeated call ids; limit tool batches per model turn. Run input/output pumps until either ends, cancel/await the other and close the Live context. Start returned background jobs immediately, retain/await them on ordinary disconnect and cancel them on handler cancellation. Document the wire protocol in ARCHITECTURE §6.5. Real SDK setup/audio is smoke-tested; full behavior is tested with fake sessions and no real API in tests. Provider tool-call cancellation semantics are separately tracked in B-18; Android consumption remains A-09. No dependencies added.

---

## ADR-013 — Disposable PostgreSQL integration databases and a separate CI job (B-11)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** Database behavior had only narrow migration/codec coverage, and unit-only CI could not detect SQL or transaction regressions.
- **Decision:** Share per-test PostgreSQL fixtures in `tests/conftest.py`. Create a uniquely named `as_test_*` database on the configured test server and remove only that database in cleanup, including setup failures; migrated repository fixtures register the real vector codec. Keep real-DB tests under `integration`, selected through `TEST_DATABASE_URL`, with no Gemini calls. GitHub Actions runs a separate Python 3.12 integration job against the same `pgvector/pgvector:pg16` image with a readiness health check; the unit job excludes integration tests explicitly. No testcontainers or other dependencies added. Validate committed SQL/repository behavior, including forced transaction failures and concurrent updates, without changing production code or resetting the user's project database.

---

## ADR-014 — Server-derived device identity and scoped continuation IDs (B-12)
- **Date:** 2026-11-04
- **Status:** Accepted for development/first beta; production identity/provisioning remains P-01
- **Context:** Clients could select any owner UUID, continue arbitrary provider interaction IDs, and invoke internal consolidation without credentials. A full account/onboarding design is still pending.
- **Decision:** Configure UUID-to-device-secret lists in `DEVICE_TOKENS` and an independent `INTERNAL_API_TOKEN`, represented as SecretStr and compared with `secrets.compare_digest`. Deny unconfigured access; reject blank/duplicate device tokens and reuse of the internal secret. Resolve identity from Authorization Bearer for REST and the Live upgrade header before any model/database operation. Remove client identity fields (reject extras), remove the UUID from the Live URL, and retain internal path UUIDs solely as authorized administrative targets. Add append-only migration `003` with an owner-bound, one-hour registry of returned Orchestrator IDs; reject unowned/expired continuations before calling Gemini. Tutor continuation requires owner/task/current session/in-progress state and stores each new reply ID. Registry data never enters prompts or the three memory layers. Physical cleanup and tutor concurrency are explicit follow-ups B-19/B-20. Android development builds read a URL-safe device token from ignored local.properties into BuildConfig; secure production provisioning/storage remains P-01/A-04. Credentials require a restart to reload; existing Live sockets retain their handshake identity. No dependencies added; tests use injected fakes and disposable PostgreSQL databases.


---

## ADR-015 — App-owned nightly polling and atomic daily completion (B-13)
- **Date:** 2026-11-04
- **Status:** Accepted
- **Context:** The database image has no pg_cron, the archivist was only manually callable, and retries/concurrent invocations could repeat updates. Per-user timezone design remains P-02.
- **Decision:** Use a small application-owned asyncio loop rather than adding APScheduler or requiring external cron for one fixed daily job. Scan all database users after local 03:00 in a validated common ARCHIVIST_TIMEZONE (Asia/Tokyo default), catch up today's due run at startup, and wait 60 seconds between cycles. Do not replay every missed date. ARCHIVIST_ENABLED disables the loop; ARCHIVIST_TIMEOUT_SECONDS bounds user work (120 by default). Process users sequentially, isolate failures and retry unfinished dates on later polls. Cancel/await the task before pool shutdown. Add tzdata>=2025.2 because Windows lacks a system IANA database; Python's first-party package supplies ZoneInfo data ([Python documentation](https://docs.python.org/3.12/library/zoneinfo.html#data-sources)). Installed/verified tzdata 2026.6 locally.
- **Persistence:** Append-only migration 004 adds archivist_runs keyed by owner/local date. A nonblocking PostgreSQL transaction advisory lock per owner ([PostgreSQL 16 documentation](https://www.postgresql.org/docs/16/functions-admin.html#FUNCTIONS-ADVISORY-LOCKS)) coordinates all workers/manual calls. Commit persona, selected log flags and the successful/no-activity receipt atomically; failure/cancellation releases the lock and keeps the date retryable. Conditional persona writes preserve concurrent edits and defer consolidation. Use fixed local 03:00 calendar cutoffs (including DST) instead of retry-time NOW windows; preserve the existing 100-event cap and leave later/backlogged events for future runs. No scheduler/receipt state enters prompts or UserPersonaState. Daily database completion is idempotent; a crash after a paid provider response but before commit can still require another provider call. The manual endpoint shares the worker and processes the latest due date. Existing Interactions gateway/schema/prompt patterns are preserved; tests use fakes and disposable PostgreSQL databases.


---

## ADR-016 — Private full-text homework artifacts and bounded generation retries (B-14)
- **Date:** 2026-11-04
- **Status:** Accepted for local/beta storage
- **Context:** The worker returned a nonexistent local URI, truncated drafts into task descriptions, accepted unvalidated delegation and left failures delegated. Background execution exists in both REST and Live and must share ownership/state checks.
- **Decision:** Append migration 005 with one current homework_jobs generation per task: queued/running/ready/failed status, persisted request arguments, attempts, sanitized error code and private artifact key. Shared dispatch queues only the caller's active study_routine task under a task-row lock; reject queued/running/ready duplicates, allow explicit redelegation of failures. A compare-and-set claim prevents duplicate execution; generation checks prevent obsolete workers from modifying replacement jobs. Preserve the existing isolated Interactions gateway/prompt/settings model. Reject incomplete/empty output. Default to 3 attempts (configurable 1-5), 120 seconds each, with exponential delay starting at 1 second. Reuse valid text and saved files on local retries to avoid repeated provider calls. Exhaustion/graceful cancellation transactionally marks failure and writes homework_failed, reverting only still-delegated tasks to pending. Keep concurrent user reschedules/completions intact. Log exception types/phase only, never provider exception text, assignment bodies or filesystem paths.
- **Storage/API:** Introduce an injected ArtifactStore protocol and LocalArtifactStore. Write complete UTF-8 Markdown under ignored backend/artifacts using temporary files and atomic replacement. Use canonical owner/task/generation UUID keys and resolved-root validation; relative configured roots are backend-relative, independent of cwd. Keep descriptions unchanged and publish the ready state, authenticated API URL and success event in one database transaction. GET /api/v1/tasks/{task_id}/artifact uses existing device auth/owner lookup and returns a Markdown attachment with private/no-store and nosniff headers. Return 404 for missing/foreign tasks, 409 for unfinished/failed jobs and 503 for unavailable files, without paths/keys. No new dependencies or model tools; Android review UI remains P-05. Full drafts/job records do not enter Orchestrator prompts; compact ai_ready still derives from the existing artifact URL field.
- **Limits/follow-ups:** The filesystem and PostgreSQL do not share a transaction; failed publication/deletion/cancelled thread writes can leave private orphan files (B-22). Persisted requests do not yet imply durable execution: a process crash before launch/during work or a failure-recording outage can strand queued/running work (B-21). All server instances need access to the same persistent directory; add a compose volume in B-15, production storage choice remains P-06. Tests cover the full dispatcher/real database/fake model/file/download flow, ownership, repeated/concurrent work and transactional failure rollback without real API calls.


---

## ADR-017 — Non-root API container, startup migrations and readiness (B-15)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Decision:** Build from python:3.12-slim with runtime dependencies only, a whitelist Docker context and UID/GID 10001. Inject dotenv settings at runtime, override the database host to the compose db service and artifact root to /app/artifacts. Mount a named artifact volume, preserving pgdata and the existing host database port. Wait for PostgreSQL health, apply the existing locked/checksummed migration runner and exec uvicorn so shutdown signals reach the application. Healthz is a public bounded SELECT 1 readiness probe (200/503), with no model calls or private errors. Bind only host loopback port 8000; public TLS/deployment remains P-06. Verified real image startup, UID, absence of dotenv files from the image, HTTP readiness and artifact-volume persistence across forced API recreation. No new dependencies.


---

## ADR-018 — Measured Orchestrator budget and owner-approved current prompts (B-16)
- **Date:** 2026-11-05
- **Status:** Accepted by owner: "4435 норм. Оставляй как есть"
- **Context:** A real synthetic ten-task probe returned 2404 input tokens without declarations and 4435 with all six declarations; an identical repeat also returned 4435 with 0 cached. The original 300-600 ceiling is not met by existing prompts, and char/4 materially underestimates provider usage.
- **Decision:** Follow the owner's explicit instruction to keep current prompts/tools. Treat 300-600 as an optimization target rather than a beta release gate; update AGENTS.md and B-16 acceptance to an honest size-regression baseline. Do not silently claim prefix-cache savings or impose a new invented hard cap. Add per-logical-turn numeric-only usage aggregation at the gateway, including tool rounds and partial error paths; preserve unavailable/failed-request counters as unknown, not zero. Other worker/TTS/tutor calls are outside the Orchestrator meter. Bound synthetic fixture growth separately using clearly labeled character heuristics; retain a reproducible real probe for provider accounting. Multi-call turns can exceed one-request baseline. Full-tool/cache findings are recorded in B-17. No dependencies added.


---

## ADR-019 — Full declaration accounting and observed cache behavior (B-17)
- **Date:** 2026-11-05
- **Status:** Accepted; owner keeps current prompts/tools per ADR-018
- **Decision:** Include all six declarations in size reports and real request comparisons. Record the measured ten-task prompt-only/full/repeat inputs as 2404/4435/4435 and cached counts as 0/0/0. The 2031-token declaration overhead is part of total_input_tokens; initial_input_tokens=2402 does not account for it in this sample. Character/4 underestimates actual usage and is only a size guard. Keep static prefix structure but claim caching only when provider counters demonstrate it. The owner-approved current baseline supersedes enforcing 300-600 as a beta ceiling; the optimization target concerns the complete request, including any cached declarations. No tool/router/prompt changes and no extra dependencies. TOKEN_BUDGET.md preserves the fixture, measured limits and reproduction command; logical multi-call turns are aggregated separately from this single-request baseline.


---

## ADR-020 — Responsive Live cancellation with truthful side-effect reporting (B-18)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Decision:** Separate the Live receiver from a serialized tool queue so tool_call_cancellation.ids is handled during a running dispatch. Skip not-started cancelled calls, suppress late model results for known cancelled ids, and retain replay/round accounting at enqueue time. Do not abort a running dispatcher on provider cancellation because it may already have committed; report the actual device result with cancel_requested=true. Finished actions/background jobs are not compensated or labelled undone; interruption without explicit ids does not cancel tools. Send cancellation metadata (not_started/running/finished), which never authorizes lock release. Responses already sent/in-flight cannot be retracted. Drain queued work on normal provider EOF; own and cancel/await input/output/tool pumps on transport closure or handler cancellation. SDK 2.34.0 fields/docstrings verified locally; tests use deterministic gated fake streams rather than real provider cancellation. No dependencies or prompt/tool declaration changes.


---

## ADR-021 — Bounded nonblocking session expiry maintenance (B-19)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Decision:** Reuse the existing scheduler's minute polls, before the local nightly due check, for one at-most-500-row deletion statement. Select expired rows under FOR UPDATE SKIP LOCKED and delete/recheck expiry in the same statement, preserving live records and avoiding waits/double counting across instances. Bound cleanup to 5 seconds; log only count or exception type and continue nightly processing on failure. Cancellation propagates. ARCHIVIST_ENABLED=false disables this shared loop including maintenance; access expiry enforcement remains immediate independently of physical cleanup. No migration, dependency or prompt changes. Verified bounded/idempotent, concurrent and locked-row cleanup on disposable PostgreSQL databases and failure isolation with fakes.


---

## ADR-022 — Serialized tutor turns with conditional session publication (B-20)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Decision:** Authorize the current owner/task/session, acquire a nonblocking transaction advisory lock per task, then recheck current state before calling the tutor. Reject contention/races as 409 without another model call; preserve initial stale/unowned 403 behavior. Keep the model call and conditional publication in the transaction, without holding a task row lock during generation, so ordinary rescheduling remains responsive. Final/continuation UPDATE requires the original owner, active_interaction_id and in_progress status; return success only after transaction completion. A change during generation yields 409 without overwriting reschedules/new sessions/completions/deletion. A configurable 120-second whole-turn deadline returns 504; cancellation/failure releases the advisory lock and rolls back, allowing retry. Separate tasks do not block each other. No prompt/schema/dependency changes. Existing start/report validation weaknesses are explicitly deferred to B-23 rather than silently extending this concurrency ticket. Real PostgreSQL gated tests cover competing answers/finishes, state changes, independent tasks, deadline/cancellation and failed-write rollback.


---

## ADR-023 — Durable homework leases, fencing and checkpoint recovery (B-21)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Context:** Persisted B-14 requests could remain queued/running after a process crash, and retries needed to retain a shared budget rather than reset in each executor.
- **Decision:** Append migration 006 with lease_token/lease_expires_at, stored attempt_limit and model_interaction_id. Atomically claim queued/expired-running generations using SKIP LOCKED and a fresh token; renew every lease/3 (default 60 seconds). Fence every attempt, checkpoint, publication, release and failure by owner/generation/current unexpired lease. Reserve attempts atomically before work; configuration changes do not reset existing budgets. Recovery validates the persisted request and task eligibility. An independent application-owned poller starts immediately and every 5 seconds, with 2 recovery workers per process by default, separate from the archivist flag. Direct REST/Live background jobs continue through the same claim path. Poll/heartbeat errors are sanitized; ownership loss stops execution and leaves the record recoverable. Cancel/await the poller and its children before pool shutdown, requeueing owned recovery jobs with budget/checkpoint intact; immediate-job explicit cancellation retains failure semantics. No new dependencies or model/prompt/tool changes.
- **Files/publication:** Use a different opaque file UUID per lease so a stale thread cannot overwrite a newer claim. Checkpoint the file key/model interaction id before transactional ready publication and success event. A recovered checkpoint can publish even at the attempt limit without another provider request. Missing files can regenerate only within remaining budget. Ready state is never downgraded after lost commit acknowledgment; stale writes fail their token checks. Exactly-once database publication is distinct from provider billing: a crash before a durable checkpoint may require another paid attempt. Unreferenced files remain B-22; keep checkpoints and live-lease files when collecting. Existing generation-named ready files remain valid.
- **Rollout/verification:** Stop pre-006 executors before applying the migration; old unfenced code must not run alongside the new workers. Existing running rows with null lease are recoverable and legacy attempt_limit defaults to 3. Tests use fresh runtimes, forced expiry, two pollers, gated heartbeats, invalid requests, failed/lost publication acknowledgments and actual PostgreSQL; no real API calls. Prompts/persona/task-slice representation remain unchanged, and recovery metadata is never added to model context.


---

## ADR-024 — Reference-guarded private artifact collection (B-22)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Decision:** Own a separate application startup/hourly collector, independent of archivist/recovery flags, with a configurable 24-hour mtime grace (minimum 60 seconds). Scan only canonical owner/task directories and UUID Markdown/writer temporary names, in off-thread batches of 100 candidates with fixed-depth iterators. Ignore links/junctions and other names; retain empty directories. Recheck each candidate under its homework job's FOR UPDATE lock, held through unlink. Keep every artifact_key, including queued/running/failed checkpoints and legacy generation-named ready files. Also keep the live lease's file and all temporary files for that task. Existing fenced mutations serialize on that row; an expired writer cannot publish and a replacement uses a fresh file UUID. A missing job cannot revive the same old key through the supported worker path. Compare inode/device/mtime/size and grace again before unlink to preserve replacements since scanning. No database migration, dependency, model or prompt changes.
- **Cancellation/failures:** A cancelled cleanup must drain its thread-backed filesystem operation before releasing the row lock, including repeated cancellation. Cancellation of the original writer can still finish late; its newly written file starts its own grace and is collected later if unreferenced. Cap row-lock waits at one second; continue other files after per-candidate errors and retry on the next pass. Log counts/exception types only. Skip already-removed files under concurrent collectors. Stop and await the collector before closing the database pool. This assumes the same trusted private filesystem as local artifact storage; production object storage remains P-06.
- **Verification:** Real PostgreSQL tests cover every checkpoint status, legacy ready downloads, task deletion, live and expired leases, checkpoint/publication after scanning, an uncommitted checkpoint row lock, two collectors, lock contention, cancelled unlink retaining its guard, late writes after task deletion and per-file errors. Unit tests cover grace/identity changes, link exclusion, repeated cancellation, retry isolation, configuration and application lifecycle. No real API calls.


---

## ADR-025 — Validate tutor outcomes before committed success (B-23)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Start:** Only the owner's study_exam task in pending/snoozed can start a new sprint; reject active, delegated, terminal, foreign or missing tasks before material/model access. Share B-20's nonblocking per-task advisory transaction lock and study deadline. Reuse the transaction connection for fetching materials so concurrent starts cannot exhaust the pool waiting for a second connection. Compare the task's xmin row version in the final owner/category/status-qualified UPDATE so even a snoozed-to-snoozed reschedule wins over stale startup. Do not hold a task row lock during the provider call. Validate the completed opening question and persistable nonblank interaction ID, construct the session inside the transaction, and return only after successful commit. Errors use the existing shared dispatcher without success actions or session fields. Keep the isolated fresh tutor call, compact persona/materials and model settings unchanged.
- **Finish/continuation:** Require completed, nonempty text responses with usable IDs before any session update. Request the flat StudyMasteryReport via the SDK-reference response_format schema and validate locally with strict Pydantic types and extra=forbid. All four fields are required: status=completed, integer mastery_score 0-100, weak_spots array of nonblank strings, nonblank summary_for_orchestrator. Empty weak_spots is valid. Trim string whitespace; never fabricate mastery/default completion or store arbitrary raw output. Invalid output returns sanitized 502 and rolls back, preserving the previous task/session for retry. Recheck exam category as well as owner/status/session on publication. Only validated reports and committed transitions yield is_completed=true; deferred commit failures yield no success response. Existing response contracts remain unchanged.
- **Verification/limits:** Tests use SDK-validated fakes and real disposable PostgreSQL databases: invalid starts, both eligible states, concurrent starts, same-status reschedules and other task changes, timeout/cancellation, malformed report shapes/types/bounds, incomplete/empty responses, retries, and deferred commit failure for start/finish. No real API calls, new dependency, migration, prompt/tool changes or claimed cache savings. A provider interaction created before a lost publication may remain unused and incur cost; it is never advertised as a started sprint. Android must continue relying on successful structured server outcomes for lock release.


---

## ADR-026 — Reproducible Android 17 debug build (A-01)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Toolchain:** Pin AGP 9.2.1, Gradle 9.4.1 and Kotlin/Compose compiler 2.2.10, with Java/Kotlin JVM target 21 and explicit Java 21 toolchain. AGP 9.2 supports API 37 and bundles Kotlin, so remove the redundant kotlin-android plugin. Preserve existing Compose BOM/activity/coroutines/OkHttp versions in the version catalog and pin Build Tools 37.0.0. Add AndroidX properties and bound Gradle workers/heap. Generate the wrapper, refresh it using 9.4.1, verify the official wrapper JAR checksum and pin the distribution SHA-256. The machine-specific SDK path and device token remain in ignored local.properties. Sources: [AGP 9.2 compatibility and patch notes](https://developer.android.com/build/releases/agp-9-2-0-release-notes), [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin).
- **Resources:** Use the namespace from the Android DSL instead of manifest package. Add Russian labels, a small vector launcher icon and a platform dark no-action-bar theme, avoiding an unnecessary Material Components Views dependency. Existing Compose UI remains in place.
- **Compilation prerequisites:** Add appfunctions-service:1.0.0-alpha01 because the pinned core artifact does not contain its annotation. Published alpha01 sources define androidx.appfunctions.service.AppFunction(isEnabled), plain enclosing provider classes and a separate framework service implementation; remove the nonexistent base class and preserve function descriptions as KDoc. Keep this compatibility baseline while A-11 handles current versions/KSP/discovery; do not add fabricated SDK stubs or exclude source files. Correct the existing REST client's OkHttp 4 toMediaType/toRequestBody/body syntax; typed failures/DTOs remain A-05. This is the only new app library artifact. [Jetpack release history](https://developer.android.com/jetpack/androidx/releases/appfunctions) and its published Google Maven source JAR were checked.
- **Verification/limits:** assembleDebug succeeds with the refreshed wrapper; apksigner verifies the debug v2 signature and aapt2 confirms package, API 37 and Russian label. Ruff and all 381 backend tests pass (117 PostgreSQL). No new behavior beyond resources/compilation compatibility, model calls or source-level SDK stubs. This is the first packaged build; component alignment, launcher/onboarding, lifecycle and AppFunctions registration still have their own open tickets. APKs/local.properties can contain the owner's development token and remain ignored, with no uploads or committed credentials.


---

## ADR-027 — Android component alignment and device smoke tests (A-02)
- **Date:** 2026-11-05
- **Status:** Accepted
- **Application/Assist:** Use the framework Application instead of referencing a missing subclass. Add a minimal Russian Compose QuickAssistOverlayActivity that handles ASSIST/VOICE_COMMAND and serves as the assistant settings entry point. Its settings button opens ACTION_VOICE_INPUT_SETTINGS with ActivityNotFoundException handling; its close button closes only this non-locking screen. Do not start audio/network from this bootstrap Activity. Launcher/permissions remain A-07 and the voice-session lifecycle remains A-06.
- **Voice metadata:** Provide a real RecognitionService endpoint behind BIND_SPEECH_RECOGNITION instead of naming the VoiceInteractionService as a recognizer. This explicit bootstrap adapter reports ERROR_CLIENT, never captures audio or invents recognition results, and is not selectable as a default recognizer. Keep Live audio separate. Export the VoiceInteractionSessionService behind BIND_VOICE_INTERACTION for framework cross-UID binding; metadata names the actual session/recognizer/settings components. Remove duplicate commented XML. Sources: [framework metadata parsing](https://android.googlesource.com/platform/frameworks/base/+/master/core/java/android/service/voice/VoiceInteractionServiceInfo.java), [RecognitionService contract](https://developer.android.com/reference/android/speech/RecognitionService), [settings intent](https://developer.android.com/reference/android/provider/Settings#ACTION_VOICE_INPUT_SETTINGS).
- **AppFunctions:** Move the existing plain annotated provider into mcp/ without changing its four forwarding methods. Remove the invalid provider-as-Service declaration. The alpha01 AAR auto-merges ExtensionAppFunctionService, which fails class loading on the Google APIs API 37 image because com.android.extensions.appfunctions.AppFunctionService is missing. Explicitly remove that legacy service entry rather than register an unavailable component. A-11 will migrate/register a current platform-compatible implementation and generate its inventory/invokers; discovery is not claimed at this stage. The dependency's actual source/AAR manifest and on-device class loader were inspected. No changes to escalation lock exits.
- **Testing dependencies:** Add AndroidX test runner 1.7.0 and ext:junit 1.3.0 only to androidTestImplementation. They enable actual framework lifecycle/metadata/recognizer checks on the prepared emulator without fake Android classes or production test hooks. Four instrumented tests pass on API 37, assembleDebug passes, and an installed APK cold-starts the Assist screen successfully (visually inspected). The recognition test grants RECORD_AUDIO solely for framework client authorization and never opens audio; Gradle removes its test installation afterward. Ruff and all 381 backend tests pass (117 PostgreSQL). No Gemini calls or production library additions.


---

## ADR-028 — Android source boundaries without behavior changes (A-03)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Decision:** Follow the backlog layout: transport in live/, HTTP bridge in net/, assistant services/session in voice/, and composables in voice/ui/ and escalation/ui/. Give each alarm scheduler, receiver, foreground service and lock Activity its own escalation/ file. Keep all Manifest component names and the mcp/ provider namespace, moving only internal transport/UI packages and caller imports. Remove both monolith files; retain original declaration bodies, comments and file suppressions. No dependency, resource, protocol or behavior changes; further URL, lifecycle, networking and lock-result work stays in its own tickets.
- **Verification:** Compare all 11 extracted declaration bodies/comments with their original SHA-256 values and check one top-level class/object per matching filename across main Kotlin sources. assembleDebug and all four existing API 37 instrumented tests pass, including actual component resolution and Assist launch/recreation. The Manifest is byte-for-byte unchanged. No new behavior-specific tests or provider calls are introduced for this structural move.


---

## ADR-029 — Variant backend bases and scoped debug networking (A-04)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Configuration:** Route all Android callers through AppConfig, backed by BuildConfig.BACKEND_BASE_URL/BACKEND_WS_URL/DEVICE_API_TOKEN. Preserve constructor injection and bearer headers. Read DEBUG_/RELEASE_BACKEND_BASE_URL and optional corresponding WS_URL from ignored local.properties. Default debug to the emulator host alias on port 8000; derive ws/wss from http/https unless overridden. Allow independent hosts and reverse-proxy prefixes, stripping trailing slashes. Reject credentials, query/fragment, invalid host/port and incorrect schemes with key-only errors. Release has no fictional default server; preReleaseBuild requires explicit HTTPS/WSS configuration. Public deployment selection remains P-06.
- **Network policy:** Deny cleartext in the main manifest/resource. Generate a variant-scoped debug resource through AGP's generated resource API, allowing exact HTTP/WS hosts only, with no subdomain/global allowance or custom TLS trust. This supports LAN property overrides without editing XML or shipping debug exceptions in release. Sources: [network security configuration](https://developer.android.com/privacy-and-security/security-config), [AGP variant sources](https://developer.android.com/reference/tools/gradle-api/9.2/com/android/build/api/variant/Sources).
- **Android 17:** A real emulator health probe initially timed out while host readiness returned 200. API 37 requires ACCESS_LOCAL_NETWORK for local sockets; add the declaration only to debug and grant it only in the opt-in device test. The same emulator probe then passed. Add the interactive permission requirement to existing A-07, leaving denial/error presentation to A-07/A-05. No compatibility bypass is used. [Android local-network permission](https://developer.android.com/privacy-and-security/local-network-permission).
- **Verification:** Device tests check actual host-scoped Android cleartext policy and, with backendSmoke=true, an unauthenticated DB-only /healthz request through 10.0.2.2. Configuration checks cover missing release settings, HTTP/WS rejection in release, URL credentials, independent LAN hosts/base paths, TLS debug removing stale exceptions, and an unsigned synthetic-HTTPS release artifact. Inspect the packaged release policy and absence of the debug LAN permission. Temporary test properties are restored byte-for-byte without displaying credentials. No dependency, Gemini API call or publication is introduced.


---

## ADR-030 — Typed, cancellable Android REST results (A-05)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Contracts and dependencies:** Add the Kotlin serialization compiler plugin at the existing Kotlin 2.2.10 version and kotlinx-serialization-json 1.9.0, whose release targets Kotlin 2.2, to implement the requested backend DTOs without hand-parsing success defaults. Use explicit snake-case names, typed trigger/escalation enums, nullable/default fields matching backend contracts, and reject missing required fields, empty reply/session identifiers and invalid alarm/session data. Ignore unknown fields for compatible backend additions. Keep executed action dictionaries and study final reports as JsonObject, matching their open backend contract; models come from server responses. Add JUnit 4.13.2 and MockWebServer 4.12.0 only for JVM tests, exercising the actual OkHttp stack without Android stubs or paid provider calls. Ignore generated Kotlin session caches. Sources: [serialization setup](https://kotlinlang.org/docs/serialization.html), [1.9.0 compatibility](https://github.com/Kotlin/kotlinx.serialization/releases/tag/v1.9.0), [MockWebServer 4.12.0](https://github.com/square/okhttp/blob/parent-4.12.0/mockwebserver/README.md).
- **Transport:** Inject Call.Factory into an Android-independent REST client. Use suspendCancellableCoroutine plus enqueue, retain cancellation linkage through complete body reading, and close every response before resuming with a decoded value. Cancellation cancels the actual HTTP Call and propagates to the caller, never becoming a synthetic failure/warning. Non-2xx responses are typed failures before decoding; timeout, network, malformed response and configuration errors have separate kinds and Russian messages. Never include raw response bodies, URLs, tokens or provider errors in messages. Keep bearer auth, reverse-proxy prefixes and session IDs; send no user IDs or chat history. Expose the existing study-turn contract for A-10. [Coroutine cancellation contract](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/suspend-cancellable-coroutine.html).
- **Mutation handling:** Disable redirects and connection recovery in the default client and mark request bodies one-shot: OkHttp otherwise allows a 503/Retry-After: 0 replay even with connection recovery disabled. Tests assert one request for redirects, 408 and 503, including Retry-After: 0. An ambiguous timeout/error never claims an action was rolled back or automatically replays it. [Verified OkHttp 4.12.0 follow-up implementation](https://github.com/square/okhttp/blob/parent-4.12.0/okhttp/src/main/kotlin/okhttp3/internal/http/RetryAndFollowUpInterceptor.kt).
- **Local effects and UI:** A required typed alarm callback runs only after a complete valid successful response. Scheduler exceptions return Success with a separate local-alarm warning because the backend action has already succeeded; cancellation still propagates. The four AppFunctions return shared user-facing result messages. Study start clears stale tutor text, displays failures and includes any local warning in the visible opening question. Preserve the existing lock wake flags, Back blocker and exit paths. Live protocol, durable alarm recovery and the answer/finish UI remain A-09, A-08 and A-10 respectively.
- **Verification:** Fifteen JVM tests cover bearer/path/request shape, response DTOs/defaults, all failure classes, invalid nested data, side effects, local permission errors and cancellation before headers/during body. Seven API 37 tests pass with backendSmoke=true and networkFailureSmoke=true. The latter is restricted to the test emulator: confirm all networks are gone before launching the real lock activity with microphone/audio off, click the sprint button through accessibility, observe the Russian network error and verify hardware Back retains the screen. Restore airplane/Wi-Fi state and alarm volume in finally. Normal device runs skip connectivity-changing checks unless explicitly enabled. assembleDebug, Ruff and all 381 backend tests pass (117 PostgreSQL).


---

## ADR-031 — Voice session owns its Compose lifecycle (A-06)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Ownership:** A VoiceInteractionSession is not an Activity and supplies neither AndroidX tree owner. Give each ProactivePowerButtonSession its own LifecycleRegistry/SavedStateRegistryController, attaching and restoring the registry before CREATED. There is no framework saved-instance bundle for a new voice session; restore null and retain in-memory state across hide/show. Install the owner on both window decor and ComposeView before composing: WindowRecomposer looks above the leaf view. Move to RESUMED on show and CREATED on hide so frame-driven work pauses while hidden. DESTROYED is terminal. Sources: [framework show/content ordering](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/android/service/voice/VoiceInteractionSession.java), [Compose window ownership](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/platform/WindowRecomposer.android.kt), [SavedStateRegistryController](https://developer.android.com/reference/kotlin/androidx/savedstate/SavedStateRegistryController).
- **Disposal and resources:** Use DisposeOnViewTreeLifecycleDestroyed to retain composition on hide. Explicitly dispose replaced content and dispose/release the retained view on destruction, including before attachment. Close voice resources on hide and also on destruction without a preceding hide; repeated show while visible must not create another connection. Introduce VoiceSessionConnection as an injectable start/close boundary, with the unchanged GeminiLiveAudioClient as the default implementation; device tests use silent connections and never record/send audio. Protocol/permission/reconnect behavior remains in A-07/A-09. Record the pre-existing unguarded late-WebSocket-callback gap separately as A-12.
- **Dependencies:** Declare lifecycle-runtime 2.9.4 and savedstate 1.3.2 explicitly because this code now directly uses their owner/controller APIs. Both versions already resolve transitively from the existing Compose/Activity stack; dependencyInsight verified them before adding the declarations. No upgrade or new test dependency is needed.
- **Verification and limits:** Three added API 37 tests attach actual session Compose content in a test Activity host without changing the system assistant: assert owner identity on content/decor, render the Russian overlay, verify complete lifecycle transitions and connection counts across repeated show/hide and direct destruction, exercise rememberSaveable and effect disposal/lifecycle coroutine cancellation, and isolate two never-shown sessions. This checks real Compose attachment rather than a fake SDK; native Assistant role launch and real Live streaming are still separate tickets. Final assembleDebug, 10 device tests and 15 JVM tests pass. Ruff and all 381 backend tests pass (117 PostgreSQL); no Gemini calls.


---

## ADR-032 — Explicit setup and actual Android permission state (A-07)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Entry points and state:** Add exported launcher MainActivity with a Russian scrollable checklist and route the voice service's settings metadata and fallback Assist setup button to it. Read capabilities from Android at launch, onResume, activity results and explicit refresh. Persist only whether a runtime permission was previously requested; never persist a granted/complete flag. Runtime requests occur only after the owner taps the relevant item, with rationale for repeat requests, a denial message and explicit app-settings navigation when a previous request no longer offers a rationale. Already-granted items open their settings so access can also be changed/revoked. Unavailable capabilities are shown explicitly. No automatic permission/role request, voice recording or network call occurs on launch. [Runtime permission guidance](https://developer.android.com/training/permissions/requesting).
- **Capabilities:** Check RECORD_AUDIO, POST_NOTIFICATIONS plus areNotificationsEnabled, canScheduleExactAlarms, canUseFullScreenIntent, RoleManager availability/ownership and PowerManager battery exemption. In API 37+ builds, expose ACCESS_LOCAL_NETWORK only if it is in the installed manifest, supporting debug/LAN without requesting an undeclared permission in release. Android's actual local-network dialog labels the group as nearby devices; the app explains its specific computer/LAN purpose. Exact-alarm capability comes from AlarmManager, including the existing USE_EXACT_ALARM declaration. No new dependency or manifest permission is added. [Local-network permission](https://developer.android.com/privacy-and-security/local-network-permission), [RoleManager](https://developer.android.com/reference/android/app/role/RoleManager).
- **System navigation:** Use package-scoped ACTION_APP_NOTIFICATION_SETTINGS, ACTION_REQUEST_SCHEDULE_EXACT_ALARM and ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT; microphone/local-network settings use the app-details page. Battery setup opens ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, whose input is empty, and lets the owner choose an exemption in the system list. Catch unavailable/protected settings activities and fall back to app details or a visible error. [Settings actions](https://developer.android.com/reference/android/provider/Settings).
- **Assistant picker:** The generic RoleManager request closed immediately without a chooser on the prepared API 37 image. Use ACTION_VOICE_INPUT_SETTINGS, which opens the native digital-assistant list on this image, then re-read ROLE_ASSISTANT rather than trusting a result code. Verified selecting the app and confirming the system dialog updates setup after Back; restored the original Google role. Opening/cancelling the picker changes no role. Explain that the invocation gesture, such as holding Power, depends on the phone's own settings.
- **Verification:** Five added device tests check launcher/recreation without automatic access requests, platform capability mappings, settings actions/package data, assistant picker cancellation, and a real battery settings round trip with a temporary/restored exemption. Await accessibility scroll animation completion before searching the next viewport. Manual emulator checks exercise native microphone denial, repeat rationale and second-denial settings route; native notification/local-network grants; local-network denial/revocation and microphone grant/revocation; exact-alarm/full-screen settings and full-screen revocation/restoration; and actual assistant selection with Google restored. Visually inspect the setup screen. Final assembleDebug, 15 API 37 tests and 15 JVM tests pass; Ruff and all 381 backend tests pass (117 PostgreSQL). Real Live streaming and escalation reliability remain A-09/A-08; setup verification records no audio and makes no Gemini calls.


---

## ADR-033 — Durable alarm intent and bounded media delivery (A-08)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Storage/dependency:** Add DataStore 1.2.1 for transactional typed JSON using the existing Kotlin serialization plugin/runtime. This small device alarm ledger needs no SQL database or KSP; the version compiles with the pinned Kotlin/AGP stack. Store immutable task/generation/progress metadata and private WAV filenames, excluding base64 audio. One application-scoped DataStore/coordinator and storage mutex serve all current single-process Android components. Persist intent before platform registration; failed registration remains recoverable. Do not replace corrupt data with an empty ledger. [DataStore transactions/JSON](https://developer.android.com/topic/libraries/architecture/datastore), [release reference](https://developer.android.com/jetpack/androidx/releases/datastore#1.2.1).
- **Audio:** Write validated, bounded WAV input through AtomicFile in credential-encrypted filesDir/alarm_audio. Bad optional audio preserves the text reminder. Collect unreferenced files under the same mutex used for writers, including after cancellation/replacement/recovery. Keep completed-generation metadata until acknowledged/replaced so delayed media commands can still validate ownership. A cancelled platform registration cannot make an old generation valid again.
- **Scheduling/recovery:** Use unique task/generation/stage URI identities and immutable PendingIntents instead of task hash codes. Register soft_push and its voice_nag deadline at original time + 10 minutes together; fullscreen_lock uses AlarmClock. Reject premature, duplicate and superseded events. Re-arm pending stages on BOOT_COMPLETED, package replacement, exact-alarm permission grant and setup resume; select the strongest overdue stage and retain original future deadlines. Boot only registers alarms, including a short future exact alarm for overdue work, never directly starting mediaPlayback. Drop directBootAware from all escalation components and deliberately wait for first unlock before recovery. [Alarm recovery](https://developer.android.com/develop/background-work/services/alarms), [boot FGS restrictions](https://developer.android.com/about/versions/15/changes/foreground-service-types).
- **Delivery:** Bound receiver work with goAsync, an 8-second timeout and a released partial wake lock. Post the replaceable per-task notification before persisting delivery progress; a crash can repeat the same notification rather than silently lose it. Use system full-screen/content PendingIntents, gated by notification/full-screen permission, with creator opt-in on newer Android. Do not start activities directly from the service. The optional foreground service claims only mediaPlayback, validates generation, plays private audio asynchronously with a playback wake lock and a 45-second watchdog, and stops without removing the task notification. It is START_NOT_STICKY, contains no microphone/network code and never owns escalation deadlines. [Exact-alarm background exemption](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start), [system activity launch policy](https://developer.android.com/guide/components/activities/secure-bal).
- **Visible voice and acknowledgement:** Pass a playback key to the activity so it waits for the kick instead of playing a duplicate. Await RESUMED and check RECORD_AUDIO before starting voice; cancel pending starts/stop voice on pause. Preserve wake flags, Back blocker and existing release paths. REST callers share AndroidVoiceTurnClient: snapshot local generations before the HTTP request, apply alarm directives through a suspending callback, and cancel a confirmed study session's old generation only. A response racing a new schedule cannot cancel the latter; cancellation failures remain success with an explicit local warning. Legacy Live result validation remains A-09 and terminal transport callback fencing A-12. Record singleTask/onNewIntent and stale notification entry ownership separately as A-13.
- **Verification:** Thirteen new JVM tests cover actual DataStore reopen, two deadlines, overdue coalescing, duplicates, hash collisions, stale acknowledgements, concurrent delivery/reschedule, disk/registration/presentation failures and corruption/path restrictions; all 28 JVM tests pass. Eight added API 37 tests verify real exact delivery, AlarmClock, independent PendingIntents, WAV persistence/collection/fallback, mediaPlayback-only FGS with a retained task notification, manifest flags and confirmed-response generation races via local HTTP interceptors. All 23 ordinary device tests pass; the opt-in reboot probe is intentionally skipped there. Separately installed the APKs, seeded future alarms/WAV, actually rebooted the emulator and verified that BOOT_COMPLETED recreated both PendingIntent tokens without calling restore or opening setup; then cancelled/deleted the fixture. assembleDebug, Android lint (17 non-blocking warnings), Ruff and 381 backend tests pass (117 PostgreSQL). Corrected only the ignored SDK path's escaping for lint, preserving other local settings. No Gemini calls or audio recording.

---

## ADR-034 — Confirmed Live actions and bounded Android reconnects (A-09)
- **Date:** 2026-11-06
- **Status:** Accepted
- **Contract:** Share typed LiveProtocol events and LiveConversation handling across the assistant overlay and lock activity. Ignore legacy raw calls. Require a literal boolean ok=true and validate tool payloads before any device effect; a reschedule must match the locked task, contain a nonblank fallback_action and parse to a timezone-aware instant. Reject malformed confirmations visibly without releasing the lock. A standalone sync has no fallback_action in the actual server contract and never authorizes release. Validate nested tutor sessions instead of reading model arguments. Provider cancellation notifications are informational, not rollback; a later committed result remains authoritative even when cancel_requested=true.
- **Reminder continuity:** A reschedule can be confirmed before a later sync produces an alarm directive. Closing Live immediately on release would lose that subsequent message. Persist a text-capable reminder using the confirmed time/level and existing kick script before authorizing release; do not depend on later optional audio. Replace only the generation captured for this conversation, update that expected generation after successful writes, and cancel only the previous generation on lock release. A concurrently replaced alarm or local scheduling failure keeps the lock and shows a visible error. Confirmed study creation cancels only its captured alarm generation and displays the validated question; answering/finishing remains A-10.
- **Transport/UI:** Serialize socket events, use fresh attempt generations and bounded reconnect delays of 1/2/4 seconds without resetting the retry budget on upgrade. Never replay captured PCM or commands. Authentication/permanent HTTP rejection, malformed known messages, server errors and explicit session endings are terminal with Russian status and manual retry. Separate injectable audio from the socket; acquire it only after upgrade with current permission/visibility checks. Owner tokens prevent ordinary stale UI delivery. Detailed acquisition/stop, blocked audio I/O and in-flight side-effect races remain A-12; activity intent ownership remains A-13. No dependencies added.
- **Verification:** Six protocol/policy and seven local MockWebServer tests cover typed results, strict booleans, fallback/task/time validation, cancellation semantics, PCM/control framing, bearer upgrade, auth rejection, bounded retries and terminal errors. Four added API 37 tests verify lock retention, replacement persistence before release, intervening generation protection, validated study UI and overlay error/retry using silent injected connections. All 41 JVM tests and 27 ordinary device tests pass (one opt-in reboot probe intentionally skipped), assembleDebug and Android lint pass (0 errors, 17 existing warnings). Ruff and 381 backend tests pass, including 117 PostgreSQL tests. No Gemini API calls or microphone recording; real provider/audio streaming was not exercised by this ticket.
