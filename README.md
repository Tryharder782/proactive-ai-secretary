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

Проектная база доступна по `127.0.0.1:55432`; это позволяет использовать её рядом с PostgreSQL,
который уже занимает порт 5432 в Windows. Контейнер хранит данные в томе `pgdata`.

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

# Применить миграции перед запуском приложения:
.\.venv\Scripts\python -m app.db.migrate

# Линтер и тесты (Definition of Done для каждого тикета):
.\.venv\Scripts\python -m ruff check .
.\.venv\Scripts\python -m pytest -q

# Запуск dev-сервера:
.\.venv\Scripts\uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

Установка зависимостей, Ruff и pytest проверены на Windows с Python 3.12.10 (2026-11-04).
Обычные тесты работают без базы и реального Gemini API key. Проверки миграций/векторов можно
включить отдельно: они создают и удаляют только собственные временные базы с именами `as_test_*`.
Пользователь PostgreSQL для этих проверок должен иметь право создавать базы:
```powershell
$env:TEST_DATABASE_URL = 'postgresql://postgres:postgres@127.0.0.1:55432/life_manager'
.\.venv\Scripts\python -m pytest -q
```
Отдельный запуск интеграционных проверок:
```powershell
.\.venv\Scripts\python -m pytest -q -m integration
```
Без `TEST_DATABASE_URL` проверки PostgreSQL пропускаются. В CI для них настроен отдельный job с
сервисом `pgvector/pgvector:pg16`, проверкой готовности и заданным `TEST_DATABASE_URL`; обычный job
выполняет `pytest -m "not integration"`.

С включёнными проверками базы: `139 passed`, из них 16 интеграционных, Ruff — без ошибок.
Проверяются миграции, компактный срез задач, поиск памяти, изоляция пользователей, сохранение/откат
переносов, параллельные обновления и авторизация REST/Live. Тесты не обращаются к Gemini API.

### Доступ к API (B-12)

В `.env` задайте JSON-карту UUID владельца → список токенов его устройств и отдельный служебный секрет:
```dotenv
DEVICE_TOKENS={"00000000-0000-0000-0000-000000000001":["replace_with_random_device_token"]}
INTERNAL_API_TOKEN=replace_with_different_random_service_token
```
Для каждого устройства используйте отдельное случайное значение (например, `secrets.token_urlsafe(32)`).
Пустая карта или пустой служебный секрет запрещают соответствующий доступ. Совпадающие токены,
в том числе между служебным и пользовательским доступом, отклоняются при запуске.

REST-запросы к `/api/v1/*` передают `Authorization: Bearer <device token>`. Владелец определяется
сервером; `user_id` в JSON больше не принимается. `/internal/*` требует `INTERNAL_API_TOKEN` в таком
же заголовке; UUID в служебном пути обозначает целевого пользователя, а не удостоверяет вызывающего.
WebSocket теперь открывается по `/ws/v1/live-voice` с заголовком устройства. Токены в URL не принимаются.
Неверные данные доступа дают HTTP 401; WebSocket отклоняется до подключения к модели.

Продолжение голосового диалога разрешено владельцу только для выданного сервером `interaction_id`
в течение часа после его создания. Чужой, неизвестный или истёкший ID даёт HTTP 403: начните новый
запрос без `previous_interaction_id`. Учебный ответ требует текущую активную сессию своей задачи.

Для локальной Android-сборки задайте тот же токен устройства в игнорируемом
`android-app/local.properties`: `DEVICE_API_TOKEN=<device token>` (буквы, цифры, `_`, `-`).
Он подставляется в `BuildConfig.DEVICE_API_TOKEN`, REST и Live используют его в заголовке.
Это временная конфигурация разработки: выдача токенов и защищённое хранение в установленном приложении
остаются частью P-01/A-04. Удалите токен из серверной карты и перезапустите сервер, чтобы запретить
новые запросы устройства; уже открытое Live-соединение проверяется при следующем подключении.
Не коммитьте `.env` и `local.properties`.

### Миграции существующей базы и полный локальный сброс

Миграции выполняются один раз по порядку, учитываются в `schema_migrations` и проверяются по
контрольной сумме. Уже применённые SQL-файлы менять нельзя — добавляйте следующий номер.
Повторный запуск `python -m app.db.migrate` безопасен; неудачный запуск откатывает изменения и историю.

Если старый том был создан через автоматический запуск `001_init_schema.sql`, сначала проверьте,
что это именно старая база проекта. Из папки `backend` примите её без повторного выполнения `001`:
```powershell
.\.venv\Scripts\python -m app.db.migrate --baseline
```
Этот флаг проверяет наличие основных таблиц, типов и SQL-функций, записывает исходную миграцию
в историю и применяет последующие исправления. Неполная схема отклоняется.

Для **полного удаления локальных данных проекта** выполните из корня репозитория:
```powershell
docker compose down -v
docker compose up -d db
Push-Location backend
.\.venv\Scripts\python -m app.db.migrate
Pop-Location
```
Для обычного обновления удалять том не нужно. Создание схемы теперь выполняет мигратор,
а не механизм первоначальной инициализации контейнера.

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
