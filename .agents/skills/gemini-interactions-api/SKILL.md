---
name: gemini-interactions-api
description: Enforce Google GenAI Interactions API (`client.aio.interactions.create`), `previous_interaction_id` chaining, and Implicit Prefix Caching across `gemini-3.8-flash`, `gemini-4-argon`, and `gemini-3.8-flash-tts`. Use whenever adding or modifying LLM calls, tools, or prompts in `backend/`.
---

# Gemini Interactions API & Prefix Caching Skill (`google-genai >= 2.34.0`)

> **Always check `docs/sdk-reference/google-genai-interactions.md` before writing any SDK call.**

After B-03, runtime resources come from `backend/app/runtime.py` (`get_runtime` / `get_db`)
and belong to `app.state.runtime`. Routes live in `api/`; helpers in `services/`; workers in `workers/`.
Pass the injected runtime explicitly to helpers and background jobs; never add module-global clients.
Tool declarations live in `schemas/tools.py`; prompt builders in `prompts.py`.

## 1. Golden Rules
1. **Forbidden legacy/hallucinated symbols**:
   - NEVER use `google.generativeai`, `client.models.generate_content`, or `ChatSession`.
   - NEVER use `types.InteractionConfig` (does not exist), `interaction.tool_calls` (does not exist), or `interaction.outputs` (does not exist).
2. **State Chaining vs. Zero History**:
   - **Orchestrator (`gemini-3.8-flash`)**: Pass `previous_interaction_id=req.previous_interaction_id` during multi-turn voice bargaining, and `previous_interaction_id=interaction.id` when returning `function_result` steps.
   - **Subagent Tutor (`gemini-4-argon`) Creation**: MUST be called with `previous_interaction_id=None` on initialization so the Orchestrator's context never leaks. Subsequent turns inside the sprint pass `previous_interaction_id=req.subagent_interaction_id`.
3. **Implicit Prefix Caching Alignment**:
   - Never inject dynamic timestamps (`NOW()`), random UUIDs, or changing task lists into `system_instruction`.
   - Keep `system_instruction` 100% deterministic (`STATIC_HEADER` + `persona_compact_json` for Orchestrator; `STATIC_HEADER` + `<CACHED_STUDY_MATERIAL>` for `gemini-4-argon`).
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
        "thinking_level": "low",  # "high" for conflict resolution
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
