# Changelog

All notable milestones of **Proactive AI Secretary** are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

---

## [0.8.0] — 2026-12-03

### Added
- **Personal Wallet & Multi-Currency FX (`P-70`):**
  - Checksummed migration `024_finance_wallet.sql` (`finance_settings`, `finance_transactions`, `finance_fx_rates`) with 0 prompt tokens at rest.
  - Keyless daily FX conversion (`open.er-api.com` -> `fawaz` CDN -> 24h DB cache -> static offline fallback) with spoken Russian/symbol currency aliases and automatic historical `base_amount` reconversion on base-currency switch.
  - Unified `manage_finance` Orchestrator tool (`log` with `receipt_photo` auto-detection, `summary`, `set_limit`, `update`, `delete`), `/api/v1/finance/*` REST routes, Android AppFunction + Live parity, and the 5th Focus bottom tab **«Бюджет»** (`FinanceWalletScreen`, `FinanceTransactionSheet`, `FinanceSettingsSheet`).
- **Adaptive `PC Primary -> GCP Fallback` Server Architecture (`P-72`):**
  - Windows PC tray supervisor (`deploy/pc/pc_server_runner.py`, `tray_app.ps1`, `start_tray_hidden.vbs`, `sync_env_from_gcp.ps1`, `install_autostart.ps1`) hosting FastAPI (`SERVER_NODE_ID=pc`) over a self-healing OpenSSH tunnel to single-source GCP PostgreSQL with HTTPS/WSS exposure via Tailscale Funnel.
  - Android `AdaptiveBackendRouter` + `BackendRoutePolicy` (`AUTO` `PC -> GCP`, `PC_ONLY`, `GCP_ONLY`), pre-connect mutation-safe failover (never replaying duplicate writes after read timeouts), Live WebSocket failover, and **Пульт -> «Сервер и маршрутизация»**.
- **Multi-Attachment Overlay & In-App Assistant (`P-74`):**
  - Backward-compatible `attachments` payload (`<= 4` files / `<= 6 MB` raw bytes: PNG/JPEG/WEBP, `%PDF-`, UTF-8 text/Markdown/CSV/JSON) alongside legacy screen captures.
  - Android `AttachmentEncoder` (bounded gallery compression, ZIP-bomb-guarded client-side `.docx` XML text extraction, PDF/UTF-8 validation), `AssistOverlayHandoff` seamlessly handing off `VoiceInteractionService` overlay state to `QuickAssistOverlayActivity` system pickers while preserving draft text and captured screenshots, and inline Paperclip strip + horizontal `LazyRow` attachment tray.
- **Self-Hosted Manual OTA APK Updater (`P-67`):**
  - Streaming `/internal/app-releases/android` publisher (`deploy/gcp/publish_apk.ps1`), `/api/v1/system/app-update{,/apk}` downloader, persistent per-device `DEVICE_API_TOKEN` across `-PuniversalOta=true` APKs, and **Пульт -> «Обновление приложения»** with SHA-256 verification.

### Changed
- **`models.generate_content` Fast Path, Bounded 4-Turn Session Memory & 1-RTT SQL (`P-72`–`P-73`):**
  - Migrated Orchestrator and Q&A from multi-round `Interactions API` chaining onto `client.aio.models.generate_content` (`gemini-4-hydrogen`, default `thinking_level="low"`, implicit prefix caching), keeping `interactions.create` for Tutor, Homework Worker, Nightly Archivist, and Web/Maps grounding.
  - Added deterministic Round-2 `fast_confirm.py` bypass, `asyncio.gather` concurrent tool calls, deferred `BackgroundTasks` usage-ledger writes, 1-RTT CTE `get_orchestrator_turn_context` with 7-day `<UPCOMING_WEEK>` preview, 1-RTT `list_schedule_range`, and bounded `<= 4`-turn server session memory (`025_orchestrator_turn_memory.sql`).

