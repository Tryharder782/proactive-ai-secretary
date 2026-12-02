# Architecture — Proactive AI Life-Manager & Escalation Engine

> Detailed design. Rules derived from it are in `AGENTS.md` §1. Status of each part: `docs/BACKLOG.md`.

## 1. Product in one paragraph

A personal anti-procrastination assistant for a university student. The user talks to it by holding the
**Android power button** (or via the Android 17 system agent through AppFunctions/MCP). A backend
**Orchestrator** (`gemini-4-hydrogen`, `thinking_level="medium"`) turns speech or text into task-state changes.
Routine homework ("халтура") is drafted in the background by an AI worker (`gemini-4-hydrogen`); exam prep is
enforced as live sprints with an isolated **`gemini-4-hydrogen` tutor**. When the user procrastinates, the phone
escalates: notification → voice nag → **un-swipeable full-screen lock** with a warm, supportive TTS reminder
(`gemini-3.8-flash-tts`) and a live voice channel (`gemini-3.8-live`) where the user can bargain for a delay —
but only in exchange for a locked-in minimum `fallback_action`.

## 2. Components

```mermaid
flowchart LR
    subgraph Android["Android 17 client (android-app/)"]
        PB["Power button overlay<br/>VoiceInteractionSession"]
        MCP["AppFunctions / MCP service"]
        ESC["Escalation engine<br/>AlarmManager + FGS"]
        LOCK["FullScreenLockActivity"]
    end
    subgraph Backend["FastAPI backend (backend/)"]
        ORC["/api/v1/orchestrator/voice-turn"]
        SUB["/api/v1/subagent/study-turn"]
        WS["/ws/v1/live-voice"]
        CRON["/internal/cron/nightly-archivist"]
        HW["Homework worker (background)"]
    end
    subgraph Gemini["Gemini API"]
        F["gemini-4-hydrogen (medium)"]
        T["gemini-3.8-flash-tts"]
        L["gemini-3.8-live"]
        E["gemini-embedding-001"]
    end
    DB[("PostgreSQL 16 + pgvector")]

    PB -- "PCM 16k over WS" --> WS
    MCP -- REST --> ORC
    LOCK -- "REST / WS" --> ORC
    LOCK --> WS
    ORC -- "alarm_directive" --> ESC
    ESC --> LOCK
    ORC --> F
    ORC --> T
    ORC --> HW --> F
    ORC -- "spawn" --> F
    SUB --> F
    WS --> L
    CRON --> F
    ORC --> E
    ORC --> DB
    SUB --> DB
    HW --> DB
    CRON --> DB
```

## 3. Three-layer memory (PostgreSQL)

| Layer | Table | In prompt? | Size | Written by |
|---|---|---|---|---|
| 1 Persona | `user_persona_state.persona_payload` (JSONB, 1 row/user) | Always — in `system_instruction` (cached prefix) | ≤ 550 tokens | Nightly archivist; `reschedule_task` (`bargain`) bumps `current_resistance_level` |
| 2 Active tasks | `tasks_state_machine` | Only the 36h slice from `get_active_tasks_slice()` with minified keys | ~150–250 tokens | Tool calls & REST API |
| 3 Cold archive | `episodic_logs` (+ `embedding vector(768)`, HNSW cosine) | Never by default; only via `search_memory` tool → `search_episodic_memory()` | 0 at rest | Every voice/text turn (background) |
| — | `study_materials_registry` | Tutor only, as `<CACHED_STUDY_MATERIAL>` | large, cached | `/api/v1/study-materials` |
| — | `ideas_inbox` | Never at rest; on-demand via `manage_ideas(action="list")` | 0 at rest | `manage_ideas` / `/api/v1/ideas` |
| — | `saved_places`, `transit_timetable_cache` | Never at rest; on-demand via `plan_commute` / `manage_saved_place` | 0 at rest | `/api/v1/places`, `plan_commute` |
| — | `finance_settings`, `finance_transactions`, `finance_fx_rates` | Never at rest; on-demand via `manage_finance` | 0 at rest | `manage_finance` / `/api/v1/finance/*` |
| — | `llm_usage_events`, `app_usage_hourly`, `client_diagnostic_events` | Never in LLM prompts | 0 at rest | Usage/screen-time/diagnostic telemetry |
| — | `orchestrator_sessions.turn_history` | Last `<= 4` short `{u, a}` pairs injected in dynamic `input` on session follow-up only | bounded (`<= 4` turns) | Orchestrator REST turns (`P-73`) |

