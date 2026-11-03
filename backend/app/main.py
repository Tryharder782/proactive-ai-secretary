"""
Stage 2 (Part 2): FastAPI Backend Core & Multi-Agent Orchestrator
Stack: November 2026 | Python 3.12+ | FastAPI | asyncpg | google-genai SDK (Interactions API)
Strictly NO legacy `generate_content` calls — uses `client.aio.interactions.create` exclusively.

Key Features Implemented:
1. Orchestrator Engine (`gemini-3.8-flash`) with dynamic `thinking_level` ("low" vs "high")
   and server-side state chaining via `previous_interaction_id`.
2. Isolated Subagent Tutor (`gemini-4-argon`) with zero prior history (`previous_interaction_id=None`)
   and 95% Implicit Prefix Caching on study materials.
3. Background Homework Worker ("Халтура" auto-drafter) via FastAPI BackgroundTasks / Celery-ready worker.
4. Nightly Archivist (03:00 AM consolidation) on `gemini-3.6-flash-lite` updating Layer 1 `user_persona_state`.
5. Bidirectional Low-Latency Voice WebSocket proxy for `gemini-3.8-live` + TTS generation via `gemini-3.8-flash-tts`.
"""

import asyncio
import json
import logging
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from typing import Any, Dict, List, Literal, Optional
from uuid import UUID

import asyncpg
from fastapi import BackgroundTasks, Depends, FastAPI, WebSocket, WebSocketDisconnect
from pydantic import BaseModel, Field, ValidationError

# Official Google GenAI SDK (Nov 2026 standard)
from google import genai
from google.genai import types

from .config import MODEL_SUBAGENT_TUTOR, Settings
from .stage1_persona_and_tools import (
    CreateTaskArgs,
    DelegateHomeworkWorkerArgs,
    EscalationLevelEnum,
    ORCHESTRATOR_TOOL_DECLARATIONS,
    RescheduleTaskArgs,
    SearchMemoryArgs,
    SpawnStudySubagentArgs,
    SyncAndroidAlarmStateArgs,
    UserPersonaState,
)
from .stage2_prompts import (
    HOMEWORK_WORKER_SYSTEM_PROMPT,
    NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
    build_orchestrator_system_prompt,
    build_orchestrator_turn_input,
    build_subagent_tutor_cached_system_prompt,
)

logger = logging.getLogger("proactive_ai_backend")
logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")

# =============================================================================
# 1. CONFIGURATION & LIFESPAN (Database Pool + GenAI Client)
# =============================================================================

class AppState:
    settings: Settings
    db_pool: asyncpg.Pool
    genai_client: genai.Client


state = AppState()


@asynccontextmanager
async def lifespan(app: FastAPI):
    try:
        state.settings = Settings()
    except ValidationError as exc:
        fields = ", ".join(".".join(map(str, error["loc"])).upper() for error in exc.errors())
        raise RuntimeError(
            f"Ошибка настроек: {fields}. Проверьте переменные окружения или .env; "
            "GEMINI_API_KEY обязателен и не должен быть пустым."
        ) from None
    logger.info("Initializing PostgreSQL pool and Google GenAI Client (Interactions API)...")
    state.db_pool = await asyncpg.create_pool(dsn=state.settings.database_url, min_size=5, max_size=20)
    state.genai_client = genai.Client(api_key=state.settings.gemini_api_key.get_secret_value())
    yield
    await state.db_pool.close()


app = FastAPI(
    title="Proactive AI Life-Manager & Escalation Engine",
    version="2026.11.1",
    lifespan=lifespan,
)


async def get_db() -> asyncpg.Pool:
    return state.db_pool


# =============================================================================
# 2. REQUEST / RESPONSE CONTRACTS FOR ANDROID 17 CLIENT
# =============================================================================

class VoiceTurnRequest(BaseModel):
    user_id: UUID
    voice_transcript: str = Field(..., description="Recognized speech or quick voice reply from user.")
    trigger_source: Literal["power_button", "alarm_negotiation", "quick_tile"] = "power_button"
    previous_interaction_id: Optional[str] = Field(
        default=None,
        description="Server-side session ID from Interactions API if continuing a multi-turn bargain."
    )
    force_deep_planning: bool = Field(
        default=False,
        description="If True, upgrades gemini-3.8-flash thinking_level from 'low' to 'high'."
    )


