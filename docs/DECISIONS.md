# Architectural Decision Log (DECISIONS.md)

> Append-only log of architectural and tooling choices.
> Before changing a library, database pattern, model ID, or client-server contract, read this file and add a new entry (`ADR-NNN`).

---

## ADR-001 — Single source of truth for agent rules (`AGENTS.md`) and `.agents/` layout
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** The imported archive contained three byte-identical 7.4 KB rule files (`AGENTS.md`, `GEMINI.md`, `.agent/rules/architecture-rules.md`). Antigravity loads all discovered rule files on every turn, which tripled context usage and risked drift if one file was edited without the others.
- **Decision:**
  1. Keep all always-on rules in root `AGENTS.md` (compact, <120 lines).
  2. Make `GEMINI.md` a short pointer to `AGENTS.md`.
  3. Rename `.agent/` → `.agents/` (standard Antigravity workspace folder) and delete the duplicate `.agents/rules/architecture-rules.md`.
  4. Move long-form architecture to `docs/ARCHITECTURE.md`, work queue to `docs/BACKLOG.md`, and verified SDK signatures to `docs/sdk-reference/google-genai-interactions.md`.

---

## ADR-002 — Pin `google-genai >= 2.34.0` and mandate verified SDK reference
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** The initial `backend/app/main.py` was generated against a hallucinated SDK surface (`types.InteractionConfig`, `types.ThinkingConfig` nested inside it, `interaction.tool_calls`, `interaction.outputs[*].inline_data`), and `pyproject.toml` specified `google-genai>=1.5.0` (which did not even have the `interactions` namespace). Introspection of `google-genai==2.34.0` confirmed the real `CreateModelInteraction`, `GenerationConfig`, and `Interaction.steps` schemas.
- **Decision:**
  1. Require `google-genai>=2.34.0` in `backend/pyproject.toml` and `backend/requirements.txt`.
  2. Document all verified request/response shapes in `docs/sdk-reference/google-genai-interactions.md`.
  3. Route all LLM calls through a single gateway module (ticket `B-04`) so unit tests can inject a fake client without network calls.

---

## ADR-003 — Remove `pg_cron` extension from `001_init_schema.sql`
- **Date:** 2026-11-03
- **Status:** Accepted
- **Context:** `docker-compose.yml` uses `pgvector/pgvector:pg16`, which does not bundle the `pg_cron` extension. Because `docker-entrypoint-initdb.d` runs `psql` with `ON_ERROR_STOP=1`, `CREATE EXTENSION IF NOT EXISTS "pg_cron"` caused the entire init script to abort before creating any tables. Furthermore, `001_init_schema.sql` never created any `cron.schedule(...)` jobs anyway — it only exposed `POST /internal/cron/nightly-archivist/{user_id}` in FastAPI.
- **Decision:** Remove `CREATE EXTENSION IF NOT EXISTS "pg_cron"` from `001_init_schema.sql` so the database container initializes cleanly. Scheduling of the 03:00 AM archivist will be handled in ticket `B-13` (in-process scheduler or external cron trigger).
