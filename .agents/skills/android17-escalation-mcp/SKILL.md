---
name: android17-escalation-mcp
description: Patterns for modifying the Android 17 (API 37) client: `VoiceInteractionService` power-button overlay, `androidx.appfunctions` MCP tools, `AlarmManager.setAlarmClock`, Focus-only UI lock, hybrid composer, and `FullScreenLockActivity`. Use whenever editing Kotlin or Manifest files in `android-app/`.
---

# Android 17 Escalation Engine & MCP Skill

## 1. Adding a New Local MCP Tool (`AppFunctions`)
> See `docs/sdk-reference/android-appfunctions.md` for KSP codegen and protected service details.

When adding a new user-invocable tool to the Orchestrator in `backend/app/schemas/tools.py`, expose it in `android-app/app/src/main/java/ai/lifemanager/escalator/mcp/BaseProactiveMcpAppFunctionService.kt`:
1. Annotate the `open suspend fun` with `@AppFunctionDeclaration(isEnabledByDefault = true, description = "...")` (do NOT hand-edit `PowerButtonAndMcpService.kt` or `@AppFunction`).
2. First parameter must be `appFunctionContext: AppFunctionContext`.
3. Forward execution via `backendRestClient` / `dispatchVoiceTurn` so `alarm_directive` responses arm `EscalationAlarmScheduler` and tool feedback stays consistent (`LiveToolAction.kt`, `AssistantTurnCoordinator.kt`).
4. Rebuild `:app:assembleDebug` and verify the new `<id>`/`<functionId>` entries appear in generated `android-app/app/build/generated/ksp/debug/resources/assets/proactive_app_functions.xml`.

## 2. Preserving Un-Swipeable `FullScreenLockActivity` Guarantees
- Never remove `setShowWhenLocked(true)`, `setTurnScreenOn(true)`, or the `OnBackPressedCallback` blocker in `FullScreenLockActivity`.
- Any new exit path from `FullScreenLockActivity` MUST go through `releaseLockAndFinish()` only after either:
  a) `reschedule_task` / `sync_android_alarm_state` succeeded with a locked-in `fallback_action`, OR
  b) `spawn_study_subagent` started or completed an exam sprint.

## 3. Focus-Only UI, Hybrid Draft Composer & Overlay IME Invariants
- **Focus-only UI (`ADR-084`)**: `AppUiStyleStore` locks the UI strictly to `AppUiStyle.FOCUS`, and `SetupScreen` hides Obsidian/Paper pickers. Do not re-enable legacy styles or add style switchers.
- **Hybrid voice/text draft composer (`ADR-085`)**: `VoiceDraftComposer` manages pause/resume/typing state; uninterrupted pure voice auto-submits, while paused or voice+typing drafts require explicit user Send confirmation. Preserve pause/typing/send semantics across `ProactivePowerButtonSession`, `MainActivity` (`AssistantHomeScreen`), and `QuickAssistOverlayActivity`.
- **Overlay IME positioning (`ADR-085`)**: `ProactivePowerButtonSession.applySoftInputMode()` enforces `SOFT_INPUT_ADJUST_NOTHING or SOFT_INPUT_STATE_UNCHANGED` under `EDGE_TO_EDGE_ENFORCED` alongside `SheetExpandLogic.computeOverlayBottomInsetsPx` / `computeOverlayTopInsetPx`. Never revert to `SOFT_INPUT_ADJUST_RESIZE` (causes double-IME pan above Gboard).
