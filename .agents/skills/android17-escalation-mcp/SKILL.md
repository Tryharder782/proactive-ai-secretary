---
name: android17-escalation-mcp
description: Patterns for modifying the Android 17 (API 37) client: `VoiceInteractionService` power-button overlay, `androidx.appfunctions` MCP tools, `AlarmManager.setAlarmClock`, and `FullScreenLockActivity`. Use whenever editing Kotlin or Manifest files in `android-app/`.
---

# Android 17 Escalation Engine & MCP Skill

## 1. Adding a New Local MCP Tool (`AppFunctions`)
When adding a new tool to the Orchestrator in `backend/app/schemas/tools.py`, also expose it in `ProactiveMcpAppFunctionService` (`PowerButtonAndMcpService.kt`):
1. Annotate the `suspend fun` with `@AppFunction(isEnabledByDefault = true, description = "...")`.
2. First parameter must be `appFunctionContext: AppFunctionContext`.
3. Forward execution to `backendRestClient.sendVoiceTurn(...)` so `alarm_directive` responses automatically arm `EscalationAlarmScheduler`.

## 2. Preserving Un-Swipeable `FullScreenLockActivity` Guarantees
- Never remove `setShowWhenLocked(true)`, `setTurnScreenOn(true)`, or the `OnBackPressedCallback` blocker in `FullScreenLockActivity`.
- Any new exit path from `FullScreenLockActivity` MUST go through `releaseLockAndFinish()` only after either:
  a) `reschedule_task` / `sync_android_alarm_state` succeeded with a locked-in `fallback_action`, OR
  b) `spawn_study_subagent` started or completed an exam sprint.
