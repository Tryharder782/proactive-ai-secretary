# google-genai SDK reference (verified)

> **Source of truth for every LLM call in `backend/`.**
> Verified on **2026-11-03** by introspecting the installed package `google-genai==2.34.0`
> (`google.genai._gaos.types.interactions`, `google.genai.live.AsyncSession`).
> Legend: ✅ verified from SDK types/signatures · ⚠ inferred, verify at runtime before relying on it.
> If you verify something new, add it here with the SDK version.

The imported code (now in `backend/app/api/`, `services/` and `workers/`) was written against a **non-existent** API shape:
`types.InteractionConfig`, `types.ThinkingConfig` inside it, `interaction.tool_calls`, `interaction.outputs[*].inline_data`.

P-16 (2026-11-11, installed 2.34.0): shared declarations now include cancel_timer (seven tools).
The side-effect-free real Interactions probe with tool_choice=none completed with 2584 input tokens
without tools and 4710 with tools/repeated, 0 cached, and 3/3/4 output tokens. These are measured
usage counters; character guards (1713/3597) are separate. Live uses BLOCKING for the new declaration
and waits for its matching cancelled/failed device receipt; fake SDK-backed tests cover dispatch.
None of those exist on the Interactions API. **B-04** migrated the Interactions consumers to the shapes below
through `backend/app/services/llm.py`. Live API migration remains in B-10.

---

## 1. `client.aio.interactions.create(...)` — accepted keyword arguments ✅

From `CreateModelInteraction`:

| kwarg | type | notes |
|---|---|---|
| `model` | str (required) | enum includes `gemini-3.8-flash`, `gemini-4-argon`, `gemini-3.8-flash-tts`, `gemini-3.5-flash-lite`, `gemini-3.1-flash-lite`, `gemini-flash-lite-latest`, … (unknown strings are accepted by the SDK but will fail server-side) |
| `input` | `str` \| `Content` \| `list[Step]` \| `list[Content]` | user turn, or function results |
| `system_instruction` | `str` | keep byte-deterministic for implicit caching |
| `previous_interaction_id` | `str \| None` | server-side chaining; omit for isolated sessions |
| `tools` | `list[Tool]` | function tool = `{"type": "function", "name", "description", "parameters"}` |
| `generation_config` | `GenerationConfig` / dict | see §2 |
| `response_format` | text/audio/image/video format | see §4, §5 |
| `response_mime_type` | `str` | |
| `response_modalities` | `list["text"\|"image"\|"audio"\|"video"\|"document"]` | lowercase |
| `stream`, `background`, `store` | `bool` | `store=True` is default (needed for `previous_interaction_id`) ⚠ |
| `cached_content`, `safety_settings`, `service_tier` (`flex`/`standard`/`priority`/`deferred`), `labels`, `webhook_config` | | |

Extra call options: `timeout`, `automatic_continuation` (default `True`), `extra_body`, `extra_headers`.

B-16/B-17 recheck (2026-11-05, installed 2.34.0): `GenerationConfig.tool_choice` accepts
`auto`, `any`, `none`, `validated` or ToolChoiceConfig. `tool_choice="none"` was accepted by the real
API with all six declarations, allowing a side-effect-free usage probe. `usage` and its individual
`total_input_tokens`, `total_cached_tokens`, `total_output_tokens` counters are optional; preserve missing
values as unknown rather than zero. `initial_input_tokens` is also available but does not include all
declaration overhead in the observed full-tool probe; use `total_input_tokens` for total accounting.

## 2. `generation_config` ✅

```python
generation_config={
    "temperature": 0.3,
    "thinking_level": "low",        # "minimal" | "low" | "medium" | "high"
    "max_output_tokens": 512,
    "tool_choice": ...,             # optional
    "speech_config": {"voice": "Fenrir", "language": "ru-RU"},  # Fenrir accepted in a real B-08 probe; language remains unverified
}
```
There is **no** `thinking_config` / `ThinkingConfig` on the Interactions API — `thinking_level` is a plain field.

## 3. Result object `Interaction` ✅