Enums: `task_category` = `study_exam | study_routine | life | project`;
`task_status` = `pending | in_progress | snoozed | delegated | completed | cancelled | failed_abandoned`;
`escalation_level` = `soft_push | voice_nag | fullscreen_lock`.

## 4. Prompt layout & caching

```
system_instruction (deterministic, cache prefix):
  ORCHESTRATOR_STATIC_SYSTEM_HEADER
  <USER_PERSONA_STATE>{compact persona json}</USER_PERSONA_STATE>
input (dynamic):
  <RUNTIME_STATE now=".." trigger="..">
    <ACTIVE_TASKS_36H>[...]</ACTIVE_TASKS_36H>
    <UPCOMING_WEEK>[...]</UPCOMING_WEEK>   <!-- compact (36h..7d] preview lines, P-73 -->
  </RUNTIME_STATE>
  <PREVIOUS_TURN>...</PREVIOUS_TURN>       <!-- or bounded <=4-turn server history in GenerateContent -->
  <ATTACHED_FILES>...</ATTACHED_FILES>     <!-- metadata + decoded text attachments, P-74 -->
  <USER_VOICE>...</USER_VOICE>
```
Tutor: `SUBAGENT_TUTOR_STATIC_HEADER` → `<CACHED_STUDY_MATERIAL>` → `<USER_LEARNING_PROFILE>` → `<SESSION_CONFIG>`.
Persona changes at most once a day (03:00) + on resistance bumps, so the prefix stays hot during the day.

B-17 measurement qualifies that caching expectation: the ten-task Orchestrator baseline consumed
4435 input tokens including all six declarations, with 0 cached on the identical repeat. The owner
approved retaining these prompts/tools; 300–600 is an optimization target, not a beta gate (ADR-018).
Never assume cached savings or omit declaration overhead. Per-turn usage aggregation and the exact
probe/size-regression baseline are documented in [TOKEN_BUDGET.md](TOKEN_BUDGET.md).

## 5. Orchestrator tools (`ORCHESTRATOR_TOOL_DECLARATIONS` — 19 declared + auto-triggers)

| Tool | Effect |
|---|---|
| `answer_question` | Route general factual, weather, or attached-image/screenshot questions to neutral read-only helper |
| `update_persona_profile` | Update owner preferences, schedule anchors, tone, sleep/quiet windows, or nudge level |
| `cancel_timer` | Check/stop a countdown timer (`sync` database cancellation + phone `TimerCancellation` receipt) |
| `create_task` | Insert task/timer into Layer 2 (`study_routine` auto-queues homework worker; `study_exam` / lockable tasks emit `AndroidAlarmDirective`) |
| `reschedule_task` | Move non-timer task cleanly (`mode="shift"`, 0 penalty) or log procrastination bargain (`mode="bargain"` with `fallback_action` + resistance bump) |
| `complete_task` | Complete non-timer task and record `actual_duration_min` for future estimates |
| `update_task` | Edit task title, time, duration, notes, location, escalation, fallback, or recurrence without penalty |
| `cancel_task` | Cancel a single non-timer task or whole recurring series (`cancel_series=True`) |
| `plan_schedule` | Check conflicts, estimate realistic duration from history, protect `sleep_window`, recommend free slots, and fetch briefing |
| `list_schedule` | Inspect tasks and projected recurring routines across any multi-day window up to 31 days (`day_of_week_ru`) |
| `sync_android_alarm_state` | Pre-synthesize TTS kick (`gemini-3.8-flash-tts`) and emit `alarm_directive` for phone `AlarmManager` / `FullScreenLockActivity` |
| `search_memory` | Vector semantic search over Layer 3 `episodic_logs` (0 tokens at rest) |
| `manage_ideas` | Save (`action="save"`) or search/list (`action="list"`) thoughts in 0-token `ideas_inbox` |
| `lookup_place_info` | Google Maps Places grounding (opening hours, weekend schedule, address) via isolated `services/web_tools.py` |
| `search_web` | Live Google Search grounding for special hours, transit windows, prices, or current facts (`max_output_tokens >= 1024`) |
| `read_webpage` | SSRF-safe zero-LLM HTTP reader for explicit public webpage URLs (`ipaddress.is_global`, redirect-checked) |
| `plan_commute` | Hybrid Japan walk + JR East Dec 2026 Sakaori ⇄ Kofu trains + ODPT/OSM + weather (`Open-Meteo` / `MET Norway`) + `hours_check_hint` |
| `manage_saved_place` | Save, list, or delete owner's named places (`дом`, `кампус`, default origin) |
| `manage_finance` | Categorize and log expenses/income (`log`), inspect totals (`summary`), set `monthly_spending_limit` (`set_limit`), and `update`/`delete` Personal Wallet entries with multi-currency FX |
| *(auto-triggered)* | `delegate_homework_worker` (fresh `gemini-4-hydrogen` background draft) & `spawn_study_subagent` (isolated `gemini-4-hydrogen` sprint in `active_interaction_id`) |

