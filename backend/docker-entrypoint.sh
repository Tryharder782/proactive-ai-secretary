#!/bin/sh
set -eu
echo "entrypoint_start"
START_NS="$(python -c 'import time; print(time.monotonic_ns())')"
python -m app.db.migrate
DURATION_MS="$(python -c 'import sys, time; print((time.monotonic_ns() - int(sys.argv[1])) // 1000000)' "$START_NS")"
echo "entrypoint_migrations_done duration_ms=$DURATION_MS"
echo "entrypoint_exec_uvicorn"
exec "$@"
