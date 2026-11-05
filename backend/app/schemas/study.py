"""Validated tutor reports; model output never supplies default completion or mastery."""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field


class StudyMasteryReport(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True, str_strip_whitespace=True)

    status: Literal["completed"]
    mastery_score: int = Field(ge=0, le=100)
    weak_spots: list[Annotated[str, Field(min_length=1)]]
    summary_for_orchestrator: str = Field(min_length=1)