### Fixed
- **Expired `403` Session Auto-Retry & 90s Timeout (`P-67`):** Separated `HTTP 401` vs `403`, auto-retried stale session errors once with reset state, and raised multimodal read timeout to `90s`.
- **Orphan Alarm Pruning & Token-Switch Purge (`P-68`):** Pruned orphaned non-timer alarms missing from server `tasks/overview` and cancelled local alarms/notifications cleanly upon `DEVICE_API_TOKEN` change.
- **Closed-Task Lock Auto-Release & Custom Snooze (`P-69`):** Confirmed `completed`/`cancelled`/`failed_abandoned` tasks (`404`/`409` or `onResume()`) cleanly release `FullScreenLockActivity`, and added expandable `1–240` min custom snooze input.

---

## [0.7.0] — 2026-12-01

### Added
- **Ideas Inbox (`P-57`):** Migration `017_ideas_inbox.sql` + `/api/v1/ideas/*` REST endpoints + `save_idea` / `manage_ideas` tools + dedicated Ideas tab on Android with search, tag filters, pin/archive, and `IdeaEditorSheet`.
- **Focus UI Overhaul & Task Details (`P-58`, `P-65`):** Focus-only OLED dark palette (`Focus` UI), `018_task_agent_notes.sql` separating agent notes (`agent_notes`) from user instructions, clickable `TaskDetailSheet` with manual rescheduling, and local on-device task note attachments (`TaskAttachmentStore` photos/documents/files with fullscreen preview).
- **Commute Planner, Saved Places & Web/Maps Grounding (`P-60`–`P-61`):** Migration `019_saved_places_and_transit.sql`, `/api/v1/places/*` and `/api/v1/commute/plan`, JR East / ODPT / OSRM / Open-Meteo + MET Norway fallback weather & transit planning (`plan_commute`, `manage_saved_place`), Google Search (`search_web`), Google Maps (`lookup_place_info`), webpage reader (`read_webpage`), and multi-day `list_schedule` range inspection with proactive trip checks.
- **GCP-Style LLM Usage & Cost Analytics (`P-18`, `P-62`):** Migrations `020_llm_usage_ledger.sql` & `021_llm_usage_turn_details.sql`, per-model pricing & turn-grouped `/api/v1/analytics/usage` API with input/cached/output/USD breakdowns, prompt/reply previews, and tool call traces on Android.
- **Opt-In Android Screen Time & Durable Client Telemetry (`P-63`–`P-64`):** Migrations `022_app_usage_activity.sql` & `023_client_diagnostic_events.sql`, strictly opt-in and revocable `UsageStatsManager` screen-time collection with full erase, crash-safe `ClientDiagnosticsReporter` queue, and `/internal/tester/report` (`deploy/gcp/read_tester_report.py`).
- **Pauseable Hybrid Voice/Text Composer (`P-59`):** `VoiceDraftComposer` letting users pause dictation, edit transcripts manually via keyboard, and resume appending voice segments seamlessly.
- **Expected-Revision Production Deploy & Live Smoke Verification (`deploy/gcp/deploy_api.ps1`, `verify_live.py`):** Tarball-staged zero-bloat GCP release script with pre-deploy DB dump rollback snapshots, extended cold-start readiness (`P-26`), and zero-LLM auth/health/commute verification.

### Fixed
- **Clean Task Rescheduling (`P-56`):** Safely reschedules `in_progress`, overdue, and recently missed tasks without duplicate alarms or orphaned escalation timers.
- **Voice Overlay IME Fix (`P-59`):** Enforced `SOFT_INPUT_ADJUST_NOTHING` on `VoiceInteractionSession` windows with manual IME inset padding to eliminate double-keyboard shifting on Android 17.
- **Lock-Screen Bargain Enforcement (`P-66`):** Enforces explicit `mode=bargain` on lock-screen voice reschedules and fixes opt-in backfill handling for screen time sync.

---

## [0.6.0] — 2026-11-27

