from typing import Any, Dict, List, Literal, Optional, Self
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, field_validator, model_validator

from app.build_info import BuildInfo
from app.config import MODEL_SUBAGENT_TUTOR
from app.schemas.attachments import (
    ImageMimeType,
    MAX_ATTACHMENTS_PER_TURN,
    MAX_IMAGE_BASE64_CHARS,
    TurnAttachmentRequest,
    ValidatedAttachment,
    validate_turn_attachments,
)
from app.schemas.persona import UserPersonaState
from app.schemas.tools import EscalationLevelEnum, normalize_date_only_iso
from app.services.recurrence import normalize_recurrence_rule

MAX_STUDY_MATERIAL_CHARS = 200_000
IMPLICIT_CACHE_MIN_TOKENS = 1024


def normalize_material_header(value: str, *, field_name: str, max_len: int) -> str:
    cleaned = " ".join(value.split())
    if not cleaned:
        raise ValueError(f"{field_name} must not be empty")
    if len(cleaned) > max_len:
        raise ValueError(f"{field_name} exceeds maximum length of {max_len} characters")
    return cleaned


def canonicalize_study_material_content(value: str) -> str:
    """Normalize line endings and trailing whitespace so prefix caching is byte-deterministic."""
    normalized_lines = [line.rstrip() for line in value.replace("\r\n", "\n").replace("\r", "\n").split("\n")]
    cleaned = "\n".join(normalized_lines).strip()
    if not cleaned:
        raise ValueError("content must not be empty")
    if len(cleaned) > MAX_STUDY_MATERIAL_CHARS:
        raise ValueError(f"content exceeds maximum length of {MAX_STUDY_MATERIAL_CHARS} characters")
    return cleaned


# =============================================================================
# 2. REQUEST / RESPONSE CONTRACTS FOR ANDROID 17 CLIENT
# =============================================================================


class VoiceTurnRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    voice_transcript: str = Field(default="", description="Recognized speech, typed request, or quick reply from user.")
    trigger_source: Literal["power_button", "alarm_negotiation", "quick_tile", "text_input", "assist_overlay"] = "power_button"
    previous_interaction_id: Optional[str] = Field(
        default=None, description="Server-side session ID from Interactions API if continuing a multi-turn bargain."
    )
    force_deep_planning: bool = Field(
        default=False, description="If True, upgrades gemini-3.8-flash thinking_level from 'low' to 'high'."
    )
    image_base64: Optional[str] = Field(default=None, max_length=MAX_IMAGE_BASE64_CHARS)
    image_mime_type: Optional[ImageMimeType] = None
    attachments: Optional[List[TurnAttachmentRequest]] = Field(default=None, max_length=MAX_ATTACHMENTS_PER_TURN)
    synthesize_reply_audio: Optional[bool] = Field(
        default=None, description="Override TTS synthesis for text-first turns when False."
    )
    _image_bytes: int = PrivateAttr(default=0)
    _validated_attachments: tuple[ValidatedAttachment, ...] = PrivateAttr(default=())

    @model_validator(mode="after")
    def validate_multimodal_turn(self) -> "VoiceTurnRequest":
        merged = validate_turn_attachments(self.image_base64, self.image_mime_type, self.attachments)
        if self.image_base64 is not None and self.image_mime_type is not None and merged:
            first = merged[0]
            self.image_base64 = first.data_base64
            self.image_mime_type = first.mime_type  # type: ignore[assignment]
            self._image_bytes = first.byte_count
        self._validated_attachments = merged
        cleaned = self.voice_transcript.strip()
        if not cleaned and not merged:
            raise ValueError("voice_transcript must not be empty without an attachment")
        if cleaned:
            self.voice_transcript = cleaned
        elif len(merged) == 1 and merged[0].is_image:
            self.voice_transcript = "Посмотри на прикреплённое изображение и помоги с задачей."
        else:
            self.voice_transcript = "Посмотри на прикреплённые вложения и помоги с задачей."
        return self

    def validated_attachments(self) -> tuple[ValidatedAttachment, ...]:
        return self._validated_attachments

    def validated_image(self) -> tuple[str, str] | None:
        if self.image_base64 and self.image_mime_type:
            return (self.image_base64, self.image_mime_type)
        first_image = next((item for item in self._validated_attachments if item.is_image), None)
        if first_image is not None:
            return (first_image.data_base64, first_image.mime_type)
        return None

    def image_byte_count(self) -> int:
        if self._image_bytes:
            return self._image_bytes
        return sum(item.byte_count for item in self._validated_attachments if item.is_image)

    def attachment_byte_count(self) -> int:
        return sum(item.byte_count for item in self._validated_attachments)


