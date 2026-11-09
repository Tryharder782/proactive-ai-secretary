# Beta readiness audit — 2026-11-10

Scope: review changes after `901c2eb` through `ca8e1bf`, check the configured public backend read-only,
and trace the owner's reported voice/timer/general-question/text/screenshot experience. No production
code, deployment, task data or model configuration was changed. No Gemini calls were made.

## Progress since the previous Codex session

There are 11 commits touching 85 files (about 6,386 added / 259 removed lines). They add:

- A-13: queued and stale full-screen interventions.
- A-14: study session/report recovery.
- P-01/P-02: static-token owner decision and per-user timezones.
- P-03/P-04/P-05: text material ingestion, Today tasks and homework draft review.
- P-06: production Compose/Caddy/GCP bootstrap configuration.
- SDK pin, P-07 and P-08: diagnostics and voice/timer changes.

These are substantive implementation improvements. They do not establish that the installed phone app,
deployed image and real Gemini voice path pass the owner's basic assistant scenarios together.

## Confirmed findings

### P-09: deployed API differs from the checked-out source

Read-only requests to the release endpoint configured in ignored local.properties returned:

| Check | Result |
|---|---|
| GET /healthz | 200, status=ok |
| GET /api/v1/tasks/today with configured device credential | 200 |
| GET /internal/diagnostics/recent with configured internal credential | 404 |
| Public OpenAPI paths | 10 routes; both P-07 diagnostic routes absent |

The deployed schema contains the earlier study/material/task/review routes, but lacks
`/internal/diagnostics/recent` and `/api/v1/diagnostics/client-events`, which current main.py registers.
Tracked Caddy configuration proxies all paths. An outdated image or a different deployed backend is the
leading explanation; the deployed Git SHA and SDK version are not exposed, so an exact revision was not
established. P-08 deployment cannot be assumed from a local commit. The unchanged API version string
`2026.11.1` cannot distinguish these builds. healthz verifies PostgreSQL connectivity, not Gemini voice.

### P-10: timer contract and device success reporting are incomplete

- `backend/app/schemas/tools.py:36` advertises integer duration_min >= 5. P-08 dispatch accepts 1-4
  by temporarily replacing the value with 5 and bypassing validation afterward. The model still sees
  the old minimum. The new three-minute test supplies an argument disallowed by the advertised schema.
- `backend/app/services/tools.py:118` identifies timers by a keyword in the task title. A countdown
  intent has no explicit typed representation and no seconds field.
- Local AsyncMock probes of dispatch (no DB/model access) produced:

| Input | Result |
|---|---|
| title="Таймер на 30 секунд", duration_min=1, aware current time | accepted; timer_seconds=60 |
| title="Таймер", duration_min=1, naive current time | invalid_arguments; no repository write |
| title="Перерыв", duration_min=1, aware current time | task accepted; timer_seconds=null |

The naive-time error follows comparison of a naive scheduled datetime with aware now. The seconds case
is a deterministic contract probe, not a claim about which arguments the real model chose on the phone.
- create_task leaves ToolOutcome.alarm_directive unset. Android's new TaskCreated device handling is
  in the Live path; REST/AppFunctions still depend on a separate sync tool call to obtain a directive.
- `LiveToolHandler.startSystemClockTimer:77` swallows activity-launch exceptions. The overlay still
  reports "Таймер запущен (Часы + будильник)" from timerSeconds alone. There is no Clock execution receipt.
  A created database task, a persisted reminder and a native countdown must have distinct truthful receipts.

### P-11: end-of-speech responsiveness has no end-to-end acceptance evidence

- P-08 sets a 400 ms provider VAD silence window; this does not measure end-of-speech to audible reply.
- finishUserTurn sends audio_stream_end while ManagedLiveAudio continues to send microphone PCM.
  It does not implement a complete push-to-talk or pause/resume boundary.
- Both client event and playback channels were raised to 512 packets. That adds buffering capacity,
  not a measured latency guarantee; accumulated playback can remain delayed.
