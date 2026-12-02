from datetime import date, datetime
from enum import Enum
from typing import Any, Dict, List, Literal, Optional, Self

from pydantic import BaseModel, Field, StrictInt, field_validator, model_validator

from app.schemas.function_parameters import to_function_parameters
from app.services.recurrence import normalize_recurrence_rule


def normalize_date_only_iso(value: str | None) -> str | None:
    """Normalize YYYY-MM-DD or full ISO datetime strings into YYYY-MM-DD."""
    if value is None:
        return None
    s = value.strip()
    if not s:
        return None
    if len(s) == 10:
        return date.fromisoformat(s).isoformat()
    try:
        return datetime.fromisoformat(s.replace("Z", "+00:00")).date().isoformat()
    except ValueError as exc:
        raise ValueError("Expected ISO date YYYY-MM-DD") from exc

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
    title: str = Field(..., min_length=1, max_length=255, description="Task or timer label.")
    kind: Literal["task", "timer"] = Field(default="task", description="timer = ordinary countdown, independent of study tasks.")
    timer_seconds: Optional[StrictInt] = Field(default=None, ge=1, le=14400, description="Required for timer: 30s=30, 3m=180; otherwise omit.")
    category: TaskCategoryEnum = Field(
        ...,
        description="Use life for timers; otherwise the task category."
    )
    scheduled_at_iso: Optional[str] = Field(
        default=None,
        description="Task ISO time (naive=owner timezone); omit for timer."
    )
    duration_min: int = Field(
        default=45,
        ge=1,
        le=240,
        description="Estimate realistic task min (15-25m trivial, 60-90m HW/assignment, 90-180m midterm/essay); derived for timer."
    )
    deadline_iso: Optional[str] = Field(
        default=None,
        description="Optional task deadline, ISO-8601."
    )
    escalation_level: EscalationLevelEnum = Field(
        default=EscalationLevelEnum.SOFT_PUSH,
        description="Timers require soft_push. Non-recurring study_exam must use fullscreen_lock; deadlines use voice_nag/fullscreen_lock."
    )
    delegatable_to_ai: bool = Field(
        default=False,
        description="Delegate routine homework only; timers require false."
    )
    fallback_action: Optional[str] = Field(
        default=None,
        description="Minimum study action on postponement; omit for timers."
    )
    allow_sleep_window: bool = Field(
        default=False,
        description="Allow 00:00-08:00 scheduling only when user explicitly overrides sleep protection."
    )
    recurrence_rule: Optional[str] = Field(
        default=None,
        max_length=64,
        description="Optional recurrence: daily, weekdays, weekends, weekly, 'mon,wed,fri', or 'every:Nd' (e.g. 'every:3d')."
    )
    notes: Optional[str] = Field(
        default=None,
        max_length=1500,
        description="Optional concise agent note for task details."
    )
    location: Optional[str] = Field(default=None, max_length=120)

    @model_validator(mode="after")
    def validate_intent(self) -> Self:
        if not self.title.strip():
            raise ValueError("A title is required")
        self.recurrence_rule = normalize_recurrence_rule(self.recurrence_rule)
        if isinstance(self.notes, str):
            self.notes = self.notes.strip() or None
        if isinstance(self.location, str):
            self.location = self.location.strip()[:120] or None
        if self.kind == "timer":
            if self.timer_seconds is None:
                raise ValueError("timer_seconds is required for a timer")
            if self.recurrence_rule is not None:
                raise ValueError("Timers cannot have recurrence_rule")
            if (self.category != TaskCategoryEnum.LIFE or self.delegatable_to_ai
                    or self.escalation_level != EscalationLevelEnum.SOFT_PUSH or self.fallback_action is not None):
                raise ValueError("A timer must be a nondelegated life countdown without study escalation")
        elif self.timer_seconds is not None or not self.scheduled_at_iso or self.duration_min < 5:
            raise ValueError("A task requires a scheduled time, at least five minutes and no timer_seconds")
        return self


