"""Regression checks for B-03: API compatibility and application-scoped resources."""

import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, Mock
from uuid import UUID

import httpx
import pytest
from starlette.requests import Request
from starlette.websockets import WebSocket

from app import main
from app.api import internal
from app.config import Settings
from app.runtime import get_db, get_runtime


def test_openapi_preserves_baseline_except_documented_contract_changes() -> None:
    baseline = json.loads((Path(__file__).parent / "fixtures" / "openapi_b03.json").read_text(encoding="utf-8"))
    # B-12 deliberately removes client identity and adds bearer security on each REST operation.
    for name in ("VoiceTurnRequest", "SubagentTurnRequest"):
        schema = baseline["components"]["schemas"][name]
        del schema["properties"]["user_id"]
        schema["required"].remove("user_id")
        schema["additionalProperties"] = False
    baseline["components"]["securitySchemes"] = {"HTTPBearer": {"type": "http", "scheme": "bearer"}}
    for path in baseline["paths"].values():
        for operation in path.values():
            operation["security"] = [{"HTTPBearer": []}]
    baseline["paths"]["/internal/cron/nightly-archivist/{user_id}"]["post"]["description"] = (
        "Manually run the latest due local day; shares deduplication with the scheduler."
    )
    actual = main.create_app().openapi()
    question_route = actual["paths"].pop("/api/v1/assistant/question")["post"]
    assert question_route["security"] == [{"HTTPBearer": []}]
    question_schema = actual["components"]["schemas"].pop("QuestionRequest")
    assert question_schema["additionalProperties"] is False
    assert question_schema["properties"]["question"]["maxLength"] == 2000
    assert {"image_base64", "image_mime_type", "attachments"} <= set(question_schema["properties"])
    turn_attachment_schema = actual["components"]["schemas"].pop("TurnAttachmentRequest")
    assert turn_attachment_schema["additionalProperties"] is False
    assert set(turn_attachment_schema["required"]) == {"data_base64", "mime_type"}
    live_image_path = actual["paths"].pop("/api/v1/live-voice/{session_id}/image")
    assert live_image_path["post"]["security"] == [{"HTTPBearer": []}]
    assert live_image_path["delete"]["security"] == [{"HTTPBearer": []}]
    live_image_schema = actual["components"]["schemas"].pop("LiveSessionImageRequest")
    assert live_image_schema["additionalProperties"] is False
    assert set(live_image_schema["required"]) == {"image_base64", "image_mime_type"}
    voice_req = actual["components"]["schemas"]["VoiceTurnRequest"]
    for field in ("image_base64", "image_mime_type", "attachments", "synthesize_reply_audio"):
        assert field in voice_req["properties"]
        voice_req["properties"].pop(field)
    voice_trigger = voice_req["properties"]["trigger_source"]
    assert {"text_input", "assist_overlay"} <= set(voice_trigger["enum"])
    voice_trigger["enum"] = [v for v in voice_trigger["enum"] if v not in {"text_input", "assist_overlay"}]
    voice_req["properties"]["voice_transcript"].pop("default", None)
    voice_req["properties"]["voice_transcript"]["description"] = baseline["components"]["schemas"]["VoiceTurnRequest"][
        "properties"
    ]["voice_transcript"]["description"]
    if "required" not in voice_req:
        voice_req["required"] = ["voice_transcript"]
    answer_schema = actual["components"]["schemas"].pop("QuestionResponse")
    assert set(answer_schema["required"]) == {"route", "answer", "model", "weather", "usage"}
    stop_route = actual["paths"].pop("/api/v1/timers/{task_id}/stop")["post"]
    assert stop_route["security"] == [{"HTTPBearer": []}]
    stopped_schema = actual["components"]["schemas"].pop("TimerCancellation")
    assert set(stopped_schema["required"]) == {"task_id", "end_reason"}
    actual["components"]["schemas"].pop("TimerStopRequest")
    cancellations = actual["components"]["schemas"]["VoiceTurnResponse"]["properties"].pop("timer_cancellations")
    assert cancellations["type"] == "array"
    directive_list = actual["components"]["schemas"]["VoiceTurnResponse"]["properties"].pop("alarm_directives")
    assert directive_list["type"] == "array"
    timer_field = actual["components"]["schemas"]["AndroidAlarmDirective"]["properties"].pop("timer_seconds")
    assert timer_field["anyOf"][0] == {"type": "integer", "maximum": 14400, "minimum": 1}
    category_field = actual["components"]["schemas"]["AndroidAlarmDirective"]["properties"].pop("category")
    assert category_field["anyOf"][0] == {"type": "string"}
    assert actual["components"]["schemas"]["AndroidAlarmDirective"]["properties"].pop("duration_min")["type"] == "integer"
    assert actual["components"]["schemas"]["AndroidAlarmDirective"]["properties"].pop("has_deadline")["type"] == "boolean"
    assert actual["components"]["schemas"]["AndroidAlarmDirective"]["properties"].pop("task_status")["type"] == "string"
    health = actual["paths"].pop("/healthz")["get"]
    assert "security" not in health
    artifact = actual["paths"].pop("/api/v1/tasks/{task_id}/artifact")["get"]
    assert artifact["security"] == [{"HTTPBearer": []}]
    assert "text/markdown" in artifact["responses"]["200"]["content"]
    active_study = actual["paths"].pop("/api/v1/subagent/study-session")["get"]
    assert active_study["security"] == [{"HTTPBearer": []}]
    task_study = actual["paths"].pop("/api/v1/subagent/study-session/{task_id}")["get"]
    assert task_study["security"] == [{"HTTPBearer": []}]
    recovery_schema = actual["components"]["schemas"].pop("StudySessionRecoveryResponse")
    assert set(recovery_schema["required"]) == {"task_id", "status"}
    materials_route = actual["paths"].pop("/api/v1/study-materials")
    assert materials_route["get"]["security"] == [{"HTTPBearer": []}]
    assert materials_route["post"]["security"] == [{"HTTPBearer": []}]
    upsert_schema = actual["components"]["schemas"].pop("StudyMaterialUpsertRequest")
    assert set(upsert_schema["required"]) == {"subject_tag", "title", "content"}
    material_schema = actual["components"]["schemas"].pop("StudyMaterialResponse")
    assert set(material_schema["required"]) == {
        "id",
        "subject_tag",
        "title",
        "char_count",
        "token_estimate",
        "cache_eligible",
        "created_at_iso",
    }
    list_schema = actual["components"]["schemas"].pop("StudyMaterialListResponse")
    assert "items" in list_schema["properties"]
    today_route = actual["paths"].pop("/api/v1/tasks/today")["get"]
    assert today_route["security"] == [{"HTTPBearer": []}]
    excuse_schema = actual["components"]["schemas"].pop("TaskExcuseEntry")
    assert "excuse" in excuse_schema["properties"]
    today_item_schema = actual["components"]["schemas"].pop("TodayTaskItem")
    assert set(today_item_schema["required"]) == {
        "id",
        "title",
        "category",
        "status",
        "scheduled_at_local_iso",
        "duration_min",
        "escalation_level",
    }
    today_resp_schema = actual["components"]["schemas"].pop("TodayTasksResponse")
    assert set(today_resp_schema["required"]) == {"timezone", "current_resistance_level"}
    overview_route = actual["paths"].pop("/api/v1/tasks/overview")["get"]
    assert overview_route["security"] == [{"HTTPBearer": []}]
    overview_item_schema = actual["components"]["schemas"].pop("OverviewTaskItem")
    assert "completed_at_local_iso" in json.dumps(overview_item_schema)
    overview_resp_schema = actual["components"]["schemas"].pop("TasksOverviewResponse")
    assert set(overview_resp_schema["required"]) == {"timezone", "generated_at_local_iso"}
    review_route = actual["paths"].pop("/api/v1/tasks/{task_id}/artifact/review")["post"]
    assert review_route["security"] == [{"HTTPBearer": []}]
    review_schema = actual["components"]["schemas"].pop("HomeworkReviewResponse")
    assert set(review_schema["required"]) == {"task_id"}
    diag_client_route = actual["paths"].pop("/api/v1/diagnostics/client-events")["post"]
    assert diag_client_route["security"] == [{"HTTPBearer": []}]
    diag_internal_route = actual["paths"].pop("/internal/diagnostics/recent")["get"]
    assert diag_internal_route["security"] == [{"HTTPBearer": []}]
    client_diag_req = actual["components"]["schemas"].pop("ClientDiagnosticEventRequest")
    assert set(client_diag_req["required"]) == {"source", "code", "message"}
    actual["components"]["schemas"].pop("ClientDiagnosticEventAck")
    actual["components"]["schemas"].pop("DiagnosticsSnapshotResponse")
    status_route = actual["paths"].pop("/api/v1/system/status")["get"]
    assert status_route["security"] == [{"HTTPBearer": []}]
    actual["components"]["schemas"].pop("SystemStatusResponse")
    actual["components"]["schemas"].pop("BuildInfo")
    persona_route = actual["paths"].pop("/api/v1/persona")
    assert persona_route["get"]["security"] == [{"HTTPBearer": []}]
    assert persona_route["put"]["security"] == [{"HTTPBearer": []}]
    persona_update = actual["components"]["schemas"].pop("PersonaUpdateRequest")
    assert persona_update["additionalProperties"] is False
    for schema_name in (
        "PersonaProfileResponse",
        "UserPersonaState",
        "IdentitySummary",
        "PriorityMatrix",
        "DailyRoutine",
        "EnergyAndProcrastinationPatterns",
        "ExcuseTriggerRule",
        "NudgePreferences",
    ):
        actual["components"]["schemas"].pop(schema_name)
    complete_route = actual["paths"].pop("/api/v1/tasks/{task_id}/complete")["post"]
    assert complete_route["security"] == [{"HTTPBearer": []}]
    start_route = actual["paths"].pop("/api/v1/tasks/{task_id}/start")["post"]
    assert start_route["security"] == [{"HTTPBearer": []}]
    snooze_route = actual["paths"].pop("/api/v1/tasks/{task_id}/snooze")["post"]
    assert snooze_route["security"] == [{"HTTPBearer": []}]
    patch_route = actual["paths"].pop("/api/v1/tasks/{task_id}")["patch"]
    assert patch_route["security"] == [{"HTTPBearer": []}]
    cancel_route = actual["paths"].pop("/api/v1/tasks/{task_id}/cancel")["post"]
    assert cancel_route["security"] == [{"HTTPBearer": []}]
    for schema_name in (
        "CompleteTaskRequest",
        "StartTaskRequest",
        "SnoozeTaskRequest",
        "UpdateTaskRequest",
        "CancelTaskRequest",
        "TaskLifecycleResponse",
    ):
        actual["components"]["schemas"].pop(schema_name)
    plan_route = actual["paths"].pop("/api/v1/schedule/plan")["get"]
    assert plan_route["security"] == [{"HTTPBearer": []}]
    for schema_name in (
        "SchedulePlanResponse",
        "ScheduleConflictItem",
        "ScheduleSlotSuggestion",
        "DelegationCandidateItem",
        "TaskCategoryEnum",
        "BriefingTaskItem",
        "ScheduleBriefingResponse",
        "RecurringAnchorItem",
        "SeedAnchorsResponse",
    ):
        actual["components"]["schemas"].pop(schema_name)
    briefing_route = actual["paths"].pop("/api/v1/schedule/briefing")["get"]
    assert briefing_route["security"] == [{"HTTPBearer": []}]
    anchors_route = actual["paths"].pop("/api/v1/schedule/anchors")["get"]
    assert anchors_route["security"] == [{"HTTPBearer": []}]
    seed_anchors_route = actual["paths"].pop("/api/v1/schedule/anchors/seed-default")["post"]
    assert seed_anchors_route["security"] == [{"HTTPBearer": []}]
    ideas_route = actual["paths"].pop("/api/v1/ideas")
    assert ideas_route["get"]["security"] == [{"HTTPBearer": []}]
    assert ideas_route["post"]["security"] == [{"HTTPBearer": []}]
    idea_item_route = actual["paths"].pop("/api/v1/ideas/{idea_id}")
    assert idea_item_route["patch"]["security"] == [{"HTTPBearer": []}]
    assert idea_item_route["delete"]["security"] == [{"HTTPBearer": []}]
    for schema_name in (
        "IdeaCreateRequest",
        "IdeaUpdateRequest",
        "IdeaItem",
        "IdeasListResponse",
        "IdeaDeleteResponse",
    ):
        actual["components"]["schemas"].pop(schema_name)
    places_route = actual["paths"].pop("/api/v1/places")
    assert places_route["get"]["security"] == [{"HTTPBearer": []}]
    assert places_route["post"]["security"] == [{"HTTPBearer": []}]
    place_item_route = actual["paths"].pop("/api/v1/places/{place_id}")
    assert place_item_route["delete"]["security"] == [{"HTTPBearer": []}]
    commute_route = actual["paths"].pop("/api/v1/commute/plan")["post"]
    assert commute_route["security"] == [{"HTTPBearer": []}]
    for schema_name in (
        "SavedPlaceUpsertRequest",
        "SavedPlaceItem",
        "SavedPlacesListResponse",
        "SavedPlaceDeleteResponse",
        "CommutePlanRequest",
    ):
        actual["components"]["schemas"].pop(schema_name)
    analytics_summary_route = actual["paths"].pop("/api/v1/analytics/usage/summary")["get"]
    assert analytics_summary_route["security"] == [{"HTTPBearer": []}]
    analytics_history_route = actual["paths"].pop("/api/v1/analytics/usage/history")["get"]
    assert analytics_history_route["security"] == [{"HTTPBearer": []}]
    analytics_turns_route = actual["paths"].pop("/api/v1/analytics/usage/turns")["get"]
    assert analytics_turns_route["security"] == [{"HTTPBearer": []}]
    app_usage_sync_route = actual["paths"].pop("/api/v1/analytics/app-usage/sync")["post"]
    assert app_usage_sync_route["security"] == [{"HTTPBearer": []}]
    app_usage_summary_route = actual["paths"].pop("/api/v1/analytics/app-usage/summary")["get"]
    assert app_usage_summary_route["security"] == [{"HTTPBearer": []}]
    app_usage_delete_route = actual["paths"].pop("/api/v1/analytics/app-usage")["delete"]
    assert app_usage_delete_route["security"] == [{"HTTPBearer": []}]
    tester_report_route = actual["paths"].pop("/internal/testers/{user_id}/report")["get"]
    assert tester_report_route["security"] == [{"HTTPBearer": []}]
    finance_overview_route = actual["paths"].pop("/api/v1/finance/overview")["get"]
    assert finance_overview_route["security"] == [{"HTTPBearer": []}]
    finance_tx_create_route = actual["paths"].pop("/api/v1/finance/transactions")["post"]
    assert finance_tx_create_route["security"] == [{"HTTPBearer": []}]
    finance_tx_item_route = actual["paths"].pop("/api/v1/finance/transactions/{tx_id}")
    assert finance_tx_item_route["patch"]["security"] == [{"HTTPBearer": []}]
    assert finance_tx_item_route["delete"]["security"] == [{"HTTPBearer": []}]
    finance_settings_route = actual["paths"].pop("/api/v1/finance/settings")
    assert finance_settings_route["get"]["security"] == [{"HTTPBearer": []}]
    assert finance_settings_route["put"]["security"] == [{"HTTPBearer": []}]
    app_update_route = actual["paths"].pop("/api/v1/system/app-update")["get"]
    assert app_update_route["security"] == [{"HTTPBearer": []}]
    app_update_apk_route = actual["paths"].pop("/api/v1/system/app-update/apk")["get"]
    assert app_update_apk_route["security"] == [{"HTTPBearer": []}]
    app_release_upload_route = actual["paths"].pop("/internal/app-releases/android")["put"]
    assert app_release_upload_route["security"] == [{"HTTPBearer": []}]
    for schema_name in (
        "AppUpdateInfoResponse",
        "UsageKpiSummary",
        "UsagePeriodTotal",
        "UsageTimeBucket",
        "UsageBreakdownItem",
        "UsageToolBreakdownItem",
        "UsageAnalyticsSummaryResponse",
        "UsageToolDetail",
        "UsageEventItem",
        "UsageHistoryResponse",
        "UsageTurnItem",
        "UsageTurnsResponse",
        "AppUsageBucketInput",
        "AppUsageSyncRequest",
        "AppUsageSyncResponse",
        "AppUsageDeleteResponse",
        "AppUsageKpiSummary",
        "AppUsageTimeBucket",
        "AppUsageHourProfile",
        "AppUsageAppBreakdown",
        "AppUsageCategoryBreakdown",
        "AppUsageSummaryResponse",
        "TesterReportResponse",
        "FinanceSettingsResponse",
        "FinanceSettingsUpdateRequest",
        "FinanceTransactionCreateRequest",
        "FinanceTransactionUpdateRequest",
        "FinanceCategoryBreakdownItem",
        "FinanceTransactionItem",
        "FinanceOverviewResponse",
        "FinanceDeleteResponse",
    ):
        actual["components"]["schemas"].pop(schema_name)
    subagent_model_prop = actual["components"]["schemas"]["ActiveSubagentSession"]["properties"]["model"]
    assert subagent_model_prop["default"] == "gemini-4-hydrogen"
    subagent_model_prop["default"] = "gemini-4-argon"
    assert actual == baseline


