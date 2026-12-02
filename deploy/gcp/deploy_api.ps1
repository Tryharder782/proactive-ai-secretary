<#
.SYNOPSIS
    Zero-bloat, expected-revision-guarded production API deploy to the GCP e2-micro VM.
.EXAMPLE
    .\deploy\gcp\deploy_api.ps1 -ExpectedRevision <40-char-deployed-git-sha> -RollbackTag P62
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ExpectedRevision,

    [Parameter(Mandatory = $true)]
    [string]$RollbackTag,

    [string]$TargetRevision = "HEAD",
    [string]$Project = $env:GCP_PROJECT,
    [string]$Zone = "us-west1-b",
    [string]$Instance = $env:GCP_INSTANCE,
    [string]$GcloudPath = $(if ($env:GCLOUD_BIN) { $env:GCLOUD_BIN } else { "gcloud" })
)

$ErrorActionPreference = 'Stop'

if ($ExpectedRevision -notmatch '^[0-9a-f]{40}$') {
    throw "ExpectedRevision must be a 40-char lowercase hex git SHA, got '$ExpectedRevision'."
}
if ($RollbackTag -notmatch '^[A-Za-z0-9._-]+$') {
    throw "RollbackTag contains invalid characters: '$RollbackTag'."
}
if ([string]::IsNullOrWhiteSpace($Project) -or [string]::IsNullOrWhiteSpace($Instance)) {
    throw "Pass -Project and -Instance or set GCP_PROJECT and GCP_INSTANCE."
}
if (-not (Test-Path $GcloudPath) -and -not (Get-Command $GcloudPath -ErrorAction SilentlyContinue)) {
    throw "gcloud launcher not found at '$GcloudPath'. Pass -GcloudPath or set GCLOUD_BIN."
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
Push-Location $repoRoot
$tarPath = $null
$scriptPath = $null

try {
    $sha = (git rev-parse $TargetRevision).Trim()
    if ($LASTEXITCODE -ne 0 -or $sha -notmatch '^[0-9a-f]{40}$') {
        throw "Failed to resolve TargetRevision '$TargetRevision' to a 40-char git SHA."
    }
    $short = $sha.Substring(0, 7)

    $tarPath = Join-Path $env:TEMP "assistant-release-$short.tar.gz"
    $scriptPath = Join-Path $env:TEMP "deploy_api_$short.sh"

    git archive --format=tar.gz --output="$tarPath" $sha
    if ($LASTEXITCODE -ne 0) {
        throw "git archive failed for revision $sha."
    }

    $tpl = @'
#!/usr/bin/env bash
set -euo pipefail

EXPECTED_REV="__EXPECTED_REV__"
TARGET_REV="__TARGET_REV__"
SHORT_REV="__SHORT_REV__"
ROLLBACK_TAG="__ROLLBACK_TAG__"
DEPLOY_DIR="$HOME/assistant-secretary"
ROLLBACK_DIR="$HOME/rollback-${ROLLBACK_TAG}-${SHORT_REV}"
TARBALL="/tmp/assistant-release-${SHORT_REV}.tar.gz"
SCRIPT_PATH="/tmp/deploy_api_${SHORT_REV}.sh"
STAGE_DIR="/tmp/stage-${SHORT_REV}"

ACTUAL_REV="$(docker exec proactive_ai_api cat /app/app/_revision.txt 2>/dev/null || true)"
if [ "$ACTUAL_REV" != "$EXPECTED_REV" ]; then
  echo "ERROR: Expected live revision $EXPECTED_REV, found '$ACTUAL_REV'"
  exit 1
fi
echo "Verified live revision: $ACTUAL_REV"

cd "$DEPLOY_DIR"
mkdir -p "$ROLLBACK_DIR"
cp -a .env "$ROLLBACK_DIR/.env"
chmod 600 "$ROLLBACK_DIR/.env"
cp -a docker-compose.prod.yml "$ROLLBACK_DIR/docker-compose.prod.yml"
rm -rf "$ROLLBACK_DIR/backend"
cp -a backend "$ROLLBACK_DIR/backend"
docker inspect --format '{{.Image}}' proactive_ai_api > "$ROLLBACK_DIR/prior_image_id.txt"

docker exec proactive_ai_db sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' | gzip -c > "$ROLLBACK_DIR/pre_deploy_db.sql.gz"
ls -lh "$ROLLBACK_DIR/pre_deploy_db.sql.gz"
echo "Saved rollback snapshot at $ROLLBACK_DIR"

rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR"
tar -xzf "$TARBALL" -C "$STAGE_DIR"

for sub in app migrations scripts tests; do
  if [ -d "$STAGE_DIR/backend/$sub" ]; then
    rm -rf "$DEPLOY_DIR/backend/$sub"
    cp -a "$STAGE_DIR/backend/$sub" "$DEPLOY_DIR/backend/$sub"
  fi
done
for f in pyproject.toml Dockerfile .dockerignore docker-entrypoint.sh uv.lock requirements.txt; do
  if [ -f "$STAGE_DIR/backend/$f" ]; then
    cp -a "$STAGE_DIR/backend/$f" "$DEPLOY_DIR/backend/$f"
  fi
done
cp -a "$STAGE_DIR/docker-compose.prod.yml" "$DEPLOY_DIR/docker-compose.prod.yml"
if [ -f "$STAGE_DIR/.env.example" ]; then
  cp -a "$STAGE_DIR/.env.example" "$DEPLOY_DIR/.env.example"
fi

export BUILD_REVISION="$TARGET_REV"
docker compose -f docker-compose.prod.yml build api

UP_START_SEC="$(date +%s)"
set +e
docker compose -f docker-compose.prod.yml up -d --no-deps --wait api
UP_RC=$?
set -e
UP_ELAPSED="$(( $(date +%s) - UP_START_SEC ))"
echo "COMPOSE_UP_RC=$UP_RC UP_ELAPSED_SEC=$UP_ELAPSED"

if [ "$UP_RC" -ne 0 ]; then
  C_STATUS="$(docker inspect --format '{{.State.Status}}' proactive_ai_api 2>/dev/null || echo missing)"
  C_RESTARTS="$(docker inspect --format '{{.RestartCount}}' proactive_ai_api 2>/dev/null || echo -1)"
  C_HEALTH="$(docker inspect --format '{{.State.Health.Status}}' proactive_ai_api 2>/dev/null || echo unknown)"
  if [ "$C_STATUS" = "running" ] && [ "$C_RESTARTS" = "0" ] && [ "$C_HEALTH" = "starting" ]; then
    echo "STARTUP_SLOW_STILL_STARTING elapsed=${UP_ELAPSED}s — polling up to 60s extra"
    for _ in $(seq 1 12); do
      sleep 5
      C_STATUS="$(docker inspect --format '{{.State.Status}}' proactive_ai_api 2>/dev/null || echo missing)"
      C_RESTARTS="$(docker inspect --format '{{.RestartCount}}' proactive_ai_api 2>/dev/null || echo -1)"
      C_HEALTH="$(docker inspect --format '{{.State.Health.Status}}' proactive_ai_api 2>/dev/null || echo unknown)"
      if [ "$C_HEALTH" = "healthy" ]; then
        echo "STARTUP_RECOVERED_HEALTHY total_elapsed=$(( $(date +%s) - UP_START_SEC ))s"
        break
      fi
      if [ "$C_STATUS" != "running" ] || [ "$C_RESTARTS" != "0" ] || [ "$C_HEALTH" = "unhealthy" ]; then
        break
      fi
    done
  fi
fi

INSTALLED_REV="$(docker exec proactive_ai_api cat /app/app/_revision.txt 2>/dev/null || true)"
IMAGE_LABEL_REV="$(docker inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' proactive_ai_api 2>/dev/null || true)"
HEALTH_STATUS="$(docker inspect --format '{{.State.Health.Status}}' proactive_ai_api 2>/dev/null || echo unknown)"
C_STATUS="$(docker inspect --format '{{.State.Status}}' proactive_ai_api 2>/dev/null || echo missing)"
C_RESTARTS="$(docker inspect --format '{{.RestartCount}}' proactive_ai_api 2>/dev/null || echo -1)"
echo "INSTALLED_REV=$INSTALLED_REV LABEL_REV=$IMAGE_LABEL_REV HEALTH=$HEALTH_STATUS STATUS=$C_STATUS RESTARTS=$C_RESTARTS"
if [ "$HEALTH_STATUS" != "healthy" ] || [ "$C_STATUS" != "running" ]; then
  echo "STARTUP_FAILED status=$C_STATUS restarts=$C_RESTARTS health=$HEALTH_STATUS rollback_dir=$ROLLBACK_DIR"
  docker logs --tail 40 proactive_ai_api 2>&1 || true
  echo "To rollback: restore $ROLLBACK_DIR/{.env,docker-compose.prod.yml,backend} and pre_deploy_db.sql.gz if needed."
  exit 1
fi
if [ "$INSTALLED_REV" != "$TARGET_REV" ] || [ "$IMAGE_LABEL_REV" != "$TARGET_REV" ]; then
  echo "ERROR: Installed revision mismatch: file=$INSTALLED_REV label=$IMAGE_LABEL_REV expected=$TARGET_REV"
  exit 1
fi

echo "=== COLD_START_TIMINGS ==="
docker logs proactive_ai_api 2>&1 | grep -E 'entrypoint_|Application startup complete' | tail -n 10 || true

docker exec proactive_ai_api python -c 'import urllib.request; print("LOCAL_HEALTHZ=" + urllib.request.urlopen("http://127.0.0.1:8000/healthz").read().decode())'

rm -rf "$STAGE_DIR"
rm -f "$TARBALL" "$SCRIPT_PATH"
echo "DEPLOY_SUCCESS rev=$TARGET_REV rollback=$ROLLBACK_DIR"
'@

    $scriptContent = $tpl.Replace('__EXPECTED_REV__', $ExpectedRevision).Replace('__TARGET_REV__', $sha).Replace('__SHORT_REV__', $short).Replace('__ROLLBACK_TAG__', $RollbackTag)
    $scriptContent = $scriptContent -replace "`r`n", "`n"
    [System.IO.File]::WriteAllText($scriptPath, $scriptContent, (New-Object System.Text.UTF8Encoding($false)))

    & $GcloudPath compute scp --project $Project --zone $Zone "$tarPath" "$scriptPath" "${Instance}:/tmp/"
    if ($LASTEXITCODE -ne 0) {
        throw "gcloud compute scp failed with exit code $LASTEXITCODE."
    }

    & $GcloudPath compute ssh --project $Project --zone $Zone $Instance --command "sudo bash /tmp/deploy_api_$short.sh"
    if ($LASTEXITCODE -ne 0) {
        throw "Remote deployment script failed with exit code $LASTEXITCODE."
    }
}
finally {
    if ($tarPath -and (Test-Path $tarPath)) { Remove-Item $tarPath -Force }
    if ($scriptPath -and (Test-Path $scriptPath)) { Remove-Item $scriptPath -Force }
    Pop-Location
}