class CancelTimerArgs(BaseModel):
    task_id: Optional[str] = Field(default=None, description="Exact timer UUID, or omit for title/sole timer lookup.")
    title: Optional[str] = Field(default=None, min_length=1, max_length=255, description="Spoken timer name; server checks exact match, never guesses.")


def _validate_optional_task_selector(task_id: Optional[str], title: Optional[str]) -> tuple[Optional[str], Optional[str]]:
    clean_id = task_id.strip() if isinstance(task_id, str) and task_id.strip() else None
    clean_title = " ".join(title.split()) if isinstance(title, str) and title.strip() else None
    if clean_id is None and clean_title is None:
        raise ValueError("Provide either task_id or task title")
    return clean_id, clean_title


class RescheduleTaskArgs(BaseModel):
    task_id: Optional[str] = Field(
        default=None,
        description="Task UUID from active slice, or omit for exact title lookup.",
    )
    title: Optional[str] = Field(
        default=None,
        min_length=1,
        max_length=255,
        description="Exact title when task_id omitted (matches active, in_progress, or recently missed tasks).",
    )
    new_scheduled_at_iso: str = Field(
        ...,
        description="New ISO-8601 timestamp calculated from user's freeform voice request (e.g., +2 hours)."
    )
    reason: str = Field(
        ...,
        description="Reason for rescheduling (calendar conflict / normal shift or procrastination excuse)."
    )
    mode: Literal["bargain", "shift"] = Field(
        default="bargain",
        description="'shift' moves a task cleanly without snooze/resistance inflation; 'bargain' logs procrastination."
    )
    next_escalation_level: Optional[EscalationLevelEnum] = Field(
        default=None,
        description="Required for bargain; optional escalation override for shift."
    )
    fallback_action: Optional[str] = Field(
        default=None,
        description="Minimum micro-sprint required for bargain; omit for ordinary shift."
    )
    resistance_delta: int = Field(
        default=1,
        ge=0,
        le=2,
        description="Resistance delta for bargain (forced to 0 on shift)."
    )
    allow_sleep_window: bool = Field(
        default=False,
        description="Allow sleep_window only on explicit emergency."
    )

    @model_validator(mode="after")
    def validate_mode_fields(self) -> Self:
        clean_id, clean_title = _validate_optional_task_selector(self.task_id, self.title)
        self.task_id = clean_id
        self.title = clean_title
        if self.mode == "shift":
            self.resistance_delta = 0
            return self
        if self.next_escalation_level is None:
            raise ValueError("next_escalation_level is required when mode='bargain'")
        if not isinstance(self.fallback_action, str) or not self.fallback_action.strip():
            raise ValueError("fallback_action is required when mode='bargain'")
        self.fallback_action = self.fallback_action.strip()
        return self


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

class AnswerQuestionArgs(BaseModel):
    question: str = Field(min_length=1, max_length=2000, description="The complete current ordinary question, including explicitly named city/country and day if weather is requested.")