### Added
- **Windows Tauri 2 Glassmorphism Desktop Client (`desktop-app/`):**
  - Frameless custom `TitleBar`, detached floating sidebar, optical frosted-glass cards, living ambient aurora backdrop, and 3 synchronized glass themes (`Обсидиан` / `Фокус` / `Бумага`).
  - **Adaptive Local ↔ Cloud Server Routing (`src-tauri/src/router.rs`):** sub-500ms local health probe with seamless cloud failover and Windows Credential Manager (`keyring`) token storage.
  - Global `Alt+Space` / `Ctrl+Shift+Space` Command Bar with native screen/window JPEG capture (`xcap`), Dynamic Island Focus Pill, 7-day visual Timeline, Live Voice 16kHz/24kHz WebSocket studio, Study material uploader/runner, and `UserPersonaState` editor.
- **Interval & Auto-Anchored Recurring Routines (`P-55`):**
  - Arbitrary N-day intervals (`every:Nd` for `1..365` days) plus Russian/English natural-language aliases (e.g., `"через день"`, `"каждые 3 дня"`).
  - Checksummed migration `016_recurring_anchor_intervals.sql` adding `anchor_date` on `recurring_schedules` and promoting active recurring tasks safely.
  - Rolling 7-day Plan materialization with unambiguous single-anchor title lookup and `cancel_series` cancellation support.
- **Android Plan Timeline Overhaul & Themes (`P-49`–`P-54`):**
  - Switchable full UI themes (`Обсидиан`, `Фокус`, `Бумага`) across Android and Desktop.
  - Plan screen (`TodayTasksScreen.kt`) redesigned with explicit separation of one-off tasks vs. routines, continuous vertical timeline rail (`DayTimelineBlock`) with traveling active beacon animation, swipe-to-refresh, and `TasksHistorySheet` for Done/Missed history.
- **Repository & CI Tooling:** MIT `LICENSE`, `SECURITY.md`, `CONTRIBUTING.md`, Issue/PR templates, bilingual `README.md` / `README.ru.md`, and `Desktop CI` (`Vitest`, `Vite`, Windows `cargo test`).

### Changed
- **Unified Model Lineup (`P-51`):** Consolidated all text, tool-calling, tutoring, homework drafting, and nightly archivist roles onto `gemini-4-hydrogen` (`thinking_level="medium"`), eliminating intermediate router hops while retaining `gemini-3.8-live`, `gemini-3.8-flash-tts`, and `gemini-embedding-001`.
- **Full-Duration Task Check-Ins (`P-50`):** Separated `check_in_at` lifecycle tracking from `scheduled_at` and anchored recurring schedule identity via migration `015` to prevent recurring task clones.

### Fixed
- **120Hz Plan Scroll Performance (`P-54`):** Moved `FleetingThinkingBar` outside `LazyColumn` to eliminate phantom top shimmer on scroll-up, replaced `onGloballyPositioned` Snapshot map writes with `onPlaced`, moved beacon animation reads into `Canvas` draw phase, flattened future day entries into lazy `StaticTimelineEntryRow` items, and added `@Immutable` models.

---

## [0.5.0] — 2026-11-22

### Added
- **Unified Two-Stage Lifecycle (`P-39`, `P-42`):** Start → full-duration Check-in → verified deadline completion (`complete_task`, `update_task`, `cancel_task`) across tasks and countdown timers.
- **Exam Fullscreen Lock & Live Turn Telemetry (`P-40`–`P-41`):** Enforced `fullscreen_lock` for critical exams and beta prompt focus on scheduler & Q&A workflows with heads-up nudges.
- **Multimodal Composer & Drag-to-Fullscreen Assist Overlay (`P-43`–`P-46`):** Unified Gemini-style voice dictation + keyboard input (`AssistantComposerCard`), drag-to-fullscreen overlay sheet, scrollable Markdown replies with speech playback (`MarkdownParser` + `ReplySpeaker`), and live voice shift confirmations (`mode=shift`).
- **Silent Dictation & Structured Weekly Tasks (`P-47`–`P-48`):** Suppressed system dictation beeps (`DictationBeepSuppressor`), structured weekly task planning (`create_task` + `plan_schedule`), and automatic expired-task aging (`GET /api/v1/tasks/overview`).

---

## [0.4.0] — 2026-11-16

