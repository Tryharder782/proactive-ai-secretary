# Proactive AI Secretary — Life-Manager & Escalation Engine

**English** | [Русский](README.ru.md)

[![Release v0.8.0](https://img.shields.io/badge/Release-v0.8.0-blue.svg)](https://github.com/Tryharder782/proactive-ai-secretary/releases/tag/v0.8.0)
[![Backend CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml)
[![Desktop CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml)
[![Python 3.12](https://img.shields.io/badge/Python-3.12%2B-3776AB?logo=python&logoColor=white)](backend/pyproject.toml)
[![FastAPI](https://img.shields.io/badge/FastAPI-GenAI%20SDK%202.34-009688?logo=fastapi&logoColor=white)](backend/app/main.py)
[![Android 17](https://img.shields.io/badge/Android-API%2037%20%7C%20Compose-3DDC84?logo=android&logoColor=white)](android-app/README.md)
[![Tauri 2](https://img.shields.io/badge/Desktop-Tauri%202%20%7C%20Glassmorphism-24C8DB?logo=tauri&logoColor=white)](desktop-app/README.md)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](backend/migrations)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

A multi-platform personal AI secretary, accountability escalation engine, and personal finance assistant powered by **Google Gemini (`google-genai==2.34.0`: `models.generate_content`, Interactions API & Live API)**, **PostgreSQL 16 + `pgvector`**, an **Android 17 (API 37)** Focus client, and a **Windows Tauri 2 Glassmorphism** workstation with **Adaptive `PC Primary -> GCP Fallback`** routing.

---

## Core Engineering Highlights

- **Sub-5s `generate_content` Fast Path & 3-Layer Memory (`P-73`):** Instead of resending unbounded `messages=[...]` arrays or waiting on multi-round Interactions chaining, Orchestrator and Q&A run through `client.aio.models.generate_content` with implicit prefix caching, a deterministic Round-2 `fast_confirm` bypass, 1-RTT CTE SQL (`persona` + 36h tasks + 7-day `<UPCOMING_WEEK>` preview), and a bounded `<= 4`-turn server session window (`orchestrator_sessions.turn_history`) that survives `PC <-> GCP` failover. Layer 3 (`pgvector` HNSW `episodic_logs`), Ideas, Saved Places, Usage Analytics, Screen Time, and Personal Wallet cost **0 tokens at rest**.
- **Adaptive `PC Primary -> GCP Cloud` Infrastructure (`P-72`):** Run FastAPI directly on Windows 11 (`deploy/pc/` system tray supervisor + Tailscale Funnel + auto-healing OpenSSH tunnel to single-source GCP PostgreSQL) for fast processing, while Android & Desktop clients automatically probe and fail over to 24/7 Always Free GCP without duplicating in-flight writes.
- **Personal Wallet & Multi-Currency FX (`P-70`):** Frictionless expense/income logging via voice, text, or receipt photo/PDF (`manage_finance` with 9 fixed debit + 4 fixed credit buckets), keyless daily FX conversion with historical base-currency reconversion, and a decluttered **«Бюджет»** tab showing remaining safe daily spend (`budget_limit`) or net balance + stacked category breakdown.
- **Multimodal Attachments Across Overlay & In-App (`P-74`):** Attach up to 4 custom photos, PDFs, ZIP-guarded client-extracted DOCX files, and UTF-8 text documents alongside screen captures (`VoiceInteractionService` overlay handoff via `AssistOverlayHandoff` + Home composer).
- **Ideas Inbox, Commute Planner & Grounded Web/Maps Tools (`P-57`, `P-60`–`P-61`):** Zero-token Ideas inbox (`save_idea` / `manage_ideas`), hybrid Japan transit/walk commute planning with live Open-Meteo / MET Norway weather (`plan_commute`, `manage_saved_place`), isolated `google_maps` (`lookup_place_info`), `google_search` (`search_web`), and SSRF-safe `read_webpage` tools.
- **GCP-Style Cost Analytics, Opt-In Screen Time & Self-Hosted OTA (`P-18`, `P-62`–`P-69`):** Turn-grouped token/USD spend ledger (`Расход ИИ / API`), revocable opt-in hourly Android screen time (`Экранное время`), crash-safe client telemetry (`023`), local task media attachments (`TaskAttachmentStore`), self-hosted manual APK updater (`publish_apk.ps1`), orphan alarm pruning, and server-verified closed-task lock release.
- **Accountability Escalation & Glassmorphism Desktop (`android-app/`, `desktop-app/`):** Un-swipeable `FullScreenLockActivity` (`AlarmManager.setAlarmClock` + `gemini-3.8-live` voice bargaining + custom `1..240` min snooze), isolated zero-context `gemini-4-hydrogen` study/homework subagents, and a Tauri 2 desktop client (`Alt+Space` + `xcap` capture, Focus Pill, 7-day Timeline, Live Voice studio).

---

## System Architecture

```mermaid
flowchart LR
    subgraph Clients["Multi-Platform Clients"]
        AND["Android 17 Focus Client<br/>Power Overlay · AppFunctions · 5 Tabs · Lock"]
        DSK["Windows Tauri 2 Desktop<br/>Alt+Space · xcap · Focus Pill · Live Studio"]
        RT["Adaptive Router<br/>PC Probe -> Cloud Fallback"]
    end

    subgraph Nodes["Dual Backend Nodes (FastAPI)"]
        PC["PC Primary (deploy/pc/)<br/>Windows Tray · Tailscale Funnel · SSH DB Tunnel"]
        GCP["GCP 24/7 Fallback (deploy/gcp/)<br/>Always Free e2-micro · Caddy TLS · 03:00 Cron"]
    end

    subgraph API["FastAPI Services (backend/)"]
        ORC["/orchestrator/voice-turn & /assistant/question<br/>1-RTT CTE · fast_confirm · 4-turn session · attachments"]
        MOD["/tasks/* · /ideas · /places · /commute/plan<br/>/finance/* · /analytics/* · /system/app-update"]
        SUB["/subagent/* & Leased Homework Worker"]
        WS["/ws/v1/live-voice"]
    end

    subgraph Gemini["Google GenAI SDK == 2.34.0"]
        GC["gemini-4-hydrogen (low)<br/>models.generate_content + Prefix Cache"]
        INT["gemini-4-hydrogen (medium)<br/>interactions.create (Tutor / Worker / Archivist / Web+Maps)"]
        LIVE["gemini-3.8-live<br/>(Duplex Lock Audio)"]
        TTS["gemini-3.8-flash-tts &<br/>gemini-embedding-001"]
    end

    DB[("PostgreSQL 16 + pgvector<br/>25 Checksummed Migrations")]

    AND & DSK --> RT
    RT -- "Primary (low latency)" --> PC
    RT -- "Automatic Fallback" --> GCP
    PC & GCP --> ORC & MOD & SUB & WS
    ORC --> GC
    SUB --> INT
    MOD --> INT & TTS
    WS --> LIVE
    ORC & MOD & SUB --> DB
```

---

## Multi-Platform Components

| Component | Stack | Key Capabilities |
|---|---|---|
| **Backend** ([`backend/`](backend/README.md)) | Python 3.12+, FastAPI, `asyncpg`, `pgvector`, `google-genai==2.34.0` | **19 Orchestrator tools**, dual `generate_content` + `interactions.create` + Live gateway, `fast_confirm`, **25 checksummed migrations (`001`–`025`)**, Personal Wallet + daily FX, transit/weather planner, Web/Maps grounding, token/USD & turn analytics, streaming OTA release store |
| **Android 17** ([`android-app/`](android-app/README.md)) | Kotlin 2.2, Jetpack Compose, AGP 9.2.1, `androidx.appfunctions` + KSP | 5-tab Focus OLED UI (`Фокус`/`План`/`Идеи`/`Бюджет`/`Пульт`), pauseable hybrid voice/text overlay (`SOFT_INPUT_ADJUST_NOTHING`), multi-attachment photos/PDF/DOCX/text + `AssistOverlayHandoff`, Adaptive `PC -> GCP` router, manual OTA updater, `FullScreenLockActivity` escalation, 120Hz timeline + `TaskDetailSheet` media notes |
| **Desktop** ([`desktop-app/`](desktop-app/README.md)) | Tauri 2 (Rust), React 19, TypeScript, Tailwind CSS v4, `xcap`, `keyring` | Frameless optical Glassmorphism UI (3 themes), Adaptive Local <-> Cloud routing (`450ms` probe), Windows Credential Manager vault, `Alt+Space` Spotlight Command Bar + JPEG capture, Focus Pill, Live Voice Studio, Study & Persona editors |
| **PC Supervisor** ([`deploy/pc/`](deploy/pc/README.md)) | Python 3.12 supervisor, PowerShell WinForms Tray, OpenSSH, Tailscale Funnel | Runs local PC node (`SERVER_NODE_ID=pc`) wired to GCP Postgres over auto-healing SSH tunnel (`127.0.0.1:15432`) with public Tailscale HTTPS/WSS exposure and logon autostart |

---

## Model Lineup

| Role | Model ID & Gateway | Notes |
|---|---|---|
| Orchestrator / Questions (`low` default, `medium` for deep planning) | `gemini-4-hydrogen` (`models.generate_content`) | Implicit prefix caching, 1-RTT `<UPCOMING_WEEK>`, bounded 4-turn server history, multi-attachment support |
| Isolated Study Tutor / Homework Worker / Nightly Archivist | `gemini-4-hydrogen` (`interactions.create`) | Zero carryover `<CACHED_STUDY_MATERIAL>` tutor sprints, leased worker artifacts, 03:00 JSON consolidation |
| Web & Maps Grounding (`lookup_place_info`, `search_web`) | `gemini-4-hydrogen` (`interactions.create`) | Isolated sub-calls isolating built-in Google Maps & Google Search grounding |
| Realtime Live Voice | `gemini-3.8-live` (Live API) | Full-duplex 16kHz/24kHz PCM over authenticated `/ws/v1/live-voice` for lock bargaining |
| Synthesized Escalation TTS Kicks & Embeddings | `gemini-3.8-flash-tts` / `gemini-embedding-001` | Pre-rendered WAV alarm kicks + 768-d HNSW episodic vectors |

---

## Repository Structure

```text
.
├── backend/                 # FastAPI backend, migrations (001-025), workers, pytest suite
├── android-app/             # Kotlin + Jetpack Compose Android 17 client & AppFunctions
├── desktop-app/             # Tauri 2 (Rust + React/TS) Glassmorphism Windows desktop app
├── deploy/gcp/              # Always Free GCP e2-micro Docker Compose + Caddy TLS + scripts
├── deploy/pc/               # Windows PC tray supervisor (OpenSSH tunnel + Tailscale Funnel)
├── docs/                    # Architecture, ADR decision log (ADR-001..100), backlog, SDK references
├── .github/workflows/       # Backend CI (Ruff + Pytest + pgvector) & Desktop CI (Vitest + Cargo)
├── CHANGELOG.md             # Release history (v0.1.0 - v0.8.0)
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

### 3. Windows PC Primary Tray Node ([`deploy/pc/`](deploy/pc/README.md))

```powershell
.\deploy\pc\sync_env_from_gcp.ps1 -RemoteHost <your-gcp-ip> -RemoteUser <your-ssh-user>
.\deploy\pc\install_autostart.ps1
wscript.exe .\deploy\pc\start_tray_hidden.vbs
```

### 4. Windows Desktop Client ([`desktop-app/`](desktop-app/README.md))

Requires **Node.js 22+**, **Rust (stable)**, and **MSVC Build Tools / WebView2** on Windows:

```powershell
cd desktop-app
npm install
npm run tauri dev
```

### 5. Android Client ([`android-app/`](android-app/README.md))

Configure `sdk.dir`, `DEBUG_BACKEND_BASE_URL`, `DEVICE_API_TOKEN` (and optional `RELEASE_BACKEND_BASE_URL` / `PC_BACKEND_BASE_URL`) inside ignored `android-app/local.properties`, then build:

```powershell
cd android-app
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

### 6. Production Deployment (`GCP Always Free e2-micro`)

Ready-to-run deployment configuration with automatic Let's Encrypt TLS via Caddy + `.sslip.io` is provided in [`deploy/gcp/RELEASE.md`](deploy/gcp/RELEASE.md), [`deploy/gcp/deploy_api.ps1`](deploy/gcp/deploy_api.ps1), [`deploy/gcp/publish_apk.ps1`](deploy/gcp/publish_apk.ps1), and [`docker-compose.prod.yml`](docker-compose.prod.yml).

---

## Testing & CI Verification

| Target | Command |
|---|---|
| **Backend Lint, Budget & Unit Tests** | `cd backend && .\.venv\Scripts\python -m ruff check . ..\deploy\pc\pc_server_runner.py && .\.venv\Scripts\python -m scripts.check_token_budget && .\.venv\Scripts\python -m pytest -q -m "not integration"` |
| **Backend PostgreSQL Integration** | `cd backend && $env:TEST_DATABASE_URL='postgresql://postgres:postgres@127.0.0.1:55432/life_manager'; .\.venv\Scripts\python -m pytest -q -m integration` |
| **Desktop Frontend & Rust** | `cd desktop-app && npm run typecheck && npm run test && npm run build && cd src-tauri && cargo test` |
| **Android Build, Unit & Test Compile** | `cd android-app && .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin` |

---

## Documentation

- [Russian README / Документация на русском](README.ru.md)
- [Changelog (`v0.1.0` - `v0.8.0`)](CHANGELOG.md)
- [Backend Documentation (`backend/`)](backend/README.md) · [PC Primary Supervisor (`deploy/pc/`)](deploy/pc/README.md)
- [Android Client Overview (`android-app/`)](android-app/README.md) · [Desktop Client Overview (`desktop-app/`)](desktop-app/README.md)
- [System Architecture](docs/ARCHITECTURE.md) · [Project Status & Baseline](docs/CHECKPOINT.md)
- [Architectural Decision Records (`ADR-001`–`ADR-100`)](docs/DECISIONS.md)
- [Verified Google GenAI SDK Reference](docs/sdk-reference/google-genai-interactions.md)
- [Contributing Guidelines](CONTRIBUTING.md) · [Security Policy](SECURITY.md) · [MIT License](LICENSE)
