#requires -Version 5.1
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$mutexCreated = $false
$mutex = New-Object System.Threading.Mutex($true, "Local\AssistantSecretaryPcTrayMutex", [ref]$mutexCreated)
if (-not $mutexCreated) {
    exit 0
}

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$venvPython = Join-Path $repoRoot "backend\.venv\Scripts\python.exe"
$runnerScript = Join-Path $PSScriptRoot "pc_server_runner.py"
$dataDir = Join-Path $env:LOCALAPPDATA "AssistantSecretaryPcServer"
$statusFile = Join-Path $dataDir "status.json"
$stopFlag = Join-Path $dataDir "stop.flag"
$logFile = Join-Path $dataDir "logs\server.log"

New-Item -ItemType Directory -Force -Path $dataDir | Out-Null

function New-StatusIcon {
    param([System.Drawing.Color]$FillColor)
    $bmp = New-Object System.Drawing.Bitmap(16, 16)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)
    $borderBrush = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(220, 20, 24, 30))
    $fillBrush = New-Object System.Drawing.SolidBrush($FillColor)
    $g.FillEllipse($borderBrush, 1, 1, 14, 14)
    $g.FillEllipse($fillBrush, 3, 3, 10, 10)
    $borderBrush.Dispose()
    $fillBrush.Dispose()
    $g.Dispose()
    $hIcon = $bmp.GetHicon()
    $icon = [System.Drawing.Icon]::FromHandle($hIcon)
    return @{ Bitmap = $bmp; Icon = $icon; Handle = $hIcon }
}

$icons = @{
    running  = New-StatusIcon ([System.Drawing.Color]::FromArgb(255, 34, 197, 94))
    degraded = New-StatusIcon ([System.Drawing.Color]::FromArgb(255, 245, 158, 11))
    starting = New-StatusIcon ([System.Drawing.Color]::FromArgb(255, 245, 158, 11))
    error    = New-StatusIcon ([System.Drawing.Color]::FromArgb(255, 239, 68, 68))
    stopped  = New-StatusIcon ([System.Drawing.Color]::FromArgb(255, 148, 163, 184))
}

$script:runnerProc = $null
$script:lastStatus = $null

function Start-Runner {
    if (Test-Path $stopFlag) {
        Remove-Item $stopFlag -Force -ErrorAction SilentlyContinue
    }
    if (-not (Test-Path $venvPython)) {
        [System.Windows.Forms.MessageBox]::Show(
            "Не найден Python venv: $venvPython",
            "Ассистент-секретарь ПК",
            [System.Windows.Forms.MessageBoxButtons]::OK,
            [System.Windows.Forms.MessageBoxIcon]::Error
        ) | Out-Null
        return
    }
    if (-not (Test-Path $runnerScript)) {
        return
    }
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $venvPython
    $psi.Arguments = "`"$runnerScript`""
    $psi.WorkingDirectory = (Join-Path $repoRoot "backend")
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Hidden
    $script:runnerProc = [System.Diagnostics.Process]::Start($psi)
}

function Stop-RunnerCleanly {
    if ($script:runnerProc -and -not $script:runnerProc.HasExited) {
        try {
            New-Item -ItemType File -Force -Path $stopFlag | Out-Null
            if (-not $script:runnerProc.WaitForExit(5000)) {
                $script:runnerProc.Kill()
                $script:runnerProc.WaitForExit(2000) | Out-Null
            }
        } catch {
        }
    }
    if (Test-Path $stopFlag) {
        Remove-Item $stopFlag -Force -ErrorAction SilentlyContinue
    }
    $script:runnerProc = $null
}

function Read-StatusJson {
    if (-not (Test-Path $statusFile)) { return $null }
    try {
        $raw = [System.IO.File]::ReadAllText($statusFile, [System.Text.Encoding]::UTF8)
        if ([string]::IsNullOrWhiteSpace($raw)) { return $null }
        return ($raw | ConvertFrom-Json)
    } catch {
        return $null
    }
}

$notifyIcon = New-Object System.Windows.Forms.NotifyIcon
$notifyIcon.Icon = $icons.starting.Icon
$notifyIcon.Text = "Секретарь ПК: запуск..."
$notifyIcon.Visible = $true

$menu = New-Object System.Windows.Forms.ContextMenuStrip
$statusHeaderItem = New-Object System.Windows.Forms.ToolStripMenuItem "Статус: запуск..."
$statusHeaderItem.Enabled = $false
$showStatusItem = New-Object System.Windows.Forms.ToolStripMenuItem "Статус сервера"
$copyUrlItem = New-Object System.Windows.Forms.ToolStripMenuItem "Копировать адрес ПК"
$restartItem = New-Object System.Windows.Forms.ToolStripMenuItem "Перезапустить сервер"
$logsItem = New-Object System.Windows.Forms.ToolStripMenuItem "Открыть логи"
$exitItem = New-Object System.Windows.Forms.ToolStripMenuItem "Остановить и выйти"

[void]$menu.Items.Add($statusHeaderItem)
[void]$menu.Items.Add((New-Object System.Windows.Forms.ToolStripSeparator))
[void]$menu.Items.Add($showStatusItem)
[void]$menu.Items.Add($copyUrlItem)
[void]$menu.Items.Add($restartItem)
[void]$menu.Items.Add($logsItem)
[void]$menu.Items.Add((New-Object System.Windows.Forms.ToolStripSeparator))
[void]$menu.Items.Add($exitItem)

$notifyIcon.ContextMenuStrip = $menu

function Show-StatusDialog {
    $st = Read-StatusJson
    if ($null -eq $st) {
        [System.Windows.Forms.MessageBox]::Show(
            "Статус ещё не сформирован. Проверьте логи.",
            "Ассистент-секретарь ПК",
            [System.Windows.Forms.MessageBoxButtons]::OK,
            [System.Windows.Forms.MessageBoxIcon]::Information
        ) | Out-Null
        return
    }
    $tunnelStr = if ($st.tunnel_ok) { "OK (127.0.0.1:15432 -> GCP DB)" } else { "нет соединения" }
    $apiStr = if ($st.api_ok) { "OK (http://127.0.0.1:8000, node=pc)" } else { "не отвечает" }
    $funnelStr = if ($st.funnel_ok) { "OK ($($st.public_url))" } elseif ($st.funnel_enable_url) { "требуется активация в браузере" } else { "ожидание / отключён" }
    $errLine = if ($st.last_error) { "`nОшибка: $($st.last_error)" } else { "" }
    $msg = "Состояние: $($st.state)`nТуннель БД: $tunnelStr`nAPI на ПК: $apiStr`nTailscale Funnel: $funnelStr`nАптайм: $($st.uptime_sec) сек$errLine"

    if ($st.funnel_enable_url) {
        $ans = [System.Windows.Forms.MessageBox]::Show(
            "$msg`n`nОткрыть страницу активации Tailscale Funnel в браузере?",
            "Ассистент-секретарь ПК",
            [System.Windows.Forms.MessageBoxButtons]::YesNo,
            [System.Windows.Forms.MessageBoxIcon]::Warning
        )
        if ($ans -eq [System.Windows.Forms.DialogResult]::Yes) {
            Start-Process $st.funnel_enable_url | Out-Null
        }
    } else {
        [System.Windows.Forms.MessageBox]::Show(
            $msg,
            "Ассистент-секретарь ПК",
            [System.Windows.Forms.MessageBoxButtons]::OK,
            [System.Windows.Forms.MessageBoxIcon]::Information
        ) | Out-Null
    }
}

