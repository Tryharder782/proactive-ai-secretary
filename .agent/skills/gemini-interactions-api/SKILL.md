---
name: gemini-interactions-api
description: Enforce November 2026 Google GenAI Interactions API (`client.aio.interactions.create`), `previous_interaction_id` chaining, and Implicit Prefix Caching across `gemini-3.8-flash`, `gemini-4-argon`, and `gemini-3.6-flash-lite`. Use whenever adding or modifying LLM calls, tools, or prompts in `backend/`.
---

# Gemini Interactions API & Prefix Caching Skill (Nov 2026)

## 1. Golden Rules
1. **Never use `generate_content`**: All text, tool, and structured-output calls MUST use `await state.genai_client.aio.interactions.create(...)`.
2. **State Chaining vs. Zero History**:
   - **Orchestrator (`gemini-3.8-flash`)**: Pass `previous_interaction_id=req.previous_interaction_id` during multi-turn voice bargaining, and `previous_interaction_id=interaction.id` when returning `tool_result` outputs.
   - **Subagent Tutor (`gemini-4-argon`) Creation**: MUST be called with NO `previous_interaction_id` on initialization so the Orchestrator's context never leaks. Subsequent turns inside the sprint use the subagent's own `subagent_interaction_id`.
3. **Implicit Prefix Caching Alignment**:
   - Never inject dynamic timestamps (`NOW()`), random UUIDs, or changing task lists into `system_instruction`.
   - Keep `system_instruction` 100% deterministic (`STATIC_HEADER` + `persona_compact_json` for Orchestrator; `STATIC_HEADER` + `<CACHED_STUDY_MATERIAL>` for `gemini-4-argon`).
   - Put all dynamic runtime state (`current_time_iso`, `<ACTIVE_TASKS_36H>`) inside the `input` parameter of `interactions.create`.

## 2. Code Pattern Reference
```python
interaction = await state.genai_client.aio.interactions.create(
    model="gemini-3.8-flash",
    system_instruction=cached_system_prompt,
    input=dynamic_turn_input,
    previous_interaction_id=prev_id,
    tools=ORCHESTRATOR_TOOL_DECLARATIONS,
    config=types.InteractionConfig(
        thinking_config=types.ThinkingConfig(thinking_level="low"), # "high" for conflict resolution
        temperature=0.3,
    ),
)
```