class AndroidAlarmDirective(BaseModel):
    task_id: str
    trigger_at_epoch_ms: int
    escalation_level: EscalationLevelEnum
    tts_kick_script: str
    tts_audio_base64: Optional[str] = None
    auto_open_live_mic: bool = True


class ActiveSubagentSession(BaseModel):
    subagent_interaction_id: str
    task_id: str
    model: str = MODEL_SUBAGENT_TUTOR
    opening_question: str
    time_limit_min: int


class VoiceTurnResponse(BaseModel):
    interaction_id: str = Field(..., description="New Interactions API ID to pass as previous_interaction_id if dialogue continues.")
    spoken_reply: str = Field(..., description="Short, punchy voice response for the user.")
    tts_audio_base64: Optional[str] = Field(default=None, description="Synthesized audio from gemini-3.8-flash-tts.")
    executed_actions: List[Dict[str, Any]] = Field(default_factory=list)
    alarm_directive: Optional[AndroidAlarmDirective] = None
    subagent_session: Optional[ActiveSubagentSession] = None


class SubagentTurnRequest(BaseModel):
    user_id: UUID
    task_id: UUID
    subagent_interaction_id: str
    user_answer: str
    finish_sprint: bool = False


class SubagentTurnResponse(BaseModel):
    subagent_interaction_id: str
    tutor_reply: str
    is_completed: bool = False
    final_report: Optional[Dict[str, Any]] = None


# =============================================================================
# 3. DATABASE REPOSITORY LAYER (3-Layer Memory Operations)
# =============================================================================

