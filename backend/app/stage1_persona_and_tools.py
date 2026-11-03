"""
Stage 1: User Persona State Schema & Orchestrator Tool Declarations
Stack: November 2026 | Python 3.12+ | google-genai SDK (Interactions API)
Models:
  - Orchestrator: gemini-3.8-flash (thinking_level="low" | "medium" | "high")
  - Subagent Tutor: gemini-4-argon (with 95% Implicit Prefix Caching)
  - Background Archivist: gemini-3.6-flash-lite
  - Real-time Audio / TTS: gemini-3.8-live / gemini-3.8-flash-tts
"""

from enum import Enum
from typing import Any, Dict, List, Literal, Optional
from pydantic import BaseModel, Field


# =============================================================================
# 1. LAYER 1: USER PERSONA STATE (JSONB Schema & Token-Compact Serializer)
# =============================================================================

class ExcuseTriggerRule(BaseModel):
    pattern: str = Field(
        ...,
        description="Typical phrasing or semantic excuse pattern used by the user when procrastinating."
    )
    action: str = Field(
        ...,
        description="Strict counter-strategy the Orchestrator must apply when this excuse is detected."
    )


class IdentitySummary(BaseModel):
    archetype: str = Field(
        default="Pragmatic builder / chronic night-procrastinator",
        description="Core psychological profile of the user."
    )
    communication_style: str = Field(
        default="Direct, sarcastic, zero fluff, peer-to-peer pushback, no corporate politeness",
        description="Tone of voice required from the assistant."
    )
    language: str = Field(default="ru")
    study_style: str = Field(
        default="High-tempo Socratic blitz questions, Pareto 20/80 focus, active recall via error analysis",
        description=" compact study profile injected into isolated gemini-4-argon subagents (~50-100 tokens)."
    )


class PriorityMatrix(BaseModel):
    study_routine: str = Field(
        default="Automate via background AI worker (delegate_homework_worker); user only spends 5 min reviewing draft."
    )
    study_exam: str = Field(
        default="Non-negotiable live 45-60 min sprint via spawn_study_subagent (gemini-4-argon). Enforce Pareto 20/80."
    )
    project: str = Field(
        default="High-focus engineering blocks before 21:00; protect from low-priority interruptions."
    )
    life: str = Field(
        default="Batch into low-energy afternoon windows."
    )


class EnergyAndProcrastinationPatterns(BaseModel):
    peak_focus_windows: List[str] = Field(default_factory=lambda: ["11:00-14:00", "18:30-21:30"])
    danger_zones: List[str] = Field(
        default_factory=lambda: [
            "After 22:00 cognitive energy drops sharply; tasks snoozed past 22:30 have 85% abandonment rate."
        ]
    )
    excuse_triggers: List[ExcuseTriggerRule] = Field(
        default_factory=lambda: [
            ExcuseTriggerRule(
                pattern="устал после пар / вообще никакой / мертвый",
                action="Allow max 90-120m recovery, set next_escalation_level='fullscreen_lock', lock in a 15-min fallback_action."
            ),
            ExcuseTriggerRule(
                pattern="встану пораньше и сделаю утром перед парой",
                action="Reject or challenge immediately; remind of 4 AM sleep-deprived failures."
            )
        ]
    )


class UserPersonaState(BaseModel):
    """
    Represents the ~250-400 token JSONB payload stored in `user_persona_state.persona_payload`.
    Placed at the top of the Orchestrator's system instruction to maximize Implicit Prefix Caching hits.
    """
    identity_summary: IdentitySummary
    priority_matrix: PriorityMatrix
    energy_and_procrastination_patterns: EnergyAndProcrastinationPatterns
    current_resistance_level: int = Field(
        default=3,
        ge=1,
        le=5,
        description="1 = gentle nudge, 3 = firm peer pushback, 5 = ruthless FullScreenIntent lockdown & confrontation."
    )

    def to_compact_prompt_block(self) -> str:
        """Serializes the persona into a deterministic, minified JSON string for Implicit Prefix Caching."""
        return self.model_dump_json(indent=None)

    def extract_subagent_tutor_slice(self) -> str:
        """
        Extracts ONLY the ~80-100 token slice needed by an isolated `gemini-4-argon` Study Subagent
        (Zero Context Bloat: Subagent never sees full schedule or life chores).
        """
        return (
            f"STYLE: {self.identity_summary.communication_style} | "
            f"LEARNING_MODE: {self.identity_summary.study_style} | "
            f"STRICTNESS: {self.current_resistance_level}/5"
        )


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
        "parameters": CreateTaskArgs.model_json_schema()
    },
    {
        "type": "function",
        "name": "reschedule_task",
        "description": (
            "Reschedules an existing task based on the user's freeform voice negotiation or excuse. "
            "Logs the excuse into excuse_history, increments snooze_count, raises next_escalation_level "
            "(up to 'fullscreen_lock'), and locks in a mandatory fallback_action if the user tries to bail again."
        ),
        "parameters": RescheduleTaskArgs.model_json_schema()
    },
    {
        "type": "function",
        "name": "delegate_homework_worker",
        "description": (
            "Spawns an asynchronous background worker (gemini-3.8-flash) to complete or draft routine homework "
            "so the user doesn't waste high-energy hours on low-priority academic chores."
        ),
        "parameters": DelegateHomeworkWorkerArgs.model_json_schema()
    },
    {
        "type": "function",
        "name": "spawn_study_subagent",
        "description": (
            "Initializes an isolated, zero-history Interactions API session on 'gemini-4-argon' for live exam preparation. "
            "Passes ONLY the user's compact learning profile (~100 tokens) and cached study materials (95% Implicit Caching discount)."
        ),
        "parameters": SpawnStudySubagentArgs.model_json_schema()
    },
    {
        "type": "function",
        "name": "sync_android_alarm_state",
        "description": (
            "Pushes exact alarm payload to the Android 17 client (AlarmManager + FullScreenIntent) with a pre-baked "
            "sarcastic/direct TTS kick script (gemini-3.8-flash-tts) and live microphone takeover flag."
        ),
        "parameters": SyncAndroidAlarmStateArgs.model_json_schema()
    },
    {
        "type": "function",
        "name": "search_memory",
        "description": (
            "Queries Layer 3 Cold Archive (pgvector episodic_logs) ONLY when historical context not present in "
            "today's active task slice is explicitly needed (0 tokens consumed at rest)."
        ),
        "parameters": SearchMemoryArgs.model_json_schema()
    }
]