class AndroidAlarmDirective(BaseModel):
    task_id: str
    trigger_at_epoch_ms: int
    escalation_level: EscalationLevelEnum
    tts_kick_script: str
    tts_audio_base64: Optional[str] = None
    auto_open_live_mic: bool = True
    timer_seconds: Optional[int] = Field(default=None, ge=1, le=14400)
    category: Optional[str] = None
    duration_min: int = Field(default=45, ge=1, le=480)
    has_deadline: bool = False
    task_status: str = "pending"


class TimerCancellation(BaseModel):
    task_id: UUID
    end_reason: Literal["cancelled", "elapsed"]


class TimerStopRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    reason: Literal["cancelled", "elapsed"] = "cancelled"


class ActiveSubagentSession(BaseModel):
    subagent_interaction_id: str
    task_id: str
    model: str = MODEL_SUBAGENT_TUTOR
    opening_question: str
    time_limit_min: int


class VoiceTurnResponse(BaseModel):
    interaction_id: str = Field(
        ..., description="New Interactions API ID to pass as previous_interaction_id if dialogue continues."
    )
    spoken_reply: str = Field(..., description="Short, punchy voice response for the user.")
    tts_audio_base64: Optional[str] = Field(default=None, description="Synthesized audio from gemini-3.8-flash-tts.")
    executed_actions: List[Dict[str, Any]] = Field(default_factory=list)
    alarm_directive: Optional[AndroidAlarmDirective] = None
    alarm_directives: List[AndroidAlarmDirective] = Field(default_factory=list)
    timer_cancellations: List[TimerCancellation] = Field(default_factory=list)
    subagent_session: Optional[ActiveSubagentSession] = None


class SubagentTurnRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    task_id: UUID
    subagent_interaction_id: str
    user_answer: str
    finish_sprint: bool = False


class SubagentTurnResponse(BaseModel):
    subagent_interaction_id: str
    tutor_reply: str
    is_completed: bool = False
    final_report: Optional[Dict[str, Any]] = None


class StudySessionRecoveryResponse(BaseModel):
    task_id: str
    status: Literal["in_progress", "completed"]
    subagent_session: Optional[ActiveSubagentSession] = None
    last_answer: str = ""
    deadline_epoch_ms: Optional[int] = None
    remaining_seconds: Optional[int] = None
    is_completed: bool = False
    final_report: Optional[Dict[str, Any]] = None


class StudyMaterialUpsertRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    subject_tag: str = Field(..., min_length=1, max_length=100)
    title: str = Field(..., min_length=1, max_length=255)
    content: str = Field(..., min_length=1, max_length=MAX_STUDY_MATERIAL_CHARS)

    @field_validator("subject_tag")
    @classmethod
    def _validate_subject_tag(cls, value: str) -> str:
        return normalize_material_header(value, field_name="subject_tag", max_len=100)

    @field_validator("title")
    @classmethod
    def _validate_title(cls, value: str) -> str:
        return normalize_material_header(value, field_name="title", max_len=255)

    @field_validator("content")
    @classmethod
    def _validate_content(cls, value: str) -> str:
        return canonicalize_study_material_content(value)


class StudyMaterialResponse(BaseModel):
    id: str
    subject_tag: str
    title: str
    char_count: int
    token_estimate: int
    cache_eligible: bool
    created_at_iso: str


class StudyMaterialListResponse(BaseModel):
    items: List[StudyMaterialResponse] = Field(default_factory=list)


class TaskExcuseEntry(BaseModel):
    timestamp: str = ""
    excuse: str = ""
    new_scheduled_at: str = ""