## 6. Main flows

### 6.1 Voice turn (REST)
```mermaid
sequenceDiagram
    participant P as Phone (Adaptive PC->GCP Router)
    participant B as Backend (PC Tray or GCP)
    participant DB as Postgres
    participant G as gemini-4-hydrogen
    P->>B: POST voice-turn {voice_transcript, attachments?, session_id?} + device bearer
    B->>DB: 1-RTT get_orchestrator_turn_context() (persona + 36h + 7d + session)
    B->>G: models.generate_content(system=static+persona, contents=[history?, user+parts], tools)
    alt simple mutation or answer_question (fast_confirm)
        B->>DB: execute tool(s) & upsert bounded <=4-turn history
        B-->>P: deterministic Russian confirmation (no Round-2 LLM latency)
    else multi-step chain
        loop while function_call steps (bounded)
            G-->>B: function_call(s)
            B->>DB: execute tool(s) concurrently
            B->>G: model candidate.content + FunctionResponse
        end
        G-->>B: output_text
        B-->>P: spoken_reply, tts_audio_base64?, alarm_directive?, subagent_session?
    end
    B-)DB: usage ledger + episodic log + embedding (background)
```

### 6.2 Escalation ladder (Android)
`soft_push` (notification + TTS ping) → after 10 min ignored → `voice_nag` (overlay + TTS + mic) →
`fullscreen_lock` (`setAlarmClock`, full-screen intent over games/video, Back blocked, `STREAM_ALARM` ≥ 70%,
TTS kick, then Live mic). Exit only via server-confirmed reschedule (with `fallback_action`) or a sprint.

A-08 persists each local alarm generation, delivery progress and audio filename in a typed JSON DataStore.
WAV files live in credential-encrypted private files, not disposable cache. A soft push registers both its
initial exact alarm and the voice-nag alarm at the original deadline + 10 minutes; the process need not survive
between them. Task/generation/stage URIs identify immutable PendingIntents, and stale/duplicate events are ignored.
BOOT_COMPLETED (after unlock), package replacement, exact-alarm permission grants and setup resume re-arm pending
stages. Recovery coalesces overdue stages to the strongest due one. There is no reminder delivery before first unlock.

The receiver posts a task notification and starts a short mediaPlayback-only FGS only when saved audio exists.
Boot recovery registers alarms instead of starting that service. Full-screen entry uses the system notification
PendingIntent subject to Android permission/display policy; background services never directly launch activities.
The lock activity waits for the kick and RESUMED state before microphone use and stops voice on pause. Confirmed
study responses cancel only pre-request alarm generations, preserving an intervening reschedule. Terminal records
remain until acknowledged/replaced so delayed playback can still verify its generation. A-09 validates Live results;
A-12 fences terminal callbacks and owns audio cleanup. Queued/stale lock-screen intents remain tracked in A-13.

### 6.3 Study sprint
`spawn_study_subagent` → opening question → client loops `POST /api/v1/subagent/study-turn` with
`subagent_interaction_id` → `finish_sprint=True` → tutor returns JSON report
`{status, mastery_score, weak_spots, summary_for_orchestrator}` → stored in `subagent_result_summary`.
Only the report flows back into the Orchestrator's world.

B-23 authorizes starts only for the owner's pending/snoozed study_exam task, before loading materials
or calling the tutor. Start shares the per-task advisory transaction lock with study turns and the
study timeout, reusing its connection for materials instead of acquiring another pool slot. Snapshot
xmin and conditionally publish against that exact row version, owner/category/
status, without a task row lock during generation. Any intervening task update rejects publication;
return the opening session only after commit. Concurrent starts cannot replace an active sprint.
The SDK session stays fresh with previous_interaction_id=None and the same compact persona/materials.

