"""B-05 regression coverage for schema expansion, parameter semantics and size."""

import json
from typing import Any

import pytest
from pydantic import BaseModel, Field

from app.schemas.function_parameters import to_function_parameters
from app.schemas.tools import (
    ORCHESTRATOR_TOOL_DECLARATIONS,
    AnswerQuestionArgs,
    CancelTaskArgs,
    CancelTimerArgs,
    CompleteTaskArgs,
    CreateTaskArgs,
    EscalationLevelEnum,
    ListScheduleArgs,
    LookupPlaceInfoArgs,
    ManageFinanceArgs,
    ManageIdeasArgs,
    ManageSavedPlaceArgs,
    PlanCommuteArgs,
    PlanScheduleArgs,
    ReadWebpageArgs,
    RescheduleTaskArgs,
    SearchMemoryArgs,
    SearchWebArgs,
    SyncAndroidAlarmStateArgs,
    TaskCategoryEnum,
    UpdatePersonaProfileArgs,
    UpdateTaskArgs,
)

TOOL_MODELS = (
    AnswerQuestionArgs,
    UpdatePersonaProfileArgs,
    CancelTimerArgs,
    CreateTaskArgs,
    RescheduleTaskArgs,
    CompleteTaskArgs,
    UpdateTaskArgs,
    CancelTaskArgs,
    PlanScheduleArgs,
    SyncAndroidAlarmStateArgs,
    SearchMemoryArgs,
    ManageIdeasArgs,
    ListScheduleArgs,
    LookupPlaceInfoArgs,
    SearchWebArgs,
    ReadWebpageArgs,
    PlanCommuteArgs,
    ManageSavedPlaceArgs,
    ManageFinanceArgs,
)


def test_enum_expansion_preserves_title_parameter_and_constraints() -> None:
    schema = to_function_parameters(CreateTaskArgs)
    props = schema["properties"]
    assert "title" not in schema
    assert "title" in props
    assert "title" not in props["title"]
    assert props["title"]["type"] == "string"
    assert props["category"]["enum"] == [category.value for category in TaskCategoryEnum]
    assert props["escalation_level"]["enum"] == [level.value for level in EscalationLevelEnum]
    assert props["escalation_level"]["default"] == "soft_push"
    assert props["duration_min"]["minimum"] == 1
    assert props["duration_min"]["maximum"] == 240
    assert props["duration_min"]["default"] == 45
    assert (
        props["category"]["description"] == CreateTaskArgs.model_json_schema()["properties"]["category"]["description"]
    )
    assert schema["required"] == ["title", "category"]
    assert props["kind"]["enum"] == ["task", "timer"]
    assert props["timer_seconds"]["anyOf"][0] == {"maximum": 14400, "minimum": 1, "type": "integer"}
    assert props["deadline_iso"]["anyOf"] == [{"type": "string"}, {"type": "null"}]


def test_nested_repeated_refs_and_literal_default_data_are_preserved() -> None:
    class Item(BaseModel):
        title: str
        category: TaskCategoryEnum

    class Parameters(BaseModel):
        items: list[Item]
        optional: Item | None = Field(default=None, description="Optional item")
        lookup: dict[str, Item]
        metadata: dict[str, Any] = Field(default={"title": "keep", "nested": {"title": "literal data"}})

    original = Parameters.model_json_schema()
    schema = to_function_parameters(Parameters)
    item = schema["properties"]["items"]["items"]
    assert item["properties"]["title"] == {"type": "string"}
    assert item["properties"]["category"]["enum"] == [category.value for category in TaskCategoryEnum]
    optional = schema["properties"]["optional"]
    assert optional["anyOf"] == [item, {"type": "null"}]
    assert optional["description"] == "Optional item"
    assert schema["properties"]["lookup"]["additionalProperties"] == item
    assert schema["properties"]["metadata"]["default"] == {"title": "keep", "nested": {"title": "literal data"}}
    item["properties"]["title"]["type"] = "changed"
    assert optional["anyOf"][0]["properties"]["title"]["type"] == "string"
    assert Parameters.model_json_schema() == original


def test_recursive_models_fail_with_clear_error() -> None:
    class Recursive(BaseModel):
        child: "Recursive | None" = None

    with pytest.raises(ValueError, match="Recursive function schema reference"):
        to_function_parameters(Recursive)


def test_all_declarations_use_compact_parameters_and_report_size(record_property: Any) -> None:
    originals = []
    for tool, model in zip(ORCHESTRATOR_TOOL_DECLARATIONS, TOOL_MODELS, strict=True):
        assert tool["parameters"] == to_function_parameters(model)
        originals.append({**tool, "parameters": model.model_json_schema()})
    compact = json.dumps(ORCHESTRATOR_TOOL_DECLARATIONS, ensure_ascii=False, separators=(",", ":"))
    original = json.dumps(originals, ensure_ascii=False, separators=(",", ":"))
    size = len(compact.encode("utf-8"))
    record_property("tool_declarations_utf8_bytes", size)
    record_property("tool_declarations_characters", len(compact))
    print(
        f"Tool declarations: {size} UTF-8 bytes / {len(compact)} characters; originally {len(original.encode('utf-8'))} bytes"
    )
    assert size < len(original.encode("utf-8"))