class TodayTaskItem(BaseModel):
    id: str
    title: str
    category: Literal["study_routine", "study_exam", "project", "life"]
    status: Literal["pending", "in_progress", "snoozed", "delegated", "completed", "cancelled", "failed_abandoned"]
    scheduled_at_local_iso: str
    check_in_at_local_iso: Optional[str] = None
    deadline_local_iso: Optional[str] = None
    duration_min: int
    escalation_level: EscalationLevelEnum
    snooze_count: int = 0
    excuse_history: List[TaskExcuseEntry] = Field(default_factory=list)
    fallback_action: Optional[str] = None
    delegatable_to_ai: bool = False
    homework_ready: bool = False
    recurrence_rule: Optional[str] = None
    notes: Optional[str] = None
    agent_notes: Optional[str] = None
    location: Optional[str] = None
    created_at_local_iso: Optional[str] = None
    completion_note: Optional[str] = None
    actual_duration_min: Optional[int] = None


class OverviewTaskItem(TodayTaskItem):
    completed_at_local_iso: Optional[str] = None


class TodayTasksResponse(BaseModel):
    timezone: str
    current_resistance_level: int
    tasks: List[TodayTaskItem] = Field(default_factory=list)


class TasksOverviewResponse(BaseModel):
    timezone: str
    generated_at_local_iso: str
    expired_count: int = 0
    tasks: List[OverviewTaskItem] = Field(default_factory=list)


class HomeworkReviewResponse(BaseModel):
    task_id: str
    status: Literal["completed"] = "completed"
    reviewed: bool = True


class ClientDiagnosticEventRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    source: str = Field(..., min_length=1, max_length=64)
    level: Literal["info", "warning", "error"] = "error"
    code: str = Field(..., min_length=1, max_length=64)
    message: str = Field(..., min_length=1, max_length=1000)
    details: Optional[str] = Field(default=None, max_length=4000)
    device_info: Optional[str] = Field(default=None, max_length=256)


class ClientDiagnosticEventAck(BaseModel):
    accepted: bool = True


class DiagnosticsSnapshotResponse(BaseModel):
    build: BuildInfo
    server_logs: List[Dict[str, Any]] = Field(default_factory=list)
    client_events: List[Dict[str, Any]] = Field(default_factory=list)
    voice_recognitions: List[Dict[str, Any]] = Field(default_factory=list)
    recent_episodic_logs: List[Dict[str, Any]] = Field(default_factory=list)


class PersonaProfileResponse(BaseModel):
    persona: UserPersonaState
    compact_char_count: int
    updated_at_iso: Optional[str] = None


class PersonaUpdateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    persona: UserPersonaState


class CompleteTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    actual_duration_min: Optional[int] = Field(default=None, ge=1, le=480)
    completion_note: Optional[str] = Field(default=None, max_length=500)


class StartTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    check_in_after_min: Optional[int] = Field(default=None, ge=5, le=180)


class SnoozeTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    minutes: int = Field(default=15, ge=1, le=240)
    reason: Optional[str] = Field(default=None, max_length=200)


class UpdateTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    title: Optional[str] = Field(default=None, min_length=1, max_length=255)
    category: Optional[Literal["study_routine", "study_exam", "project", "life"]] = None
    scheduled_at_iso: Optional[str] = None
    deadline_iso: Optional[str] = None
    clear_deadline: bool = False
    duration_min: Optional[int] = Field(default=None, ge=1, le=240)
    escalation_level: Optional[EscalationLevelEnum] = None
    fallback_action: Optional[str] = Field(default=None, max_length=300)
    clear_fallback_action: bool = False
    recurrence_rule: Optional[str] = Field(default=None, max_length=64)
    notes: Optional[str] = Field(default=None, max_length=4000)
    clear_notes: bool = False

    @model_validator(mode="after")
    def validate_nonempty(self) -> Self:
        if self.title is not None:
            clean_title = " ".join(self.title.split())
            if not clean_title:
                raise ValueError("title must not be empty")
            self.title = clean_title
        if self.notes is not None:
            clean_notes = self.notes.strip()
            if clean_notes:
                self.notes = clean_notes
                self.clear_notes = False
            else:
                self.notes = None
                self.clear_notes = True
        if self.fallback_action is not None:
            clean_fb = self.fallback_action.strip()
            if clean_fb:
                self.fallback_action = clean_fb
                self.clear_fallback_action = False
            else:
                self.fallback_action = None
                self.clear_fallback_action = True
        if self.clear_deadline:
            self.deadline_iso = None
        if self.recurrence_rule is not None:
            self.recurrence_rule = normalize_recurrence_rule(self.recurrence_rule)
        if not any(
            (
                self.title is not None,
                self.category is not None,
                self.scheduled_at_iso is not None,
                self.deadline_iso is not None,
                self.clear_deadline,
                self.duration_min is not None,
                self.escalation_level is not None,
                self.fallback_action is not None,
                self.clear_fallback_action,
                self.recurrence_rule is not None,
                self.notes is not None,
                self.clear_notes,
            )
        ):
            raise ValueError("At least one field to update is required")
        return self


class CancelTaskRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    reason: Optional[str] = Field(default=None, max_length=300)
    cancel_series: bool = False


class TaskLifecycleResponse(BaseModel):
    task_id: str
    title: str
    status: Literal["pending", "in_progress", "snoozed", "delegated", "completed", "cancelled", "failed_abandoned"]
    completed_at_iso: Optional[str] = None
    cancelled_at_iso: Optional[str] = None
    actual_duration_min: Optional[int] = None
    scheduled_at_iso: Optional[str] = None
    check_in_at_iso: Optional[str] = None
    escalation_level: Optional[EscalationLevelEnum] = None
    delegatable_to_ai: Optional[bool] = None
    recurrence_rule: Optional[str] = None
    already_terminal: bool = False
    next_occurrence_id: Optional[str] = None
    next_scheduled_at_iso: Optional[str] = None
    series_cancelled: bool = False
    cancelled_count: Optional[int] = None
    alarm_directive: Optional[AndroidAlarmDirective] = None


class ScheduleConflictItem(BaseModel):
    task_id: str
    title: str
    scheduled_at_iso: str
    duration_min: int


class ScheduleSlotSuggestion(BaseModel):
    start_iso: str
    end_iso: str
    note: str


class DelegationCandidateItem(BaseModel):
    task_id: str
    title: str
    due_iso: str


class SchedulePlanResponse(BaseModel):
    timezone: str
    estimated_duration_min: int
    duration_source: str
    sleep_window: str
    sleep_window_conflict: bool = False
    quiet_window_overlap: bool = False
    conflicts: List[ScheduleConflictItem] = Field(default_factory=list)
    recommended_slots: List[ScheduleSlotSuggestion] = Field(default_factory=list)
    proactive_delegation_candidates: List[DelegationCandidateItem] = Field(default_factory=list)
    briefing: Optional[Dict[str, Any]] = None


class BriefingTaskItem(BaseModel):
    task_id: str
    title: str
    category: str
    status: str
    scheduled_at_local_iso: str
    ends_at_local_iso: str
    duration_min: int
    escalation_level: EscalationLevelEnum
    criticality: Literal["ordinary", "critical"] = "ordinary"
    recurrence_rule: Optional[str] = None


class ScheduleBriefingResponse(BaseModel):
    timezone: str
    generated_at_local_iso: str
    in_quiet_hours: bool = False
    nudge_mode: Literal["quiet", "soft_nudge", "fullscreen_lock"] = "soft_nudge"
    current_task: Optional[BriefingTaskItem] = None
    next_task: Optional[BriefingTaskItem] = None
    free_window_until_next_min: Optional[int] = None
    upcoming_tasks: List[BriefingTaskItem] = Field(default_factory=list)
    delegation_candidates: List[DelegationCandidateItem] = Field(default_factory=list)
    spoken_briefing: str


class RecurringAnchorItem(BaseModel):
    id: str
    title: str
    category: str
    local_start_hhmm: str
    duration_min: int
    recurrence_rule: str
    escalation_level: EscalationLevelEnum
    criticality: Literal["ordinary", "critical"] = "ordinary"
    location: Optional[str] = None
    notes: Optional[str] = None
    anchor_date: Optional[str] = None
    is_active: bool = True


