---
name: gemini-interactions-api
description: Enforce Google GenAI SDK gateways (`models.generate_content` via `services/llm.py` for Orchestrator/Questions, `interactions.create` for Tutor/Worker/Archivist/TTS/Web Grounding), Implicit Prefix Caching, and bounded session state across `gemini-4-hydrogen`, `gemini-3.8-flash-tts`, `gemini-3.8-live`, and `gemini-embedding-001`. Use whenever adding or modifying LLM calls, tools, or prompts in `backend/`.
---

# Gemini SDK & Prefix Caching Skill (`google-genai >= 2.34.0`)

> **Always check `docs/sdk-reference/google-genai-interactions.md` before writing any SDK call.**

Runtime resources come from `backend/app/runtime.py` (`get_runtime` / `get_db`) and belong to `app.state.runtime`.
Routes live in `api/`; helpers in `services/`; workers in `workers/`.
Pass the injected runtime explicitly to helpers and background jobs; never add module-global clients.
Tool declarations live in `schemas/tools.py`; prompt builders in `prompts.py`.
All non-voice LLM text/tool/tutor/archivist roles use unified `gemini-4-hydrogen` (Orchestrator/Questions default `thinking_level="low"` per `P-72`, deep planning/tutor/worker/archivist `"medium"`), configured via `Settings` (`backend/app/config.py`) — never hardcode model IDs. Voice TTS uses `gemini-3.8-flash-tts`, realtime Live Audio uses `gemini-3.8-live`, and embeddings use `gemini-embedding-001`.

## 1. Golden Rules (`ADR-099`)
1. **Gateway discipline & forbidden symbols**:
   - NEVER use legacy `google.generativeai`, `ChatSession`, or direct `client.aio.*` calls outside `backend/app/services/llm.py`.
   - NEVER use `types.InteractionConfig` (does not exist), `interaction.tool_calls` (does not exist), or `interaction.outputs` (does not exist).
   - **Orchestrator & Questions** route through `create_generate_content_interaction(...)` (`client.aio.models.generate_content`) for fast Round-1 execution + real implicit prefix caching (`~75%`). Filter `part.thought == True` on text and forward `raw_model_content` (`candidate.content`) verbatim before `FunctionResponse` on tool loops; pass `tools=None` when empty.
   - **Tutor, Homework Worker, Nightly Archivist, TTS, Web/Maps Grounding** route through `create_interaction(...)` (`client.aio.interactions.create`).
2. **Bounded Session History vs. Zero History**:
   - **Orchestrator (`gemini-4-hydrogen`)**: Keep new sessions at 0 prior messages; multi-turn follow-ups append at most 4 compact `{u, a}` turns stored server-side (`AppState` RAM cache + `orchestrator_sessions.turn_history`) without client `messages=[...]` or tool JSON bloat.
   - **Subagent Tutor (`gemini-4-hydrogen`) Creation**: MUST be called with `previous_interaction_id=None` on initialization so the Orchestrator's context never leaks. Subsequent turns inside the sprint pass `previous_interaction_id=req.subagent_interaction_id`.
3. **Built-in Grounding Isolation (`ADR-087`)**:
   - NEVER combine `{"type": "google_maps", ...}` and `{"type": "google_search", ...}` in the same Interactions request (`gemini-4-hydrogen` returns HTTP `400 BadRequestError`), and never mix built-in server grounding tools with custom Orchestrator function declarations in one request.
   - Keep them isolated inside `backend/app/services/web_tools.py`: `lookup_place_info` (`google_maps`) and `search_web` (`tools=[{"type": "google_search", "search_types": ["web_search"]}]`, `max_output_tokens >= 1024`).
4. **Date-Only Tool Argument Normalization**:
   - Gemini may emit full ISO timestamps (`YYYY-MM-DDTHH:MM:SS+09:00` or `...Z`) even when prompted for `YYYY-MM-DD`. Always normalize date-only tool/REST arguments with `normalize_date_only_iso` in `backend/app/schemas/tools.py`.
5. **Implicit Prefix Caching Alignment**:
   - Never inject dynamic timestamps (`NOW()`), random UUIDs, or changing task lists into `system_instruction`.
   - Keep `system_instruction` 100% deterministic (`STATIC_HEADER` + `persona_compact_json` for Orchestrator; `STATIC_HEADER` + `<CACHED_STUDY_MATERIAL>` for the isolated tutor).
   - Put all dynamic runtime state (`current_time_iso`, `<ACTIVE_TASKS_36H>`) inside the `input` parameter of `interactions.create`.

## 2. Verified Code Pattern (`google-genai == 2.34.0`)
```python
interaction = await client.aio.interactions.create(
    model=MODEL_ORCHESTRATOR,
    system_instruction=cached_system_prompt,
    input=dynamic_turn_input,
    previous_interaction_id=prev_id,
    tools=ORCHESTRATOR_TOOL_DECLARATIONS,
    generation_config={
        "thinking_level": "medium",
        "temperature": 0.3,
    },
)

# Extract function calls from interaction.steps
calls = [s for s in (interaction.steps or []) if getattr(s, "type", None) == "function_call"]

# Return tool results as FunctionResultStep dicts
tool_results = [
    {
        "type": "function_result",
        "call_id": call.id,
        "name": call.name,
        "result": json.dumps(payload, ensure_ascii=False, default=str),
    }
    for call, payload in executed_calls
]
```
