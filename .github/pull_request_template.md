## Summary

<!-- Describe what changed and why -->

## Affected Components

- [ ] Backend (`backend/`)
- [ ] Android (`android-app/`)
- [ ] Desktop (`desktop-app/`)
- [ ] Documentation / CI

## Verification

- [ ] Backend: `ruff check .` and `pytest -q -m "not integration"`
- [ ] Desktop: `npm run typecheck`, `npm run test`, `npm run build`, `cargo test`
- [ ] Android: `./gradlew assembleDebug testDebugUnitTest`
- [ ] Confirmed no `.env`, `local.properties`, tokens, or private infrastructure IDs are included