$showStatusItem.Add_Click({ Show-StatusDialog })
$notifyIcon.Add_DoubleClick({ Show-StatusDialog })

$copyUrlItem.Add_Click({
    $st = Read-StatusJson
    $url = if ($st -and $st.public_url) { [string]$st.public_url } else { "https://your-pc.ts.net" }
    try {
        [System.Windows.Forms.Clipboard]::SetText($url)
    } catch {
    }
})

$logsItem.Add_Click({
    if (Test-Path $logFile) {
        Start-Process "notepad.exe" -ArgumentList "`"$logFile`"" | Out-Null
    } else {
        [System.Windows.Forms.MessageBox]::Show("Лог-файл пока не создан: $logFile", "Ассистент-секретарь ПК") | Out-Null
    }
})

$timer = New-Object System.Windows.Forms.Timer
$timer.Interval = 2000

$restartItem.Add_Click({
    $timer.Stop()
    $notifyIcon.Icon = $icons.starting.Icon
    $notifyIcon.Text = "Секретарь ПК: перезапуск..."
    Stop-RunnerCleanly
    Start-Runner
    $timer.Start()
})

$exitItem.Add_Click({
    $timer.Stop()
    Stop-RunnerCleanly
    $notifyIcon.Visible = $false
    $notifyIcon.Dispose()
    [System.Windows.Forms.Application]::ExitThread()
})

$timer.Add_Tick({
    if ($script:runnerProc -and $script:runnerProc.HasExited) {
        # Unexpected supervisor crash: restart automatically
        Start-Runner
    }
    $st = Read-StatusJson
    $script:lastStatus = $st
    if ($null -eq $st) {
        $notifyIcon.Icon = $icons.starting.Icon
        $notifyIcon.Text = "Секретарь ПК: запуск..."
        $statusHeaderItem.Text = "Статус: запуск..."
        return
    }
    $stateName = [string]$st.state
    if ($icons.ContainsKey($stateName)) {
        $notifyIcon.Icon = $icons[$stateName].Icon
    }
    $tip = switch ($stateName) {
        "running"  { "Секретарь ПК: активен" }
        "degraded" { "Секретарь ПК: локально OK (Funnel ждёт)" }
        "error"    { "Секретарь ПК: ошибка соединения" }
        "stopped"  { "Секретарь ПК: остановлен" }
        default    { "Секретарь ПК: запуск..." }
    }
    if ($tip.Length -gt 62) { $tip = $tip.Substring(0, 62) }
    $notifyIcon.Text = $tip
    $statusHeaderItem.Text = if ($st.public_url) { "$stateName · $($st.public_url)" } else { "Статус: $stateName" }
})

Start-Runner
$timer.Start()

$ctx = New-Object System.Windows.Forms.ApplicationContext
try {
    [System.Windows.Forms.Application]::Run($ctx)
} finally {
    $timer.Stop()
    $timer.Dispose()
    Stop-RunnerCleanly
    $notifyIcon.Visible = $false
    $notifyIcon.Dispose()
    foreach ($entry in $icons.Values) {
        try { $entry.Icon.Dispose() } catch {}
        try { $entry.Bitmap.Dispose() } catch {}
    }
    try { $mutex.ReleaseMutex() } catch {}
    $mutex.Dispose()
}