Every tutor reply must be completed with nonempty text and a persistable nonempty interaction ID.
Finish requests include the flat StudyMasteryReport JSON schema; validate the response locally in strict
mode with no defaults or extra fields: completed status, integer mastery 0-100, string-array weak spots,
and a nonblank summary. Reject malformed/incomplete replies with 502 before changing the task/session;
the caller can retry the original session ID. Successful finish atomically stores only the validated
report, completes the task and clears the active session; failed commit cannot report success. Start
errors propagate through the shared tool dispatcher without a successful action/subagent_session.
These errors never authorize Android lock release. No model, prompt, tool declaration or API shape changes.

Android A-10 renders a dedicated scrollable study screen for a confirmed session of the locked task. A retained
StudySprintViewModel owns start/turn requests; its controller allows one mutation at a time and sends only the
current task ID, latest interaction ID and one answer. A successful answer replaces the displayed tutor text and
advances that ID. HTTP/invalid-result failures keep the original ID and draft for an explicit retry; requests are
never automatically replayed. Dictation uses the system RecognizerIntent activity to append editable Russian text,
with cancellation/unavailable-provider feedback, and never sends an answer without a separate Send action.
The timer uses elapsedRealtime within the same boot, with a saved wall deadline as a reboot fallback. Expiry only
shows a notice, never unlocks. Finishing requires an empty draft, a literal completed flag and the complete strict
mastery report. Show score, weak spots and summary before a confirmed Close action calls releaseLockAndFinish.
Save the current session/draft/deadlines/report in system saved state; retain pending requests across recreation.
A-14 adds migration `007` (`tasks_state_machine.study_session_state` JSONB, 0 prompt token impact) and owner-scoped
recovery endpoints `GET /api/v1/subagent/study-session/{task_id}` and `GET /api/v1/subagent/study-session` returning
`StudySessionRecoveryResponse` (active `ActiveSubagentSession`, `last_answer`, `deadline_epoch_ms`, non-negative
`remaining_seconds`, or a validated `StudyMasteryReport` when `completed`; indistinguishable 404 across owners).
`StudySprintController` and `FullScreenLockActivity` recover authoritative server state after ambiguous turn/start
failures, process/saved-state restoration, manual refresh (`Обновить состояние спринта`), and fresh non-alarm entry
(including the `Открыть учебный спринт` handoff from `ProactivePowerButtonSession`), without ever unlocking on
local or recovered timer expiry (`remaining_seconds == 0`).

### 6.3.1 Routine homework (B-14)

The shared dispatcher authorizes the owner/active routine task before creating a homework generation.
Migration `005` stores request arguments, queued/running/ready/failed status, attempts and opaque file key
in `homework_jobs`. A task-row lock prevents concurrent queueing; a queued-to-running compare-and-set
allows only one worker per generation. Failed jobs can be explicitly redelegated with a fresh generation;
stale generations cannot publish or mark the replacement failed. No new model tool declaration is needed.

The worker uses isolated Interactions calls through the existing gateway and static homework prompt.
Incomplete/empty output is rejected. Default retries: 3 attempts, 120 seconds each, exponential delays
starting at 1 second (configurable, at most 5 attempts). Valid generated text and a saved file are reused
for storage/publication retries, avoiding additional model calls. Graceful cancellation marks failure
and propagates. Failed status and homework_failed log commit together; only a still-delegated task is
reset to pending, preserving user reschedules/completions. B-21 adds durable recovery after crashes/outages.

Migration `006` adds per-claim lease tokens/expiry, a stored attempt_limit (legacy jobs default to 3) and
model_interaction_id for file checkpoints. Discovery/claim skip locked rows. Every attempt is atomically
reserved before work and fenced by the current unexpired lease; retries/configuration changes cannot
reset a generation's count. New claims preserve the request/checkpoint/count but get a fresh token.
Heartbeat runs every lease/3 (default lease 60 seconds) and has its own bounded database wait. Loss of
ownership/heartbeat cancels execution and leaves recoverable state, never overwriting a newer owner.

An independent application-owned loop scans at startup/every 5 seconds with at most 2 active recovery
workers per API process. It is separately controlled by HOMEWORK_RECOVERY_ENABLED, not ARCHIVIST_ENABLED.
Immediate REST/Live jobs still use the same claim path. Recovery validates persisted task ids/arguments
and task eligibility before generation. Existing ready/failed work is not automatically re-queued.
Shutdown cancels/awaits recovery and requeues owned jobs before closing the pool; explicit cancellation
of an immediate job retains B-14 failure semantics. All running-executor status/attempt/checkpoint/
publication/failure writes require the current generation/token and unexpired lease. Ready publication and its event stay
atomic; stale workers cannot publish or downgrade it, including a lost commit acknowledgment.