class UpdatePersonaProfileArgs(BaseModel):
    preferred_name: Optional[str] = Field(default=None, max_length=80, description="Updated preferred name.")
    communication_style: Optional[str] = Field(default=None, max_length=220, description="Preferred assistant tone/style.")
    study_language: Optional[str] = Field(default=None, max_length=16, description="Academic draft/drill language, e.g. 'en' or 'ru'.")
    timezone: Optional[str] = Field(default=None, max_length=64, description="IANA timezone, e.g. 'Asia/Tokyo'.")
    sleep_window: Optional[str] = Field(default=None, max_length=40, description="Target sleep hours, e.g. '00:00-08:00'.")
    weekly_anchor: Optional[str] = Field(default=None, max_length=120, description="Add/update a recurring schedule anchor.")
    remove_anchor: Optional[str] = Field(default=None, max_length=120, description="Substring of anchor to remove.")
    peak_focus_window: Optional[str] = Field(default=None, max_length=60, description="Add a focus window, e.g. '08:30-13:45'.")
    quiet_window: Optional[str] = Field(default=None, max_length=60, description="Add a quiet rest window.")
    priority_key: Optional[Literal["study_routine", "study_exam", "project", "life"]] = Field(default=None, description="Priority bucket to update.")
    priority_rule: Optional[str] = Field(default=None, max_length=200, description="New rule for priority_key.")
    duration_activity: Optional[str] = Field(default=None, max_length=40, description="Routine name, e.g. 'gym_total', 'meal', 'shower'.")
    duration_min: Optional[int] = Field(default=None, ge=1, le=480, description="Typical minutes for duration_activity.")
    proactive_delegation_offers: Optional[bool] = Field(default=None, description="Offer background homework drafts proactively.")
    resistance_level: Optional[int] = Field(default=None, ge=1, le=5, description="Pushiness 1 (gentle) .. 5 (strict).")

    @model_validator(mode="after")
    def validate_nonempty_patch(self) -> Self:
        if (self.priority_key is None) != (self.priority_rule is None):
            raise ValueError("priority_key and priority_rule must be provided together")
        if (self.duration_activity is None) != (self.duration_min is None):
            raise ValueError("duration_activity and duration_min must be provided together")
        has_any = any(
            getattr(self, field) is not None
            for field in (
                "preferred_name",
                "communication_style",
                "study_language",
                "timezone",
                "sleep_window",
                "weekly_anchor",
                "remove_anchor",
                "peak_focus_window",
                "quiet_window",
                "priority_key",
                "duration_activity",
                "proactive_delegation_offers",
                "resistance_level",
            )
        )
        if not has_any:
            raise ValueError("At least one profile field must be provided")
        return self


class CompleteTaskArgs(BaseModel):
    task_id: Optional[str] = Field(default=None, description="Task UUID, or omit for exact title lookup.")
    title: Optional[str] = Field(default=None, min_length=1, max_length=255, description="Exact title when task_id omitted.")
    actual_duration_min: Optional[StrictInt] = Field(default=None, ge=1, le=480, description="Actual minutes spent.")
    completion_note: Optional[str] = Field(default=None, max_length=500, description="Brief outcome or note.")

    @model_validator(mode="after")
    def validate_selector(self) -> Self:
        clean_id, clean_title = _validate_optional_task_selector(self.task_id, self.title)
        note = self.completion_note.strip() if isinstance(self.completion_note, str) and self.completion_note.strip() else None
        self.task_id = clean_id
        self.title = clean_title
        self.completion_note = note
        return self


class UpdateTaskArgs(BaseModel):
    task_id: Optional[str] = Field(default=None, description="Task UUID, or omit for match_title lookup.")
    match_title: Optional[str] = Field(default=None, min_length=1, max_length=255, description="Current title if task_id omitted.")
    title: Optional[str] = Field(default=None, min_length=1, max_length=255, description="New title.")
    category: Optional[TaskCategoryEnum] = Field(default=None)
    scheduled_at_iso: Optional[str] = Field(default=None, description="New ISO datetime.")
    deadline_iso: Optional[str] = Field(default=None, description="New ISO deadline.")
    duration_min: Optional[StrictInt] = Field(default=None, ge=1, le=240)
    escalation_level: Optional[EscalationLevelEnum] = Field(default=None)
    fallback_action: Optional[str] = Field(default=None, max_length=300)
    recurrence_rule: Optional[str] = Field(default=None, max_length=64, description="Recurrence: daily, weekdays, mon,wed,fri, or every:Nd.")
    notes: Optional[str] = Field(default=None, max_length=1500, description="Optional concise agent note.")
    location: Optional[str] = Field(default=None, max_length=120)
    allow_sleep_window: bool = Field(default=False, description="Allow sleep_window only on explicit emergency.")

    @model_validator(mode="after")
    def validate_patch(self) -> Self:
        clean_id, clean_match = _validate_optional_task_selector(self.task_id, self.match_title)
        self.task_id = clean_id
        self.match_title = clean_match
        if isinstance(self.title, str):
            self.title = " ".join(self.title.split())
            if not self.title:
                raise ValueError("title must not be blank")
        if isinstance(self.notes, str):
            self.notes = self.notes.strip() or None
        if isinstance(self.location, str):
            self.location = self.location.strip()[:120] or None
        if isinstance(self.recurrence_rule, str):
            self.recurrence_rule = normalize_recurrence_rule(self.recurrence_rule)
        if not any(
            getattr(self, field) is not None
            for field in (
                "title",
                "category",
                "scheduled_at_iso",
                "deadline_iso",
                "duration_min",
                "escalation_level",
                "fallback_action",
                "recurrence_rule",
                "notes",
                "location",
            )
        ):
            raise ValueError("At least one field to update is required")
        return self