- `id`, `status` ∈ `in_progress | requires_action | completed | failed | cancelled | incomplete`
- `output_text: str | None`, `output_audio: AudioContent | None` (`data` = base64 **str**, `mime_type`, `sample_rate`, `channels`)
- `steps: list[Step]` — discriminated by `step.type`:
  - `"function_call"` → `FunctionCallStep(id, name, arguments: dict)`
  - `"function_result"` → `FunctionResultStep(call_id, name, result, is_error)`
  - `"model_output"` → `ModelOutputStep(content=[TextContent|AudioContent|...])`
  - `"thought"`, `"user_input"`, built-in tool steps (`google_search_call`, …)
- `usage`: `total_input_tokens`, `total_cached_tokens`, `total_output_tokens`, `total_thought_tokens`, `total_tokens`
  → log these to enforce the 300–600 token budget and confirm cache hits.

✅ Rechecked on 2026-11-04 against installed `google-genai==2.34.0`: `Interaction._populate_output_helpers`
derives `output_text` from `model_output` step content during validation. Test fixtures must provide text
as `{"type":"model_output","content":[{"type":"text","text":"..."}]}` rather than only setting
`output_text`. Audio can likewise be supplied as an audio content item in that step. `FakeLLMClient`
validates scripted responses and outgoing requests with the installed SDK models; no API calls are made.

## 4. Function-calling loop (pattern) ✅ shapes / ⚠ loop semantics

```python
interaction = await client.aio.interactions.create(
    model=MODEL_ORCHESTRATOR,
    system_instruction=system_prompt,          # deterministic
    input=turn_input,                          # dynamic state here
    previous_interaction_id=prev_id,           # None for a fresh negotiation
    tools=ORCHESTRATOR_TOOL_DECLARATIONS,
    generation_config={"thinking_level": "low", "temperature": 0.3},
)

for _ in range(MAX_TOOL_ROUNDS):               # always bound the loop
    calls = [s for s in (interaction.steps or []) if s.type == "function_call"]
    if not calls:
        break
    results = []
    for call in calls:
        try:
            payload = await dispatch_tool(call.name, call.arguments)   # shared dispatcher (REST + Live)
            results.append({"type": "function_result", "call_id": call.id, "name": call.name,
                            "result": json.dumps(payload, ensure_ascii=False, default=str)})
        except Exception as exc:
            results.append({"type": "function_result", "call_id": call.id, "name": call.name,
                            "result": str(exc), "is_error": True})
    interaction = await client.aio.interactions.create(
        model=MODEL_ORCHESTRATOR,
        previous_interaction_id=interaction.id,
        input=results,
        tools=ORCHESTRATOR_TOOL_DECLARATIONS,
        generation_config={"thinking_level": "low", "temperature": 0.3},
    )

spoken_reply = interaction.output_text or "Принято."
```
`FunctionResultStep.result` accepts `str`, a structured result object, or a list of content items ✅.
⚠ Whether `steps` of a chained interaction contains only the *new* steps or the whole history — verify on the
first real call and document here. Filter by call ids already handled if needed.

B-04 runtime behavior: execute function-call steps only while status is `requires_action`, and track handled
call ids across responses in one turn. Tests include cumulative steps to ensure old commands are not repeated.
B-06 adds shared dispatch and `is_error=True` results for validation, database, unknown-command and execution
failures. Execution is limited to `settings.max_tool_rounds`; if more commands arrive, one final request rejects
them as `tool_round_limit` with `tools=[]`, without executing them. The spoken response uses a deterministic
Russian fallback and retains completed actions. This allows at most `max_tool_rounds + 2` orchestration
Interactions calls (initial request, allowed tool rounds, optional final rejection), excluding separate TTS/tutor calls.
These flows are verified with SDK-validated fakes; actual server step-history and finalization semantics remain ⚠.

## 5. Structured JSON output ✅