async def test_two_apps_keep_independent_resources_and_dependencies(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    first, second = main.create_app(), main.create_app()
    pools = [SimpleNamespace(close=AsyncMock()), SimpleNamespace(close=AsyncMock())]
    clients = [object(), object()]
    settings = [
        Settings(
            _env_file=None,
            gemini_api_key="test-first",
            database_url="postgresql://first/db",
            internal_api_token="test-internal-token",
            archivist_enabled=False,
            homework_recovery_enabled=False,
            artifact_cleanup_enabled=False,
        ),
        Settings(
            _env_file=None,
            gemini_api_key="test-second",
            database_url="postgresql://second/db",
            internal_api_token="test-internal-token",
            archivist_enabled=False,
            homework_recovery_enabled=False,
            artifact_cleanup_enabled=False,
        ),
    ]
    pool_factory = AsyncMock(side_effect=pools)
    client_factory = Mock(side_effect=clients)
    monkeypatch.setattr(main, "Settings", Mock(side_effect=settings))
    monkeypatch.setattr(main.asyncpg, "create_pool", pool_factory)
    monkeypatch.setattr(main.genai, "Client", client_factory)
    worker = AsyncMock(return_value={"status": "skipped_no_activity"})
    monkeypatch.setattr(internal, "run_nightly_archivist_consolidation", worker)

    async with first.router.lifespan_context(first), second.router.lifespan_context(second):
        assert first.state.runtime is not second.state.runtime
        for index, app in enumerate((first, second)):
            runtime = app.state.runtime
            assert runtime.settings is settings[index]
            assert runtime.db_pool is pools[index]
            assert runtime.genai_client is clients[index]
            assert get_runtime(Request({"type": "http", "app": app})) is runtime
            assert get_runtime(WebSocket({"type": "websocket", "app": app}, AsyncMock(), AsyncMock())) is runtime
            assert await get_db(runtime) is pools[index]
            async with httpx.AsyncClient(
                transport=httpx.ASGITransport(app=app),
                base_url="http://test",
                headers={"Authorization": "Bearer test-internal-token"},
            ) as client:
                response = await client.post("/internal/cron/nightly-archivist/00000000-0000-0000-0000-000000000001")
            assert response.status_code == 200
            assert response.json() == {"status": "skipped_no_activity"}
            worker.assert_awaited_with(UUID("00000000-0000-0000-0000-000000000001"), state=runtime)

    for pool in pools:
        pool.close.assert_awaited_once()