class CancelTaskArgs(BaseModel):
    task_id: Optional[str] = Field(default=None, description="Task UUID, or omit for exact title lookup.")
    title: Optional[str] = Field(default=None, min_length=1, max_length=255, description="Exact title when task_id omitted.")
    reason: Optional[str] = Field(default=None, max_length=300, description="Reason for cancelling.")
    cancel_series: bool = Field(
        default=False,
        description="True disables recurring template and cancels future slots; False cancels one occurrence.",
    )

    @model_validator(mode="after")
    def validate_selector(self) -> Self:
        clean_id, clean_title = _validate_optional_task_selector(self.task_id, self.title)
        self.task_id = clean_id
        self.title = clean_title
        self.reason = self.reason.strip() if isinstance(self.reason, str) and self.reason.strip() else None
        return self


class PlanScheduleArgs(BaseModel):
    title: Optional[str] = Field(default=None, max_length=255, description="Planned task title for duration lookup.")
    category: TaskCategoryEnum = Field(default=TaskCategoryEnum.PROJECT)
    preferred_start_iso: Optional[str] = Field(default=None, description="Candidate ISO start time.")
    duration_min: Optional[StrictInt] = Field(default=None, ge=5, le=240, description="Duration min; omit to estimate from history.")
    deadline_iso: Optional[str] = Field(default=None, description="Optional deadline ISO time.")
    include_briefing: bool = Field(default=False, description="Include current task, next up, free window & briefing.")


class SaveIdeaArgs(BaseModel):
    title: str = Field(..., min_length=1, max_length=200, description="Concise idea title.")
    body: str = Field(default="", max_length=4000, description="Optional details or notes.")
    tag: Optional[str] = Field(default=None, max_length=64, description="Optional category/tag, e.g. 'Проект', 'Учёба', 'Контент'.")

    @model_validator(mode="after")
    def normalize_fields(self) -> Self:
        clean_title = " ".join(self.title.split())
        if not clean_title:
            raise ValueError("title must not be empty")
        if len(clean_title) > 200:
            raise ValueError("title exceeds 200 characters")
        self.title = clean_title
        self.body = self.body.strip()
        if isinstance(self.tag, str):
            clean_tag = " ".join(self.tag.split())
            self.tag = clean_tag[:64] if clean_tag else None
        return self


class ManageIdeasArgs(BaseModel):
    action: Literal["save", "list"] = Field(default="save")
    title: Optional[str] = Field(default=None, max_length=200)
    body: str = Field(default="", max_length=4000)
    tag: Optional[str] = Field(default=None, max_length=64)
    query: Optional[str] = Field(default=None, max_length=120)
    include_archived: bool = Field(default=False)

    @model_validator(mode="after")
    def normalize_fields(self) -> Self:
        if isinstance(self.title, str):
            self.title = " ".join(self.title.split()) or None
        self.body = (self.body or "").strip()
        if isinstance(self.tag, str):
            self.tag = " ".join(self.tag.split())[:64] or None
        if isinstance(self.query, str):
            self.query = " ".join(self.query.split())[:120] or None
        if self.action == "save" and not self.title:
            raise ValueError("title is required for action='save'")
        return self


