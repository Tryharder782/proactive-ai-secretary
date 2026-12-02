---
name: token-budget-audit
description: Audit Orchestrator token usage, size-regression guards (`scripts.check_token_budget`, `test_usage.py`), and 0-token PostgreSQL tables. Use when modifying database columns, `UserPersonaState`, tool schemas, or prompt builders.
---

# Token Budget & Zero-Bloat Storage Audit Skill

> Note (`AGENTS.md` §1.2, Owner decision 2026-11-05): `300–600` input tokens is an optimization target, not a release blocker. Always measure real input/cached/output counters (`scripts.check_token_budget --probe`) and keep the `backend/tests/test_usage.py` size-regression guards tight (currently `prompt_char_div_4 <= 2040`, `full_char_div_4 <= 6760`; last measured sample `2000` / `6709`).

Current modules: `backend/app/schemas/persona.py` (`UserPersonaState`), `backend/app/schemas/tools.py` (`ORCHESTRATOR_TOOL_DECLARATIONS`), `backend/app/prompts.py` (prompt builders), `backend/app/db/repository.py` (SQL access), `backend/scripts/check_token_budget.py`, `backend/tests/test_usage.py`.

## Checklist Before Committing Schema, Tool, or Prompt Changes
1. **Layer 1 (`UserPersonaState`)**:
   - Does `persona.to_compact_prompt_block()` stay byte-deterministic with `indent=None` and zero timestamps/UUIDs/task lists?
   - Does `NIGHTLY_ARCHIVIST_SYSTEM_PROMPT` enforce the `<= 550` token ceiling on consolidation?
   - Does `extract_subagent_tutor_slice()` stay ~80–100 tokens (`STYLE`, `LEARNING_MODE`, `STRICTNESS` only)?
2. **Layer 2 (`get_active_tasks_slice`)**:
   - Never `SELECT * FROM tasks_state_machine` into the Orchestrator prompt.
   - Always use compact slice keys filtered to the active 36-hour window (`scheduled_at <= (p_now + INTERVAL '36 hours')`). Keep verbose fields (`notes`, `agent_notes`, `location`, `created_at`) out of the default slice.
3. **Zero-Token Tables at Rest**:
   - Keep `episodic_logs` (`search_memory`), `ideas_inbox` (`manage_ideas`), `saved_places` (`manage_saved_place`), `transit_timetable_cache` (`plan_commute`), `study_materials_registry`, and `homework_jobs` at **0 tokens at rest** in the default Orchestrator prompt.
4. **Regression Guard**:
   - Run `cd backend ; .venv\Scripts\python -m scripts.check_token_budget` after modifying `prompts.py` or `schemas/tools.py`, and keep `test_owner_approved_ten_task_baseline_has_a_size_regression_guard` in `backend/tests/test_usage.py` tightly bounded (~30–60 chars/4 headroom above observed value).
