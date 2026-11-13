# Current checkpoint — 2026-11-13

Read `AGENTS.md`, this file, then the relevant ticket in `BACKLOG.md`. This checkpoint is for a new
agent without the previous chat. Do not restart the old audit or redo completed implementations.
Verify `git status`/`git log` before editing; later commits or a newer deployed revision take precedence.
Keep this file current at the next handoff.

## Resume here

**P-25, P-13, and P-14 are implemented and verified locally (`main` workspace); GCP API rollout, debug APK update, and owner phone verification checklist are next.**
P-26 (cold API startup deployment readiness) is also eligible (`todo`) when updating the API container.
P-10 is not eligible until P-17 acceptance is done. P-11/P-12/P-29 are open parent/acceptance work,
not instructions to rewrite their already implemented backend/voice paths.

- P-25 backend changes (`backend/app/api/live.py`, `backend/app/services/usage.py`): only `answer_question`
  runs in an individually cancellable `asyncio.Task`; mutating/receipt/subagent/memory tools retain B-18
  non-abortable execution and commit fences; `UsageMeter` logs `outcome="cancelled"` and keeps issued
  requests/unknown counters without inferring refunds.
- P-13 / P-14 backend + Android + diagnostics changes + `ca6bcd4` phone-batch fixes (`ADR-062`):
  - Backend: `backend/app/schemas/attachments.py` (`1.5 MB` PNG/JPEG/WEBP validation), multimodal `/api/v1/assistant/question` and `/api/v1/orchestrator/voice-turn` (`synthesize_reply_audio` support, zero `messages` history), MET Norway `api.met.no` fallback on Open-Meteo timeout/network errors + anti-`timezone`-city-inference prompt reinforcement, top-level `readonly_aborted_ids` in `tool_cancelled`, non-PII `assistant_question_*`/`orchestrator_turn_completed`/`live_tool_*` events, and `deploy/gcp/read_diagnostics.py --kind events`.
  - Android: `AssistantHomeScreen`, `AssistantComposerCard`, `AssistantTurnCoordinator`, `ImageEncoder`, `ScreenshotBlackoutDetector` (`FLAG_SECURE` blacked-out viewport detection), `LiveActionFormatter`, non-looping setup gating (`OnboardingSettings.isCoreSetupComplete`), interactive `QuickAssistOverlayActivity`, full close/reopen state reset (`openGeneration`), neutral `ReadOnlyCancelled`, active `speech_start` interruption, and client event telemetry.
- Next focus after phone verification of this fixed revision: collect logs (`--kind events`, `--kind timings`, `--kind recognition`), finish `P-13`/`P-14` acceptance, then plan `P-30` UI/UX overhaul and `complete_task` / secretary planning enhancements.

## Verified application/deployment state

| Item | Current verified value |
|---|---|
| Application-code commit / deployed API | `8a8177d2d66766a199da3d29c810dbfdc9a668e5` |
| Last phone-result documentation before this handoff | `91a261a` |
| Installed APK source revision | `22b4c58e55670d0e725523c31b018bf43aa48cb4` |
| APK SHA-256 | `67e775cdcad208d3bc97290a4898f93d49f354bb7ccd101b6cc4eb9edc37f315` |
| Signing certificate SHA-256 | `<debug-signing-cert-sha256>` |
| Phone | Android 16 test device, Android 16 / API 36 |
| SDK | `google-genai==2.34.0` |
| Public API | `https://api.example.com` |
| Branch/workspace | `main`, `E:\Projects for myself\assistant secretary` |

The API/APK difference is intentional: recent fixes are backend-only, with unchanged Android source
and protocol. ADR-059 and `deploy/gcp/RELEASE.md` document retaining the verified client rather than
rebuilding it only for a Git stamp. Phone data, original first-install time and microphone permission
were preserved. No background job or partially executed command is being handed off.

Last application checks: Ruff + **568 backend tests passed**, including real local PostgreSQL.
Latest Android verification: `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin --no-daemon` succeeded with **150 JVM unit tests passed** (0 failures, 0 skipped).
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
- P-12 implementation is shipped; its final phone acceptance record is still open. Do not invent a new
  general-answer/weather subsystem. Review remaining city/source/clarification acceptance instead.
- P-13 text/screenshot input and P-14 normal home/fallback invocation are implemented locally (`doing`), awaiting matched deploy/install and owner physical phone checklist execution. P-18 detailed token/USD history is a requested later feature; numeric usage logs are not that UI.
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
ADR-060 (language/vocabulary). All application changes are committed; no implementation is stranded in chat.
