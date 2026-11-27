# Proactive AI Secretary — Персональный ИИ-секретарь и анти-прокрастинационный движок

[English](README.md) | **Русский**

[![Release v0.6.0](https://img.shields.io/badge/Release-v0.6.0-blue.svg)](https://github.com/Tryharder782/proactive-ai-secretary/releases/tag/v0.6.0)
[![Backend CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml)
[![Desktop CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml)
[![Python 3.12](https://img.shields.io/badge/Python-3.12%2B-3776AB?logo=python&logoColor=white)](backend/pyproject.toml)
[![FastAPI](https://img.shields.io/badge/FastAPI-Interactions%20API-009688?logo=fastapi&logoColor=white)](backend/app/main.py)
[![Android 17](https://img.shields.io/badge/Android-API%2037%20%7C%20Compose-3DDC84?logo=android&logoColor=white)](android-app/README.md)
[![Tauri 2](https://img.shields.io/badge/Desktop-Tauri%202%20%7C%20Glassmorphism-24C8DB?logo=tauri&logoColor=white)](desktop-app/README.md)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](backend/migrations)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Мультиплатформенный проактивный ИИ-секретарь и движок эскалации против прокрастинации на базе **Google Gemini Interactions API + Live API** (`google-genai==2.34.0`), **PostgreSQL 16 (`pgvector`)**, **Android 17 (API 37)** и десктопного клиента **Windows Tauri 2 в стиле Glassmorphism**.

---

## Ключевые архитектурные особенности

1. **Трёхслойная память без раздувания истории чата:**
   - **Layer 1 (`user_persona_state`):** компактный детерминированный JSON-профиль в `system_instruction` для попадания в Implicit Prefix Caching (обновляется ночным архивариусом в 03:00).
   - **Layer 2 (`tasks_state_machine`):** динамический 36-часовой срез активных задач с минифицированными ключами и учётом часового пояса.
   - **Layer 3 (`episodic_logs`):** векторный архив на `pgvector` (768-d `gemini-embedding-001`, 0 токенов в покое, поиск только по вызову инструмента `search_memory`).
2. **Единый цикл исполнения задач и повторяющиеся интервалы (`P-55`):**
   - Последовательный цикл `Начал → Проверка HH:MM (check_in_at) → Подтверждение дедлайна (Сделал)` с защитой окна сна и автоматическим переводом просроченных дел в «Пропущено».
   - Регулярные рутины (`daily`, `weekdays`, `mon,wed,fri`, `every:Nd` на 1–365 дней и естественные фразы вроде «через день» / «каждые 3 дня») автоматически фиксируются как шаблоны в `recurring_schedules` (`anchor_date`, миграция `016`), проецируются в 7-дневный «План» без дублей и отменяются как по одному дню, так и целиком (`cancel_series`).
3. **Эскалация и 120Hz таймлайн на Android 17 (`P-52`–`P-54`):**
   - Цепочка `soft_push → voice_nag → FullScreenLockActivity` через `AlarmManager.setAlarmClock` и полнодуплексный голосовой канал (`gemini-3.8-live`). Замок снимается **только** после серверного подтверждения переноса с обязательным `fallback_action` или старта учебного спринта.
   - Вкладка «План» визуально разделяет разовые задачи и рутины, рисует непрерывный таймлайн со светящимся маячком активной задачи, поддерживает pull-to-refresh и вынесенную шторку истории `TasksHistorySheet`, а также оптимизирована под 120 Гц без джанка при скролле.
4. **ПК-приложение для Windows (Tauri 2 + Rust + React 19, Glassmorphism):**
   - **Безрамочный интерфейс Glassmorphism:** живой аура-фон, кастомный `TitleBar`, парящий сайдбар и **3 переключаемых стиля стекла** (`Обсидиан` / `Фокус` / `Бумага`).
   - **Адаптивный роутинг серверов (`ПК ↔ Облако`):** при запущенном локальном сервере запросы идут по `127.0.0.1:8000` (единицы мс), при его недоступности — бесшовно переключаются на облачный сервер.
   - **Глобальная командная строка (`Alt+Space`) + захват экрана (`xcap`):** мгновенный скриншот активного окна или экрана со сжатием в JPEG ≤ 1.4 МБ.
   - **Плавающая капсула фокуса (Focus Pill)**, 7-дневный визуальный Timeline, Live Voice 16kHz/24kHz WebSocket-мост, рабочее пространство «Учёба и конспекты» и редактор `UserPersonaState`.

---

## Модели Gemini

| Назначение | Модель | Детали |
|---|---|---|
| Оркестратор / роутер (`thinking_level="medium"`) | `gemini-4-hydrogen` | Interactions API и цепочка `previous_interaction_id` |
| Учебный тьютор (`thinking_level="medium"`) | `gemini-4-hydrogen` | Изолированная сессия без истории + `<CACHED_STUDY_MATERIAL>` |
| Фоновый воркер ДЗ и ночной архивариус | `gemini-4-hydrogen` | Lease-fenced фоновые черновики + строгий JSON-отчёт в 03:00 |
| Голос в реальном времени | `gemini-3.8-live` | Полнодуплексный аудиопоток через `/ws/v1/live-voice` |
| Голосовые пинки и озвучка | `gemini-3.8-flash-tts` | Предварительный синтез WAV для точных будильников |
| Векторный поиск памяти | `gemini-embedding-001` | 768-мерные эмбеддинги в HNSW-индексе `episodic_logs` |

---

## Быстрый старт

### 1. База данных и `.env`

```powershell
Copy-Item .env.example .env
# Заполните GEMINI_API_KEY, DEVICE_TOKENS и INTERNAL_API_TOKEN
docker compose up -d db
```

### 2. Бэкенд ([`backend/`](backend/README.md))

```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install --upgrade pip
.\.venv\Scripts\python -m pip install -e ".[dev]"
.\.venv\Scripts\python -m app.db.migrate
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

### 3. ПК-версия для Windows ([`desktop-app/`](desktop-app/README.md))

```powershell
cd desktop-app
npm install
npm run tauri dev
```

В разделе **Настройки** укажите ваш `device_api_token` (сохраняется в **Windows Credential Manager**) и проверьте подключение. Подробности: [desktop-app/README.md](desktop-app/README.md) и [ADAPTIVE_ROUTING.md](desktop-app/docs/ADAPTIVE_ROUTING.md).

### 4. Android-клиент ([`android-app/`](android-app/README.md))

Укажите `sdk.dir`, `DEBUG_BACKEND_BASE_URL` и `DEVICE_API_TOKEN` в игнорируемом `android-app/local.properties`, затем соберите:

```powershell
cd android-app
.\gradlew.bat assembleDebug
```

### 5. Деплой 24/7 на GCP Free Tier (`e2-micro`)

Готовая конфигурация Docker Compose + Caddy с автоматическим Let's Encrypt TLS и доменом `.sslip.io` описана в [`deploy/gcp/RELEASE.md`](deploy/gcp/RELEASE.md) и [`docker-compose.prod.yml`](docker-compose.prod.yml).

---

## Проверки качества (CI)

- **Backend:** `.\.venv\Scripts\python -m ruff check .`, `.\.venv\Scripts\python -m scripts.check_token_budget`, `.\.venv\Scripts\python -m pytest -q -m "not integration"` (и `-m integration` с PostgreSQL 16 + `pgvector`).
- **Desktop:** `npm run typecheck`, `npm run test`, `npm run build` и `cargo test` в `desktop-app/src-tauri/`.
- **Android:** `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`.

---

## Полезные документы

- [English README](README.md)
- [История изменений (`CHANGELOG.md`)](CHANGELOG.md)
- [Документация бэкенда (`backend/`)](backend/README.md)
- [Android-клиент (`android-app/`)](android-app/README.md)
- [Desktop-клиент (`desktop-app/`)](desktop-app/README.md)
- [Архитектура системы](docs/ARCHITECTURE.md) · [Текущий базовый статус](docs/CHECKPOINT.md)
- [Журнал архитектурных решений (ADR)](docs/DECISIONS.md)
- [Справочник Google GenAI Interactions SDK](docs/sdk-reference/google-genai-interactions.md)
- [Правила контрибуции](CONTRIBUTING.md) · [Безопасность](SECURITY.md) · [Лицензия MIT](LICENSE)