Write and checkpoint the complete file/model id before publication. A recovered checkpoint can publish
without generation or another attempt reservation, even at the stored attempt limit. Missing/invalid
files may be regenerated only within the remaining budget. A crash before the checkpoint can still
consume another paid provider call; exactly-once provider billing is not guaranteed. Upgrade by stopping
pre-lease workers before applying 006; do not mix old unfenced executors with lease-aware processes.

`ArtifactStore` separates file IO from the worker/API. `LocalArtifactStore` writes full UTF-8 Markdown
via a temporary file plus atomic replacement in the same directory. Canonical owner/task/claim UUID
keys and resolved-root checks prevent path traversal. Default storage is ignored `backend/artifacts`;
relative configured paths are anchored to backend, independent of cwd. Files are not a static mount.
Publish the ready status, authenticated API URL and homework_drafted event in one database transaction.
Leave task descriptions unchanged; neither full drafts nor job/request metadata enter ordinary prompts.
File/database atomicity is separate: unreferenced private files can remain after failed publication or
deletion; the B-22 collector removes aged unreferenced files. Old ready files using generation UUIDs remain readable. Claim-specific
filenames prevent a late old writer from replacing a newer claim's file. Multiple server instances
need shared persistent storage (B-15/P-06).

The application owns an independent startup/hourly artifact collector (configurable enable/poll/grace,
default grace 24 hours). Traverse only canonical owner/task directories, UUID Markdown and writer
temporary files, with off-thread 100-candidate batches. Skip links/junctions and foreign names. For each
old candidate, lock its homework row and recheck the current artifact_key plus live lease. Keep all
referenced checkpoints regardless of job status, current claim files, and all temporary files of live
jobs. Hold that guard through unlink, rechecking file identity/mtime immediately before deletion.
Cancellation drains the filesystem operation before releasing its database guard. Claims/checkpoints/
publication serialize on the same job row; expired claims cannot publish, and replacement claims use
new UUID filenames. Lock waits are capped at one second; per-file failures are sanitized and retried
next pass without stopping other candidates. Concurrent collectors tolerate already-removed files.
Deleted-task files and late cancelled-thread writes age out on later passes. Empty directories remain.
Cancel/await the collector before pool shutdown; no new model calls or prompt metadata are introduced.

`GET /api/v1/tasks/{task_id}/artifact` derives the owner from a device bearer token. Only ready jobs can
return a text/markdown attachment, with private/no-store and nosniff headers. Missing/foreign tasks are
indistinguishable 404s; not-requested/queued/running/failed states return 409 with status/attempts/sanitized
error code; unavailable stored files return 503. Paths/keys and provider exception text are never returned.
Phone review UI remains P-05.

### 6.4 Nightly archivist (03:00)
Reads unconsolidated `episodic_logs` + 24h task stats → `gemini-4-hydrogen` (`thinking_level="medium"`) with JSON schema `UserPersonaState`
→ update Layer 1 → mark logs consolidated. B-13 and P-02 run an app-owned asyncio scheduler; no pg_cron or
external cron is required. Each user's IANA timezone lives in `user_persona_state.persona_payload.identity_summary.timezone`
(defaulting to `Asia/Tokyo`, with `ARCHIVIST_TIMEZONE` as fallback), and the same timezone is used to render
`<ACTIVE_TASKS_36H>` (`get_active_tasks_slice(user_id, now, tz)`) and `<RUNTIME_STATE now="...">` in local time.
Each cycle scans database users without a completion receipt for their own current local date (`user_archivist_due_date`),
only after local 03:00 in that user's timezone. It runs immediately at startup (catching up today's due run) and waits 60 seconds between cycles.
Downtime spanning whole days does not replay each missed day; old unconsolidated logs remain eligible.

Migration `004` stores one `archivist_runs` receipt per user/local date. A nonblocking, transaction-scoped
PostgreSQL advisory lock serializes all dates for that user across API processes and manual calls.
The persona, selected log flags and receipt commit atomically. No-activity runs also receive a receipt
without calling Gemini. Failure/cancellation rolls back, releases the lock and leaves the date retryable;
the next poll retries failed users while skipping completed ones. Errors log only their type, not provider text.
`ARCHIVIST_TIMEOUT_SECONDS` (120 by default) bounds each user's work; users are processed sequentially.
The scheduler is cancelled and awaited before the application closes its database pool.

