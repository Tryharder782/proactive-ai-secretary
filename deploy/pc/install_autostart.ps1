<#
.SYNOPSIS
    Install Windows Startup shortcut for Assistant Secretary PC Tray Server.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$vbsPath = (Resolve-Path (Join-Path $PSScriptRoot "start_tray_hidden.vbs")).Path
$startupDir = [Environment]::GetFolderPath("Startup")
if (-not (Test-Path $startupDir)) {
    New-Item -ItemType Directory -Force -Path $startupDir | Out-Null
}
$lnkPath = Join-Path $startupDir "AssistantSecretaryPcServer.lnk"

$wsh = New-Object -ComObject WScript.Shell
$shortcut = $wsh.CreateShortcut($lnkPath)
$shortcut.TargetPath = "$env:SystemRoot\System32\wscript.exe"
$shortcut.Arguments = "`"$vbsPath`""
$shortcut.WorkingDirectory = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$shortcut.Description = "Proactive AI Secretary PC Server (Tailscale Funnel + GCP DB Tunnel)"
$shortcut.WindowStyle = 7
$shortcut.Save()

Write-Output "Installed Windows logon autostart shortcut: $lnkPath"
