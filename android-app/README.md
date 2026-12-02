# Secretary Android — Android 17 (API 37) Assistant & Escalation Client

Native Kotlin + Jetpack Compose client for **Proactive AI Secretary**, targeting **Android 17 (API 37)** (`AGP 9.2.1`, `Kotlin 2.2.10`, `Gradle 9.4.1`).

## Key Capabilities

- **Power Button Digital Assistant & Overlay (`VoiceInteractionService`):** Holds the system Assistant role (`ProactiveVoiceInteractionService` + `ProactivePowerButtonSession`), opens a drag-to-fullscreen OLED Focus overlay (`SOFT_INPUT_ADJUST_NOTHING` IME-safe) with silent pauseable hybrid STT dictation + typing (`VoiceDraftComposer`, `DictationBeepSuppressor`), `"Спросить об экране"` screenshot capture with Incognito blackout detection, and seamless picker handoff (`AssistOverlayHandoff`) to `QuickAssistOverlayActivity`.
- **Multi-Attachment Composer (`AttachmentEncoder.kt`):** Attach up to 4 custom photos, `%PDF-` files, client-side ZIP-guarded `.docx` XML text extractions, and UTF-8 text/Markdown/CSV/JSON files alongside screen captures inside both overlays and Home (`AssistantComposerCard`).
- **Focus OLED 5-Tab Navigation:** `Фокус` (home spotlight + assistant composer), `План` (120Hz timeline rail separating tasks vs. routines, clickable `TaskDetailSheet` with manual rescheduling and on-device `TaskAttachmentStore` media notes), `Идеи` (`IdeasScreen` + `IdeaEditorSheet`), `Бюджет` (`FinanceWalletScreen` Personal Wallet with multi-currency FX & category pace bar), and `Пульт` (permissions, **Сервер и маршрутизация**, **Расход ИИ / API**, opt-in **Экранное время**, and **Обновление приложения** OTA installer).
- **Adaptive `PC -> GCP` Routing (`AdaptiveBackendRouter.kt`):** Sub-2s PC health probing with `45s` failure cooldown and automatic cloud failover for queries, pre-connect mutations, and Live WebSockets, while pinning OTA APK checks/downloads to the cloud endpoint.
- **Android 17 System Agent Integration (`androidx.appfunctions` + KSP):** Exposes core scheduling, reschedule, homework/exam, idea, commute, place, and finance tools through `BaseProactiveMcpAppFunctionService`.
- **Escalation & Hard Lock (`FullScreenLockActivity`):** Persisted `AlarmManager.setAlarmClock` escalation (`soft_push` -> `voice_nag` -> `fullscreen_lock`) with orphan alarm pruning (`TodayTaskAlarmSync`), token-switch alarm purge, generation-fenced TTS kicks, live voice bargaining (`gemini-3.8-live`), custom `1..240` min snooze, and automatic lock release when server tasks close or expire.

## Setup & Build

1. Create ignored `android-app/local.properties`:
   ```properties
   sdk.dir=C:/Users/<user>/AppData/Local/Android/Sdk
   DEBUG_BACKEND_BASE_URL=http://10.0.2.2:8000
   DEVICE_API_TOKEN=your_device_token_here
   # Optional for release builds & adaptive PC primary routing:
   # RELEASE_BACKEND_BASE_URL=https://your-gcp-domain.example.com
   # PC_BACKEND_BASE_URL=https://your-pc.ts.net
   ```
2. Build & run unit tests:
   ```powershell
   .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain
   ```
3. Optional universal tokenless OTA APK (`-PuniversalOta=true`):
   ```powershell
   ..\deploy\gcp\publish_apk.ps1 -VersionCode 7 -VersionName "2026.11.7" -BaseUrl "https://your-gcp-domain.example.com"
   ```