class ListScheduleArgs(BaseModel):
    start_date_iso: Optional[str] = Field(default=None, max_length=40, description="YYYY-MM-DD")
    end_date_iso: Optional[str] = Field(default=None, max_length=40, description="YYYY-MM-DD")
    include_routines: bool = Field(default=True)
    include_completed: bool = Field(default=False)
    category: Optional[TaskCategoryEnum] = Field(default=None)

    @field_validator("start_date_iso", "end_date_iso", mode="before")
    @classmethod
    def _normalize_dates(cls, v: Any) -> Any:
        return normalize_date_only_iso(v) if isinstance(v, str) else v


class LookupPlaceInfoArgs(BaseModel):
    query: str = Field(..., min_length=1, max_length=200)
    near: Optional[str] = Field(default=None, max_length=120)


class SearchWebArgs(BaseModel):
    query: str = Field(..., min_length=1, max_length=300)


class ReadWebpageArgs(BaseModel):
    url: str = Field(..., min_length=8, max_length=1000)
    focus: Optional[str] = Field(default=None, max_length=160)


class PlanCommuteArgs(BaseModel):
    destination: str = Field(..., min_length=1, max_length=160)
    destination_query_ja: Optional[str] = Field(default=None, max_length=160, description="Japanese POI name.")
    origin: Optional[str] = Field(default=None, max_length=160)
    origin_query_ja: Optional[str] = Field(default=None, max_length=160)
    date_iso: Optional[str] = Field(default=None, max_length=40, description="YYYY-MM-DD")
    errand_duration_min: StrictInt = Field(default=30, ge=5, le=240)
    round_trip: bool = Field(default=True)
    window_start_iso: Optional[str] = Field(default=None)
    window_end_iso: Optional[str] = Field(default=None)
    include_trains_only: bool = Field(default=False)

    @field_validator("date_iso", mode="before")
    @classmethod
    def _normalize_date(cls, v: Any) -> Any:
        return normalize_date_only_iso(v) if isinstance(v, str) else v


class ManageSavedPlaceArgs(BaseModel):
    action: Literal["save", "list", "delete"]
    alias: Optional[str] = Field(default=None, max_length=64)
    label: Optional[str] = Field(default=None, max_length=160)
    query: Optional[str] = Field(default=None, max_length=200)
    query_ja: Optional[str] = Field(default=None, max_length=200)
    latitude: Optional[float] = Field(default=None, ge=-90, le=90)
    longitude: Optional[float] = Field(default=None, ge=-180, le=180)
    nearest_station: Optional[Literal["sakaori", "kofu"]] = Field(default=None)
    walk_to_station_min: Optional[StrictInt] = Field(default=None, ge=0, le=120)
    is_default_origin: Optional[bool] = Field(default=None)

    @model_validator(mode="after")
    def validate_action(self) -> Self:
        if isinstance(self.alias, str):
            self.alias = " ".join(self.alias.casefold().split()) or None
        if self.action == "save":
            if not self.alias:
                raise ValueError("alias is required for action='save'")
            has_coords = self.latitude is not None and self.longitude is not None
            has_query = bool((self.query or "").strip() or (self.query_ja or "").strip())
            if not (has_coords or has_query or self.nearest_station is not None):
                raise ValueError("Provide coordinates, query, or nearest_station for action='save'")
        elif self.action == "delete" and not self.alias:
            raise ValueError("alias is required for action='delete'")
        return self


class FinanceCategoryEnum(str, Enum):
    FOOD = "food"
    TRANSPORT = "transport"
    HOUSING = "housing"
    STUDY_WORK = "study_work"
    HEALTH_SPORT = "health_sport"
    FUN_SOCIAL = "fun_social"
    SHOPPING = "shopping"
    TRAVEL = "travel"
    OTHER = "other"
    WORK_FREELANCE = "work_freelance"
    SALARY_STIPEND = "salary_stipend"
    TRANSFER_GIFT = "transfer_gift"
    REFUND_OTHER = "refund_other"