Data is cut off at the scheduled local 03:00, not delayed execution time. Task statistics span the
previous local 03:00-to-03:00 window (23/25 hours on DST transitions); up to 100 oldest unconsolidated
events before the cutoff are selected, preserving the existing batch cap. A concurrent persona edit is
preserved by a conditional write; the day is retried from the new profile rather than overwriting it.
The protected manual endpoint processes the latest due local date through the same lock/receipt path.
`ARCHIVIST_ENABLED=false` disables automatic polling, retaining the manual endpoint. Exactly-once database
completion does not guarantee exactly-once provider billing if a process dies after a model response.

### 6.5 Live WebSocket contract (B-10)

Endpoint: `/ws/v1/live-voice` with `Authorization: Bearer <device token>` on the upgrade request.
The server resolves the owner before accepting the socket, loads persona/task state and opens a Live session.
Only the deterministic header + persona enter `system_instruction`; the timestamp and compact task slice
are sent separately with `send_client_content(..., turn_complete=False)` before incoming audio.
Live tools are `types.Tool(function_declarations=[types.FunctionDeclaration(parameters_json_schema=...)])`.

Client → server:

| Frame | Meaning |
|---|---|
| Binary | Raw signed 16-bit little-endian mono PCM at 16 kHz, no WAV header |
| `{"type":"audio_stream_end"}` | Flush/end the current audio input stream via `send_realtime_input(audio_stream_end=True)` |
| `{"type":"session_end"}` or disconnect | End the session; the server closes Live and cancels the other transport pump |

Server → client:

| Frame | Meaning |
|---|---|
| Binary | Raw PCM audio at 24 kHz for playback, no WAV header |
| `{"type":"transcript","source":"user|assistant","text":"...","finished":true}` | Speech transcription; `finished` is optional for model text parts |
| `{"type":"transcript","source":"assistant","text":"","interrupted":true}` | Stop queued assistant playback because the model turn was interrupted |
| `{"type":"tool_result","call_id":"...","name":"...","ok":true,"result":{...}}` | Command executed by the shared backend dispatcher, with a response sent back to Live before device confirmation |
| `{"type":"tool_cancelled","calls":[{"call_id":"...","execution_state":"not_started|running|finished"}]}` | Provider requested cancellation; state reports execution progress and does not claim rollback |
| `{"type":"error","code":"...","message":"..."}` | Session/round-limit error; message is safe for display and contains no raw SDK exception details |
| `{"type":"session_end","reason":"..."}` | Terminal notification; best effort if the peer has already disconnected |

`tool_result.ok=false` means failure and cannot authorize lock release. The `result` contains the tool payload;
successful alarm synchronization additionally includes `alarm_directive`, and tutor creation includes
`subagent_session`. Reschedule payloads retain the server-confirmed `fallback_action`. Audio is sent only to
the device, not echoed into the model's tool response. UUIDs/timestamps are JSON-encoded explicitly.
Android consumes typed events through LiveProtocol/LiveConversation (A-09); raw model arguments are never a
success signal. A matching reschedule requires literal boolean ok=true, nonempty fallback_action and an aware
new_scheduled_at. LiveToolHandler persists a generation-checked text-capable replacement alarm before authorizing
lock release, so closing the conversation cannot lose a reminder while waiting for a later optional TTS sync.
sync_android_alarm_state has no fallback_action and only updates its typed alarm directive; it never unlocks.
Validated nested subagent_session data opens study UI; tool_cancelled alone neither unlocks nor claims rollback.
Both Android surfaces show connection/tool errors and offer retry. Transient transport failures get at most three
reconnects after 1/2/4 seconds, without replaying PCM or commands; authentication/protocol errors and explicit
session endings are terminal. Audio is acquired only after upgrade with current permission/visibility checks.
Tests inject silent audio/connections or use local WebSockets, never the real Gemini API. A-12 gives each attempt
its own socket/audio ownership. Closing is terminal even before start, cancels pending handshakes/backoff and
callback work, discards queued messages and closes each owned device once. Resources returned by a late factory
are closed without startup. A graceful socket close may drain the two end controls for up to one second, then
forces cancellation if the peer has not completed it. No later event can restore CONNECTED after STOPPED.

