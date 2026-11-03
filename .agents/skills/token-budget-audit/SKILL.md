---
name: token-budget-audit
description: Verify that Orchestrator prompts stay under the 300-600 token ceiling and PostgreSQL queries use minified JSON slices. Use when modifying database columns, `UserPersonaState`, or prompt builders.
---

# Token Budget Audit Skill (300–600 Token Ceiling)

Current modules: `backend/app/schemas/persona.py` (`UserPersonaState`),
`backend/app/prompts.py` (prompt builders), `backend/app/db/repository.py` (SQL access).

## Checklist Before Committing Schema or Prompt Changes
1. **Layer 1 (`UserPersonaState`)**:
   - Does `persona.to_compact_prompt_block()` use `indent=None`?
   - Does `NIGHTLY_ARCHIVIST_SYSTEM_PROMPT` enforce the `<= 350` token ceiling on consolidation?
   - Does `extract_subagent_tutor_slice()` stay under ~100 tokens (`STYLE`, `LEARNING_MODE`, `STRICTNESS` only)?
2. **Layer 2 (`get_active_tasks_slice`)**:
   - Never `SELECT * FROM tasks_state_machine` into the Orchestrator prompt.
   - Always use short keys (`id`, `title`, `cat`, `st`, `at`, `dur_m`, `esc`, `snoozes`, `last_excuse`, `fallback`, `ai_ready`) and filter to `scheduled_at <= (p_now + INTERVAL '36 hours')`.
3. **Layer 3 (`episodic_logs`)**:
   - Must NEVER be injected into default prompts (0 tokens at rest). Only retrieve via `search_episodic_memory`.
