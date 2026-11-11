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
