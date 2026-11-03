# AGENTS.md — System Architecture & Strict Engineering Rules (November 2026 Stack)

> **CRITICAL DIRECTIVE FOR AI IDE AGENTS (Antigravity / Gemini Code Assist):**
> Read and enforce every rule in this file before modifying any Python, SQL, or Kotlin code in this repository.
> Your internal training cutoff may default to older 2024–2025 patterns. You MUST strictly follow the **November 2026** architecture below.

---

## 1. PROJECT VISION & CORE PRINCIPLES

We are building a production **Proactive AI Life-Manager & Escalation Engine** for Android 17 (API 37) and Python 3.12+ (FastAPI).
1. **Zero Chat History Bloat (State Machine First):** NEVER pass an growing array of chat messages (`messages=[...]`) from the client. All persistent state lives in PostgreSQL (`user_persona_state`, `tasks_state_machine`, `episodic_logs`) and short-lived server-side sessions via `previous_interaction_id`.
2. **Token Budget Ceiling (300–600 Input Tokens per Orchestrator Turn):** Every voice command or alarm negotiation sent to the Orchestrator (`gemini-3.8-flash`) must stay within 300–600 input tokens by relying on **Implicit Prefix Caching** for the static instructions + Layer 1 Persona State, and `get_active_tasks_slice()` for the 36-hour active task window.
3. **Zero Context Bloat on Subagents:** The main Orchestrator NEVER tutors the user or solves homework in its own context.
   - For exam/test prep (`study_exam`), spawn an isolated `gemini-4-argon` session (`previous_interaction_id=None`) with ONLY the ~80-token learning slice (`extract_subagent_tutor_slice()`) and the canonical study material prefix (95% Implicit Caching discount).
   - For routine homework (`study_routine`, "халтура"), delegate asynchronously to `run_background_homework_worker`.

---

## 2. MANDATORY NOVEMBER 2026 MODEL & SDK RULES (NO LEGACY APIs!)

### 2.1. Prohibited Legacy Patterns (NEVER USE)
- **FORBIDDEN SDK:** Do NOT import `google.generativeai` (deprecated legacy library). Always use `from google import genai` and `from google.genai import types` (`google-genai` SDK).
- **FORBIDDEN METHOD:** Do NOT call `client.models.generate_content(...)` or `ChatSession`.
- **FORBIDDEN MODELS:** Do NOT reference `gemini-1.5-*`, `gemini-2.0-*`, or `gemini-2.5-*`.

### 2.2. Required API Paradigm: `Interactions API`
- Always use `await state.genai_client.aio.interactions.create(...)`.
- Chain multi-turn voice negotiations or tool-call loops on the server using `previous_interaction_id=interaction.id`.
- When spawning an isolated Subagent (`gemini-4-argon`) or Background Worker, ALWAYS omit `previous_interaction_id` (`None`) so zero history leaks from the Orchestrator.

### 2.3. Approved Model Lineup (Nov 2026)
| Role | Exact Model ID | Key Config / Caching Rule |
| :--- | :--- | :--- |
| **Main Orchestrator & Command Router** | `gemini-3.8-flash` | `thinking_level="low"` for fast routing/snooze; `"high"` for complex schedule conflicts. 90% Implicit Cache on system prompt + Layer 1 Persona. |
| **Heavy Study Subagent (Exam Tutor)** | `gemini-4-argon` | Isolated session (`previous_interaction_id=None`). Place `<CACHED_STUDY_MATERIAL>` right after static header for **95% Implicit Prefix Caching** ($0.10/1M tokens). |
| **Nightly Archivist (03:00 AM Cron)** | `gemini-3.6-flash-lite` | Consolidates last 24h of `episodic_logs` into `user_persona_state` JSONB (`<= 350` tokens). |
| **Real-Time Full-Duplex Voice** | `gemini-3.8-live` | Bidirectional WebSocket streaming (`16kHz` PCM in, `24kHz` PCM out) via `client.aio.live.connect`. |
| **Escalation Voice Kick Synthesis** | `gemini-3.8-flash-tts` | Pre-synthesizes sarcastic/direct wake-up audio cached on the Android device before the alarm triggers. |
| **Vector Archive Embeddings** | `text-embedding-004` | 768-dimensional embeddings stored in `episodic_logs.embedding` (`pgvector` HNSW index). |

