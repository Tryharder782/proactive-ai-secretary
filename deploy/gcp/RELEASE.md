# Updating the existing API (P-09)

Keep the existing deployment directory, Compose project name, `.env` and named volumes.
Do not run `down -v`, reset Docker, or copy local credentials over production credentials.
The API entrypoint applies checksummed, append-only migrations before starting Uvicorn.

1. Run the backend and Android checks in `AGENTS.md`. Commit the tested source. In a clean
   checkout, obtain the full revision with `git rev-parse HEAD` and create an archive with
   `git archive --format=tar --output=<temporary-path>/assistant-release.tar HEAD`.
   Archives contain tracked source only, excluding `.env`, local properties and APKs.
2. Transfer the archive over authenticated SSH. Extract it into a new staging directory.
   Before updating the deployment, save the existing API image ID and a copy of its backend
   source/Compose file for rollback. Verify the existing volume mounts and project label with
   `docker inspect`; use that same project/directory for the replacement.
3. Copy the staged `backend/` and `docker-compose.prod.yml` into the existing deployment
   directory, preserving `.env`, `deploy/gcp/Caddyfile`, database and artifact volumes.
   Build and replace only the API:

   ```sh
   export BUILD_REVISION=<full-tested-40-character-git-revision>
   docker compose -f docker-compose.prod.yml build api
   docker compose -f docker-compose.prod.yml up -d --no-deps --wait api
   ```

4. Check the configured external HTTPS endpoint, not only container health:
   - `/healthz` returns 200 (database readiness only).
   - `/api/v1/system/status`, with the device bearer header, reports the exact expected
     revision and installed `google_genai_version`. A missing/unknown revision is not a
     verified deployment. `provider_status=not_checked` deliberately makes no Gemini claim.
   - `/internal/diagnostics/recent`, with the internal bearer header, returns 200 and the
     same build identity; unauthenticated requests return 401.
   Never include bearer values in command arguments, logs, URLs or this document. Read
   credentials from existing settings inside a verification process and print only results.
5. Build the APK from the same clean checkout. In setup, **Диагностика версии → Проверить
   сервер** displays its full source revision, dirty marker, build type and configured
   endpoint alongside the server identity. Error telemetry also includes the APK revision.
   Preserve the existing signing key and application identity when updating the phone.
6. Check provider setup and a complete command on the physical phone. Health/status endpoints,
   a successful build and an emulator are not substitutes for this acceptance check.

The image revision is baked into `app/_revision.txt` during the Docker build. Runtime `.env`
cannot relabel an old image. Unstamped local builds return `unknown`. Android records Git HEAD
and marks tracked/untracked source changes rather than presenting a dirty build as a release.

For a backend-only additive diagnostic change with unchanged Android source/protocol, retain the
already verified APK and record both its revision and the new API revision explicitly (ADR-059).
Do not rebuild/reinstall an unchanged client solely for a Git stamp. Preserve the same API rollback,
auth/health/version checks. Enable consent-gated diagnostics only for the authorized user UUIDs;
never replace production `.env` with a local credentials file.

## Automated one-command release & verification (Windows PowerShell)

Use the tracked release helpers from repository root after committing and checking `ruff` / `pytest`:

```powershell
$expected = "<current-live-40-char-sha>"  # from /api/v1/system/status or docs/CHECKPOINT.md
.\deploy\gcp\deploy_api.ps1 -ExpectedRevision $expected -RollbackTag P62
backend\.venv\Scripts\python deploy/gcp/verify_live.py --expected-revision (git rev-parse HEAD) --check-commute
backend\.venv\Scripts\python deploy/gcp/read_diagnostics.py --kind status
```

`deploy_api.ps1` creates a clean `git archive HEAD`, verifies the live `/app/app/_revision.txt`, saves a full rollback snapshot (`.env` `chmod 600`, `docker-compose.prod.yml`, `backend/`, image ID, `pre_deploy_db.sql.gz`), rebuilds only `api`, waits for `healthy`, and cleans all temporary files on both host and VM. Both `backend/Dockerfile` and `docker-compose.prod.yml` configure a 60s `start_period` (`retries=6`) for `e2-micro` cold startup; if `docker compose up --wait` exits while the container is still `running` with `RestartCount=0` and `Health=starting`, `deploy_api.ps1` logs `STARTUP_SLOW_STILL_STARTING` and polls up to 60s more before failing with `STARTUP_FAILED`, cold-start `entrypoint_*` timings, and the rollback directory path. `verify_live.py` reads existing tokens in memory (never printing secrets) and checks `/healthz`, `/api/v1/system/status`, `/internal/diagnostics/recent`, and optionally `/api/v1/commute/plan`.
