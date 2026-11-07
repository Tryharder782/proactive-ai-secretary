"""
Stage 1: User Persona State Schema & Orchestrator Tool Declarations
Stack: November 2026 | Python 3.12+ | google-genai SDK (Interactions API)
Models:
  - Orchestrator: gemini-3.8-flash (thinking_level="low" | "medium" | "high")
  - Subagent Tutor: gemini-4-argon (with 95% Implicit Prefix Caching)
  - Background Archivist: configured lightweight model
  - Real-time Audio / TTS: gemini-3.8-live / gemini-3.8-flash-tts
"""

from typing import List
from zoneinfo import ZoneInfo

from pydantic import BaseModel, Field, field_validator

DEFAULT_USER_TIMEZONE = "Asia/Tokyo"


def resolve_timezone(tz_name: str | None, fallback: str = DEFAULT_USER_TIMEZONE) -> ZoneInfo:
    """Resolve an IANA timezone name with safe fallback to `fallback` and `Asia/Tokyo`."""
    for candidate in (tz_name, fallback, DEFAULT_USER_TIMEZONE):
        cleaned = (candidate or "").strip()
        if not cleaned or ".." in cleaned:
            continue
        try:
            return ZoneInfo(cleaned)
        except Exception:
            continue
    return ZoneInfo(DEFAULT_USER_TIMEZONE)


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
    timezone: str = Field(
        default=DEFAULT_USER_TIMEZONE,
        description="IANA timezone of the user for local schedule slices and 03:00 archivist consolidation.",
    )

    @field_validator("timezone")
    @classmethod
    def _validate_timezone(cls, value: str) -> str:
        cleaned = value.strip()
        try:
            if not cleaned or ".." in cleaned:
                raise ValueError
            ZoneInfo(cleaned)
        except Exception as exc:
            raise ValueError(f"timezone must be a valid IANA timezone: {value!r}") from exc
        return cleaned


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

    @property
    def timezone_info(self) -> ZoneInfo:
        """Returns the validated `ZoneInfo` for this user's configured IANA timezone."""
        return resolve_timezone(self.identity_summary.timezone)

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
