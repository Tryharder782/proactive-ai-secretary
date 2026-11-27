# Security Policy

## Credential & Secret Management

This repository follows strict zero-secret-in-VCS practices:

- **Backend (`backend/`):** API keys (`GEMINI_API_KEY`), per-device bearer maps (`DEVICE_TOKENS`), and administrative secrets (`INTERNAL_API_TOKEN`) are loaded at startup from ignored `.env` files or host environment variables (`pydantic-settings`). Empty or colliding credentials fail closed at startup.
- **Android (`android-app/`):** Endpoint URLs and development bearer tokens live in ignored `android-app/local.properties` (`BuildConfig`) and are never committed. Release variants require explicit HTTPS/WSS endpoints.
- **Windows Desktop (`desktop-app/`):** Device bearer tokens are stored exclusively in **Windows Credential Manager** via `keyring`, never in plaintext config files (`settings.json`) or frontend `localStorage`.
- **Internal Endpoints & Diagnostics:** `/internal/*` endpoints require a distinct `INTERNAL_API_TOKEN` separate from device bearer tokens. Diagnostic logs redact bearer headers and keys.

## Reporting a Vulnerability

If you discover a security issue (for example credential leakage, auth bypass on REST/WebSocket routes, or artifact path traversal):

1. **Do not** open a public GitHub issue with exploit details or secret values.
2. Contact the maintainer via GitHub Security Advisories (**Security → Advisories → Report a vulnerability**) or privately on GitHub (`@Tryharder782`).
3. Include steps to reproduce, affected component (`backend/`, `android-app/`, or `desktop-app/`), and potential impact.
