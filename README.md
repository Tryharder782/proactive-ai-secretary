# Proactive AI Life-Manager & Escalation Engine (Nov 2026 Stack)

Монорепозиторий продакшн-системы проактивного ИИ-ассистента на Android 17 (API 37) и FastAPI (`Interactions API`).

## Быстрый старт в Antigravity IDE

1. Распакуй архив и открой папку `proactive-ai-escalator` в **Antigravity** (`File -> Open Folder...`).
2. Инициализируй локальный Git-репозиторий (и при желании привяжи к своему GitHub):
   ```bash
   git init
   git add .
   git commit -m "feat: initial Stage 1-3 architecture (PostgreSQL, FastAPI Interactions API, Android 17)"
   ```
3. Запусти базу данных PostgreSQL 16 + `pgvector` (миграция `001_init_schema.sql` накатится автоматически):
   ```bash
   cp .env.example .env
   docker compose up -d db
   ```
4. Подними FastAPI-бэкенд в терминале Antigravity:
   ```bash
   cd backend
   python3 -m venv .venv
   source .venv/bin/activate  # На Windows: .venv\Scripts\activate
   pip install -r requirements.txt
   uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
   ```
5. Для сборки Android-клиента (`android-app/`):
   Убедись, что установлен Android SDK (API 37), и выполни:
   ```bash
   cd android-app
   ./gradlew assembleDebug
   ```