class SeedAnchorsResponse(BaseModel):
    seeded_count: int
    materialized_count: int
    anchors: List[RecurringAnchorItem] = Field(default_factory=list)


class IdeaCreateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str = Field(..., min_length=1, max_length=200)
    body: str = Field(default="", max_length=8000)
    tag: Optional[str] = Field(default=None, max_length=64)
    pinned: bool = False

    @model_validator(mode="after")
    def normalize_fields(self) -> Self:
        clean_title = " ".join(self.title.split())
        if not clean_title:
            raise ValueError("title must not be empty")
        if len(clean_title) > 200:
            raise ValueError("title exceeds maximum length of 200 characters")
        self.title = clean_title
        self.body = self.body.strip()
        if len(self.body) > 8000:
            raise ValueError("body exceeds maximum length of 8000 characters")
        if isinstance(self.tag, str):
            clean_tag = " ".join(self.tag.split())
            if len(clean_tag) > 64:
                raise ValueError("tag exceeds maximum length of 64 characters")
            self.tag = clean_tag or None
        return self


class IdeaUpdateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: Optional[str] = Field(default=None, max_length=200)
    body: Optional[str] = Field(default=None, max_length=8000)
    tag: Optional[str] = Field(default=None, max_length=64)
    clear_tag: bool = False
    pinned: Optional[bool] = None
    archived: Optional[bool] = None

    @model_validator(mode="after")
    def validate_patch(self) -> Self:
        if self.title is not None:
            clean_title = " ".join(self.title.split())
            if not clean_title:
                raise ValueError("title must not be empty")
            if len(clean_title) > 200:
                raise ValueError("title exceeds maximum length of 200 characters")
            self.title = clean_title
        if self.body is not None:
            self.body = self.body.strip()
            if len(self.body) > 8000:
                raise ValueError("body exceeds maximum length of 8000 characters")
        if self.tag is not None:
            clean_tag = " ".join(self.tag.split())
            if len(clean_tag) > 64:
                raise ValueError("tag exceeds maximum length of 64 characters")
            if clean_tag:
                self.tag = clean_tag
                self.clear_tag = False
            else:
                self.tag = None
                self.clear_tag = True
        if not any(
            (
                self.title is not None,
                self.body is not None,
                self.tag is not None,
                self.clear_tag,
                self.pinned is not None,
                self.archived is not None,
            )
        ):
            raise ValueError("At least one field to update is required")
        return self


class IdeaItem(BaseModel):
    id: str
    title: str
    body: str = ""
    tag: Optional[str] = None
    pinned: bool = False
    archived: bool = False
    created_at_iso: str
    updated_at_iso: str


class IdeasListResponse(BaseModel):
    items: List[IdeaItem] = Field(default_factory=list)


class IdeaDeleteResponse(BaseModel):
    id: str
    deleted: bool = True


class SavedPlaceUpsertRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    alias: str = Field(..., min_length=1, max_length=64)
    label: Optional[str] = Field(default=None, max_length=160)
    query: Optional[str] = Field(default=None, max_length=200)
    query_ja: Optional[str] = Field(default=None, max_length=200)
    latitude: Optional[float] = Field(default=None, ge=-90, le=90)
    longitude: Optional[float] = Field(default=None, ge=-180, le=180)
    nearest_station: Optional[Literal["sakaori", "kofu"]] = None
    walk_to_station_min: Optional[int] = Field(default=None, ge=0, le=120)
    is_default_origin: Optional[bool] = None

    @model_validator(mode="after")
    def validate_place_input(self) -> Self:
        clean_alias = " ".join(self.alias.casefold().split())
        if not clean_alias:
            raise ValueError("alias must not be empty")
        if len(clean_alias) > 64:
            raise ValueError("alias exceeds 64 characters")
        self.alias = clean_alias
        has_coords = self.latitude is not None and self.longitude is not None
        has_query = bool((self.query or "").strip() or (self.query_ja or "").strip())
        if not (has_coords or has_query or self.nearest_station is not None):
            raise ValueError("Provide coordinates, query/query_ja, or nearest_station")
        return self


