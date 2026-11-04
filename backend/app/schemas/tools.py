from enum import Enum
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, Field

from app.schemas.function_parameters import to_function_parameters

# =============================================================================
# 2. TOOL PARAMETER SCHEMAS FOR ORCHESTRATOR (`gemini-3.8-flash`)
# Designed for `client.interactions.create(model="gemini-3.8-flash", tools=...)`
# =============================================================================

class TaskCategoryEnum(str, Enum):
    STUDY_EXAM = "study_exam"
    STUDY_ROUTINE = "study_routine"
    LIFE = "life"
    PROJECT = "project"


class EscalationLevelEnum(str, Enum):
    SOFT_PUSH = "soft_push"
    VOICE_NAG = "voice_nag"
    FULLSCREEN_LOCK = "fullscreen_lock"


class CreateTaskArgs(BaseModel):
    title: str = Field(..., description="Concise, actionable task title (e.g., 'Подготовка к тесту по сетям').")
    category: TaskCategoryEnum = Field(
        ...,
        description="Task category based on user_persona_state.priority_matrix."
    )
    scheduled_at_iso: str = Field(
        ...,
        description="ISO-8601 timestamp for execution/reminder (e.g., '2026-11-03T19:00:00+03:00')."
    )
    duration_min: int = Field(
        default=45,
        ge=5,
        le=240,
        description="Planned duration in minutes (default 45-60m for study_exam sprints)."
    )
    deadline_iso: Optional[str] = Field(
        default=None,
        description="Optional hard deadline in ISO-8601 format."
    )
    escalation_level: EscalationLevelEnum = Field(
        default=EscalationLevelEnum.SOFT_PUSH,
        description="Initial alarm escalation level. Use 'voice_nag' or 'fullscreen_lock' for high-stakes exams."
    )
    delegatable_to_ai: bool = Field(
        default=False,
        description="True if routine homework ('халтура') should be immediately drafted by background AI worker."
    )
    fallback_action: Optional[str] = Field(
        default=None,
        description="Minimum 10-15 min action if user tries to bail out later (e.g., 'Прогнать 3 главных билета')."
    )


class RescheduleTaskArgs(BaseModel):
    task_id: str = Field(..., description="UUID of the active task from tasks_state_machine slice.")
    new_scheduled_at_iso: str = Field(
        ...,
        description="New ISO-8601 timestamp calculated from user's freeform voice request (e.g., +2 hours)."
    )
    reason: str = Field(
        ...,
        description="Extracted procrastination excuse or reason (e.g., 'устал после пар', 'голова не варит')."
    )
    next_escalation_level: EscalationLevelEnum = Field(
        ...,
        description="Escalated alarm strictness for the next trigger (e.g., upgrade from 'voice_nag' to 'fullscreen_lock')."
    )
    fallback_action: str = Field(
        ...,
        description="Non-negotiable minimum micro-sprint locked in by user's bargain (e.g., '15-минутный блиц по основным протоколам')."
    )
    resistance_delta: int = Field(
        default=1,
        ge=0,
        le=2,
        description="How much to increment user's current_resistance_level (0 to +2) upon this snooze."
    )


class DelegateHomeworkWorkerArgs(BaseModel):
    task_id: str = Field(..., description="UUID of the created or existing routine homework task.")
    subject: str = Field(..., description="Academic subject or course name (e.g., 'История', 'Философия').")
    assignment_prompt: str = Field(
        ...,
        description="Detailed instructions for the background worker to generate the draft solution."
    )
    target_ready_by_iso: str = Field(
        ...,
        description="ISO-8601 timestamp by which the background draft must be ready for user review."
    )
    output_format: Literal["markdown_notes", "short_essay", "problem_solutions"] = Field(
        default="markdown_notes"
    )


class SpawnStudySubagentArgs(BaseModel):
    task_id: str = Field(..., description="UUID of the study_exam task starting now.")
    topic: str = Field(..., description="Core exam subject/topic (e.g., 'Компьютерные сети: TCP/IP, OSPF, BGP').")
    mode: Literal["express_exam_prep", "fallback_15m_blitz", "deep_code_drill"] = Field(
        default="express_exam_prep",
        description="Execution mode for the isolated gemini-4-argon subagent."
    )
    time_limit_min: int = Field(
        default=45,
        ge=10,
        le=90,
        description="Strict session timebox in minutes (45m standard sprint, 15m if fallback_action triggered)."
    )
    focus_subtopics: Optional[List[str]] = Field(
        default=None,
        description="Specific high-yield Pareto 20/80 topics or tickets to drill."
    )