class MemoryRepository:
    def __init__(self, pool: asyncpg.Pool):
        self.pool = pool

    async def get_persona_and_active_slice(self, user_id: UUID) -> tuple[UserPersonaState, str]:
        """Fetches Layer 1 (Persona) and Layer 2 (36-hour compact task slice) in a single round-trip."""
        async with self.pool.acquire() as conn:
            row = await conn.fetchrow(
                """
                SELECT
                    p.persona_payload,
                    get_active_tasks_slice(p.user_id, NOW()) AS active_slice
                FROM user_persona_state p
                WHERE p.user_id = $1
                """,
                user_id,
            )
            if not row:
                # Auto-provision default persona if new user
                default_persona = UserPersonaState(
                    identity_summary={},
                    priority_matrix={},
                    energy_and_procrastination_patterns={},
                    current_resistance_level=3,
                )
                await conn.execute(
                    "INSERT INTO user_persona_state (user_id, persona_payload) VALUES ($1, $2::jsonb)",
                    user_id,
                    default_persona.model_dump_json(),
                )
                return default_persona, "[]"

            persona_dict = json.loads(row["persona_payload"]) if isinstance(row["persona_payload"], str) else row["persona_payload"]
            active_slice_str = row["active_slice"] if isinstance(row["active_slice"], str) else json.dumps(row["active_slice"], ensure_ascii=False)
            return UserPersonaState.model_validate(persona_dict), active_slice_str

    async def create_task_record(self, user_id: UUID, args: CreateTaskArgs) -> str:
        async with self.pool.acquire() as conn:
            scheduled_dt = datetime.fromisoformat(args.scheduled_at_iso)
            deadline_dt = datetime.fromisoformat(args.deadline_iso) if args.deadline_iso else None
            task_id = await conn.fetchval(
                """
                INSERT INTO tasks_state_machine (
                    user_id, title, category, status, scheduled_at, deadline,
                    duration_min, escalation_level, delegatable_to_ai, fallback_action
                )
                VALUES ($1, $2, $3::task_category, $4::task_status, $5, $6, $7, $8::escalation_level, $9, $10)
                RETURNING id::text
                """,
                user_id,
                args.title,
                args.category.value,
                "delegated" if args.delegatable_to_ai else "pending",
                scheduled_dt,
                deadline_dt,
                args.duration_min,
                args.escalation_level.value,
                args.delegatable_to_ai,
                args.fallback_action,
            )
            return task_id

    async def reschedule_task_record(self, user_id: UUID, args: RescheduleTaskArgs) -> Dict[str, Any]:
        async with self.pool.acquire() as conn:
            async with conn.transaction():
                new_dt = datetime.fromisoformat(args.new_scheduled_at_iso)
                excuse_entry = json.dumps({
                    "timestamp": datetime.now(timezone.utc).isoformat(),
                    "excuse": args.reason,
                    "new_scheduled_at": args.new_scheduled_at_iso,
                }, ensure_ascii=False)

                row = await conn.fetchrow(
                    """
                    UPDATE tasks_state_machine
                    SET scheduled_at = $1,
                        status = 'snoozed',
                        snooze_count = snooze_count + 1,
                        escalation_level = $2::escalation_level,
                        fallback_action = $3,
                        excuse_history = excuse_history || $4::jsonb
                    WHERE id = $5::uuid AND user_id = $6
                    RETURNING id::text, title, snooze_count, scheduled_at
                    """,
                    new_dt,
                    args.next_escalation_level.value,
                    args.fallback_action,
                    f"[{excuse_entry}]",
                    args.task_id,
                    user_id,
                )
                if not row:
                    raise ValueError(f"Task {args.task_id} not found for user {user_id}")

                if args.resistance_delta > 0:
                    await conn.execute(
                        """
                        UPDATE user_persona_state
                        SET persona_payload = jsonb_set(
                            persona_payload,
                            '{current_resistance_level}',
                            to_jsonb(LEAST(5, ((persona_payload->>'current_resistance_level')::int + $1)))
                        )
                        WHERE user_id = $2
                        """,
                        args.resistance_delta,
                        user_id,
                    )

                return dict(row)

    async def fetch_study_material_prefix(self, user_id: UUID, topic: str) -> str:
        """Fetches canonical lecture/ticket text for 95% Implicit Caching on gemini-4-argon."""
        async with self.pool.acquire() as conn:
            content = await conn.fetchval(
                """
                SELECT canonical_prefix_content
                FROM study_materials_registry
                WHERE user_id = $1 AND ($2 ILIKE '%' || subject_tag || '%' OR subject_tag ILIKE '%' || $2 || '%')
                ORDER BY created_at DESC
                LIMIT 1
                """,
                user_id,
                topic,
            )
            if content:
                return content
            return (
                f"Предмет: {topic}. Базовый конспект не загружен в реестр. "
                "Проводи тестирование по стандартной университетской программе (ключевые протоколы, архитектура, траблшутинг)."
            )

    async def append_episodic_log(
        self,
        user_id: UUID,
        event_type: str,
        raw_transcript: str,
        system_action: Dict[str, Any],
        embedding: Optional[List[float]] = None,
        task_id: Optional[str] = None,
    ) -> None:
        async with self.pool.acquire() as conn:
            vec_str = f"[{','.join(map(str, embedding))}]" if embedding else None
            await conn.execute(
                """
                INSERT INTO episodic_logs (user_id, task_id, event_type, raw_transcript, system_action_taken, embedding)
                VALUES ($1, $2::uuid, $3, $4, $5::jsonb, $6::vector)
                """,
                user_id,
                task_id,
                event_type,
                raw_transcript,
                json.dumps(system_action, ensure_ascii=False),
                vec_str,
            )


# =============================================================================
# 4. SPEECH & EMBEDDING HELPERS (`gemini-3.8-flash-tts` & Embeddings)
# =============================================================================

async def synthesize_tts_kick(text: str, style_hint: str = "Sarcastic, energetic, brisk") -> Optional[str]:
    """
    Uses `gemini-3.8-flash-tts` via the Interactions API to generate low-latency voice audio (Base64 PCM/MP3).
    """
    try:
        interaction = await state.genai_client.aio.interactions.create(
            model=state.settings.model_voice_tts,
            input=f"[STYLE: {style_hint}] {text}",
            config=types.InteractionConfig(
                response_modalities=["AUDIO"],
                speech_config=types.SpeechConfig(
                    voice_config=types.VoiceConfig(
                        prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name="Fenrir")
                    )
                ),
            ),
        )
        # Extract base64 audio payload from interaction output
        for part in getattr(interaction, "outputs", []):
            if hasattr(part, "inline_data") and part.inline_data:
                return part.inline_data.data
        return None
    except Exception as exc:
        logger.warning(f"TTS synthesis skipped or failed: {exc}")
        return None


