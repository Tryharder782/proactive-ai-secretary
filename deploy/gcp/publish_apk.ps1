<#
.SYNOPSIS
    Build a universal tokenless Android APK (-PuniversalOta=true), verify its V2 signing cert,
    and stream-publish it to the GCP server for manual in-app updates.
.EXAMPLE
    .\deploy\gcp\publish_apk.ps1 -VersionCode 2 -VersionName "2026.11.2" -ReleaseNotes "OTA updater + 403 retry"
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [int]$VersionCode,

    [Parameter(Mandatory = $true)]
    [string]$VersionName,

    [string]$ReleaseNotes = "",
    [string]$BaseUrl = "",
    [string]$ExpectedCertSha256 = $env:ANDROID_SIGNING_CERT_SHA256
)

$ErrorActionPreference = 'Stop'

if ($VersionCode -lt 1) {
    throw "VersionCode must be >= 1"
}
if ([string]::IsNullOrWhiteSpace($VersionName)) {
    throw "VersionName must not be empty"
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
Push-Location $repoRoot
try {
    if (-not $env:JAVA_HOME) {
        $defaultJbr = "C:\Program Files\Android\Android Studio\jbr"
        if (Test-Path $defaultJbr) {
            $env:JAVA_HOME = $defaultJbr
        }
    }

    $rev = (git rev-parse HEAD).Trim()
    if ($LASTEXITCODE -ne 0 -or $rev -notmatch '^[0-9a-f]{40}$') {
        throw "Failed to resolve git HEAD to a 40-char hex SHA."
    }

    Write-Host "Building universal tokenless OTA APK (revision=$rev, version=$VersionName ($VersionCode))..."
    Push-Location (Join-Path $repoRoot "android-app")
    try {
        .\gradlew.bat :app:assembleDebug "-PuniversalOta=true" --no-daemon --console=plain
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle :app:assembleDebug -PuniversalOta=true failed."
        }
    } finally {
        Pop-Location
    }

    $apkPath = Join-Path $repoRoot "android-app\app\build\outputs\apk\debug\app-debug.apk"
    if (-not (Test-Path $apkPath)) {
        throw "APK not found at $apkPath"
    }

    $apksigner = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\build-tools\*\apksigner.bat" |
        Sort-Object FullName -Descending |
        Select-Object -First 1 -ExpandProperty FullName
    if (-not $apksigner) {
        throw "apksigner.bat not found under Android SDK build-tools."
    }

    $certOut = & $apksigner verify --print-certs $apkPath 2>&1 | Out-String
    if ($LASTEXITCODE -ne 0) {
        throw "APK V2 signing certificate verification failed."
    }
    if (-not [string]::IsNullOrWhiteSpace($ExpectedCertSha256) -and ($certOut -notmatch [regex]::Escape($ExpectedCertSha256.ToLowerInvariant()))) {
        throw "APK V2 signing certificate does not match ExpectedCertSha256."
    }

    $apkSha256 = (Get-FileHash -Algorithm SHA256 $apkPath).Hash.ToLowerInvariant()
    $apkSize = (Get-Item $apkPath).Length
    Write-Host "Verified APK signature, size=$apkSize bytes, sha256=$apkSha256"

    $pyExe = Join-Path $repoRoot "backend\.venv\Scripts\python.exe"
    if (-not (Test-Path $pyExe)) {
        throw "Python venv not found at $pyExe"
    }

    $pyScript = @'
import hashlib
import json
import os
import sys
from pathlib import Path
from urllib.parse import urlencode

import httpx

root = Path(sys.argv[1])
apk_path = Path(sys.argv[2])
version_code = int(sys.argv[3])
version_name = sys.argv[4]
revision = sys.argv[5]
release_notes = sys.argv[6]
expected_sha = sys.argv[7].lower()
base_override = sys.argv[8].strip() if len(sys.argv) > 8 else ""

sys.path.insert(0, str(root / "backend"))
from app.config import Settings

props = {}
prop_file = root / "android-app" / "local.properties"
if prop_file.exists():
    for line in prop_file.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip().replace("\\:", ":")

base_url = (
    base_override
    or props.get("RELEASE_BACKEND_BASE_URL")
    or os.environ.get("RELEASE_BACKEND_BASE_URL", "")
).rstrip("/")
if not base_url:
    raise SystemExit("Pass -BaseUrl or configure RELEASE_BACKEND_BASE_URL")

settings = Settings()
internal_token = settings.internal_api_token.get_secret_value()
device_token = props.get("DEVICE_API_TOKEN") or os.environ.get("DEVICE_API_TOKEN", "")
if not device_token and settings.device_tokens:
    device_token = next(iter(settings.device_tokens.values()))[0].get_secret_value()

if not internal_token or not device_token:
    raise SystemExit("Both INTERNAL_API_TOKEN and a device token must be configured")

params = urlencode(
    {
        "version_code": version_code,
        "version_name": version_name,
        "revision": revision,
        "release_notes": release_notes,
        "expected_sha256": expected_sha,
    }
)
upload_url = f"{base_url}/internal/app-releases/android?{params}"

def file_chunks(path: Path, chunk_size: int = 262144):
    with path.open("rb") as handle:
        while chunk := handle.read(chunk_size):
            yield chunk

with httpx.Client(timeout=httpx.Timeout(connect=15.0, write=180.0, read=60.0, pool=15.0)) as client:
    resp = client.put(
        upload_url,
        headers={
            "Authorization": f"Bearer {internal_token}",
            "Content-Type": "application/vnd.android.package-archive",
        },
        content=file_chunks(apk_path),
    )
    if resp.status_code != 200:
        raise SystemExit(f"Upload failed: HTTP {resp.status_code} {resp.text[:300]}")
    uploaded = resp.json()

    check = client.get(
        f"{base_url}/api/v1/system/app-update",
        headers={"Authorization": f"Bearer {device_token}"},
    )
    if check.status_code != 200:
        raise SystemExit(f"Verification GET failed: HTTP {check.status_code}")
    meta = check.json()
    if not meta.get("available") or meta.get("sha256") != expected_sha or meta.get("revision") != revision:
        raise SystemExit(f"Unexpected live update metadata: {meta}")

print(json.dumps(meta, ensure_ascii=False, indent=2))
'@

    $tmpPy = Join-Path $env:TEMP "publish_apk_upload.py"
    Set-Content -Path $tmpPy -Value $pyScript -Encoding UTF8
    try {
        & $pyExe $tmpPy $repoRoot $apkPath $VersionCode $VersionName $rev $ReleaseNotes $apkSha256 $BaseUrl
        if ($LASTEXITCODE -ne 0) {
            throw "Failed to upload or verify APK release on server."
        }
    } finally {
        Remove-Item $tmpPy -ErrorAction SilentlyContinue
    }
} finally {
    Pop-Location
}