```python
response_format={"type": "text", "mime_type": "application/json", "schema": UserPersonaState.model_json_schema()}
```
(`schema` is the wire alias of `TextResponseFormat.schema_`). Then `UserPersonaState.model_validate_json(interaction.output_text)`.
⚠ The schema may need `$defs`/`$ref` inlined — tool schema compatibility is tracked in B-05.

B-23 applies this same schema argument to the flat StudyMasteryReport (no references), and validates
completed/nonempty tutor replies and strict report fields before publishing task state. SDK-validated
fake requests cover the response_format shape; this change does not add a real provider schema probe.
Malformed reports return an error with the original session intact, never an invented mastery score.

B-05: all function declarations now use `schemas/function_parameters.py::to_function_parameters`,
which expands local acyclic references and strips schema titles while preserving parameter names,
defaults and constraints. This is tested locally, including SDK-validated orchestration requests;
provider acceptance remains ⚠ until tested with a real key. Structured response schemas above are unchanged.

## 6. TTS via Interactions ✅ shapes / Fenrir accepted at runtime

```python
interaction = await client.aio.interactions.create(
    model=MODEL_VOICE_TTS,                      # "gemini-3.8-flash-tts"
    input=f"[STYLE: {style}] {text}",
    response_modalities=["audio"],
    response_format={"type": "audio", "mime_type": "audio/wav"},   # WAV so Android MediaPlayer can play it
    generation_config={"speech_config": {"voice": "Fenrir"}},
)
audio_b64 = interaction.output_audio.data if interaction.output_audio else None   # already base64 str
```
`AudioResponseFormat.mime_type` ∈ `audio/mp3 | audio/ogg_opus | audio/l16 | audio/wav | audio/alaw | audio/mulaw`;
also `sample_rate`, `bit_rate`, `delivery` (`inline`/`uri`).

B-07 requests `audio/wav` through the gateway and returns `output_audio.data` as base64. SDK-validated
fixtures carry a real WAV header, verified through the REST alarm directive. Ordinary reply synthesis is
skipped when `enable_reply_tts=false`; alarm-kick synthesis remains enabled. With reply speech enabled,
archive logging starts concurrently and is awaited after the response by `BackgroundTasks` if still running.
Cancellation before the response cancels and awaits the archive task. Logging/TTS failures do not discard
the text reply. These behaviors are unit-tested. B-08 additionally confirmed a real nonempty `audio/wav`
response with `speech_config={"voice":"Fenrir"}` on 2026-11-04. Device playback remains ⚠.

## 7. Live API (realtime voice) ✅ signatures

Realtime audio is **not** Interactions — it uses `client.aio.live.connect(model=..., config=types.LiveConnectConfig(...))`.

- `LiveConnectConfig` fields include: `response_modalities`, `system_instruction`, `tools`, `speech_config`,
  `thinking_config`, `input_audio_transcription`, `output_audio_transcription`, `realtime_input_config`,
  `session_resumption`, `context_window_compression`, `proactivity`.
- P-29 (2026-11-13, installed 2.34.0): introspected `AudioTranscriptionConfig` exposes `language_codes`
  (optional BCP-47 list; absent/empty means auto detection) and `custom_vocabulary` (ASR phrase biasing).
  Use `input_audio_transcription=types.AudioTranscriptionConfig(language_codes=["ru-RU"], custom_vocabulary=terms)`.
  `language_auto`/`language_hints` are deprecated; this is distinct from output `SpeechConfig.language_code`.
  These are recognition hints, not guaranteed language/name enforcement or text replacements.
  Official Live transcription comparison explicitly supports custom vocabulary on the configured native
  model: https://aistudio.google.com/docs/live-api/live-transcribe . Provider setup acceptance and physical
  name/negative-control results must be recorded separately before declaring recognition fixed.
- P-29 provider check (2026-11-13): one minimal Live connection with the configured native voice model,
  `language_codes=["ru-RU"]` and `custom_vocabulary=["Кофу", "Kofu"]` returned non-null setup_complete.
  No audio, task state or generation input was sent. This verifies parameter acceptance, not ASR accuracy.