class SearchMemoryArgs(BaseModel):
    query: str = Field(
        ...,
        description="Semantic search query to look up in Layer 3 cold archive (pgvector episodic_logs)."
    )
    category_filter: Optional[str] = Field(
        default=None,
        description="Optional event_type filter ('voice_command', 'task_snoozed', 'subagent_completed')."
    )
    top_k: int = Field(default=4, ge=1, le=10)


class SyncAndroidAlarmStateArgs(BaseModel):
    task_id: str = Field(..., description="UUID of the task whose alarm must be armed on the Android device.")
    trigger_at_epoch_ms: int = Field(..., description="Exact Unix epoch timestamp in milliseconds for AlarmManager.setExactAndAllowWhileIdle.")
    escalation_level: EscalationLevelEnum = Field(
        ...,
        description="Determines whether Android triggers a notification, overlay TTS nag, or FullScreenIntent lock."
    )
    tts_kick_script: str = Field(
        ...,
        description="Pre-generated sharp, personalized voice line for gemini-3.8-flash-tts to play immediately when the alarm fires."
    )
    auto_open_live_mic: bool = Field(
        default=True,
        description="If True, immediately opens bidirectional WebSocket audio stream (gemini-3.8-live) after playing TTS kick."
    )


# =============================================================================
# 3. EXPORTED TOOL DECLARATIONS FOR `client.interactions.create`
# Compatible with both Backend Google GenAI SDK and Android 17 MCP AppFunctions
# =============================================================================

ORCHESTRATOR_TOOL_DECLARATIONS: List[Dict[str, Any]] = [
    {
        "type": "function",
        "name": "create_task",
        "description": (
            "Creates a new task in tasks_state_machine (Layer 2). "
            "Apply user_persona_state.priority_matrix: if routine homework ('халтура'), set category='study_routine' "
            "and delegatable_to_ai=True. If important exam/test, set category='study_exam' and schedule a 45-60 min live sprint."
        ),
        "parameters": to_function_parameters(CreateTaskArgs)
    },
    {
        "type": "function",
        "name": "reschedule_task",
        "description": (
            "Reschedules an existing task based on the user's freeform voice negotiation or excuse. "
            "Logs the excuse into excuse_history, increments snooze_count, raises next_escalation_level "
            "(up to 'fullscreen_lock'), and locks in a mandatory fallback_action if the user tries to bail again."
        ),
        "parameters": to_function_parameters(RescheduleTaskArgs)
    },
    {
        "type": "function",
        "name": "delegate_homework_worker",
        "description": (
            "Spawns an asynchronous background worker (gemini-3.8-flash) to complete or draft routine homework "
            "so the user doesn't waste high-energy hours on low-priority academic chores."
        ),
        "parameters": to_function_parameters(DelegateHomeworkWorkerArgs)
    },
    {
        "type": "function",
        "name": "spawn_study_subagent",
        "description": (
            "Initializes an isolated, zero-history Interactions API session on 'gemini-4-argon' for live exam preparation. "
            "Passes ONLY the user's compact learning profile (~100 tokens) and cached study materials (95% Implicit Caching discount)."
        ),
        "parameters": to_function_parameters(SpawnStudySubagentArgs)
    },
    {
        "type": "function",
        "name": "sync_android_alarm_state",
        "description": (
            "Pushes exact alarm payload to the Android 17 client (AlarmManager + FullScreenIntent) with a pre-baked "
            "sarcastic/direct TTS kick script (gemini-3.8-flash-tts) and live microphone takeover flag."
        ),
        "parameters": to_function_parameters(SyncAndroidAlarmStateArgs)
    },
    {
        "type": "function",
        "name": "search_memory",
        "description": (
            "Queries Layer 3 Cold Archive (pgvector episodic_logs) ONLY when historical context not present in "
            "today's active task slice is explicitly needed (0 tokens consumed at rest)."
        ),
        "parameters": to_function_parameters(SearchMemoryArgs)
    }
]
