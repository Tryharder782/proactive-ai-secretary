# Secretary Desktop — Windows Tauri 2 Glassmorphism Client

Native Windows desktop companion for **Proactive AI Secretary**, built with **Tauri 2 (Rust)**, **React 19**, **TypeScript**, and **Tailwind CSS v4**.

## Key Features

- **Optical Glassmorphism Shell:** Frameless custom `TitleBar` (`decorations: false`, drag region, Spotlight trigger, window controls), detached floating glass `Sidebar`, living ambient aurora backdrop with micro-grain, and 3 synchronized glass themes:
  - **`Обсидиан` (`obsidian`)** — smoked crystal glass with sapphire/indigo/violet aurora glow
  - **`Фокус` (`focus`)** — OLED tactical frosted glass with amber/mint accents and tabular monospace HUD
  - **`Бумага` (`paper`)** — daylight porcelain frost inspired by VisionOS with serif editorial headings
- **Adaptive Local ↔ Cloud Server Routing (`src-tauri/src/router.rs`):**
  - Mode `auto` probes local backend (`/healthz`, 450 ms timeout) and remote cloud backend (`/healthz`, 4000 ms timeout) every 30 seconds, automatically preferring low-latency local execution when available and failing over seamlessly to cloud on network errors.
- **Global Command Bar (`Alt+Space` / `Ctrl+Shift+Space`) & Native Screen Capture:**
  - Floating translucent palette over any application with `Ctrl+V` clipboard image paste and instant primary-monitor or active-window capture via `xcap` (auto-compressed to JPEG ≤ 1.4 MB).
- **Floating Focus Pill:** Draggable Dynamic Island-style status pill showing the active `in_progress` task countdown and 1-click `Complete` / `+15m` actions.
- **Full Desktop Workspace:**
  - **Пульт дня:** zero-token briefing spotlight, quick lifecycle controls, multimodal composer, and searchable daily feed.
  - **План и неделя:** 7-day visual time-grid with live current-time line, structured 3-tab list (`План` / `Готово` / `Пропущено`), deadline verification modal, and slot planner.
  - **Голос Live:** native WebSocket bridge to `/ws/v1/live-voice` sending `Authorization: Bearer` on upgrade with 16 kHz PCM capture, 24 kHz PCM playback, Push-to-Talk, interruption handling, and live screen attachment.
  - **Учёба и Профиль:** drag-and-drop study material uploader with Prefix Cache progress meter, Markdown homework draft viewer, exam sprint runner, and full visual `UserPersonaState` editor.
- **Windows Integration:** System tray icon & minimize-to-tray, native Windows Toast reminders, autostart toggle, and secure token storage in **Windows Credential Manager** (`keyring`).

## Development & Build

```powershell
# Install frontend dependencies
npm install

# Run live Tauri dev app (Vite port 1420 + Rust shell)
npm run tauri dev

# Build standalone debug executable
npx tauri build --debug --no-bundle
```

## Verification

```powershell
npm run typecheck
npm run test
npm run build
cd src-tauri
cargo test
cargo check --all-targets
```