- P-21 (2026-11-11, installed 2.34.0): `types.Transcription.model_fields` confirms optional `text: str | None`
  and `finished: bool | None`. A real synthetic speech create/cancel probe returned full punctuated recognition
  before function calls while finished was absent. Do not assume that a missing flag means either a complete
  or an incomplete name: bound the current utterance and validate explicit name boundaries. Live tool batches
  snapshot recognition so newer fragments cannot alter already queued actions. The original bare named-timer
  phrase and an explicit "с названием" phrase both routed without executing real tasks or playing audio.
- P-21 side-effect-free Interactions usage probe: input 2617 without tools, 4794 full/repeat, cached 0,
  output 3/4/3. Existing SDK calls and seven BLOCKING declarations are retained; cancel_timer adds title lookup.
- **Tools format differs from Interactions:** use `types.Tool(function_declarations=[types.FunctionDeclaration(...)])`.
  B-10 converts the declarations using `parameters_json_schema=tool["parameters"]` (verified installed field).
- Session methods: `send_realtime_input(audio=types.Blob(data=pcm, mime_type="audio/pcm;rate=16000"), audio_stream_end=..., text=..., activity_start/end=...)`,
  `send_tool_response(function_responses=[types.FunctionResponse(id=..., name=..., response={...})])`,
  `send_client_content(...)`, `receive()`, `close()`.
- The old `session.send(input=LiveClientRealtimeInput(media_chunks=...))` used in `main.py` is legacy — replace.
- Every active `tool_call` must be answered with `send_tool_response`; B-18 suppresses late responses
  for ids the provider has explicitly cancelled.
- ✅ `gemini-3.8-live` accepted a real Live setup handshake on 2026-11-04 after Prepay activation.
  B-10 additionally verified an audio chunk with the application tool configuration; full Android streaming remains unverified.
- P-09 rechecked installed `AsyncLive.connect` on 2026-11-10 (2.34.0): entering the context
  yields `AsyncSession` even if the first server message lacks setup completion. Require
  `session.setup_complete is not None` when reporting a confirmed provider setup. The new
  deployed image passed that explicit check with the application's Live config; no audio
  or tool command was sent by this probe.