class ManageFinanceArgs(BaseModel):
    action: Literal["log", "summary", "set_limit", "update", "delete"]
    kind: Optional[Literal["debit", "credit"]] = None
    amount: Optional[float] = Field(default=None, gt=0, le=100_000_000)
    currency: Optional[str] = Field(default=None, max_length=16)
    category: Optional[FinanceCategoryEnum] = None
    title: Optional[str] = Field(default=None, max_length=160)
    note: Optional[str] = Field(default=None, max_length=400)
    occurred_at_iso: Optional[str] = Field(default=None, max_length=40)
    transaction_id: Optional[str] = Field(default=None, max_length=64)
    period: Literal["week", "month"] = "month"
    monthly_limit: Optional[float] = Field(default=None, ge=0, le=100_000_000)
    base_currency: Optional[str] = Field(default=None, max_length=16)

    @model_validator(mode="after")
    def validate_action(self) -> Self:
        if isinstance(self.title, str):
            self.title = " ".join(self.title.split()) or None
        if self.action == "log":
            if self.amount is None or not self.title:
                raise ValueError("amount and title are required for action='log'")
        elif self.action == "set_limit":
            if self.monthly_limit is None and not (self.base_currency or "").strip():
                raise ValueError("monthly_limit or base_currency is required for action='set_limit'")
        return self


