# P-11 voice measurement and remaining acceptance

Implementation verified on 2026-11-11; this is not a phone latency result.

## Compatible rollout

Use `deploy/gcp/RELEASE.md`: commit verified source, deploy API first with rollback retained,
then build/install the same clean revision with the existing certificate and data preserved.
The API's additive `session_ready` and `turn_state` frames are ignored by the previous APK.
The new APK requires `session_ready(protocol=1)` before acquiring the microphone. An old server
without it produces a visible timeout rather than pretending that voice is ready.

## What the numeric trace means

All `voice_timing` details contain only a random connection ID, turn number, event, monotonic
elapsed milliseconds and source. They contain no audio, recognition text or task labels.
The existing diagnostics ring is bounded and best effort: save a snapshot soon after a short batch,
without sharing its unrelated private entries. Missing entries are not successful zero latency.

| Marker | Meaning / limit |
|---|---|
| socket_open / provider_ready | App handshake versus confirmed provider setup received by the client |
| microphone_started | Audio-device start returned; no speech timing inferred |
| manual_input_end | User pressed finish; queued outgoing PCM may precede the EOS frame |
| input_ended, source=provider | Optional provider notification received, after provider endpointing; not the acoustic last syllable |
| recognition_received | First recognition text arrived; not speech end |
| tool_result_received / device_receipt_sent | Server result arrived versus local effect receipt accepted by the socket |
| first_audio_received / first_audio_write | First response PCM arrived versus first native write accepted |
| first_audio_render | Playback head advanced; 20ms polling plus scheduling delay, not confirmation of hearing |
| model_turn_complete / audio_drained | Provider generation finished versus queued/native frames drained |

Automatic-mode turn grouping uses provider activity, recognition and completed model turns.
Interrupted turns are excluded from aggregate latency and must be inspected separately.

## Physical checks still required

1. Verify matching server/APK revisions and the microphone permission on the owner's API 36 phone.
2. Check automatic speech ending and manual finish/resume using short ordinary questions in Russian.
   Confirm that the response is heard and no input continues after manual finish until resume.
3. Repeat in a quiet room and with ordinary background noise. Include a pause within a sentence,
   an interruption during an answer and several turns without closing the overlay. Record mistakes,
   clipped speech and stale audio rather than removing unsuccessful attempts from the results.
4. For a real acoustic end-to-heard-response measurement, use a consented local recording or external
   reference that captures both utterance end and audible output. The numeric trace cannot substitute
   for this. Keep automatic/manual and quiet/noisy samples separate. At least 20 samples per measured
   condition avoids presenting the slowest of a tiny batch as a stable p95; always report n and failures.
5. Agree on the responsiveness budget with the owner after showing the actual distribution. No budget
   or beta-readiness claim has been approved merely by these code changes.

For a saved authorized `/internal/diagnostics/recent?limit=200` snapshot, from `backend/`:

```powershell
.venv\Scripts\python -m scripts.report_voice_latency snapshot.json
```

The offline report never reads credentials or contacts an API. It separates APK/device groups,
reports nearest-rank p50/p95 and n, and leaves unknown measurements null. Its manual-button and
provider-notification intervals are diagnostic proxies; label acoustic results separately.

## Verification evidence

Ruff and 493 PostgreSQL-backed backend tests pass. Android APK/test APK builds, lint and 111 JVM
tests pass. Twenty-three selected API 37 instrumentation tests pass, including native capture
pause/resume, silent AudioTrack playback-head progress, manual button states and existing timer,
device-receipt, AppFunctions and voice lifecycle regressions. An emulator with silent output does
not establish audible behavior on the physical phone. No physical p50/p95 is available yet.

## Physical installation and first response — 2026-11-12

The owner's API 36 phone now runs clean `ba8f51673534c9f873822781fb37fdf0d939d936`, matching
the deployed API/SDK 2.34.0. Certificate and installed APK SHA-256 match the retained release
manifest. `install -r` retained the original 2026-11-08 first-install timestamp and microphone
permission. No uninstall/reset was performed.

After the automatic ordinary 2+2 question, the owner reported that the wait was short and the
result seemed normal. A numeric trace captured provider speech-start/EOS markers, recognition,
PCM arrival/write, actual playback-head progress, model completion and drained audio, without
a matching client error. Initial observations:

| Diagnostic interval | Observations |
|---|---|
| App socket open to provider-ready receipt | 506ms and 517ms (two connections) |
| Provider EOS-notice receipt to first playback-head progress | 539ms (one response) |
| First PCM arrival to first playback-head progress | 243ms (same response) |

Conditions/noise and acoustic speech-end timing were not measured. This small initial sample
does not establish a physical end-to-end p50/p95, an owner-approved budget or beta readiness.
Owner subsequently reports manual finish/resume and both replies seemed normal. The same connection
contains manual EOS, explicit resume and a second rendered reply. Manual button-to-render=1434ms (n=1);
provider EOS-notice-to-render observations are 539/1235/604ms (n=3). These are still small diagnostic
samples. Interruption and repeated quiet/noisy speech remain unverified on this APK.

The owner also reports loss of speech spoken immediately after invocation. This invalidates treating
capture-after-provider-ready as a complete solution: P-22/ADR-055 separate early local capture from
provider-gated transmission. This report must remain open until the fixed APK is checked on the phone.

P-22 phone check subsequently passed prefix preservation on matching clean 1baaaf2 API/APK:
capture started at 324ms, before socket open=1301ms and provider-ready=1747ms. The captured screen
shows the complete «Распознано: Сколько будет 42 + 17?» and the correct 59 answer. Output then aborted
with the generic playback error (P-23). Its 896ms provider-EOS-notice-to-first-render interval belongs
to failed playback and must not be counted as successful end-to-end acceptance. P-23 adds explicit
failure codes/exclusion and supersedes the old four-second native output queue with generation-ahead
capacity plus a distinct stall watchdog (ADR-056). P-11 remains open until complete physical acceptance.