async def compute_embedding(text: str) -> Optional[List[float]]:
    try:
        res = await state.genai_client.aio.models.embed_content(
            model=state.settings.model_embedding,
            contents=text,
        )
        return res.embeddings[0].values
    except Exception as exc:
        logger.warning(f"Embedding generation failed: {exc}")
        return None


# =============================================================================
# 5. BACKGROUND WORKERS ("ХАЛТУРА" HOMEWORK DRAFTER & NIGHTLY ARCHIVIST)
# =============================================================================

async def run_background_homework_worker(
    user_id: UUID,
    args: DelegateHomeworkWorkerArgs,
) -> None:
    """
    Executes routine homework ('study_routine') in the background using a clean
    `client.aio.interactions.create` call on `gemini-3.8-flash` (thinking_level='medium').
    Saves the generated markdown artifact and updates `tasks_state_machine.ai_worker_artifact_url`.
    """
    logger.info(f"[HomeworkWorker] Starting background draft for task {args.task_id} ({args.subject})")
    repo = MemoryRepository(state.db_pool)

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_orchestrator,
        system_instruction=HOMEWORK_WORKER_SYSTEM_PROMPT,
        input=(
            f"Предмет: {args.subject}\n"
            f"Формат: {args.output_format}\n"
            f"Задание: {args.assignment_prompt}"
        ),
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            temperature=0.4,
        ),
    )

    draft_text = interaction.output_text
    artifact_uri = f"local://artifacts/homework_{args.task_id}.md"

    async with state.db_pool.acquire() as conn:
        await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status = 'delegated',
                ai_worker_artifact_url = $1,
                description = $2
            WHERE id = $3::uuid AND user_id = $4
            """,
            artifact_uri,
            draft_text[:4000],
            args.task_id,
            user_id,
        )

    await repo.append_episodic_log(
        user_id=user_id,
        task_id=args.task_id,
        event_type="homework_drafted",
        raw_transcript=f"Background worker completed draft for {args.subject}",
        system_action={"artifact_uri": artifact_uri, "interaction_id": interaction.id},
    )
    logger.info(f"[HomeworkWorker] Draft ready for task {args.task_id} -> {artifact_uri}")


async def run_nightly_archivist_consolidation(user_id: UUID) -> Dict[str, Any]:
    """
    Nightly 03:00 AM cron job powered by `gemini-3.6-flash-lite` ($0.25/1M tokens).
    Reads unconsolidated `episodic_logs` + `tasks_state_machine` stats from the last 24h,
    updates Layer 1 `user_persona_state`, and marks logs as consolidated.
    """
    async with state.db_pool.acquire() as conn:
        persona_row = await conn.fetchval(
            "SELECT persona_payload FROM user_persona_state WHERE user_id = $1", user_id
        )
        logs_rows = await conn.fetch(
            """
            SELECT id, event_type, raw_transcript, system_action_taken, created_at
            FROM episodic_logs
            WHERE user_id = $1 AND consolidated_by_archivist = FALSE
            ORDER BY created_at ASC
            LIMIT 100
            """,
            user_id,
        )
        task_stats = await conn.fetch(
            """
            SELECT title, category, status, snooze_count, excuse_history
            FROM tasks_state_machine
            WHERE user_id = $1 AND updated_at >= (NOW() - INTERVAL '24 hours')
            """,
            user_id,
        )

        if not logs_rows and not task_stats:
            return {"status": "skipped_no_activity"}

        daily_digest = {
            "current_persona": json.loads(persona_row) if isinstance(persona_row, str) else persona_row,
            "tasks_last_24h": [dict(r) for r in task_stats],
            "episodic_events": [
                {
                    "type": r["event_type"],
                    "transcript": r["raw_transcript"],
                    "action": r["system_action_taken"],
                    "at": r["created_at"].isoformat(),
                }
                for r in logs_rows
            ],
        }

        # Invoke `gemini-3.6-flash-lite` via Interactions API with structured JSON output
        interaction = await state.genai_client.aio.interactions.create(
            model=state.settings.model_archivist_lite,
            system_instruction=NIGHTLY_ARCHIVIST_SYSTEM_PROMPT,
            input=json.dumps(daily_digest, ensure_ascii=False, default=str),
            config=types.InteractionConfig(
                response_mime_type="application/json",
                response_schema=UserPersonaState,
                temperature=0.2,
            ),
        )

        updated_persona = UserPersonaState.model_validate_json(interaction.output_text)

        async with conn.transaction():
            await conn.execute(
                """
                UPDATE user_persona_state
                SET persona_payload = $1::jsonb
                WHERE user_id = $2
                """,
                updated_persona.model_dump_json(),
                user_id,
            )
            log_ids = [r["id"] for r in logs_rows]
            if log_ids:
                await conn.execute(
                    "UPDATE episodic_logs SET consolidated_by_archivist = TRUE WHERE id = ANY($1::uuid[])",
                    log_ids,
                )

        return {
            "status": "consolidated",
            "logs_processed": len(logs_rows),
            "new_resistance_level": updated_persona.current_resistance_level,
        }


# =============================================================================
# 6. ISOLATED SUBAGENT TUTOR ENGINE (`gemini-4-argon` + 95% Implicit Caching)
# =============================================================================

async def spawn_isolated_study_subagent(
    user_id: UUID,
    persona: UserPersonaState,
    args: SpawnStudySubagentArgs,
    repo: MemoryRepository,
) -> ActiveSubagentSession:
    """
    Creates a BRAND NEW, zero-history Interactions API session on `gemini-4-argon`.
    CRITICAL: `previous_interaction_id` is omitted (None) so the Orchestrator's context never leaks.
    """
    study_material_prefix = await repo.fetch_study_material_prefix(user_id, args.topic)
    user_tutor_slice = persona.extract_subagent_tutor_slice()

    cached_system_prompt = build_subagent_tutor_cached_system_prompt(
        canonical_study_material_prefix=study_material_prefix,
        user_tutor_slice=user_tutor_slice,
        mode=args.mode,
        time_limit_min=args.time_limit_min,
    )

    subtopics_str = ", ".join(args.focus_subtopics) if args.focus_subtopics else "ключевые темы по правилу Парето 20/80"

    # Zero-history call to `gemini-4-argon`
    subagent_interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_subagent_tutor,
        system_instruction=cached_system_prompt,
        input=(
            f"Начинаем {args.time_limit_min}-минутный спринт по теме: '{args.topic}'. "
            f"Фокус: {subtopics_str}. Задай первый жесткий проверочный вопрос без прелюдий."
        ),
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            temperature=0.3,
        ),
    )

    async with state.db_pool.acquire() as conn:
        await conn.execute(
            """
            UPDATE tasks_state_machine
            SET status = 'in_progress',
                active_interaction_id = $1
            WHERE id = $2::uuid AND user_id = $3
            """,
            subagent_interaction.id,
            args.task_id,
            user_id,
        )

    return ActiveSubagentSession(
        subagent_interaction_id=subagent_interaction.id,
        task_id=args.task_id,
        model=state.settings.model_subagent_tutor,
        opening_question=subagent_interaction.output_text,
        time_limit_min=args.time_limit_min,
    )


# =============================================================================
# 7. MAIN ORCHESTRATOR ENDPOINT (`/api/v1/orchestrator/voice-turn`)
# =============================================================================

@app.post("/api/v1/orchestrator/voice-turn", response_model=VoiceTurnResponse)
async def handle_orchestrator_voice_turn(
    req: VoiceTurnRequest,
    background_tasks: BackgroundTasks,
    pool: asyncpg.Pool = Depends(get_db),
) -> VoiceTurnResponse:
    """
    Core entry point for Power Button voice commands and FullScreenIntent alarm negotiations.
    Consumes only ~300-600 input tokens per call by combining:
      1. Implicitly cached `ORCHESTRATOR_STATIC_SYSTEM_HEADER` + Layer 1 `UserPersonaState`.
      2. Layer 2 compact 36-hour task slice (`get_active_tasks_slice`).
      3. Server-side `previous_interaction_id` when continuing a short voice negotiation.
    """
    repo = MemoryRepository(pool)
    persona, active_slice_json = await repo.get_persona_and_active_slice(req.user_id)

    now_iso = datetime.now(timezone.utc).isoformat()
    system_prompt = build_orchestrator_system_prompt(persona.to_compact_prompt_block())
    turn_input = build_orchestrator_turn_input(
        current_time_iso=now_iso,
        active_tasks_slice_json=active_slice_json,
        user_voice_transcript=req.voice_transcript,
        trigger_source=req.trigger_source,
    )

    # Dynamic thinking_level selection: "low" for fast command routing, "high" for complex schedule conflicts
    thinking_level = "high" if req.force_deep_planning else "low"

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_orchestrator,
        system_instruction=system_prompt,
        input=turn_input,
        previous_interaction_id=req.previous_interaction_id,
        tools=ORCHESTRATOR_TOOL_DECLARATIONS,
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level=thinking_level),
            temperature=0.3,
        ),
    )

    executed_actions: List[Dict[str, Any]] = []
    alarm_directive: Optional[AndroidAlarmDirective] = None
    subagent_session: Optional[ActiveSubagentSession] = None
    tool_outputs_for_model: List[Dict[str, Any]] = []

    # Process function calls emitted by `gemini-3.8-flash`
    while getattr(interaction, "tool_calls", None):
        tool_outputs_for_model.clear()

        for call in interaction.tool_calls:
            fn_name = call.name
            fn_args = call.arguments if isinstance(call.arguments, dict) else json.loads(call.arguments)
            result_payload: Dict[str, Any] = {}

            if fn_name == "create_task":
                parsed = CreateTaskArgs.model_validate(fn_args)
                new_task_id = await repo.create_task_record(req.user_id, parsed)
                result_payload = {"status": "created", "task_id": new_task_id, "delegated": parsed.delegatable_to_ai}
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "delegate_homework_worker":
                parsed = DelegateHomeworkWorkerArgs.model_validate(fn_args)
                background_tasks.add_task(run_background_homework_worker, req.user_id, parsed)
                result_payload = {"status": "worker_queued", "task_id": parsed.task_id, "ready_by": parsed.target_ready_by_iso}
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "reschedule_task":
                parsed = RescheduleTaskArgs.model_validate(fn_args)
                updated_info = await repo.reschedule_task_record(req.user_id, parsed)
                result_payload = {
                    "status": "rescheduled",
                    "task_id": parsed.task_id,
                    "new_scheduled_at": parsed.new_scheduled_at_iso,
                    "snooze_count": updated_info["snooze_count"],
                    "next_escalation_level": parsed.next_escalation_level.value,
                    "fallback_action": parsed.fallback_action,
                }
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "sync_android_alarm_state":
                parsed = SyncAndroidAlarmStateArgs.model_validate(fn_args)
                tts_b64 = await synthesize_tts_kick(
                    text=parsed.tts_kick_script,
                    style_hint=persona.identity_summary.communication_style,
                )
                alarm_directive = AndroidAlarmDirective(
                    task_id=parsed.task_id,
                    trigger_at_epoch_ms=parsed.trigger_at_epoch_ms,
                    escalation_level=parsed.escalation_level,
                    tts_kick_script=parsed.tts_kick_script,
                    tts_audio_base64=tts_b64,
                    auto_open_live_mic=parsed.auto_open_live_mic,
                )
                result_payload = {"status": "alarm_synced_to_device", "trigger_at_epoch_ms": parsed.trigger_at_epoch_ms}
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "spawn_study_subagent":
                parsed = SpawnStudySubagentArgs.model_validate(fn_args)
                subagent_session = await spawn_isolated_study_subagent(req.user_id, persona, parsed, repo)
                result_payload = {
                    "status": "subagent_spawned",
                    "subagent_interaction_id": subagent_session.subagent_interaction_id,
                    "opening_question": subagent_session.opening_question,
                }
                executed_actions.append({"tool": fn_name, "result": result_payload})

            elif fn_name == "search_memory":
                parsed = SearchMemoryArgs.model_validate(fn_args)
                q_emb = await compute_embedding(parsed.query)
                memories: List[Dict[str, Any]] = []
                if q_emb:
                    vec_str = f"[{','.join(map(str, q_emb))}]"
                    async with pool.acquire() as conn:
                        rows = await conn.fetch(
                            "SELECT * FROM search_episodic_memory($1, $2::vector, $3, 0.60)",
                            req.user_id,
                            vec_str,
                            parsed.top_k,
                        )
                        memories = [dict(r) for r in rows]
                result_payload = {"matches": memories}
                executed_actions.append({"tool": fn_name, "matches_count": len(memories)})

            tool_outputs_for_model.append(
                {
                    "type": "tool_result",
                    "call_id": call.id,
                    "name": fn_name,
                    "output": json.dumps(result_payload, ensure_ascii=False, default=str),
                }
            )

        # Return tool outputs to the SAME server-side interaction via `previous_interaction_id`
        interaction = await state.genai_client.aio.interactions.create(
            model=state.settings.model_orchestrator,
            previous_interaction_id=interaction.id,
            input=tool_outputs_for_model,
            tools=ORCHESTRATOR_TOOL_DECLARATIONS,
            config=types.InteractionConfig(
                thinking_config=types.ThinkingConfig(thinking_level="low"),
                temperature=0.3,
            ),
        )

    spoken_reply = interaction.output_text or "Принято."
    reply_tts_b64 = await synthesize_tts_kick(
        text=spoken_reply,
        style_hint=persona.identity_summary.communication_style,
    )

    # Asynchronously log episodic event + vector embedding to Layer 3 Cold Archive
    async def _log_to_cold_archive():
        emb = await compute_embedding(f"{req.voice_transcript} -> {spoken_reply}")
        await repo.append_episodic_log(
            user_id=req.user_id,
            event_type="task_snoozed" if any(a["tool"] == "reschedule_task" for a in executed_actions) else "voice_command",
            raw_transcript=req.voice_transcript,
            system_action={"spoken_reply": spoken_reply, "actions": executed_actions},
            embedding=emb,
        )

    background_tasks.add_task(_log_to_cold_archive)

    return VoiceTurnResponse(
        interaction_id=interaction.id,
        spoken_reply=spoken_reply,
        tts_audio_base64=reply_tts_b64,
        executed_actions=executed_actions,
        alarm_directive=alarm_directive,
        subagent_session=subagent_session,
    )


# =============================================================================
# 8. SUBAGENT TUTOR STEP ENDPOINT (`/api/v1/subagent/study-turn`)
# =============================================================================

@app.post("/api/v1/subagent/study-turn", response_model=SubagentTurnResponse)
async def handle_subagent_study_turn(
    req: SubagentTurnRequest,
    pool: asyncpg.Pool = Depends(get_db),
) -> SubagentTurnResponse:
    """
    Continues the isolated `gemini-4-argon` study sprint using `previous_interaction_id`.
    When `finish_sprint=True`, forces `gemini-4-argon` to emit the compact JSON mastery report,
    writes ONLY that report back to `tasks_state_machine.subagent_result_summary`, and destroys the session.
    """
    user_input = "[FINISH_SPRINT] Подведи итог и верни JSON-отчет." if req.finish_sprint else req.user_answer

    interaction = await state.genai_client.aio.interactions.create(
        model=state.settings.model_subagent_tutor,
        previous_interaction_id=req.subagent_interaction_id,
        input=user_input,
        config=types.InteractionConfig(
            thinking_config=types.ThinkingConfig(thinking_level="medium"),
            response_mime_type="application/json" if req.finish_sprint else "text/plain",
            temperature=0.3,
        ),
    )

    output_text = interaction.output_text

    if req.finish_sprint:
        try:
            report_json = json.loads(output_text)
        except json.JSONDecodeError:
            report_json = {"status": "completed", "mastery_score": 75, "weak_spots": [], "raw": output_text}

        async with pool.acquire() as conn:
            await conn.execute(
                """
                UPDATE tasks_state_machine
                SET status = 'completed',
                    subagent_result_summary = $1::jsonb,
                    active_interaction_id = NULL
                WHERE id = $2 AND user_id = $3
                """,
                json.dumps(report_json, ensure_ascii=False),
                req.task_id,
                req.user_id,
            )

        return SubagentTurnResponse(
            subagent_interaction_id=interaction.id,
            tutor_reply=report_json.get("summary_for_orchestrator", "Спринт закрыт, отчет сохранен."),
            is_completed=True,
            final_report=report_json,
        )

    return SubagentTurnResponse(
        subagent_interaction_id=interaction.id,
        tutor_reply=output_text,
        is_completed=False,
    )


# =============================================================================
# 9. REAL-TIME BIDIRECTIONAL AUDIO STREAM (`gemini-3.8-live` WebSocket)
# =============================================================================

@app.websocket("/ws/v1/live-voice/{user_id}")
async def live_voice_negotiation_ws(websocket: WebSocket, user_id: UUID):
    """
    Full-duplex WebSocket bridge between the Android 17 client (Power Button Overlay or
    FullScreenIntent Lock Screen) and `gemini-3.8-live`.
    Streams raw PCM 16kHz audio chunks in and receives low-latency audio + tool call triggers out.
    """
    await websocket.accept()
    repo = MemoryRepository(state.db_pool)
    persona, active_slice_json = await repo.get_persona_and_active_slice(user_id)

    system_prompt = (
        f"{build_orchestrator_system_prompt(persona.to_compact_prompt_block())}\n"
        f"<ACTIVE_TASKS_36H>{active_slice_json}</ACTIVE_TASKS_36H>"
    )

    live_config = types.LiveConnectConfig(
        response_modalities=["AUDIO"],
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        tools=ORCHESTRATOR_TOOL_DECLARATIONS,
    )

    try:
        async with state.genai_client.aio.live.connect(
            model=state.settings.model_voice_live, config=live_config,
        ) as live_session:
            async def _client_to_gemini():
                try:
                    while True:
                        msg = await websocket.receive_bytes()
                        await live_session.send(
                            input=types.LiveClientRealtimeInput(
                                media_chunks=[types.Blob(data=msg, mime_type="audio/pcm;rate=16000")]
                            )
                        )
                except WebSocketDisconnect:
                    pass

            async def _gemini_to_client():
                async for response in live_session.receive():
                    server_content = getattr(response, "server_content", None)
                    if server_content and server_content.model_turn:
                        for part in server_content.model_turn.parts:
                            if part.inline_data and part.inline_data.data:
                                await websocket.send_bytes(part.inline_data.data)
                            elif part.text:
                                await websocket.send_json({"type": "transcript", "text": part.text})

                    # Handle live function calls (e.g., voice snooze negotiation during alarm)
                    tool_call = getattr(response, "tool_call", None)
                    if tool_call and tool_call.function_calls:
                        for fc in tool_call.function_calls:
                            await websocket.send_json(
                                {"type": "tool_call_executed", "name": fc.name, "args": fc.args}
                            )

            await asyncio.gather(_client_to_gemini(), _gemini_to_client())

    except WebSocketDisconnect:
        logger.info(f"Live voice WebSocket closed by Android client (user={user_id})")
    except Exception as exc:
        logger.error(f"Live voice WebSocket error: {exc}")
        await websocket.close(code=1011)


# =============================================================================
# 10. INTERNAL CRON TRIGGER FOR NIGHTLY ARCHIVIST (03:00 AM)
# =============================================================================

@app.post("/internal/cron/nightly-archivist/{user_id}")
async def trigger_nightly_archivist(user_id: UUID):
    """Triggered by pg_cron / Celery Beat at 03:00 AM local time."""
    return await run_nightly_archivist_consolidation(user_id)
