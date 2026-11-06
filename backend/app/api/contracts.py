from typing import Any, Dict, List, Literal, Optional
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field

from app.config import MODEL_SUBAGENT_TUTOR
from app.schemas.tools import EscalationLevelEnum


# =============================================================================
# 2. REQUEST / RESPONSE CONTRACTS FOR ANDROID 17 CLIENT
# =============================================================================


class VoiceTurnRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    voice_transcript: str = Field(..., description="Recognized speech or quick voice reply from user.")
    trigger_source: Literal["power_button", "alarm_negotiation", "quick_tile"] = "power_button"
    previous_interaction_id: Optional[str] = Field(
        default=None, description="Server-side session ID from Interactions API if continuing a multi-turn bargain."
    )
    force_deep_planning: bool = Field(
        default=False, description="If True, upgrades gemini-3.8-flash thinking_level from 'low' to 'high'."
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
    interaction_id: str = Field(
        ..., description="New Interactions API ID to pass as previous_interaction_id if dialogue continues."
    )
    spoken_reply: str = Field(..., description="Short, punchy voice response for the user.")
    tts_audio_base64: Optional[str] = Field(default=None, description="Synthesized audio from gemini-3.8-flash-tts.")
    executed_actions: List[Dict[str, Any]] = Field(default_factory=list)
    alarm_directive: Optional[AndroidAlarmDirective] = None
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
