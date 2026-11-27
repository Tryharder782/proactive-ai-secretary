# Current checkpoint — 2026-11-27

Read `AGENTS.md`, this file, then the relevant ticket in `BACKLOG.md`. This checkpoint is for a new
agent without the previous chat. Do not restart the old audit or redo completed implementations.
Verify `git status`/`git log` before editing; later commits or a newer deployed revision take precedence.
Keep this file current at the next handoff.

## Resume here

**Deployed backend `c06909b47547d1a77e21be2ad410579f928065ab` (`P-55`: auto-anchor assistant-created routines in `recurring_schedules`, `every:Nd` day intervals `1..365` with Russian/English aliases, migration `016_recurring_anchor_intervals.sql`, 7-day Plan projection, unambiguous single-anchor title resolution, and `cancel_series` template cancellation; `rollback-P55-c06909b`) alongside compatible clean debug APK `f6708240c28a0e41bbe8cfed6c485bddfe009ed3` (`P-54`, SHA-256 `DC36503C94BC2E00A1111FE18B89CA3A32C6881254AD35B6CA40E394B7ADECF8`) on `device-serial`, awaiting short owner phone verification (`P-45`–`P-55`) and owner UX choice on exam-day vs prep-day representation.**
`P-14` (`MainActivity` & invocation reopen), `P-43` (voice shifts), and `P-41`/`P-42` (heads-up nudge & Start -> Check-in) are verified on phone (`2026-11-22`).
P-26 (cold API startup deployment readiness) is also eligible (`todo`) when updating the API container.
P-10 is not eligible until P-17 acceptance is done. P-11/P-29 remain open acceptance gates.

