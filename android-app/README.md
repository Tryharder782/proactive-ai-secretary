# Secretary Android — Android 17 (API 37) Assistant & Escalation Client

Native Kotlin + Jetpack Compose client for **Proactive AI Secretary**, targeting **Android 17 (API 37)** (`AGP 9.2.1`, `Kotlin 2.2.10`, `Gradle 9.4.1`).

## Key Capabilities

- **Power Button Digital Assistant (`VoiceInteractionService`):** Holds the system Assistant role (`ProactiveVoiceInteractionService` + `ProactivePowerButtonSession`), opens an instant drag-to-fullscreen Compose overlay with silent STT dictation (`VoiceDictationResolver` + `DictationBeepSuppressor`), editable keyboard composer, `"Спросить об экране"` multimodal screenshot capture with Incognito blackout detection, and Markdown rendering (`MarkdownParser` + `ReplySpeaker`).
- **Android 17 System Agent Integration (`androidx.appfunctions` + KSP):** Exposes `schedule_smart_task`, `reschedule_freeform`, `delegate_homework`, and `start_exam_prep` through `BaseProactiveMcpAppFunctionService`.
- **Escalation & Hard Lock (`FullScreenLockActivity`):** Persisted `AlarmManager.setAlarmClock` escalation ladder (`soft_push` → `voice_nag` → `fullscreen_lock`) with generation-fenced WAV TTS kicks and live voice bargaining over `/ws/v1/live-voice` (`gemini-3.8-live`). Exits strictly on server-confirmed `reschedule_task` (`fallback_action`) or study sprint completion.
- **120Hz Plan Timeline & 3 Switchable UI Styles (`TodayTasksScreen.kt`):** Clean decluttered Plan tab separating ordinary tasks from recurring routines, continuous timeline rail with traveling beacon animation (`DayTimelineBlock`), flat lazy future items (`StaticTimelineEntryRow`) tuned for 120Hz scrolling, pull-to-refresh, on-demand `TasksHistorySheet` for completed/missed items, deadline confirmation modal, and live style switching across `Обсидиан`, `Фокус`, and `Бумага` (`AssistantThemeTokens`).

## Setup & Build

1. Create ignored `android-app/local.properties`:
   ```properties
   sdk.dir=C:/Users/<user>/AppData/Local/Android/Sdk
   DEBUG_BACKEND_BASE_URL=http://10.0.2.2:8000
   DEVICE_API_TOKEN=your_device_token_here
   ```
2. Build & run unit tests:
   ```powershell
   .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
   ```
