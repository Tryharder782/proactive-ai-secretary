# Project Status & Architecture Baseline

> Public status snapshot for contributors and reviewers. Architecture details and rationale live in [`docs/ARCHITECTURE.md`](ARCHITECTURE.md), [`docs/BACKLOG.md`](BACKLOG.md), and [`docs/DECISIONS.md`](DECISIONS.md).

## Current Architecture Baseline (`v0.6.0`)

- **Backend (`backend/`):** Python 3.12+, FastAPI, `asyncpg`, PostgreSQL 16 + `pgvector`, and `google-genai==2.34.0` (Interactions API + Live API).
  - Text, tool-calling, isolated study tutoring, background homework drafting, and nightly 03:00 memory consolidation are unified on `gemini-4-hydrogen` (`thinking_level="medium"`).
  - Real-time voice streaming uses `gemini-3.8-live` over `/ws/v1/live-voice`, WAV kicks use `gemini-3.8-flash-tts`, and 768-d semantic memory search uses `gemini-embedding-001`.
  - Checksummed migrations `001`–`016` implement the 3-layer memory store (`user_persona_state`, `tasks_state_machine`, `episodic_logs`), durable homework leases, study session recovery, typed timers, recurring weekly/interval schedule anchors (`every:Nd` + `anchor_date`), and separate `check_in_at` lifecycle tracking (`Start → Check-in → Done` + `cancel_series`).
- **Android Client (`android-app/`):** Kotlin 2.2, Jetpack Compose, Android 17 (API 37) / AGP 9.2.1.
  - Power-button assistant overlay (`VoiceInteractionService`), Android 17 `androidx.appfunctions` MCP provider, multimodal screenshot Q&A + Markdown rendering, `AlarmManager.setAlarmClock` + `FullScreenLockActivity` escalation, 120Hz-optimized Plan timeline (separate tasks vs. routines, continuous rail with traveling beacon, pull-to-refresh, `TasksHistorySheet`), and 3 switchable UI themes (`Обсидиан`, `Фокус`, `Бумага`).
- **Windows Desktop Client (`desktop-app/`):** Tauri 2 (Rust) + React 19 + TypeScript + Tailwind CSS v4.
  - Frameless **Glassmorphism** desktop shell with live ambient aurora backdrop, 3 synchronized glass themes (`Обсидиан` / `Фокус` / `Бумага`), **Adaptive Local ↔ Cloud Server Routing**, Windows Credential Manager token storage, `Alt+Space` Global Command Bar with native screen/window capture (`xcap`), floating Dynamic Island Focus Pill, 7-day visual Timeline, Live Voice 16kHz/24kHz WebSocket bridge, Study workspace, and Persona editor.

## Local Verification Commands

- **Backend:**
  ```powershell
  cd backend
  .\.venv\Scripts\python -m ruff check .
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
  .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
  ```