---

## 3. 3-LAYER MEMORY ARCHITECTURE (POSTGRESQL + PGVECTOR)

- **Layer 1 (`user_persona_state`)**: Single JSONB row per user (`persona_payload`). Updated only when `resistance_delta > 0` during snooze or at 03:00 AM by the Nightly Archivist. Serialized deterministically via `UserPersonaState.to_compact_prompt_block()` at the top of the Orchestrator system prompt.
- **Layer 2 (`tasks_state_machine`)**: Active relational state machine. Never dump the full table into the prompt — always call the SQL function `get_active_tasks_slice(user_id, NOW())` which outputs minified keys (`id`, `title`, `cat`, `st`, `at`, `dur_m`, `esc`, `snoozes`, `last_excuse`, `fallback`, `ai_ready`) for the next 36 hours (~150–250 tokens).
- **Layer 3 (`episodic_logs`)**: Cold vector archive (`vector(768)`). Consumes **0 tokens at rest**. Accessed ONLY when the Orchestrator explicitly calls the `search_memory(query)` tool (`search_episodic_memory` SQL RPC).

---

## 4. ANDROID 17 (API 37) CLIENT ARCHITECTURE RULES

1. **Target SDK & Language:** `compileSdk = 37`, `targetSdk = 37`, Kotlin 2.1+, Jetpack Compose.
2. **Dual Power-Button Integration:**
   - **Path A (Autonomous Overlay):** `ProactiveVoiceInteractionService` + `ProactiveVoiceSessionService` (`VoiceInteractionSession`) streaming bidirectional PCM audio over WebSocket to `/ws/v1/live-voice/{user_id}`.
   - **Path B (Android 17 Native MCP):** `ProactiveMcpAppFunctionService` extending `androidx.appfunctions.AppFunctionService` with `@AppFunction` tools (`schedule_smart_task`, `reschedule_freeform`, `delegate_homework`, `start_exam_prep`).
3. **Un-swipeable Escalation Engine ("Пинок под зад"):**
   - `EscalationAlarmScheduler` pre-saves `tts_audio_base64` to cache and schedules `AlarmManager.setAlarmClock` (for `fullscreen_lock`) or `setExactAndAllowWhileIdle` (for `voice_nag`).
   - `EscalationForegroundService` runs with `FOREGROUND_SERVICE_TYPE_MICROPHONE | FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` and auto-escalates `soft_push` to `voice_nag` after 10 minutes of user inaction.
   - `FullScreenLockActivity` intercepts the screen over games/video (`setShowWhenLocked(true)`, `setTurnScreenOn(true)`), blocks the system Back gesture (`OnBackPressedCallback`), boosts `STREAM_ALARM` volume to >=70%, plays the TTS kick, and immediately opens the `gemini-3.8-live` microphone stream.

---

## 5. REPOSITORY MAP

- `backend/migrations/001_init_schema.sql` — PostgreSQL 16 + `pgvector` schema, enums, HNSW index, and `get_active_tasks_slice()` / `search_episodic_memory()` functions.
- `backend/app/stage1_persona_and_tools.py` — Pydantic v2 schemas for `UserPersonaState` and `ORCHESTRATOR_TOOL_DECLARATIONS`.
- `backend/app/stage2_prompts.py` — Prefix-cache-aligned prompt builders for Orchestrator, `gemini-4-argon` Subagent Tutor, Homework Worker, and Nightly Archivist.
- `backend/app/main.py` — FastAPI server, `Interactions API` loops, isolated Subagent spawner, Background Homework Worker, Nightly Archivist, and `gemini-3.8-live` WebSocket bridge.
- `android-app/app/src/main/AndroidManifest.xml` — Android 17 permissions and service bindings.
- `android-app/app/src/main/java/ai/lifemanager/escalator/voice/PowerButtonAndMcpService.kt` — Power button Compose overlay, `GeminiLiveAudioClient`, and Android 17 `@AppFunction` MCP service.
- `android-app/app/src/main/java/ai/lifemanager/escalator/escalation/EscalationEngineAndFullScreenLock.kt` — Exact Alarm scheduler, WakeLock receiver, ForegroundService, and un-swipeable `FullScreenLockActivity`.