ManagedLiveAudio owns partial acquisition and independent bounded PCM workers. Native adapters use nonblocking
read/write; zero writes wait and partial writes resume at the exact byte offset. Interruption invalidates queued
playback before a flush. Closing immediately rejects further admission and cancels workers; PcmResource stops
admitted I/O to unblock it and waits for native operations to return before releasing once. A start already admitted
before close is stopped after it returns, with no PCM delivery or late connected notification. Permission loss
also closes audio without waiting for the WebSocket actor. Cleanup completion awaits worker/resource teardown.

LiveLifetime cancels owner-scoped suspended tool work and gates UI delivery. Scheduler replacements/cancellations
recheck ownership in the DataStore transform, after any storage wait; closed owners cannot admit a new commit.
That guard is the local commit admission point: an already admitted write may finish after close and is preserved,
without rolling back a confirmed reminder. Its late UI result is still discarded. Unreferenced prepared WAVs are
collected even when admission is cancelled. A-13 validates `task`/`generation` on `FullScreenLockActivity` entry
and `onNewIntent`, queues concurrent task interventions in `LockInterventionQueue` across activity recreation without
mixing tutor or Live voice state, isolates playback/alarm cancellation by `(taskId, generation)` via
`EscalationPlayback.finishGeneration`, and transitions in-place to the next still-current queued task before
finishing. A-14 recovers active study sessions and committed completion reports from PostgreSQL after ambiguous
network failures, process death, fresh entry, or assistant overlay handoff.

The SDK `receive()` iterator ends after a model turn, so the server creates subsequent iterators for later
turns. Tool batches are limited by `max_tool_rounds` per model turn, reset on `turn_complete`; excess calls
receive error responses and the session ends with `tool_round_limit`. Replayed call ids in the same session
reuse their cached outcome without repeating writes or background jobs. Jobs start immediately and are
awaited after ordinary disconnect; handler cancellation cancels/awaits jobs and both pumps. This is not
durable job execution (recovery remains B-21). `session_end.reason` is one of `client_disconnected`, `client_finished`,
`server_closed`, `server_closing`, `tool_round_limit`, `error`; terminal session errors close with 1011.

B-18 separates receiving from a serialized tool queue, keeping cancellation/audio responsive during
dispatch. Explicit `tool_call_cancellation.ids` marks cancelled ids, including a later replay or a call
in the same frame. Calls not yet started are skipped without a successful device acknowledgment.
A running dispatch is not aborted by this notification: it may already have committed. Its actual
result still goes to the device, with `cancel_requested=true`; cancelled ids do not get a late model
response. A cancellation after execution is reported as finished and does not undo/repeat the action.
Already-sent/in-flight responses cannot be retracted. The notification itself cannot release the Android
lock. Audio `interrupted` alone does not cancel tools or background jobs already accepted by dispatch.
On normal provider EOF the queue drains before closure; transport shutdown cancels/awaits all three
pumps (input, output, tool queue). No automatic compensating database changes are attempted.
Dedicated handling of provider `tool_call_cancellation` notifications remains B-18.

## 7. Android entry points

- **Path A — power button:** app must hold the Assistant role. `ProactiveVoiceInteractionService` →
  `ProactiveVoiceSessionService` → `ProactivePowerButtonSession` (Compose overlay) streaming PCM 16 kHz up /
  24 kHz down over `/ws/v1/live-voice` with a device bearer header.
- **Path B — Android 17 system agent:** `@AppFunctionDeclaration` tools `schedule_smart_task`, `reschedule_freeform`,
  `delegate_homework`, `start_exam_prep` — each forwards a synthesized phrase to `voice-turn`.
  AppFunctions rc01 + KSP generate ProactiveMcpAppFunctionService and its inventory/XML from the abstract
  BaseProactiveMcpAppFunctionService entry point. The exported service is protected by BIND_APP_FUNCTION_SERVICE,
  enabled from API 36, and registered with schema/v2 metadata properties. The old alpha01 service dependency
  and missing-superclass sidecar registration are removed. All four functions are indexed and callable on API 37;
  incoming parameters are validated before the existing AndroidVoiceTurnClient forwards a phrase to voice-turn.
  Omitted minute parameters use nullable values and an explicit 45-minute default. Shared typed REST handling
  preserves confirmed alarm effects and propagates caller cancellation to HTTP. Test calls use injected local HTTP
  responses; registration alone does not guarantee tool selection by an external assistant. See
  `sdk-reference/android-appfunctions.md` for the verified API/manifest patterns.
