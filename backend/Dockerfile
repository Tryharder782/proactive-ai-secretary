FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    ARTIFACT_DIRECTORY=/app/artifacts
WORKDIR /app

COPY pyproject.toml ./
COPY app ./app
ARG BUILD_REVISION=unknown
RUN python -c "import pathlib,re,sys; v=sys.argv[1]; assert re.fullmatch(r'[0-9a-f]{40}|unknown',v), 'Invalid BUILD_REVISION'; pathlib.Path('app/_revision.txt').write_text(v,encoding='ascii')" "$BUILD_REVISION"
LABEL org.opencontainers.image.revision=$BUILD_REVISION
RUN python -m pip install --no-cache-dir . \
    && groupadd --gid 10001 app \
    && useradd --uid 10001 --gid app --no-create-home app \
    && mkdir /app/artifacts \
    && chown app:app /app/artifacts
COPY migrations ./migrations
COPY --chmod=755 docker-entrypoint.sh ./docker-entrypoint.sh

USER 10001:10001
EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=6 \
    CMD ["python", "-c", "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8000/healthz', timeout=4)"]
ENTRYPOINT ["/app/docker-entrypoint.sh"]
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
