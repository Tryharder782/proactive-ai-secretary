# Proactive AI Secretary — Персональный ИИ-секретарь, анти-прокрастинация и личный бюджет

[English](README.md) | **Русский**

[![Release v0.8.0](https://img.shields.io/badge/Release-v0.8.0-blue.svg)](https://github.com/Tryharder782/proactive-ai-secretary/releases/tag/v0.8.0)
[![Backend CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/backend-ci.yml)
[![Desktop CI](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml/badge.svg)](https://github.com/Tryharder782/proactive-ai-secretary/actions/workflows/desktop-ci.yml)
[![Python 3.12](https://img.shields.io/badge/Python-3.12%2B-3776AB?logo=python&logoColor=white)](backend/pyproject.toml)
[![FastAPI](https://img.shields.io/badge/FastAPI-GenAI%20SDK%202.34-009688?logo=fastapi&logoColor=white)](backend/app/main.py)
[![Android 17](https://img.shields.io/badge/Android-API%2037%20%7C%20Compose-3DDC84?logo=android&logoColor=white)](android-app/README.md)
[![Tauri 2](https://img.shields.io/badge/Desktop-Tauri%202%20%7C%20Glassmorphism-24C8DB?logo=tauri&logoColor=white)](desktop-app/README.md)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](backend/migrations)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Мультиплатформенный проактивный ИИ-секретарь, движок эскалации против прокрастинации и личный кошелёк на базе **Google Gemini (`google-genai==2.34.0`: `models.generate_content`, Interactions API и Live API)**, **PostgreSQL 16 (`pgvector`)**, **Android 17 (API 37)**, **Windows Tauri 2 (Glassmorphism)** и адаптивного роутинга **`ПК-сервер -> GCP`**.

---

## Ключевые архитектурные особенности (`v0.8.0`)

1. **Быстрый тракт `generate_content` и трёхслойная память (`P-73`):**
   - Оркестратор и вопросы работают через `client.aio.models.generate_content` (`gemini-4-hydrogen`, `thinking_level="low"` по умолчанию) с Implicit Prefix Caching, детерминированным fast-confirm обходом Round 2, CTE-запросом в 1 SQL RTT (`persona` + 36ч задачи + 7-дневный срез `<UPCOMING_WEEK>`) и серверной памятью до 4 последних реплик (`025_orchestrator_turn_memory.sql`) без раздувания клиентского `messages=[...]`.
   - Тьютор, воркер ДЗ, ночной архивариус (03:00) и поиск/карты работают в изолированных сессиях через `interactions.create`; «Идеи», «Кошелёк», «Экранное время» и аналитика тратят **0 токенов в покое**.
2. **Адаптивный роутинг `ПК в трее -> GCP фолбэк` (`P-72`):**
   - Сервер на домашнем ПК (`deploy/pc/`: Windows-трей, авто-поднимающийся OpenSSH-туннель к единой БД на GCP и внешний HTTPS/WSS через Tailscale Funnel) обрабатывает запросы приоритетно, а Android/Desktop автоматически переключаются на 24/7 GCP при недоступности ПК без повторной отправки мутаций.
3. **Личный кошелёк и мультивалютный FX (`P-70`):**
   - Вкладка **«Бюджет»** с учётом доходов и расходов голосом, текстом или по фото/PDF чека (`manage_finance`, 9 расходных + 4 доходных категории), ежедневным авто-кэшем курсов валют и наглядной строкой темпа трат при заданном лимите.
4. **Мультимодальные вложения в оверлее и приложении (`P-74`):**
   - Прикрепление до 4 фотографий, PDF, DOCX (с безопасным извлечением текста на клиенте) и UTF-8 текстовых файлов в дополнение к скриншоту экрана как из системного оверлея (`AssistOverlayHandoff`), так и внутри приложения.
5. **Идеи, транспорт/погода/веб-поиск, аналитика и самообновление (`P-56`–`P-69`):**
   - Вкладка **«Идеи»** (`017`), гибридный планировщик маршрутов и погоды (`plan_commute`), `lookup_place_info` / `search_web` / `read_webpage`, детализация токенов и стоимости в USD (**«Расход ИИ / API»**), добровольная отключаемая статистика экранного времени (**«Экранное время»**), краш-устойчивая телеметрия (`023`), локальные медиавложения к задачам и встроенное OTA-обновление APK из **«Пульта»**.
6. **Эскалация на Android 17 и ПК-клиент Tauri 2:**
   - Несмахиваемый `FullScreenLockActivity` (`AlarmManager.setAlarmClock` + `gemini-3.8-live`, кастомный перенос `1..240` мин, авто-снятие при закрытии задачи на сервере, очистка осиротевших будильников) и десктоп-клиент Glassmorphism (`Alt+Space` + `xcap` захват экрана, Focus Pill, Live Voice).

---

## Модели Gemini

| Назначение | Модель и API | Детали |
|---|---|---|
| Оркестратор и быстрые вопросы (`low` / `medium`) | `gemini-4-hydrogen` (`models.generate_content`) | Implicit Prefix Cache, `<UPCOMING_WEEK>`, 4-turn серверная память, вложения |
| Учебный тьютор / воркер ДЗ / ночной архивариус | `gemini-4-hydrogen` (`interactions.create`) | Изолированные сессии + `<CACHED_STUDY_MATERIAL>`, строгий JSON в 03:00 |
| Веб-поиск и Google Карты (`search_web` / `lookup_place_info`) | `gemini-4-hydrogen` (`interactions.create`) | Выделенные подвызовы встроенного поиска и карт |
| Голос в реальном времени | `gemini-3.8-live` (Live API) | Полнодуплексный аудиопоток 16kHz/24kHz по `/ws/v1/live-voice` |
| Голосовые пинки и векторный поиск | `gemini-3.8-flash-tts` / `gemini-embedding-001` | Предварительный синтез WAV + 768-d эмбеддинги в `episodic_logs` |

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

### 3. ПК-сервер в системном трее Windows ([`deploy/pc/`](deploy/pc/README.md))

```powershell
.\deploy\pc\sync_env_from_gcp.ps1 -RemoteHost <your-gcp-ip> -RemoteUser <your-ssh-user>
.\deploy\pc\install_autostart.ps1
wscript.exe .\deploy\pc\start_tray_hidden.vbs
```

### 4. Десктоп-приложение Windows ([`desktop-app/`](desktop-app/README.md))

```powershell
cd desktop-app
npm install
npm run tauri dev
```

### 5. Android-клиент ([`android-app/`](android-app/README.md))

Укажите `sdk.dir`, `DEBUG_BACKEND_BASE_URL` и `DEVICE_API_TOKEN` (и опционально `RELEASE_BACKEND_BASE_URL` / `PC_BACKEND_BASE_URL`) в `android-app/local.properties`, затем выполните сборку:

```powershell
cd android-app
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

---

## Проверки качества (CI)

- **Backend:** `.\.venv\Scripts\python -m ruff check . ..\deploy\pc\pc_server_runner.py`, `.\.venv\Scripts\python -m scripts.check_token_budget`, `.\.venv\Scripts\python -m pytest -q -m "not integration"` (и `-m integration` с PostgreSQL 16 + `pgvector`).
- **Desktop:** `npm run typecheck`, `npm run test`, `npm run build` и `cargo test` в `desktop-app/src-tauri/`.
- **Android:** `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin`.

---

## Полезные документы

- [English README](README.md) · [История изменений (`CHANGELOG.md`)](CHANGELOG.md)
- [Документация бэкенда (`backend/`)](backend/README.md) · [ПК-сервер в трее (`deploy/pc/`)](deploy/pc/README.md)
- [Android-клиент (`android-app/`)](android-app/README.md) · [Desktop-клиент (`desktop-app/`)](desktop-app/README.md)
- [Архитектура системы](docs/ARCHITECTURE.md) · [Текущий базовый статус](docs/CHECKPOINT.md)
- [Журнал архитектурных решений (`ADR-001`–`ADR-100`)](docs/DECISIONS.md)
- [Справочник Google GenAI SDK](docs/sdk-reference/google-genai-interactions.md)
- [Правила контрибуции](CONTRIBUTING.md) · [Безопасность](SECURITY.md) · [Лицензия MIT](LICENSE)