- Verified in `cbee370` live GCP rollout (2026-11-22, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `cbee3707d739c8843554ab8cc773b2d48dd0607a` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/live-voice/nonexistent-session/image` POST 401 unauth / 404 authenticated, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` (`3` recommended slots) & `/briefing` (`soft_nudge`) 200 OK, `/api/v1/tasks/overview` 401 unauth / 200 authenticated (`58` tasks, `expired_count=0` after briefing sweep); rollback preserved at `rollback-P48-cbee370` (prior `rollback-P45-fdf725b` retained).
- Verified in `fdf725b` live GCP rollout (2026-11-22, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `fdf725b602f76f2265b5346153677470de0fa755` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/live-voice/nonexistent-session/image` POST 401 unauth / 404 authenticated, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors (`briefing_nudge_mode="soft_nudge"`), `/api/v1/schedule/plan` (`3` recommended slots) & `/briefing` 200 OK; rollback preserved at `rollback-P45-fdf725b` (prior `rollback-P44-a80486d` retained).
- Verified in `a80486d` live GCP rollout (2026-11-22, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `a80486d066e8061e96e092d313e0798c946f555b` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/live-voice/nonexistent-session/image` POST 401 unauth / 404 authenticated, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P44-a80486d` (prior `rollback-P43-996e773` retained).
- Verified in `d08a130` phone batch (`device-serial`, 2026-11-22, owner confirmed + GCP diagnostics):
  - **P-43 & P-41/P-42**: `create_task` (`812ms`) + two `reschedule_task` shifts (`413ms`, `38ms`) + `plan_schedule` (`427ms`) succeeded (`is_error=False`, zero `tool_rejected`), heads-up nudge and Start/Check-in verified by owner.
  - **P-14 (`done`)**: 3 `main_opened` launches logged straight to `start_screen="assistant_home"`, `core_setup_complete=true`, `entered_home_before=true`, `granted_count=7/7`.
  - **P-13 text+screenshot**: `assist_screenshot_attached` (`720x1600`, `182236` bytes) -> `assistant_question_completed` (`route="answer"`, `has_image=true`). Raw Markdown + non-vision Live turn diagnosed and fixed in `a80486d` (`ADR-072`).

- Verified in `996e773` live GCP rollout (2026-11-18, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `996e77384e6193532ac825227e6cdeb77abe27b4` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P43-996e773` (prior `rollback-P42-47f6ee6` retained).
- Verified in `47f6ee6` live GCP rollout (2026-11-18, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `47f6ee60f93ad867b383adc6cbba6febeed8e5a4` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P42-47f6ee6` (prior `rollback-P41-3558a66` retained).
- Verified in `3558a66` live GCP rollout (2026-11-18, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `3558a66676534139566d9e324a539f28b450f8ee` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P41-3558a66` (prior `rollback-P40-1d9979c` retained).
- Verified in `1d9979c` live GCP rollout (2026-11-16, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `1d9979c01b0c337ec209a1929208f8267e0464af` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P40-1d9979c` (prior `rollback-P39-1ddf02e` retained).
- Verified in `1ddf02e` live GCP rollout (2026-11-16, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `1ddf02e2b47ff3943127aad7d71b345af70d8ee4` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK (briefing actively surfaces open `23:59` `Закончить ассайнмент по риск-менеджменту` alert); rollback preserved at `rollback-P39-1ddf02e` (prior `rollback-P38-a916f20` retained).
- Verified in `a916f20` live GCP rollout (2026-11-16, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `a916f20bd3f64c2955f0711c7c839ae4b0404265` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P38-a916f20` (prior `rollback-P37-51a806b` retained).
- Verified in `51a806b` live GCP rollout (2026-11-16, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `51a806b4221a3e657182e29d4e4fe0e3d7bd91a6` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P37-51a806b` (prior `rollback-P36-fe48998` retained).
- Verified in `fe48998` live GCP rollout (2026-11-14, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `fe489981e7eba754627f0f1128cfbfe0c5c77f0a` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P36-fe48998` (prior `rollback-P35-275e709` retained).
- Verified in `275e709` live GCP rollout (2026-11-14, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `275e7093d3988d0d49047dae9a33a03f450d72f9` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P35-275e709` (prior `rollback-P30-2705435` retained).
- Verified in `2705435` live GCP rollout (2026-11-13, no model generation):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `2705435a18f5e1f9646191ce25301dd27a4bdf5d` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` 401 unauth / 401 device token / 200 internal token, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-P30-2705435`.
- Verified in `52f5537` live GCP + phone batch (`device-serial`, owner confirmed + diagnostics inspected):
  - **External API**: `/healthz` 200, `/api/v1/system/status` = `52f5537f264c81212a5ddb164017328435dcb51b`, `/api/v1/persona` = `Алекс`, `/api/v1/schedule/anchors` = `9` anchors, `/api/v1/schedule/plan` & `/briefing` 200 OK; rollback preserved at `rollback-Phase7-52f5537`.
  - **Phone voice & UI batch**: `8` observed turns (`0` interrupted, `0` failed; `socket_to_provider_ready` p50 `463ms`, `provider_eos_notice_to_first_render` p50 `1422ms`, `first_received_to_first_render` p50 `169ms`). `plan_schedule` (Mon anchors + evening free window `11ms`, sleep-window guard for `01:00` Project `5ms` with no `01:00` task created), `create_task` daily `Растяжка` at `22:00` (`127ms`), and `complete_task` (`122ms`, `10m`) all succeeded (`is_error=False`) and auto-materialized `2026-11-14T22:00+09:00` (`recurrence_rule=daily`). `GET /api/v1/tasks/today` & `/briefing` 200 OK from phone.
- Earlier verified in `d88a56d` live GCP + phone batch (`device-serial`): **P-12 (`done`)**, Incognito blackout notice & close/reopen state reset, voice interruption (`speech_start` -> `response_interrupted`).
- Verified in `3e78f56` live GCP deployment (`P-50`, `2026-11-27`): migration `015_task_checkin_and_anchor_identity.sql` applied cleanly (`checksum e94bd67df8d0474e5caf586d2b4a52dde8824ca0fcb4a3253949df7739ce3a0f`), `10` poisoned future recurring clones deleted from `proactive_ai_db` (`rollback-P50-3e78f56` + `pre_deploy_db.sql.gz` preserved), `/healthz` `200`, `/api/v1/system/status` = `3e78f5673d4d3d53baf9fdc555f5a5c139209226` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` `401` unauth / `200` internal token, and `/api/v1/tasks/overview?days_back=1&days_ahead=7` returning zero future duplicates across `2026-11-27`–`2026-12-03` with `Экзамен: Labor Economics` intact.
- Verified in `0028c75` live GCP deployment (`P-51`, `2026-11-27`): prod `.env` updated so `model_orchestrator == model_subagent_tutor == model_archivist_lite == 'gemini-4-hydrogen'` (preserving `gemini-3.8-live`, `gemini-3.8-flash-tts`, `gemini-embedding-001`), rollback preserved at `/home/deploy/rollback-P51-0028c75` (with `chmod 600` `.env`, `pre_deploy_db.sql.gz`, and prior image `sha256:76cbe5c1b1cf325d1bc0a142a60c8b7ea4a3d3320eb52015b5f9942cbb9754a7`), `proactive_ai_api` healthy, `/healthz` `200`, `/api/v1/system/status` = `0028c75fe93a4ef7eb8832d479358e46124b1c39` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` `200`.
- Verified in `c06909b` live GCP deployment (`P-55`, `2026-11-27`): rollback preserved at `/home/deploy/rollback-P55-c06909b` (`pre_deploy_db.sql.gz`, `.env` `chmod 600`, prior `0028c75` image ID & source), `016_recurring_anchor_intervals.sql` applied cleanly (`proactive_ai_api` `healthy`), external `/healthz` `200`, `/api/v1/system/status` = `c06909b47547d1a77e21be2ad410579f928065ab` (`google_genai_version=2.34.0`), `/internal/diagnostics/recent` `401` unauth / `401` device token / `200` internal token, `/api/v1/schedule/anchors` = `11` anchors (9 seeded + promoted `Проверка проектных заявок` `daily` `20:00` `anchor=2026-11-27` + `Вынести мусор` `wed,sun` `21:00` `anchor=2026-11-29`), and `/api/v1/tasks/overview?days_back=1&days_ahead=7` (`200`) returning `Проверка проектных заявок` across all 7 days (`2026-11-27`..`2026-12-03`) and `Вынести мусор` on `2026-11-29` + `2026-12-02` with zero duplicates.
- Remaining `P-13`/`P-45`–`P-55` gate: owner phone verification on `device-serial` (`f670824` APK + `c06909b` API) for `P-55` 7-day recurring/interval routine creation & series cancellation, `P-54` 120Hz Plan scroll smoothness and absence of phantom top shimmer, `P-53` decluttered headers/pull-to-refresh/`TasksHistorySheet`/controls, `P-52` timeline rail + traveling beacon animations, `P-51` single-hop `gemini-4-hydrogen` latency, `P-50` `"Начал"` timing, 3 UI styles, Power Button dictation, drag-to-fullscreen sheet, `"Спросить об экране"`, and Markdown + `"Озвучить"` — plus owner decision on exam-day (Thursday) vs prep-day (Wednesday) UX design.

## Verified application/deployment state

| Item | Current verified value |
|---|---|
| Deployed GCP API revision | `c06909b47547d1a77e21be2ad410579f928065ab` (`P-55`; rollback `/home/deploy/rollback-P55-c06909b`, prior `rollback-P51-0028c75` retained) |
| Latest release commit | `P-55` (`c06909b47547d1a77e21be2ad410579f928065ab` + checkpoint commit) |
| Installed APK source revision on `device-serial` | `f6708240c28a0e41bbe8cfed6c485bddfe009ed3` (`P-54`, `SOURCE_DIRTY=false`, unchanged & compatible with `P-55`, `android-app/app/build/outputs/apk/debug/app-debug.apk`) |
| APK SHA-256 (`f670824`) | `DC36503C94BC2E00A1111FE18B89CA3A32C6881254AD35B6CA40E394B7ADECF8` |
| Signing certificate SHA-256 | `<debug-signing-cert-sha256>` |
| Phone | Android 16 test device (`device-serial`), Android 16 / API 36 |
| SDK | `google-genai==2.34.0` |
| Public API | `https://api.example.com` |
| Branch/workspace | `feat/desktop-app`, `E:\Projects for myself\assistant secretary` |

Phone data (`firstInstallTime=2026-11-08 01:29:39`, `lastUpdateTime=2026-11-27 03:45:50`), `RECORD_AUDIO`, and `POST_NOTIFICATIONS` were preserved across `adb install -r` (on-device `sha256sum`: `dc36503c94bc2e00a1111fe18b89ca3a32c6881254ad35b6ca40e394b7adecf8` verified; `dumpsys gfxinfo` reset). No background job or partially executed command is being handed off.

Latest backend checks (`P-55`, `c06909b`): Ruff clean (`All checks passed!`), `python -m scripts.check_token_budget` within all size guards (`prompt_char_div_4=1832 <= 1850`, `full_char_div_4=5191 <= 5650`), non-DB `pytest -q` **459 passed, 145 skipped** (local Docker Postgres stopped; migration `016` and live 7-day recurring materialization verified directly on production Postgres).
Latest Android verification (`P-54`, `f670824` — Android untouched in `P-55`): `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon --console=plain` succeeded (`BUILD SUCCESSFUL`, **187 passed, 0 failed, 0 skipped** across `24` JUnit files). Live owner verification of `P-45`–`P-55` remains pending.
Earlier native/platform tests are in the session log; do not repeat them for unchanged code.
One minimal provider setup accepted the new input-ASR fields; no audio/generation input was sent.
Subsequent real phone questions verified the normal city/food behavior. The app is **not declared beta**.

## What works, with limits

- Voice opens from the owner's assistant gesture. Early permission/visibility-gated local PCM capture
  preserves the initial phrase while the provider connects (P-22). Transmission waits for provider ready.
- The system-bound voice service owns microphone foreground access. Phone `not silenced` capture,
  complete heard reply and release on close were verified (P-24/P-23).
- Ordinary questions use the separate read-only Flash Interactions flow through shared `answer_question`
  dispatch, REST and Android AppFunction. Neutral answers no longer impose study discipline.
- Weather uses Open-Meteo with explicit city, user-local date, source/retrieval metadata and honest
  unavailable/ambiguous handling. Cyrillic spelling fallback/canonical names and conservative administrative
  duplicate handling resolve Kofu/Yamanashi; source and phone acceptance are P-27 done.
- Timers have typed seconds/identity, local expiry signal, cancellation receipts and durable stop sync.
  Owner previously confirmed named/unnamed cancellation and background 30s ringing + notification stop.
  Broader edge cases and notification-body opening remain in P-10/P-15/P-16/P-17/P-21. Their implementation
  is present; `todo` headers often retain physical acceptance, not missing code.

## Latest owner feedback and remaining gates

- Before the hint fix: Kofu became Офу/Тофу/Гофу; a new journal then captured a Polish weather sentence
  and mixed-script Коofu. This is observed ASR output, not a reason to replace words with a guessed city.
- Current input setup prefers `ru-RU`, with only the owner's explicitly supplied `Кофу` / `Kofu`
  vocabulary. These are SDK-supported ASR hints, not a hard language lock, default location or string rewrite.
- Latest owner response to Kofu-weather / tofu-food test: **«нормалды»**. Journal confirms the full Russian
  Kofu/Japan weather question, an additional standalone Кофу clarification, and «Что такое тофу?».
  Food was not replaced with a city. Ordinary sky explanation was also confirmed helpful/neutral.
- P-29 remains `doing`: spelling/correction and broader repeatability have not been verified.
- P-11 remains `doing`: quiet/noisy repeatability, real acoustic end-to-heard distributions and an agreed
  budget are unmeasured. Latest two non-interrupted **provider EOS-notice-to-render** proxies: 743/6286ms;
  earlier attempts reached 10–12s. These are small diagnostic samples, not acoustic EOS or stable p95.
  The handoff reader subsequently sees five turn groups (one interrupted), three response proxies with
  median 2559ms/max 6286ms and one manual-button proxy 2983ms. These extra numeric records do not add
  a new owner acceptance statement or an acoustic measurement.
- P-12 is `done` (`d88a56d` live phone + telemetry verified: neutral ordinary answers, explicit-city Kofu weather via MET Norway fallback, and missing-city clarification without timezone guessing).
- P-13 text/screenshot input and P-14 normal home/fallback invocation are deployed/installed on `d88a56d` (`doing` pending explicit HTTP text/screenshot submit and `MainActivity`/fallback home verification; Incognito blackout and close/reopen reset are already verified). P-18 detailed token/USD history is a requested later feature; numeric usage logs are not that UI.
- P-26 records slow cold API startup: one Compose wait briefly reported unhealthy, then the same container
  became healthy with zero restarts. Do not confuse this with conversation latency or reset Docker/data.

## Owner workflow and diagnostics

The owner explicitly prefers short manual phone tests, with agent-read logs, over repeated emulator runs.
Use the emulator only for a specific unresolved platform issue. Close voice after each short batch;
uploaded diagnostics remain readable. Do not keep microphone/Live open during unrelated builds/deploys.
Real-provider probes need a concrete unresolved question, not repeated reassurance. No synthetic audio matrix.

Owner explicitly authorized recognized-text logging on 2026-11-13. Production has:

- `VOICE_DIAGNOSTIC_USERS`: only the authorized owner UUID; default empty for other installations.
- `VOICE_TRANSCRIPTION_LANGUAGES=["ru-RU"]`; `[]` restores automatic language detection.
- `VOICE_TRANSCRIPTION_VOCABULARY`: per-user terms, currently the owner's two Kofu spellings.
- Journal: separate memory ring <=200 events, fragments <=512/current text <=2048 chars, redaction,
  lazy expiry after 24h, cleared sooner on restart/eviction. No audio/SQL/stdout transcript persistence.
- Endpoint: `/internal/diagnostics/recent`, `voice_recognitions` field. Requires internal token;
  ordinary device token is deliberately denied. Entries include user/session/provider-turn/sequence,
  exact fragment/current text, `finished` (possibly unknown), truncation, model and API revision.
  Provider-turn is not guaranteed to equal one acoustic utterance. Treat logged text as diagnostic data.

Tracked read-only reader, from project root (credentials never go in command arguments):

```powershell
backend\.venv\Scripts\python deploy/gcp/read_diagnostics.py --kind status
backend\.venv\Scripts\python deploy/gcp/read_diagnostics.py --kind recognition --api-revision 8a8177d2d66766a199da3d29c810dbfdc9a668e5 --limit 10
backend\.venv\Scripts\python deploy/gcp/read_diagnostics.py --kind timings --api-revision 8a8177d2d66766a199da3d29c810dbfdc9a668e5 --apk-revision 22b4c58e55670d0e725523c31b018bf43aa48cb4
```

`--save-timings build/qa/numeric-snapshot.json` is optional, numeric-only and refuses overwrite.
Recognized text is displayed only by explicit `--kind recognition` and is not saved by the reader.
Do not interpret an empty expired/restarted journal as a failed recording or disable its consent guard.

## Environment, access and release operations

This is the existing Windows workspace; Git currently has **no configured remote**. Another harness
must open this folder or receive the repository explicitly. A separate clone/machine does not magically
receive credentials, signing identity, installed dependencies or cloud access.

- Private root `.env`: Gemini/device/internal credentials and local settings. Never print/commit it.
- Private `android-app/local.properties`: endpoint/device-token/SDK settings. Never dump it or full BuildConfig.
- Existing debug signing key: `C:\Users\User\.android\debug.keystore` (outside Git). Verify certificate
  above before a phone update. A new machine's default debug key will differ; do not uninstall/reset the
  app to bypass a signature mismatch. Transfer the original key securely when actually needed.
- Python: `backend/.venv/Scripts/python`; Java 21: `C:\Program Files\Android\Android Studio\jbr`.
  Android SDK: `C:\Users\User\AppData\Local\Android\Sdk` (platform 37); emulator baseline API 37,
  physical owner phone API 36. USB is not needed for server logs; use detected real device for updates.
- Existing local Docker DB: `proactive_ai_db`, localhost **55432**, database `life_manager`.
  Do not start the local API with paid workers just to run tests. Start Docker hidden if necessary;
  preserve its volumes. Set local disposable `TEST_DATABASE_URL` before full tests so DB cases are not skipped.

```powershell
cd backend
.venv\Scripts\python -m ruff check .
$env:TEST_DATABASE_URL='postgresql://postgres:postgres@127.0.0.1:55432/life_manager'
.venv\Scripts\python -m pytest -q
```

Android builds only for relevant changes: set JAVA_HOME to the JBR above, then `gradlew.bat assembleDebug`
from `android-app/`; use targeted JVM tests. Do not run connected tests against the owner's physical phone.

GCP target (existing authorization/session may need refresh in the new harness):

| Setting | Value |
|---|---|
| Project / zone | `utility-realm-512516-f8` / `us-west1-b` |
| VM | `instance-20261107-142734` |
| gcloud PowerShell | `C:\tools\Google cloud CLI(for SDK for gemini cli)\google-cloud-sdk\bin\gcloud.ps1` |
| Deployment / Compose project | `/home/deploy/assistant-secretary` / `assistant-secretary` |
| API / DB containers | `proactive_ai_api` / `proactive_ai_db` |
| Artifact volume | `assistant-secretary_artifacts` |
| Transfer staging | `/home/User/` (SSH default user `User`, sudo used for deployment) |

Follow `deploy/gcp/RELEASE.md`: clean committed archive, expected-current-revision guard, private
source/image/database rollback, API-only replacement, then external health/auth/version verification.
Recent rollback directories follow `rollback-P29-8a8177d` and earlier release tags. Preserve production
`.env`, its private backups and existing named volumes. Never copy local credentials over production.
ASR/logging flags are already enabled; do not re-enable for other users without consent.

Ignored `build/release-P*` and `build/qa-P*` contain local archives/APKs/manifests/one-off probes and
old helpers. They are optional evidence on this machine, **not tracked prerequisites** for another agent.
Use the tracked reader/runbook above when these files are absent. Signing keys/secrets must travel securely,
never in Git or a public workspace archive. No new provider/account/install is needed merely to resume here.

Read `docs/sdk-reference/google-genai-interactions.md` before SDK edits; installed 2.34.0 and verified
provider behavior take precedence over an agent's older model/API knowledge. Relevant recent decisions:
ADR-055/056 (capture/playback), ADR-057 (mic foreground), ADR-058 (Flash/weather), ADR-059 (ASR consent),
ADR-060 (language/vocabulary), ADR-062 (weather/blackout/state), ADR-063 (P-35 Live VAD & split-task deduplication). All application changes are committed; no implementation is stranded in chat.