- Backend accepts the app WebSocket before loading state and establishing the provider session. The
  client publishes CONNECTED after its app-server upgrade, without a provider-ready acknowledgment.
- include_thoughts=False suppresses returned thought content; it does not itself specify a zero thinking
  budget or prove lower reasoning latency.
- Error telemetry does not provide the needed speech-end, provider-ready, tool execution, first-audio
  and actual playback timestamps. No connected Android device was available during this audit, so the
  exact recognition error, VAD delay, acoustic behavior and physical-phone latency were not measured.

### P-12: ordinary Flash questions and fresh weather are not wired into the assistant UI

Voice session opens /ws/v1/live-voice and the configured Live model directly. The Flash Interactions
endpoint exists, but the overlay has no ordinary question input/routing path into it. Live receives
build_orchestrator_system_prompt, whose role is an aggressive anti-procrastination task dispatcher with
two/three-sentence output constraints. Neither ordinary factual questions nor current weather have a
dedicated product flow. The six declared tools do not include weather or web grounding.

### P-13: text and screenshot inputs are absent

PowerButtonVoiceOverlaySheet has text display and buttons, but no editable question field or image
attachment action. ProactivePowerButtonSession does not implement onHandleScreenshot/onHandleAssist.
The custom Live wire contract accepts audio bytes and two control messages, not screenshot payloads.
The text material share target is not a screenshot conversation feature. Android does provide an assist
screenshot callback subject to availability/settings/protected-screen restrictions; the feature needs
an actual capture, preview/consent and multimodal request path.

### P-14: fallback invocation still opens setup

Manifest declares QuickAssistOverlayActivity for ACTION_ASSIST and VOICE_COMMAND. Its implementation
renders setup instructions and opens MainActivity; it does not start a conversation. MainActivity also
defaults to the permission/setup checklist. A phone using that entry route will not get the working
VoiceInteractionSession overlay. The actual entry route on the owner's phone was not observed here.

## Why this differs from Gemini Assistant

The repository implements an anti-procrastination task application with a Live voice transport. The
owner expects a usable general assistant: responsive input, reliable device commands, grounded ordinary
answers, text and screen context. Several of those flows were outside the closed backlog entirely.
Google's app integrates its model with device assistance, connected apps and screen actions. An API
model alone does not provide these product integrations. This does not excuse failures of the timer
and voice scenarios already promised by this project.

The development acceptance criteria emphasized compilation, mocked contracts, safety races and individual
features. Those tests remain valuable, but there was no release gate requiring a real phone, installed
APK identity, deployed server identity and supported end-user scenarios to work together. Previous
ticket-count-based beta estimates were too optimistic, including the earlier Codex estimates.

## Verification and limits

- Ruff passes. Current backend run: 297 passed, 125 skipped; database integration was not run against a
  configured TEST_DATABASE_URL. These are not 422 passing tests.
- assembleDebug passes; a forced JVM test rerun passes all 86 tests. Device/real microphone tests were not run
  because adb reported no connected devices.
- Cloud checks were GET-only. No deployment/restart, task mutation or model request was performed.
- This is a focused readiness audit, not an exhaustive security/data correctness review of all 85 changed files.

## Next work

P-09 through P-14 in BACKLOG.md record the gaps. First establish which app/server revisions are running,
then fix truthful timer execution and measured voice responsiveness. Add the missing Flash/weather and
text/screenshot flows, then accept the beta using real owner scenarios rather than remaining-ticket counts.

Sources: [Google device assistance](https://support.google.com/gemini/answer/15235441?hl=ru),
[Google screen actions](https://support.google.com/gemini/answer/15850607),
[Android assist session](https://developer.android.com/reference/android/service/voice/VoiceInteractionSession),
[Live API reference](https://ai.google.dev/api/live),
[ThinkingConfig semantics](https://firebase.google.com/docs/reference/js/ai.thinkingconfig).