ORCHESTRATOR_TOOL_DECLARATIONS: List[Dict[str, Any]] = [
    {"type": "function", "name": "answer_question",
     "description": "Answer factual/general questions, fresh weather, or questions about an attached screen screenshot/image through Flash (Flash receives the attached image automatically). No actions, exams or homework; preserve explicit location.",
     "parameters": to_function_parameters(AnswerQuestionArgs)},
    {
        "type": "function",
        "name": "update_persona_profile",
        "description": "Update user's saved profile, schedule anchors, tone, sleep/quiet windows, routine durations or nudge preferences when explicitly requested.",
        "parameters": to_function_parameters(UpdatePersonaProfileArgs),
    },
    {
        "type": "function",
        "name": "cancel_timer",
        "description": "Check/cancel an app timer by spoken title or UUID. Missing/duplicate names require clarification; phone silence requires receipt.",
        "parameters": to_function_parameters(CancelTimerArgs),
    },
    {
        "type": "function",
        "name": "create_task",
        "description": (
            "Creates tasks or countdowns. Pure kitchen/wait timer without follow-up action: kind=timer, timer_seconds, category=life. "
            "Action reminder/alarm (laundry, chore, errand, even <1m or +N min): kind=task, scheduled_at_iso (with fullscreen_lock for hard locks). "
            "Exam/test: study_exam, fullscreen_lock, deadline_iso=exam time, start eve before. "
            "Before booking any off-site visit/errand (city hall, bank, clinic, shop, etc.), proactively verify opening hours (lookup_place_info/search_web) and transit (plan_commute) first."
        ),
        "parameters": to_function_parameters(CreateTaskArgs)
    },
    {
        "type": "function",
        "name": "reschedule_task",
        "description": (
            "Reschedules a non-timer task (including pending, already started in_progress, overdue, or recently missed) "
            "by task_id or title; clears check_in_at and re-arms alarm. Use mode='shift' for normal moves and mode='bargain' "
            "only for critical procrastinations."
        ),
        "parameters": to_function_parameters(RescheduleTaskArgs)
    },
    {
        "type": "function",
        "name": "complete_task",
        "description": "Marks a non-timer task completed and logs actual_duration_min for future estimates.",
        "parameters": to_function_parameters(CompleteTaskArgs),
    },
    {
        "type": "function",
        "name": "update_task",
        "description": "Edits a non-timer task's title, time, duration, category, escalation, fallback or recurrence_rule without excuse penalties.",
        "parameters": to_function_parameters(UpdateTaskArgs),
    },
    {
        "type": "function",
        "name": "cancel_task",
        "description": "Cancels an active non-timer task cleanly (not for timers; use cancel_timer for countdowns).",
        "parameters": to_function_parameters(CancelTaskArgs),
    },
    {
        "type": "function",
        "name": "plan_schedule",
        "description": "Checks schedule conflicts, protects sleep_window, estimates duration from history and complexity, recommends free slots, and checks deadlines.",
        "parameters": to_function_parameters(PlanScheduleArgs),
    },
    {
        "type": "function",
        "name": "sync_android_alarm_state",
        "description": (
            "Syncs alarm payload to Android (AlarmManager + FullScreenIntent) with TTS kick script and live mic flag."
        ),
        "parameters": to_function_parameters(SyncAndroidAlarmStateArgs)
    },
    {
        "type": "function",
        "name": "search_memory",
        "description": (
            "Searches cold episodic_logs (pgvector) when past context outside active tasks is needed."
        ),
        "parameters": to_function_parameters(SearchMemoryArgs)
    },
    {
        "type": "function",
        "name": "manage_ideas",
        "description": "Saves ('save') or searches/lists ('list') thoughts in owner's Ideas inbox.",
        "parameters": to_function_parameters(ManageIdeasArgs),
    },
    {
        "type": "function",
        "name": "list_schedule",
        "description": "Lists tasks and recurring routines across any multi-day date range beyond 36h.",
        "parameters": to_function_parameters(ListScheduleArgs),
    },
    {
        "type": "function",
        "name": "lookup_place_info",
        "description": "Proactively check Google Maps opening hours, weekend/holiday schedule, and address before any off-site visit/errand (even if user didn't ask).",
        "parameters": to_function_parameters(LookupPlaceInfoArgs),
    },
    {
        "type": "function",
        "name": "search_web",
        "description": "Searches live web via Google Search for hours, special windows, prices, transit, or facts.",
        "parameters": to_function_parameters(SearchWebArgs),
    },
    {
        "type": "function",
        "name": "read_webpage",
        "description": "Fetches and reads text from an explicit public http/https webpage URL.",
        "parameters": to_function_parameters(ReadWebpageArgs),
    },
    {
        "type": "function",
        "name": "plan_commute",
        "description": "Proactively plan walk+JR Sakaori-Kofu trains, free windows, and weather for any off-site visit/errand (even if user didn't mention transit); returns leave_at_iso, total_trip_min, note & location.",
        "parameters": to_function_parameters(PlanCommuteArgs),
    },
    {
        "type": "function",
        "name": "manage_saved_place",
        "description": "Saves, lists, or deletes owner's places ('дом', 'кампус') and walk times.",
        "parameters": to_function_parameters(ManageSavedPlaceArgs),
    },
    {
        "type": "function",
        "name": "manage_finance",
        "description": (
            "Logs expenses/income ('log', incl. receipt photos), shows budget summary ('summary'), "
            "sets monthly limit/currency ('set_limit'), or fixes/deletes entries ('update'/'delete')."
        ),
        "parameters": to_function_parameters(ManageFinanceArgs),
    },
]


# Private P-12a tools; these do not grant the question flow task-dispatcher capabilities.
class WeatherQuery(BaseModel):
    city: str | None = Field(default=None, max_length=120, description="City name; keep the explicitly requested city. Put an explicit country in country_code, not in the city string.")
    country_code: str | None = Field(default=None, pattern=r"^[A-Z]{2}$", description="ISO country code when the user explicitly named a country; never infer from timezone.")
    day: Literal["today", "tomorrow"] = "tomorrow"


class RouteRequest(BaseModel):
    kind: Literal["action", "study_exam", "study_routine"]


QUESTION_TOOL_DECLARATIONS = [
    {"type": "function", "name": "lookup_weather", "description": "Fresh daily weather for an explicitly named city; clarify missing/ambiguous location.",
     "parameters": to_function_parameters(WeatherQuery)},
    {"type": "function", "name": "route_request", "description": "Return an action/exam/homework request to the task orchestrator; does not execute it.",
     "parameters": to_function_parameters(RouteRequest)},
]