class SavedPlaceItem(BaseModel):
    id: str
    alias: str
    label: str
    query_ja: Optional[str] = None
    latitude: float
    longitude: float
    nearest_station: Optional[str] = None
    walk_to_station_min: Optional[int] = None
    is_default_origin: bool = False
    created_at_iso: str
    updated_at_iso: str


class SavedPlacesListResponse(BaseModel):
    items: List[SavedPlaceItem] = Field(default_factory=list)


class SavedPlaceDeleteResponse(BaseModel):
    id: str
    deleted: bool = True


class CommutePlanRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    destination: str = Field(..., min_length=1, max_length=160)
    destination_query_ja: Optional[str] = Field(default=None, max_length=160)
    origin: Optional[str] = Field(default=None, max_length=160)
    origin_query_ja: Optional[str] = Field(default=None, max_length=160)
    date_iso: Optional[str] = Field(default=None, max_length=40, description="YYYY-MM-DD")
    errand_duration_min: int = Field(default=30, ge=5, le=240)
    round_trip: bool = True
    window_start_iso: Optional[str] = None
    window_end_iso: Optional[str] = None
    include_trains_only: bool = False

    @field_validator("date_iso", mode="before")
    @classmethod
    def _normalize_date(cls, v: Any) -> Any:
        return normalize_date_only_iso(v) if isinstance(v, str) else v


class UsageKpiSummary(BaseModel):
    requests_total: int
    requests_completed: int
    requests_failed: int
    error_rate_pct: Optional[float] = None
    latency_p50_ms: Optional[int] = None
    latency_p95_ms: Optional[int] = None
    latency_avg_ms: Optional[int] = None
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    missing_counter_requests: int = 0
    cache_hit_ratio_pct: Optional[float] = None
    estimated_cost_usd: Optional[float] = None
    cost_completeness: str = "empty"
    unpriced_requests: int = 0


class UsagePeriodTotal(BaseModel):
    requests: int
    errors: int
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    estimated_cost_usd: Optional[float] = None
    cost_completeness: str = "empty"
    unpriced_requests: int = 0


class UsageTimeBucket(BaseModel):
    bucket_start_iso: str
    label: str
    requests: int
    errors: int
    latency_p50_ms: Optional[int] = None
    latency_p95_ms: Optional[int] = None
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    cache_hit_ratio_pct: Optional[float] = None
    estimated_cost_usd: Optional[float] = None
    cost_completeness: str = "empty"


class UsageBreakdownItem(BaseModel):
    key: str
    label: str
    requests: int
    errors: int
    latency_p50_ms: Optional[int] = None
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    estimated_cost_usd: Optional[float] = None
    cost_completeness: str = "empty"
    unpriced_requests: int = 0


class UsageToolBreakdownItem(BaseModel):
    tool: str
    calls: int
    errors: int
    avg_turn_latency_ms: Optional[int] = None


class UsageAnalyticsSummaryResponse(BaseModel):
    timezone: str
    range: str
    start_iso: str
    end_iso: str
    bucket_size: str
    price_version: str
    price_source_url: str
    billing_disclaimer: str
    summary: UsageKpiSummary
    today_total: UsagePeriodTotal
    month_total: UsagePeriodTotal
    buckets: List[UsageTimeBucket]
    by_model: List[UsageBreakdownItem]
    by_purpose: List[UsageBreakdownItem]
    by_tool: List[UsageToolBreakdownItem]


class UsageToolDetail(BaseModel):
    name: str
    status: str
    duration_ms: Optional[int] = None
    args_summary: Optional[str] = None
    result_summary: Optional[str] = None


class UsageEventItem(BaseModel):
    id: str
    created_at_utc: str
    created_at_local: str
    purpose: str
    purpose_label: str
    endpoint: str
    configured_model: str
    reported_model: Optional[str] = None
    modality: str
    outcome: str
    latency_ms: Optional[int] = None
    tools_invoked: List[str] = Field(default_factory=list)
    request_id: Optional[str] = None
    session_id: Optional[str] = None
    round_index: int = 1
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    estimated_cost_usd: Optional[float] = None
    pricing_status: str
    price_version: str
    input_preview: Optional[str] = None
    output_preview: Optional[str] = None
    tool_details: List[UsageToolDetail] = Field(default_factory=list)


