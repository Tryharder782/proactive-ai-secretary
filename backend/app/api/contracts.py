from typing import Any, Dict, List, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, PrivateAttr, field_validator, model_validator

from app.build_info import BuildInfo
from app.config import MODEL_SUBAGENT_TUTOR
from app.schemas.attachments import ImageMimeType, MAX_IMAGE_BASE64_CHARS, validate_image_attachment
from app.schemas.persona import UserPersonaState
from app.schemas.tools import EscalationLevelEnum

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
    synthesize_reply_audio: Optional[bool] = Field(
        default=None, description="Override TTS synthesis for text-first turns when False."
    )
    _image_bytes: int = PrivateAttr(default=0)

    @model_validator(mode="after")
    def validate_multimodal_turn(self) -> "VoiceTurnRequest":
        validated_image = validate_image_attachment(self.image_base64, self.image_mime_type)
        if validated_image is not None:
            self.image_base64, self.image_mime_type, self._image_bytes = validated_image  # type: ignore[assignment]
        cleaned = self.voice_transcript.strip()
        if not cleaned and validated_image is None:
            raise ValueError("voice_transcript must not be empty without an attached image")
        self.voice_transcript = cleaned or "Посмотри на прикреплённое изображение и помоги с задачей."
        return self

    def validated_image(self) -> tuple[str, str] | None:
        if self.image_base64 and self.image_mime_type:
            return (self.image_base64, self.image_mime_type)
        return None

    def image_byte_count(self) -> int:
        return self._image_bytes


class AndroidAlarmDirective(BaseModel):
    task_id: str
    trigger_at_epoch_ms: int
    escalation_level: EscalationLevelEnum
    tts_kick_script: str
    tts_audio_base64: Optional[str] = None
    auto_open_live_mic: bool = True
    timer_seconds: Optional[int] = Field(default=None, ge=1, le=14400)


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
    status: Literal["pending", "in_progress", "snoozed", "delegated", "completed", "failed_abandoned"]
    scheduled_at_local_iso: str
    deadline_local_iso: Optional[str] = None
    duration_min: int
    escalation_level: EscalationLevelEnum
    snooze_count: int = 0
    excuse_history: List[TaskExcuseEntry] = Field(default_factory=list)
    fallback_action: Optional[str] = None
    delegatable_to_ai: bool = False
    homework_ready: bool = False


class TodayTasksResponse(BaseModel):
    timezone: str
    current_resistance_level: int
    tasks: List[TodayTaskItem] = Field(default_factory=list)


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



