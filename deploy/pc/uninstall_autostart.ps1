<#
.SYNOPSIS
    Remove Windows Startup shortcut for Assistant Secretary PC Tray Server.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$startupDir = [Environment]::GetFolderPath("Startup")
$lnkPath = Join-Path $startupDir "AssistantSecretaryPcServer.lnk"
if (Test-Path $lnkPath) {
    Remove-Item $lnkPath -Force
    Write-Output "Removed autostart shortcut: $lnkPath"
} else {
    Write-Output "Autostart shortcut not present: $lnkPath"
}