- **Escalation:** `EscalationAlarmScheduler`/`AlarmCoordinator` (DataStore + private WAV, generation-fenced exact alarms)
  → `EscalationAlarmReceiver` (bounded wakelock/async work) → `EscalationNotifications` (system full-screen/content intent)
  + optional `EscalationForegroundService` (bounded TTS playback) → visible `FullScreenLockActivity`.

A-02 uses the framework Application, a minimal QuickAssistOverlayActivity for ASSIST/VOICE_COMMAND
and voice settings, and a real protected RecognitionService metadata target. The recognition adapter
does not capture audio: it returns ERROR_CLIENT for native SpeechRecognizer requests and is not
selectable as the default recognizer. Existing Live audio is separate. The session service is exported
behind BIND_VOICE_INTERACTION so the framework can bind across UIDs. Full session lifecycle, permission
onboarding and Live correctness remain A-06/A-07/A-09. Instrumented API 37 tests verify declared types,
attached metadata/permissions, Assist launch/recreation and the actual recognition callback.

### 7.1 Android connection configuration (A-04)

AppConfig is the sole runtime source of backend bases and the device bearer token. Variant BuildConfig
fields come from ignored local.properties: DEBUG_BACKEND_BASE_URL defaults to the emulator host alias
http://10.0.2.2:8000; WS is derived unless explicitly overridden. Release requires explicit HTTPS/WSS
bases before preReleaseBuild, with no invented production hostname. Bases may include a proxy prefix;
reject user info, query, fragment, invalid hosts/ports and incompatible schemes, and strip trailing slashes.

The main/release network policy denies cleartext. An AGP-generated debug-only resource allows exact
configured HTTP/WS hosts, supporting independent LAN endpoints without global cleartext or TLS bypass.
The debug manifest declares API 37 ACCESS_LOCAL_NETWORK; test setup grants it for readiness, while
interactive permission/denial handling is tracked in A-07/A-05. Release has no LAN permission or debug
network exceptions. The optional device health smoke test uses only the public DB readiness endpoint.

### 7.2 Minimal authentication (B-12)

`Settings.device_tokens` maps owner UUIDs to distinct per-device secrets. REST derives identity from
the bearer header; request models reject a supplied `user_id`. Empty configuration denies access.
`/internal/*` requires a separate `internal_api_token`; its path UUID is an administrative target.
Secrets are redacted in Settings and never passed to Gemini. Changing credentials requires a restart;
an existing Live socket retains the identity checked at its handshake.

Migration `003` adds `orchestrator_sessions`: returned IDs are bound to an owner for one hour and
checked before forwarding `previous_interaction_id`. The registry contains no transcripts or prompt
context. Expired IDs are rejected on lookup. B-19 physically removes up to 500 expired records per
scheduler poll using FOR UPDATE SKIP LOCKED, preserving active/locked records across concurrent
instances. A 5-second timeout and isolated error handling prevent cleanup failures from blocking the
archivist. Cleanup precedes the local 03:00 check; disabling the shared scheduler also disables cleanup.
Tutor requests require a matching owner, task, current `active_interaction_id` and `in_progress` status;
each reply advances the stored session ID. B-20 uses a nonblocking per-task advisory transaction lock,
checks again after locking and conditionally updates only the original in-progress session. A competing
turn or changed task returns 409, without reporting completion; stale/unowned input remains 403. The
advisory lock does not prevent ordinary rescheduling while the model runs. STUDY_TIMEOUT_SECONDS (120)
bounds the whole turn with a 504 response; cancellation/write failure rolls back and releases the lock.
Different tasks remain independent. Strict start/final-report validation is tracked in B-23.

Android reads the development credential from ignored `local.properties` into `BuildConfig.DEVICE_API_TOKEN`.
Production credential provisioning/storage remains P-01/A-04. Android compilation awaits O-04/A-01.

## 8. Not designed yet (open questions)

- Production identity, credential provisioning/rotation and secure on-device storage (minimal bearer auth is implemented).
- Timezones (`get_active_tasks_slice` renders UTC; persona windows like `"18:30-21:30"` are local time).
- Study materials ingestion (upload, chunking to fit cache limits).
- Production/shared artifact storage choice and the homework review UI on the phone (local backend storage/API is implemented).
- Deployment target for the backend (needs a public HTTPS/WSS URL reachable from the phone).