### Added
- **Personalization & Lifecycle Engine (`P-30`–`P-34`):** Rich `UserPersonaState` schema (`012_owner_persona_profile.sql`) with `update_persona_profile`, `GET|PUT /api/v1/persona`, minimalist dark UI refresh, smart shift-vs-bargain conflict/sleep protection (`plan_schedule`), weekly schedule anchors (`014_recurring_schedules.sql`), and proactive schedule briefings (`/api/v1/schedule/briefing`).
- **Live Mic Toggle & Speech Gate (`P-35`–`P-38`):** Tuned Live VAD pause tolerance and merged split tasks, routed sub-minute `fullscreen_lock` tasks cleanly, forwarded `locked_task_id` into lock-screen negotiation, added Gemini-style mic toggle + two-stage speech gate, and preserved alarms across deadline safety windows.

---

## [0.3.0] — 2026-11-13

### Added
- **Per-User Timezones & Study Materials (`P-01`–`P-05`):** Timezone-aware 36h slices & 03:00 archivist (`008_user_timezones.sql`), study material upload/ingestion (`009_study_materials_ingestion.sql`) with Android share target, Today task screen, and homework draft review workflow.
- **GCP Free Tier Production Stack (`P-06`):** `docker-compose.prod.yml`, Caddy 2 automatic Let's Encrypt TLS + `.sslip.io` bootstrap for Always Free `e2-micro` VMs.
- **Diagnostics & Typed Countdowns (`P-07`, `P-10a`, `P-16`, `P-17`, `P-21`):** Secret-redacting remote diagnostics ring buffer, typed countdown timers (`010`–`011`) with grounded label cancellation and device stop receipts.
- **Grounded Weather & Multimodal Assist UI (`P-12`–`P-14`, `P-27`–`P-29`):** Read-only `answer_question` Flash route, grounded Open-Meteo + MET Norway Cyrillic/Latin geocoding & weather lookup, per-user Russian ASR biasing hints, `"Спросить об экране"` screenshot Q&A with `FLAG_SECURE` blackout detection.

### Fixed
- **Live Voice Audio Hardening (`P-08`–`P-11`, `P-15`, `P-18`–`P-25`):** Pinned `google-genai==2.34.0`, pre-connection speech capture, foreground microphone ownership, interruption cancellation, blocking Live tool confirmations, and preserved generated-ahead audio frames.

---

## [0.2.0] — 2026-11-06

### Added
- **Android 17 Client (`A-01`–`A-15`):** Verified API 37 build (`AGP 9.2.1`, `Kotlin 2.2.10`), `VoiceInteractionService` digital assistant entry point, modular transport/UI packages, variant-based `AppConfig` & HTTPS enforcement, cancellable REST client, persisted `AlarmManager` escalation recovery (`BOOT_COMPLETED`), study sprint UI + recovery (`study-session`), and KSP-generated `androidx.appfunctions` MCP provider (`BaseProactiveMcpAppFunctionService`).

---

## [0.1.0] — 2026-11-05

### Added
- **FastAPI Backend Foundation (`F-00`–`B-23`):**
  - Migrated all LLM calls strictly to `google-genai >= 2.34.0` Interactions API & Live API (`services/llm.py`) with `FakeLLMClient` offline test harness and shared tool dispatcher (`services/tools.py`).
  - Checksummed PostgreSQL 16 + `pgvector` migrations (`001`–`007`), HNSW vector codec registration, and CI integration tests (`pgvector/pgvector:pg16`).
  - Per-device bearer token authentication & `/internal/*` secret isolation (`DEVICE_TOKENS`, `INTERNAL_API_TOKEN`) plus expiring `orchestrator_sessions` cleanup.
  - Idempotent 03:00 nightly archivist, lease-fenced background homework worker with atomic Markdown artifacts & orphaned file cleanup, serialized per-task study sprints with strict `StudyMasteryReport` validation, orchestrator token usage metering, and hardened non-root Docker packaging.

[0.6.0]: https://github.com/Tryharder782/proactive-ai-secretary/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/Tryharder782/proactive-ai-secretary/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/Tryharder782/proactive-ai-secretary/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/Tryharder782/proactive-ai-secretary/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/Tryharder782/proactive-ai-secretary/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/Tryharder782/proactive-ai-secretary/releases/tag/v0.1.0
