# Proactive AI Secretary — Life-Manager & Escalation Engine

**English** | [Русский](README.ru.md)

[![Release v0.6.0](https://img.shields.io/badge/Release-v0.6.0-blue.svg)](https://github.com/Tryharder782/proactive-ai-secretary/releases/tag/v0.6.0)
[![Backend CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml)
[![Desktop CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml)
[![Python 3.12](https://img.shields.io/badge/Python-3.12%2B-3776AB?logo=python&logoColor=white)](backend/pyproject.toml)
[![FastAPI](https://img.shields.io/badge/FastAPI-Interactions%20API-009688?logo=fastapi&logoColor=white)](backend/app/main.py)
[![Android 17](https://img.shields.io/badge/Android-API%2037%20%7C%20Compose-3DDC84?logo=android&logoColor=white)](android-app/README.md)
[![Tauri 2](https://img.shields.io/badge/Desktop-Tauri%202%20%7C%20Glassmorphism-24C8DB?logo=tauri&logoColor=white)](desktop-app/README.md)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](backend/migrations)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A multi-platform personal AI secretary and anti-procrastination execution engine powered by **Google Gemini Interactions API & Live API** (`google-genai==2.34.0`), **PostgreSQL 16 + `pgvector`**, an **Android 17 (API 37)** assistant/escalation client, and a **Windows Tauri 2 Glassmorphism** desktop workstation.

---

## Core Engineering Highlights

- **Zero Chat-History Bloat (3-Layer Memory):** Instead of resending growing `messages=[...]` arrays, state lives in PostgreSQL (`user_persona_state` Layer 1, compact 36-hour `tasks_state_machine` slice Layer 2, and `pgvector` HNSW `episodic_logs` Layer 3 at 0 tokens at rest) paired with short-lived server-side Gemini `previous_interaction_id` chaining and prefix-cache-friendly prompt ordering.
- **Accountability Execution Lifecycle:** Tasks move through a deterministic `Start → Full-Duration Check-In (check_in_at) → Deadline-Verified Completion` loop (`Начал → Проверка HH:MM → Сделал`), backed by automatic missed-task aging and schedule conflict/sleep-window protection.
- **Auto-Anchored Recurring & Interval Routines (`P-55`):** Assistant-created recurring habits (`daily`, `weekdays`, `mon,wed,fri`, or arbitrary `every:Nd` intervals `1..365` with bilingual aliases) automatically register anchored templates in `recurring_schedules` (`anchor_date`), project cleanly onto a 7-day rolling Plan window with duplicate guards, and support single-occurrence or full `cancel_series` cancellation.
- **Anti-Procrastination Escalation Ladder (Android 17):** Exact alarms (`AlarmManager.setAlarmClock`) escalate from heads-up nudges to `FullScreenLockActivity` with a synthesized TTS kick and an un-swipeable voice bargaining room (`gemini-3.8-live`) that unlocks **only** after a server-confirmed reschedule with a concrete `fallback_action` or a study sprint.
- **120Hz Android Timeline & Decluttered UI (`P-52`–`P-54`):** Separates tasks vs. routines inside the Plan view, renders a continuous timeline rail with a traveling active-task beacon animation, provides pull-to-refresh + on-demand `TasksHistorySheet`, and eliminates scroll jank with draw-phase animation reads and flat lazy future items.
- **Isolated Zero-Context Study & Homework Agents:** Exam sprints spawn isolated `gemini-4-hydrogen` sessions with prefix-cached study materials and strict JSON mastery reports (`StudyMasteryReport`), while routine homework runs on lease-fenced background workers with atomic Markdown artifact storage.
- **Glassmorphism Windows Desktop Client (Tauri 2):** Frameless frosted-glass workstation with a living ambient aurora backdrop, 3 synchronized glass themes (`Обсидиан` / `Фокус` / `Бумага`), **Adaptive Local ↔ Cloud Server Routing**, global `Alt+Space` Command Bar + instant screen/window capture (`xcap`), floating Focus Pill, 7-day visual Timeline, and native 16kHz/24kHz Live Voice WebSocket bridge.

---

## System Architecture

```mermaid
flowchart LR
    subgraph Android["Android 17 Client (android-app/)"]
        PB["Power Button Overlay<br/>VoiceInteractionService"]
        MCP["AppFunctions / MCP Tools"]
        LOCK["FullScreenLockActivity<br/>AlarmManager + FGS"]
    end

    subgraph Desktop["Windows Desktop Client (desktop-app/)"]
        SHELL["Tauri 2 Glassmorphism Shell<br/>3 Themes + 7-Day Timeline"]
        BAR["Global Command Bar<br/>Alt+Space + xcap Screen Capture"]
        PILL["Floating Focus Pill"]
        DWS["Native WS Bridge<br/>16kHz/24kHz PCM + Bearer"]
    end

    subgraph Backend["FastAPI Backend (backend/)"]
        ORC["/api/v1/orchestrator/voice-turn"]
        QUE["/api/v1/assistant/question"]
        TSK["/api/v1/tasks/* & /schedule/*"]
        SUB["/api/v1/subagent/*"]
        WS["/ws/v1/live-voice"]
        WRK["Nightly Archivist &<br/>Leased Homework Worker"]
    end

    subgraph Gemini["Google GenAI SDK == 2.34.0"]
        H4["gemini-4-hydrogen<br/>(Orchestrator / Tutor / Archivist)"]
        LIVE["gemini-3.8-live<br/>(Duplex Audio)"]
        TTS["gemini-3.8-flash-tts<br/>(WAV Kicks)"]
        EMB["gemini-embedding-001<br/>(768-d Vectors)"]
    end

    DB[("PostgreSQL 16 + pgvector")]

    PB & MCP & SHELL & BAR & PILL --> ORC & QUE & TSK
    LOCK & DWS --> WS
    ORC & SUB & WRK --> H4
    ORC --> TTS & EMB
    WS --> LIVE
    ORC & TSK & SUB & WRK --> DB
```

---

## Multi-Platform Components

| Component | Stack | Key Capabilities |
|---|---|---|
| **Backend** ([`backend/`](backend/README.md)) | Python 3.12+, FastAPI, `asyncpg`, `pgvector`, `google-genai==2.34.0` | Unified Orchestrator (`create_task`, `reschedule_task`, `complete_task`, `update_task`, `cancel_task`, `plan_schedule`, `answer_question`, `update_persona_profile`, `search_memory`, `cancel_timer`, `sync_android_alarm_state`), grounded Open-Meteo/MET Norway weather, **16 checksummed SQL migrations (`001`–`016`)**, interval recurring projections, fenced homework recovery, 03:00 nightly archivist, per-device bearer auth |
| **Android 17** ([`android-app/`](android-app/README.md)) | Kotlin 2.2, Jetpack Compose, AGP 9.2.1, `androidx.appfunctions` + KSP | Digital Assistant role (`VoiceInteractionService`), silent STT dictation + multimodal screenshot questions, `FullScreenLockActivity` escalation, 120Hz Timeline Plan (`DayTimelineBlock` + traveling beacon + `TasksHistorySheet`), 3 UI styles (`Обсидиан` / `Фокус` / `Бумага`) |
| **Desktop** ([`desktop-app/`](desktop-app/README.md)) | Tauri 2 (Rust), React 19, TypeScript, Tailwind CSS v4, `xcap`, `keyring` | Frameless optical Glassmorphism UI, Adaptive Local ↔ Cloud routing (`450ms` probe + instant failover), Windows Credential Manager vault, `Alt+Space` Spotlight Command Bar + JPEG screen capture, Dynamic Island Focus Pill, Live Voice Studio, Study & Persona editors |

---

## Model Lineup

| Role | Model ID | Notes |
|---|---|---|
| Orchestrator / Router (`thinking_level="medium"`) | `gemini-4-hydrogen` | Interactions API with server-side `previous_interaction_id` chaining |
| Isolated Study Tutor (`thinking_level="medium"`) | `gemini-4-hydrogen` | Zero conversation carryover + `<CACHED_STUDY_MATERIAL>` prefix block |
| Background Homework & Nightly Archivist | `gemini-4-hydrogen` | Lease-fenced drafting + strict JSON daily Layer 1 consolidation |
| Realtime Live Voice | `gemini-3.8-live` | Full-duplex 16kHz/24kHz PCM over authenticated `/ws/v1/live-voice` |
| Synthesized Escalation TTS Kicks | `gemini-3.8-flash-tts` | Pre-rendered WAV playback for exact alarms and spoken replies |
| Episodic Vector Embeddings | `gemini-embedding-001` | 768-dimensional vectors indexed in PostgreSQL HNSW `episodic_logs` |

---

## Repository Structure

```text
.
├── backend/                 # FastAPI backend, migrations (001–016), workers, pytest suite
├── android-app/             # Kotlin + Jetpack Compose Android 17 client & AppFunctions
├── desktop-app/             # Tauri 2 (Rust + React/TS) Glassmorphism Windows desktop app
├── deploy/gcp/              # Always Free GCP e2-micro Docker Compose + Caddy TLS + scripts
├── docs/                    # Architecture, ADR decision log, backlog, SDK references
├── .github/workflows/       # Backend CI (Ruff + Pytest + pgvector) & Desktop CI (Vitest + Cargo)
├── CHANGELOG.md             # Release history (v0.1.0 – v0.6.0)
├── docker-compose.yml       # Local PostgreSQL 16 (pgvector) + API container
└── docker-compose.prod.yml  # Production Caddy TLS + memory-tuned Postgres + FastAPI
```

---

## Quick Start

### 1. Environment & Database (`PostgreSQL 16 + pgvector`)

```powershell
Copy-Item .env.example .env
# Set GEMINI_API_KEY, DEVICE_TOKENS, and INTERNAL_API_TOKEN in .env
docker compose up -d db
```

> Local Docker PostgreSQL binds to `127.0.0.1:55432` to avoid colliding with a native PostgreSQL service on `5432`.

### 2. Backend API ([`backend/`](backend/README.md))

```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install --upgrade pip
.\.venv\Scripts\python -m pip install -e ".[dev]"
.\.venv\Scripts\python -m app.db.migrate
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

Or run the entire backend stack in Docker:

```powershell
docker compose up -d --build --wait api
Invoke-RestMethod http://127.0.0.1:8000/healthz
```

### 3. Windows Desktop Client ([`desktop-app/`](desktop-app/README.md))

Requires **Node.js 22+**, **Rust (stable)**, and **MSVC Build Tools / WebView2** on Windows:

```powershell
cd desktop-app
npm install
npm run tauri dev
```

On first launch, open **Settings**, paste your `device_api_token` (stored securely in Windows Credential Manager), and verify **Adaptive Routing** (`Auto: Local PC → Cloud`). See [desktop-app/README.md](desktop-app/README.md) and [Adaptive Routing Guide](desktop-app/docs/ADAPTIVE_ROUTING.md).

### 4. Android Client ([`android-app/`](android-app/README.md))

Configure `sdk.dir`, `DEBUG_BACKEND_BASE_URL`, and `DEVICE_API_TOKEN` inside ignored `android-app/local.properties`, then build:

```powershell
cd android-app
.\gradlew.bat assembleDebug
```

### 5. Production Deployment (`GCP Always Free e2-micro`)

Ready-to-run deployment configuration with automatic Let's Encrypt TLS via Caddy + `.sslip.io` is provided in [`deploy/gcp/RELEASE.md`](deploy/gcp/RELEASE.md) and [`docker-compose.prod.yml`](docker-compose.prod.yml).

---

## Testing & CI Verification

| Target | Command |
|---|---|
| **Backend Lint, Budget & Unit Tests** | `cd backend && .\.venv\Scripts\python -m ruff check . && .\.venv\Scripts\python -m scripts.check_token_budget && .\.venv\Scripts\python -m pytest -q -m "not integration"` |
| **Backend PostgreSQL Integration** | `cd backend && $env:TEST_DATABASE_URL='postgresql://postgres:postgres@127.0.0.1:55432/life_manager'; .\.venv\Scripts\python -m pytest -q -m integration` |
| **Desktop Frontend** | `cd desktop-app && npm run typecheck && npm run test && npm run build` |
| **Desktop Rust Native** | `cd desktop-app/src-tauri && cargo test && cargo check --all-targets` |
| **Android Unit Tests** | `cd android-app && .\gradlew.bat :app:testDebugUnitTest` |

---

## Documentation

- [Russian README / Документация на русском](README.ru.md)
- [Changelog (`v0.1.0` – `v0.6.0`)](CHANGELOG.md)
- [Backend Documentation (`backend/`)](backend/README.md)
- [Android Client Overview (`android-app/`)](android-app/README.md)
- [Desktop Client Overview (`desktop-app/`)](desktop-app/README.md)
- [Adaptive Server Routing Architecture](desktop-app/docs/ADAPTIVE_ROUTING.md)
- [System Architecture](docs/ARCHITECTURE.md)
- [Project Status & Baseline](docs/CHECKPOINT.md)
- [Architectural Decision Records (ADRs)](docs/DECISIONS.md)
- [Verified Google GenAI Interactions SDK Reference](docs/sdk-reference/google-genai-interactions.md)
- [Contributing Guidelines](CONTRIBUTING.md) · [Security Policy](SECURITY.md) · [MIT License](LICENSE)