class UsageHistoryResponse(BaseModel):
    timezone: str
    start_iso: str
    end_iso: str
    total_count: int
    limit: int
    offset: int
    has_more: bool
    billing_disclaimer: str
    items: List[UsageEventItem]


class UsageTurnItem(BaseModel):
    turn_id: str
    started_at_utc: str
    started_at_local: str
    finished_at_utc: str
    finished_at_local: str
    primary_purpose: str
    primary_purpose_label: str
    endpoint: str
    models: List[str] = Field(default_factory=list)
    modality: str
    outcome: str
    step_count: int
    total_latency_ms: Optional[int] = None
    input_tokens: Optional[int] = None
    cached_tokens: Optional[int] = None
    output_tokens: Optional[int] = None
    missing_counter_steps: int = 0
    estimated_cost_usd: Optional[float] = None
    cost_completeness: str = "empty"
    unpriced_steps: int = 0
    input_preview: Optional[str] = None
    output_preview: Optional[str] = None
    tools_invoked: List[str] = Field(default_factory=list)
    tool_details: List[UsageToolDetail] = Field(default_factory=list)
    steps: List[UsageEventItem] = Field(default_factory=list)


class UsageTurnsResponse(BaseModel):
    timezone: str
    start_iso: str
    end_iso: str
    total_count: int
    limit: int
    offset: int
    has_more: bool
    billing_disclaimer: str
    items: List[UsageTurnItem]


AppUsageCategoryEnum = Literal[
    "social",
    "video",
    "games",
    "productivity",
    "audio",
    "news",
    "maps",
    "browser",
    "other",
]


class AppUsageBucketInput(BaseModel):
    model_config = ConfigDict(extra="forbid")

    bucket_start_utc: str = Field(..., min_length=10, max_length=40)
    package_name: str = Field(..., min_length=1, max_length=160)
    app_label: str = Field(..., min_length=1, max_length=160)
    category: AppUsageCategoryEnum = "other"
    foreground_ms: int = Field(..., ge=0, le=3_600_000)
    launch_count: int = Field(default=0, ge=0, le=5_000)

    @field_validator("bucket_start_utc")
    @classmethod
    def _validate_bucket_hour(cls, value: str) -> str:
        from app.services.app_usage import truncate_utc_hour

        return truncate_utc_hour(value).isoformat(timespec="seconds")

    @field_validator("package_name", "app_label")
    @classmethod
    def _strip_clean(cls, value: str) -> str:
        cleaned = " ".join(value.split())
        if not cleaned:
            raise ValueError("must not be empty")
        return cleaned


class AppUsageSyncRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    buckets: List[AppUsageBucketInput] = Field(default_factory=list, max_length=2000)


class AppUsageSyncResponse(BaseModel):
    accepted_buckets: int
    upserted_rows: int


class AppUsageDeleteResponse(BaseModel):
    deleted_rows: int


class AppUsageKpiSummary(BaseModel):
    total_foreground_ms: int = 0
    daily_avg_ms: int = 0
    total_launches: int = 0
    active_apps_count: int = 0
    night_foreground_ms: int = 0
    peak_hour_local: Optional[int] = None
    top_app_label: Optional[str] = None


class AppUsageTimeBucket(BaseModel):
    bucket_start_iso: str
    label: str
    foreground_ms: int = 0
    launch_count: int = 0


class AppUsageHourProfile(BaseModel):
    hour: int
    label: str
    foreground_ms: int = 0
    launch_count: int = 0


class AppUsageAppBreakdown(BaseModel):
    package_name: str
    app_label: str
    category: str
    category_label: str
    foreground_ms: int = 0
    launch_count: int = 0
    share_pct: float = 0.0
    last_active_local: str


class AppUsageCategoryBreakdown(BaseModel):
    category: str
    category_label: str
    foreground_ms: int = 0
    launch_count: int = 0
    apps_count: int = 0
    share_pct: float = 0.0


