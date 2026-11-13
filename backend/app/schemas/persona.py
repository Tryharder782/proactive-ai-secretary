"""
Stage 1: User Persona State Schema & Orchestrator Tool Declarations
Stack: November 2026 | Python 3.12+ | google-genai SDK (Interactions API)
Models:
  - Orchestrator: gemini-3.8-flash (thinking_level="low" | "medium" | "high")
  - Subagent Tutor: gemini-4-argon (with 95% Implicit Prefix Caching)
  - Background Archivist: configured lightweight model
  - Real-time Audio / TTS: gemini-3.8-live / gemini-3.8-flash-tts
"""

from typing import Dict, List, Literal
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
    preferred_name: str = Field(
        default="Алекс",
        max_length=80,
        description="Name the assistant uses naturally in conversation.",
    )
    location: str = Field(
        default="Токио, Япония",
        max_length=120,
        description="Home city/region context for schedule awareness (not silent weather fallback).",
    )
    archetype: str = Field(
        default="Senior university student (EN) & freelance web developer",
        max_length=180,
        description="Core psychological and life profile of the user.",
    )
    communication_style: str = Field(
        default="Дружеский, поддерживающий, ценит старания; чётко без токсичности",
        max_length=240,
        description="Tone of voice required from the assistant.",
    )
    language: str = Field(default="ru", max_length=16)
    study_language: str = Field(
        default="en",
        max_length=16,
        description="Language used for academic coursework drafts/drills (summaries stay in user's primary language).",
    )
    study_style: str = Field(
        default="English study output + brief 2-min Russian summary; Pareto 20/80 minimum to keep diploma",
        max_length=200,
        description="Compact study profile injected into isolated gemini-4-argon subagents (~50-100 tokens).",
    )
    timezone: str = Field(
        default=DEFAULT_USER_TIMEZONE,
        description="IANA timezone of the user for local schedule slices and 03:00 archivist consolidation.",
    )
    core_values: str = Field(
        default="Обещания людям #1; веб-разработка и зал",
        max_length=200,
        description="What matters most when prioritizing conflicts.",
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
        default="Auto-draft in EN (+2m RU summary) via delegate_homework_worker; proactively offer on Anthropology/Strategic/Risk Mgmt"
    )
    study_exam: str = Field(
        default="Keep diploma safe; 45m sprint only when needed; moderate interest: Derivatives, Labor Econ"
    )
    project: str = Field(
        default="Client web dev & promises: priority morning/evening slots + Fri-Sun"
    )
    life: str = Field(
        default="Gym Mon/Wed post-16:45 & Fri (~75m); meal 30m, shower 10m; guard rest hours"
    )


class DailyRoutine(BaseModel):
    sleep_window: str = Field(
        default="00:00-08:00",
        max_length=40,
        description="Target sleep rhythm.",
    )
    quiet_hours: List[str] = Field(
        default_factory=lambda: ["00:00-08:00", "rest blocks"],
        max_length=6,
        description="Hours/windows where non-critical notifications stay quiet.",
    )
    typical_durations_min: Dict[str, int] = Field(
        default_factory=lambda: {"gym_total": 75, "meal": 30, "shower": 10},
        description="Measured real durations for recurring routines in minutes.",
    )
    weekly_anchors: List[str] = Field(
        default_factory=lambda: [
            "Mon/Wed: University 14:05-16:45 + gym",
            "Tue/Thu: University 10:25-18:10",
            "Fri-Sun: no classes, Fri gym + client dev",
        ],
        max_length=8,
        description="Fixed weekly class/gym/work schedule anchors.",
    )

    @field_validator("typical_durations_min")
    @classmethod
    def _sort_durations(cls, value: Dict[str, int]) -> Dict[str, int]:
        # Canonical key order keeps JSON serialization byte-deterministic after PostgreSQL JSONB round-trips.
        return dict(sorted(value.items()))


class NudgePreferences(BaseModel):
    ordinary_tasks: Literal["soft_nudge", "voice_nag"] = "soft_nudge"
    critical_commitments: Literal["soft_nudge", "voice_nag", "fullscreen_lock"] = "fullscreen_lock"
    proactive_delegation_offers: bool = True


class EnergyAndProcrastinationPatterns(BaseModel):
    failure_mode: str = Field(
        default="Забывает планы в потоке других дел или вспоминает поздно; без отмазок",
        max_length=200,
    )
    peak_focus_windows: List[str] = Field(
        default_factory=lambda: ["08:30-13:45 (Mon/Wed/Fri-Sun)", "19:15-23:30"],
        max_length=6,
    )
    danger_zones: List[str] = Field(
        default_factory=lambda: [
            "Past 00:00 breaks sleep; Tue/Thu 10:25-18:10 heavy class day"
        ],
        max_length=6,
    )
    excuse_triggers: List[ExcuseTriggerRule] = Field(
        default_factory=lambda: [
            ExcuseTriggerRule(
                pattern="забыл / занят другим / вспомнил поздно",
                action="Поддержать, перенести в ближайшее окно, мягкий Nudge + повтор 10-15м",
            ),
            ExcuseTriggerRule(
                pattern="обещание людям / дедлайн проекта / риск вылета",
                action="Критично: fullscreen_lock с чётким шагом",
            ),
        ]
    )


class UserPersonaState(BaseModel):
    """
    Represents the compact JSONB payload stored in `user_persona_state.persona_payload`.
    Placed at the top of the Orchestrator's system instruction to maximize Implicit Prefix Caching hits.
    """
    identity_summary: IdentitySummary
    priority_matrix: PriorityMatrix
    daily_routine: DailyRoutine = Field(default_factory=DailyRoutine)
    energy_and_procrastination_patterns: EnergyAndProcrastinationPatterns
    nudge_preferences: NudgePreferences = Field(default_factory=NudgePreferences)
    current_resistance_level: int = Field(
        default=3,
        ge=1,
        le=5,
        description="1 = gentle nudge, 2 = supportive buddy secretary, 3 = balanced nudge + firm deadline lock, 5 = strict deadline lock."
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
            f"STUDY_LANG: {self.identity_summary.study_language} | "
            f"STRICTNESS: {self.current_resistance_level}/5"
        )
