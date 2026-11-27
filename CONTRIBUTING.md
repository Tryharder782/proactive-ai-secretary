# Contributing to Proactive AI Secretary

Thank you for checking out **Proactive AI Secretary**! Contributions, bug reports, and UI/architecture improvements are welcome.

## Development Workflow

1. Fork the repository and create a topic branch from `main` (e.g. `feat/my-improvement` or `fix/live-reconnect`).
2. Follow the repository's **Conventional Commits** format (`feat(desktop): ...`, `fix(backend): ...`, `docs: ...`).
3. Keep platform boundaries clean (`backend/`, `android-app/`, `desktop-app/`).
4. **Never** commit `.env`, `android-app/local.properties`, `.keystore` files, or real API keys/tokens.

## Verification Checklist Before Opening a PR

Run the checks for every component you touched:

### Backend (`backend/`)
```powershell
cd backend
.\.venv\Scripts\python -m ruff check .
.\.venv\Scripts\python -m scripts.check_token_budget
.\.venv\Scripts\python -m pytest -q -m "not integration"
```
All LLM tests use injected fakes (`FakeLLMClient`) and never call the live Gemini API.

### Desktop (`desktop-app/`)
```powershell
cd desktop-app
npm run typecheck
npm run test
npm run build
cd src-tauri
cargo test
```

### Android (`android-app/`)
```powershell
cd android-app
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

## Architecture & SDK Rules

- Check [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) and [`docs/DECISIONS.md`](docs/DECISIONS.md) before altering memory layers, escalation lock invariants, or REST/WebSocket schemas.
- Check [`docs/sdk-reference/google-genai-interactions.md`](docs/sdk-reference/google-genai-interactions.md) before modifying Gemini SDK calls.