class AppUsageSummaryResponse(BaseModel):
    timezone: str
    range: str
    start_iso: str
    end_iso: str
    bucket_size: str
    privacy_notice: str
    summary: AppUsageKpiSummary
    today_total_ms: int = 0
    today_launches: int = 0
    week_total_ms: int = 0
    week_daily_avg_ms: int = 0
    buckets: List[AppUsageTimeBucket]
    hourly_profile: List[AppUsageHourProfile]
    by_app: List[AppUsageAppBreakdown]
    by_category: List[AppUsageCategoryBreakdown]


class TesterReportResponse(BaseModel):
    user_id: str
    range: str
    timezone: str
    generated_at_iso: str
    build: BuildInfo
    persona_name: str
    persona_location: str
    persona_timezone: str
    usage_summary: UsageAnalyticsSummaryResponse
    recent_turns: List[UsageTurnItem] = Field(default_factory=list)
    app_usage_summary: AppUsageSummaryResponse
    client_event_counts: Dict[str, int] = Field(default_factory=dict)
    client_events: List[Dict[str, Any]] = Field(default_factory=list)
    recent_server_logs: List[Dict[str, Any]] = Field(default_factory=list)
    voice_recognitions: List[Dict[str, Any]] = Field(default_factory=list)


class FinanceSettingsResponse(BaseModel):
    base_currency: str
    monthly_spending_limit: Optional[float] = None
    nightly_advice_enabled: bool = False


class FinanceSettingsUpdateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    base_currency: Optional[str] = Field(default=None, min_length=1, max_length=16)
    monthly_spending_limit: Optional[float] = Field(default=None, ge=0, le=100_000_000)
    clear_monthly_limit: bool = False
    nightly_advice_enabled: Optional[bool] = None


class FinanceTransactionCreateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    kind: Literal["debit", "credit"] = "debit"
    category: Optional[str] = Field(default=None, max_length=32)
    title: str = Field(..., min_length=1, max_length=160)
    amount: float = Field(..., gt=0, le=100_000_000)
    currency: Optional[str] = Field(default=None, max_length=16)
    note: Optional[str] = Field(default=None, max_length=1000)
    occurred_at_iso: Optional[str] = Field(default=None, max_length=40)


class FinanceTransactionUpdateRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    kind: Optional[Literal["debit", "credit"]] = None
    category: Optional[str] = Field(default=None, max_length=32)
    title: Optional[str] = Field(default=None, min_length=1, max_length=160)
    amount: Optional[float] = Field(default=None, gt=0, le=100_000_000)
    currency: Optional[str] = Field(default=None, max_length=16)
    note: Optional[str] = Field(default=None, max_length=1000)
    occurred_at_iso: Optional[str] = Field(default=None, max_length=40)


class FinanceCategoryBreakdownItem(BaseModel):
    category: str
    label_ru: str
    amount_base: float
    tx_count: int
    share_pct: float


class FinanceTransactionItem(BaseModel):
    id: str
    kind: Literal["debit", "credit"]
    category: str
    category_label_ru: str
    title: str
    amount: float
    currency: str
    base_amount: float
    base_currency: str
    fx_rate: float
    fx_source: str
    note: str = ""
    source: str = "assistant"
    occurred_at_local_iso: str


class FinanceOverviewResponse(BaseModel):
    timezone: str
    range: Literal["week", "month"]
    period_label_ru: str
    generated_at_local_iso: str
    base_currency: str
    hero_mode: Literal["budget_limit", "net_balance"]
    hero_amount_base: float
    effective_limit_base: Optional[float] = None
    reserved_plans_base: float = 0.0
    total_income_base: float = 0.0
    total_expense_base: float = 0.0
    net_balance_base: float = 0.0
    spent_fraction: Optional[float] = None
    elapsed_fraction: float
    days_left: int
    daily_safe_pace_base: Optional[float] = None
    settings: FinanceSettingsResponse
    expense_categories: List[FinanceCategoryBreakdownItem] = Field(default_factory=list)
    income_categories: List[FinanceCategoryBreakdownItem] = Field(default_factory=list)
    transactions: List[FinanceTransactionItem] = Field(default_factory=list)


class FinanceDeleteResponse(BaseModel):
    id: str
    deleted: bool = True