- P-15 verified `FunctionDeclaration.behavior: Optional[types.Behavior]` in installed 2.34.0;
  values are `UNSPECIFIED`, `BLOCKING`, `NON_BLOCKING`. Google's current
  [3.8 Live capabilities](https://ai.google.dev/gemini-api/docs/live-api/capabilities) describe
  nonblocking calls as the default and support explicit `BLOCKING`. Use `behavior=types.Behavior.BLOCKING`
  for this application's sequential tool/receipt flow so generation waits for the function result.
  `FunctionResponse.scheduling` separately accepts `SILENT`, `WHEN_IDLE`, `INTERRUPT` and
  `SCHEDULING_UNSPECIFIED`; these are unnecessary for the explicit blocking flow.
  A real deployed-SDK synthetic probe accepted all six `BLOCKING` declarations, made one
  `create_task` call, and returned 255840 PCM bytes plus a Russian transcript acknowledging
  device reminder failure after a substituted `device_execution.status=failed`. No database
  or Android command was executed; this is provider semantics verification, not phone playback.

✅ B-10 rechecked installed `AsyncSession` signatures/source on 2026-11-04:
- `send_client_content(*, turns=..., turn_complete=True)` accepts a user `types.Content`; runtime context is
  sent with `turn_complete=False`, independently of cached system instructions.
- `send_realtime_input(audio=types.Blob(...))` handles microphone frames, replacing legacy `send(input=...)`.
- `send_tool_response(function_responses=[types.FunctionResponse(id=..., name=..., response=dict)])` accepts
  shared dispatcher payloads; the backend sends a separate `tool_result` to the device after this succeeds.
- `receive()` yields one model turn and then stops; the bridge must loop over new iterators for later turns.
- `LiveServerContent` exposes input/output transcriptions, interrupted/turn_complete; `LiveServerMessage`
  exposes `go_away` and `tool_call_cancellation`.

✅ B-18 rechecked installed `types.LiveServerToolCallCancellation` on 2026-11-05 (2.34.0):
`ids: Optional[list[str]]` identifies cancelled calls. Its SDK docstring describes cancellation after
interruption and warns that calls may already have side effects. Receiving must continue while dispatch
is running, otherwise the notification is observed only after the operation finishes. Runtime policy:
skip queued cancelled ids, suppress their model responses, let a running dispatch finish and report its
actual outcome to the device; never describe a committed action as undone. Responses already in flight
cannot be retracted. Audio interruption alone does not cancel tools. This policy is verified with fake
sessions and deterministic race tests; no real provider cancellation was induced.

✅ Real B-10 smoke check accepted the application configuration with all six converted tools and returned
an `audio/pcm;rate=24000` chunk after a short text request. No commands were executed during that smoke check.
Server execution/acknowledgments, replay suppression, errors and task cleanup are covered with fake Live
sessions; Android playback and the complete device/backend path remain unverified until Android tickets.

✅ P-08 rechecked `LiveConnectConfig` on `gemini-3.8-live` (`google-genai==2.34.0`) on 2026-11-08:
- `thinking_config=types.ThinkingConfig(include_thoughts=False)` and `realtime_input_config=types.RealtimeInputConfig(automatic_activity_detection=types.AutomaticActivityDetection(start_of_speech_sensitivity=types.StartSensitivity.START_SENSITIVITY_HIGH, end_of_speech_sensitivity=types.EndSensitivity.END_SENSITIVITY_HIGH, prefix_padding_ms=80, silence_duration_ms=400))` are accepted by `gemini-3.8-live`. The configured 400ms silence threshold is not a measured phone end-to-end latency (P-11 corrects the former 0.3–0.4s claim).
- Setting `thinking_budget` or `thinking_level` on `types.ThinkingConfig` for `gemini-3.8-live` is rejected by the server with `APIError 1007`.
- `content.model_turn.parts` may include parts with `part.thought == True`; filter `not getattr(part, "thought", False)` before forwarding `part.text` as user-facing assistant transcript.

P-11 introspection (2026-11-11, installed 2.34.0): `LiveServerMessage.voice_activity` is optional
`VoiceActivity(voice_activity_type=ACTIVITY_START/ACTIVITY_END, audio_offset=...)`. Forward these markers
only when the provider emits them. `voice_activity_detection_signal.vad_signal_type` separately supports
SOS/EOS and is documented as allowlisted; it is not a guaranteed end-of-speech callback. Neither
transcription arrival nor `finished` proves acoustic speech end. `audio_stream_end=True` explicitly ends
input; the client must stop sending microphone PCM until resuming. See
[Live capabilities](https://aistudio.google.com/docs/live-api/capabilities): native audio chooses its language
automatically, so adding `SpeechConfig.language_code` is not a supported recognition-language fix.

P-22 startup-audio probe (2026-11-12, same installed 2.34.0/application Live config): replaying cached
Russian create/cancel PCM through the injected fake repository with normal 20ms chunk pacing preserved
both complete phrases and the test label. No real task, phone action or playback occurred. An unpaced
burst and an intended 10ms-per-20ms-frame replay did not complete a response within 50s. A nominal
16ms test passed, but measured host send time was 3.672s for 2.92s of PCM, so it does not establish
faster-than-realtime support. The Android startup FIFO therefore uses original PCM timing, not a burst;
these observations are not a universal provider rate-limit claim. Capture can precede provider readiness,
but transmission still waits for it. Model configuration/SDK entry points are unchanged.

P-23 read-only output sizing (2026-11-12, same application config/2.34.0): a normal spoken-passage
request returned 312480 bytes of 24kHz PCM (6.51s), 16 even-sized chunks, maximum chunk 32640 bytes.
Up to 5.728s was generated ahead of realtime playback. A 4s native pending-output limit can therefore
reject valid speech. No database/tool effect or actual playback was used in this sizing probe; native
admission/stall/interrupt behavior is verified separately. This does not guarantee any provider generation rate.

P-10a real SDK routing check (2026-11-10, 2.34.0): the application Live config accepted
create_task's added kind enum, nullable integer timer_seconds and optional scheduled_at_iso.
Three fresh sessions received a runtime input and send_realtime_input(text=...) for 30 seconds,
three minutes, and a named 30-second timer. Each emitted one create_task call validating as
kind=timer with exactly 30/180/30 seconds; sessions closed without executing any function.

P-44 screenshot probe on `gemini-3.8-live` (2026-11-22, 2.34.0): sending `image/png` or `image/jpeg`
via `send_realtime_input(video=...)`, `send_realtime_input(media=...)`, or `send_client_content`
`Part.from_bytes(...)` with `response_modalities=["AUDIO"]` was accepted on the wire, yet the Live
voice model consistently answered that no image was attached (`Вы не прикрепили изображение` / `У меня нет изображения`).
With updated `answer_question` guidance in `ORCHESTRATOR_STATIC_SYSTEM_HEADER` and `ORCHESTRATOR_TOOL_DECLARATIONS`,
`gemini-3.8-live` reliably emits `tool_call: answer_question(question=...)`, allowing `answer_question`
(`gemini-3.8-flash` Interactions API) to inspect the attached screenshot synced out-of-band to the active session.

## 8. Embeddings ✅ signature / ⚠ model

```python
res = await client.aio.models.embed_content(
    model=MODEL_EMBEDDING, contents=text,
    config=types.EmbedContentConfig(output_dimensionality=768, task_type="RETRIEVAL_DOCUMENT"),
)
vec = res.embeddings[0].values
```
✅ Authenticated catalog check on 2026-11-04 lists `gemini-embedding-001` with `embedContent` and does not list
the former `text-embedding-004` default. B-08 selects `gemini-embedding-001`; runtime calls explicitly set
`config={"output_dimensionality": 768}` to match the database. Initial requests were blocked by HTTP 402;
after Prepay activation, a real embedding response returned exactly 768 values on 2026-11-04 ✅.

## 9. Model catalog and probe CLI (B-08, verified availability)

✅ Installed SDK signatures rechecked on 2026-11-04 (`google-genai==2.34.0`):
- `await client.aio.models.list()` returns an async pager; iterate with `async for model in pager`.
- Catalog entries expose `name` (with `models/` prefix) and `supported_actions`.
- Close the asynchronous client with `await client.aio.aclose()`.

The authenticated catalog lists `gemini-3.8-flash`, `gemini-4-argon`, `gemini-3.8-flash-tts`,
`gemini-3.5-flash-lite`, `gemini-3.8-live` (`bidiGenerateContent`) and `gemini-embedding-001` (`embedContent`).
The catalog does not explicitly advertise Interactions support; it is checked separately by real probes.
`python -m scripts.check_models` checks all six settings and their catalog capabilities. `--probe` additionally
makes small Interactions, TTS, Live setup and 768-d embedding requests. No prompts or credentials are printed.
Initial probes returned HTTP 402 with depleted prepaid-credit diagnostics; Live setup failed with 1011.
After the owner restored a positive Prepay balance on 2026-11-04, all six probes passed ✅:
- `gemini-3.8-flash`, `gemini-4-argon`, `gemini-3.5-flash-lite`: completed text Interactions responses.
- `gemini-3.8-flash-tts`: nonempty audio response with WAV MIME type, Fenrir voice accepted.
- `gemini-3.8-live`: successful Live setup handshake (no audio streaming in this probe).
- `gemini-embedding-001`: exactly 768 returned values with the configured dimensionality.

The text diagnostic budget is 256 output tokens; the orchestrator probe uses low thinking. The former
32-token limit caused an incomplete orchestrator response and was too small for this check.
Tool execution, chained Interactions semantics, prompt-schema compatibility and Android playback are not
established by these availability probes. Unit tests validate the checker with fakes only.

---

## 10. Multimodal image input (P-13, verified on `google-genai==2.34.0`)

Verified via `google.genai._gaos.types.interactions.CreateModelInteraction.model_validate(...)` against `google-genai==2.34.0`:

```python
input = [
    {"type": "text", "text": "..."},
    {
        "type": "image",
        "data": "<base64-encoded PNG/JPEG/WEBP>",
        "mime_type": "image/png",  # or "image/jpeg" / "image/webp"
    },
]
```

- Helper implementation: `backend/app/schemas/attachments.py` (`build_multimodal_input`, `validate_image_attachment`).
- Text-only requests continue passing a plain `str` in `input` so single-turn text caching and prompt contracts remain identical.
- Multimodal turns pass only the single current text+image payload; client `messages=[...]` history remains forbidden.

---

## 11. Built-in `google_maps` & `google_search` tools (P-61, verified on `gemini-4-hydrogen`, `google-genai==2.34.0`, 2026-11-28)

- ✅ `tools=[{"type": "google_maps", "latitude": 35.664, "longitude": 138.575}]` returns `google_maps_call`, `google_maps_result` (`places` with `name`, `place_id`, `url`), and a grounded `model_output`.
- ✅ `tools=[{"type": "google_search", "search_types": ["web_search"]}]` returns grounded web answers on `gemini-4-hydrogen` when given `thinking_level="medium"` and `max_output_tokens >= 1024`. Avoid bare `tools=[{"type": "google_search"}]` with small token budgets (can surface incomplete/raw search queries).
- ✅ Combining `google_maps` and `google_search` in a single request is rejected by the API with HTTP 400 (`'google_maps' and 'google_search' cannot be combined in the same request`). Execute them via separate helper Interactions calls (`backend/app/services/web_tools.py`).

---

## 12. Direct `models.generate_content` for Orchestrator & Questions (P-73 / ADR-099, verified 2026-12-02)

Live latency probes on `gemini-4-hydrogen` (`thinking_level="low"`, same system prompt + 19 tools) established:
- `interactions.create(..., store=True)`: `4,468–5,797 ms` Round 1, **`total_cached_tokens = 0`**, and `7,437 ms` (`5,891 ms` TTFT) even on a 53-token prompt.
- `models.generate_content(...)`: **`2,859–3,032 ms`** Round 1 with **`cached_content_token_count = 6,022 / 8,071` (`74.6%`)** implicit prefix caching, and `3,922 + 3,937 ms` for a full 2-round tool exchange.
- `ThinkingLevel.MINIMAL` fails with `400 INVALID_ARGUMENT` on `gemini-4-hydrogen`; `ThinkingLevel.LOW` is the lowest fast setting (`thinking_budget=0` and `service_tier="priority"` degraded latency to `18s+`).

Verified pattern wrapped in `backend/app/services/llm.py::create_generate_content_interaction`:
```python
config = types.GenerateContentConfig(
    system_instruction=system_instruction,
    tools=[
        types.Tool(
            function_declarations=[
                types.FunctionDeclaration(
                    name=t["name"],
                    description=t.get("description", ""),
                    parameters_json_schema=t["parameters"],
                )
                for t in tools
            ]
        )
    ] if tools else None,  # pass None when empty; never pass empty function_declarations=[]
    temperature=0.3,
    thinking_config=types.ThinkingConfig(thinking_level=types.ThinkingLevel.LOW),
)
response = await client.aio.models.generate_content(model=model, contents=contents, config=config)
```
- Extract `function_call` and text parts from `response.candidates[0].content.parts`, **always filtering `not getattr(part, "thought", False)`** before surfacing user-visible text.
- On Round 2+, append `response.candidates[0].content` **verbatim** to `contents` (preserves `thought_signature` bytes) followed by `types.Content(role="user", parts=[types.Part(function_response=types.FunctionResponse(id=provider_id, name=name, response=dict_payload))])` (pass `id=provider_id` only when the provider returned a non-`None` `fc.id`).
- `usage_metadata`: `prompt_token_count + (tool_use_prompt_token_count or 0)` = input tokens, `candidates_token_count + (thoughts_token_count or 0)` = output tokens; normalize `cached_content_token_count=None -> 0` when input/output counts exist so uncached calls are priced cleanly.


