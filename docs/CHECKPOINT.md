# Project Status & Architecture Baseline

> Public status snapshot for contributors and reviewers. Architecture details and rationale live in [`docs/ARCHITECTURE.md`](ARCHITECTURE.md), [`docs/BACKLOG.md`](BACKLOG.md), and [`docs/DECISIONS.md`](DECISIONS.md).

## Current Architecture Baseline (`v0.8.0`)

- **Backend (`backend/`):** Python 3.12+, FastAPI, `asyncpg`, PostgreSQL 16 + `pgvector`, and `google-genai==2.34.0` (`models.generate_content` + `interactions.create` + Live API).
  - **Dual Gemini Gateway (`services/llm.py`):** Orchestrator (`voice-turn`) and Q&A (`assistant/question`) run via `client.aio.models.generate_content` (`gemini-4-hydrogen`, `thinking_level="low"` default with `"medium"` when deep planning is requested), achieving implicit prefix caching, fast deterministic Round-2 confirmations (`fast_confirm.py`), 1-RTT CTE context loading (`get_orchestrator_turn_context`), 7-day `<UPCOMING_WEEK>` preview, and bounded `<= 4`-turn server session memory (`orchestrator_sessions.turn_history`). Isolated Study Tutor (`study_exam`), Homework Worker, Nightly 03:00 Archivist, and Web/Maps grounding helpers continue on `client.aio.interactions.create`.
  - **Audio & Vectors:** Realtime lock-screen voice streaming uses `gemini-3.8-live` (`/ws/v1/live-voice`), alarm WAV kicks use `gemini-3.8-flash-tts`, and 768-d semantic memory search uses `gemini-embedding-001`.
  - **25 Checksummed SQL Migrations (`001`–`025`):** 3-layer memory (`user_persona_state`, `tasks_state_machine`, `episodic_logs`), Ideas inbox (`017`), task agent notes (`018`), saved places & JR East/ODPT transit cache (`019`), GCP-style LLM token/USD usage ledger & turn traces (`020`–`021`), opt-in hourly screen-time stats (`022`), durable client diagnostics (`023`), Personal Wallet & multi-currency FX (`024`), and bounded session turn history (`025`).
  - **Multimodal Attachments (`schemas/attachments.py`):** Accepts up to 4 files / 6 MB raw bytes per turn (`PNG`/`JPEG`/`WEBP`, `%PDF-`, and UTF-8 `text`/`markdown`/`csv`/`json`) alongside legacy single-image `image_base64` payloads.
- **Android Client (`android-app/`):** Kotlin 2.2, Jetpack Compose, Android 17 (API 37) / AGP 9.2.1 (`versionCode = 7`, `2026.11.7`).
  - Focus-only OLED command UI with 5 tabs (`Фокус`, `План`, `Идеи`, `Бюджет`, `Пульт`).
  - Power-button Digital Assistant overlay (`VoiceInteractionService`), Android 17 `androidx.appfunctions` MCP provider, pauseable hybrid voice/text draft composer, multi-attachment picker/handoff (photos, PDF, client-side ZIP-guarded DOCX text extraction, UTF-8 text), inline task note media attachments (`FileProvider`), `AlarmManager.setAlarmClock` + `FullScreenLockActivity` escalation with server-verified closed-task exit and custom `1..240` min snooze, adaptive `PC Primary -> GCP Fallback` router, self-hosted manual OTA updater, and **Расход ИИ / API** + opt-in **Экранное время** dashboards.
- **Windows PC Primary + Tray Supervisor (`deploy/pc/`) & GCP Cloud (`deploy/gcp/`):**
  - Run a fast local Windows 11 API node (`SERVER_NODE_ID=pc`) over a self-healing OpenSSH tunnel to single-source GCP PostgreSQL, exposed externally over HTTPS/WSS via Tailscale Funnel (`deploy/pc/pc_server_runner.py` + `tray_app.ps1`), with seamless Android failover to the 24/7 Always Free GCP e2-micro node.
- **Windows Desktop Client (`desktop-app/`):** Tauri 2 (Rust) + React 19 + TypeScript + Tailwind CSS v4.
  - Frameless **Glassmorphism** desktop shell with live ambient aurora backdrop, 3 synchronized glass themes (`Обсидиан` / `Фокус` / `Бумага`), Adaptive Local <-> Cloud server routing, Windows Credential Manager token storage, `Alt+Space` Global Command Bar with native screen/window capture (`xcap`), floating Dynamic Island Focus Pill, 7-day visual Timeline, Live Voice 16kHz/24kHz WebSocket bridge, Study workspace, and Persona editor.

## Local Verification Commands

- **Backend:**
  ```powershell
  cd backend
  .\.venv\Scripts\python -m ruff check . ..\deploy\pc\pc_server_runner.py ..\deploy\gcp\verify_live.py ..\deploy\gcp\read_tester_report.py
  .\.venv\Scripts\python -m scripts.check_token_budget
  .\.venv\Scripts\python -m pytest -q -m "not integration"
  # With PostgreSQL 16 + pgvector running on localhost:55432:
  # $env:TEST_DATABASE_URL='postgresql://postgres:postgres@127.0.0.1:55432/life_manager'
  # .\.venv\Scripts\python -m pytest -q
  ```
- **Desktop:**
  ```powershell
  cd desktop-app
  npm run typecheck
  npm run test
  npm run build
  cd src-tauri
  cargo test
  cargo check --all-targets
  ```
- **Android:**
  ```powershell
  cd android-app
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain
  ```
