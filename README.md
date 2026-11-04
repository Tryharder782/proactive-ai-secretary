# Proactive AI Life-Manager & Escalation Engine

Монорепозиторий проактивного ИИ-ассистента и анти-прокрастинационного движка для **Android 17 (API 37)** и **FastAPI (`google-genai >= 2.34.0` Interactions API + PostgreSQL 16 `pgvector`)**.

## Документация проекта (с чего начать)

- **[`AGENTS.md`](AGENTS.md)** — главные правила для ИИ-агентов (Antigravity / Gemini 4 Argon), инварианты архитектуры и протокол сессии.
- **[`docs/BACKLOG.md`](docs/BACKLOG.md)** — пошаговая очередь задач (`Phase 0` → `Phase 5`) с критериями приёмки.
- **[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)** — детальная схема 3-слойной памяти, потоков данных и Android-интеграции.
- **[`docs/sdk-reference/google-genai-interactions.md`](docs/sdk-reference/google-genai-interactions.md)** — верифицированный справочник по реальному `google-genai==2.34.0` SDK (`interactions.create`, `GenerationConfig`, `steps`, `Live API`).
- **[`docs/DECISIONS.md`](docs/DECISIONS.md)** — журнал архитектурных решений (ADR).

---

## Быстрый старт (Windows / PowerShell в Antigravity)

### 1. Подготовка окружения (`Phase 0` в `docs/BACKLOG.md`)
Убедитесь, что установлены:
- **Python 3.12+** (или пакетный менеджер `uv`: `winget install astral-sh.uv`)
- **Docker Desktop** (для локального контейнера `pgvector/pgvector:pg16`)
- **Android Studio** + **Android SDK Platform 37** (для сборки `android-app/`)

Установка Python для текущего пользователя и проверка версии:
```powershell
winget install --id Python.Python.3.12 --exact --source winget --scope user
py -3.12 --version
```
Используйте явный выбор `py -3.12`: на машине может остаться нерабочая регистрация другой версии Python.

### 2. Переменные окружения и база данных PostgreSQL + `pgvector`
```powershell
Copy-Item .env.example .env
# Укажите ваш реальный GEMINI_API_KEY в файле .env
docker compose up -d db
```

Бэкенд читает `.env` из корня репозитория независимо от текущей папки; переменные окружения
имеют приоритет. Все настройки перечислены с комментариями в `.env.example`.
Без `GEMINI_API_KEY` или с пустым значением сервер завершает запуск с понятной ошибкой.
`ENABLE_REPLY_TTS=false` отключает озвучку обычных ответов и убирает ожидание её синтеза;
голосовые напоминания продолжают работать. Аудио передаётся как base64 WAV.

### 3. Установка и проверка FastAPI-бэкенда
```powershell
cd backend
py -3.12 -m venv .venv
.\.venv\Scripts\python -m pip install --upgrade pip
.\.venv\Scripts\python -m pip install -e ".[dev]"

# Линтер и тесты (Definition of Done для каждого тикета):
.\.venv\Scripts\python -m ruff check .
.\.venv\Scripts\python -m pytest -q

# Запуск dev-сервера:
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

Установка зависимостей, Ruff и pytest проверены на Windows с Python 3.12.10 (2026-11-04):
Ruff — без ошибок, pytest — `6 passed, 4 xfailed`. Для этих модульных тестов база данных
и реальный Gemini API key не требуются; для запуска сервера выполните шаг 2.

Проверка настроенных моделей из папки `backend`:
```powershell
.\.venv\Scripts\python -m scripts.check_models
# Короткие реальные запросы, включая озвучку, embeddings и Live; расходуют API-кредиты:
.\.venv\Scripts\python -m scripts.check_models --probe
```
Каталог подтверждает наличие моделей, а `--probe` отдельно проверяет обращения к API.
При ошибке 402 сервис требует пополнить кредиты проекта в Google AI Studio; ключ в выводе не отображается.

### 4. Работа над проектом через ИИ-агентов

В начале каждой сессии агент читает `docs/BACKLOG.md`, берёт первый открытый тикет со статусом `todo` (начиная с `B-01` → `B-02` → `B-03` → `B-04`), сверяется с `docs/sdk-reference/google-genai-interactions.md`, прогоняет `ruff` и `pytest`, отмечает тикет выполненным и делает атомарный коммит.
