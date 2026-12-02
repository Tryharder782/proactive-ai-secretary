# PC Primary Server + System Tray + Tailscale Funnel (`P-72`)

Runs the FastAPI Orchestrator directly on Windows 11 (`SERVER_NODE_ID=pc`), connected to the single PostgreSQL database on GCP via a self-healing OpenSSH tunnel (`127.0.0.1:15432 -> proactive_ai_db:5432`) and exposed externally over HTTPS/WSS via Tailscale Funnel.

## Setup (once)

1. Sync `.env` settings from GCP VM into `%LOCALAPPDATA%\AssistantSecretaryPcServer\pc.env`:
   ```powershell
   .\deploy\pc\sync_env_from_gcp.ps1 -RemoteHost <your-gcp-ip> -RemoteUser <your-ssh-user>
   ```
   > `GCP_SSH_HOST` and `GCP_SSH_USER` are written to `pc.env` (or can be supplied via environment variables) so no private IP addresses live in the repository.
2. Install Windows logon autostart shortcut:
   ```powershell
   .\deploy\pc\install_autostart.ps1
   ```
3. Launch manually in system tray right now:
   ```powershell
   wscript.exe .\deploy\pc\start_tray_hidden.vbs
   ```

## Tray States & Files

- Runtime dir (never committed to git): `%LOCALAPPDATA%\AssistantSecretaryPcServer\`
  - `pc.env` — production keys + `SERVER_NODE_ID=pc` + `GCP_SSH_HOST` / `GCP_SSH_USER` + `DB_POOL_MAX_SIZE=6` + cron workers disabled
  - `status.json` — live tunnel/API/Funnel status & URL
  - `logs\server.log` — rotating supervisor & uvicorn logs
- Tray icon colors:
  - Green (`running`): SSH tunnel + FastAPI `/healthz` + Tailscale Funnel all active
  - Amber (`starting` / `degraded`): starting up or local API ready while Tailscale Funnel awaits activation
  - Red (`error`): SSH tunnel or Uvicorn failed (auto-retrying)
