<#
.SYNOPSIS
  Локальна заміна CI (.github/workflows/android.yml) без хвилин GitHub.

.DESCRIPTION
  Кроки:
    1. Кодування файлів: UTF-8 без BOM (крім *.ps1, яким BOM потрібен для Windows PowerShell 5.1)
    2. Юніт-тести               (testDebugUnitTest)
    3. Android lint             (lintDebug, помилки валять збірку)
    4. Release з R8             (assembleRelease)
    5. Без мережевих дозволів   (aapt dump permissions по release-APK: offline-first з ТЗ)
  -Fast лишає кроки 1–3, -ReleaseOnly — лише 4–5 (так їх викликає ~/.ci-local/ci.js).
  -Instrumented додає інструментальні тести, лише на емуляторі: уже запущеному або з -Avd.
  З підключеним телефоном вони не стартують: Gradle при іншому підписі видаляє встановлений
  додаток разом із нотатками (сталося 25.12.2026).

.EXAMPLE
  .\scripts\ci-local.ps1 -Fast
  .\scripts\ci-local.ps1
  .\scripts\ci-local.ps1 -Instrumented -Avd BV_API35
#>
param(
  [switch]$Fast,
  [switch]$ReleaseOnly,
  [switch]$Instrumented,
  # AVD, який підняти без вікна для -Instrumented. Без нього береться вже запущений емулятор.
  [string]$Avd
)

$ErrorActionPreference = 'Stop'
# Кирилиця у виводі, навіть коли його читає інша програма (ci.js, лог) через pipe
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
Set-Location (Split-Path -Parent $PSScriptRoot)

$results = [System.Collections.Generic.List[object]]::new()
$emulator = $null
$adbExe = $null

function Invoke-Step([string]$Name, [scriptblock]$Body) {
  Write-Host "`n=== $Name ===" -ForegroundColor Cyan
  $sw = [System.Diagnostics.Stopwatch]::StartNew()
  $ok = $true
  try {
    $global:LASTEXITCODE = 0
    & $Body
    if ($LASTEXITCODE -ne 0) { $ok = $false }
  } catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    $ok = $false
  }
  $sw.Stop()
  $results.Add([pscustomobject]@{ Step = $Name; Ok = $ok; Time = $sw.Elapsed.ToString('mm\:ss') })
  if (-not $ok) { throw "Крок «$Name» не пройшов." }
}

function Write-Summary {
  Write-Host "`n--- Підсумок ---" -ForegroundColor Cyan
  foreach ($r in $results) {
    $mark = if ($r.Ok) { 'OK  ' } else { 'FAIL' }
    $color = if ($r.Ok) { 'Green' } else { 'Red' }
    Write-Host ("{0} {1}  {2}" -f $mark, $r.Time, $r.Step) -ForegroundColor $color
  }
}

function Get-SdkDir {
  if ($env:ANDROID_HOME) { return $env:ANDROID_HOME }
  $line = Select-String -Path local.properties -Pattern '^sdk\.dir=(.+)$' -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($line) { return ($line.Matches[0].Groups[1].Value -replace '\\:', ':' -replace '\\\\', '\') }
  throw 'Android SDK не знайдено: задайте ANDROID_HOME або sdk.dir у local.properties.'
}

try {
  if (-not $ReleaseOnly) {
    Invoke-Step 'Кодування файлів (UTF-8 без BOM)' {
      $utf8 = New-Object System.Text.UTF8Encoding($false, $true)  # throwOnInvalidBytes
      $bad = @()
      $files = git ls-files -- '*.kt' '*.kts' '*.xml' '*.md' '*.txt' '*.json' '*.yml' '*.pro' '*.properties'
      foreach ($f in $files) {
        $path = Join-Path (Get-Location) $f
        if (-not (Test-Path -LiteralPath $path)) { continue }  # deleted in the working tree, not yet committed
        $bytes = [System.IO.File]::ReadAllBytes($path)
        if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) { $bad += "$f — BOM"; continue }
        try { [void]$utf8.GetString($bytes) } catch { $bad += "$f — не UTF-8" }
        # BOM посеред файла (зловили lint ByteOrderMark у BackupManager.kt)
        for ($i = 3; $i -le $bytes.Length - 3; $i++) {
          if ($bytes[$i] -eq 0xEF -and $bytes[$i + 1] -eq 0xBB -and $bytes[$i + 2] -eq 0xBF) { $bad += "$f — BOM посеред файла"; break }
        }
      }
      if ($bad.Count) { $bad | ForEach-Object { Write-Host $_ -ForegroundColor Red }; throw "Файлів з проблемами кодування: $($bad.Count)" }
      Write-Host "Перевірено файлів: $(@($files).Count)"
    }

    Invoke-Step 'Unit tests' { .\gradlew.bat testDebugUnitTest }
    Invoke-Step 'Lint'       { .\gradlew.bat lintDebug }
  }

  if (-not $Fast) {
    # -PallowDebugSignedRelease: check R8/minification without the real key (not publishable)
    Invoke-Step 'Release build (R8 APK + AAB)' { .\gradlew.bat assembleRelease bundleRelease -PallowDebugSignedRelease }

    Invoke-Step 'Без мережевих дозволів (offline-first)' {
      $sdk = Get-SdkDir
      $aapt = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Sort-Object { [version]($_.Name -replace '-.*$', '') } -Descending |
        ForEach-Object { Join-Path $_.FullName 'aapt.exe' } | Where-Object { Test-Path $_ } | Select-Object -First 1
      if (-not $aapt) { throw 'aapt.exe не знайдено в build-tools.' }
      $apk = 'app\build\outputs\apk\release\app-release.apk'
      $perms = & $aapt dump permissions $apk | Select-String "name='([^']+)'" | ForEach-Object { $_.Matches[0].Groups[1].Value }
      $perms | ForEach-Object { Write-Host "  $_" }
      $network = $perms | Where-Object { $_ -match '\.(INTERNET|ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE)$' }
      if ($network) { throw "У release-APK є мережеві дозволи: $($network -join ', ')" }
      $size = (Get-Item $apk).Length / 1MB
      Write-Host ("Розмір release-APK: {0:N2} МБ (ціль ТЗ: 2–5 МБ або менше)" -f $size)
      $global:LASTEXITCODE = 0
    }
  }

  if ($Instrumented) {
    # emulator/adb are usually not on PATH: take them from the Android SDK
    $sdk = Get-SdkDir
    $script:adbExe = Join-Path $sdk 'platform-tools\adb.exe'
    $emulatorExe = Join-Path $sdk 'emulator\emulator.exe'
    if ($Avd) {
      Invoke-Step "Емулятор $Avd" {
        $script:emulator = Start-Process $emulatorExe -PassThru -WindowStyle Hidden -ArgumentList @(
          '-avd', $Avd, '-no-window', '-no-audio', '-no-boot-anim', '-no-snapshot-save',
          '-gpu', 'swiftshader_indirect')
        & $script:adbExe wait-for-device
        do { Start-Sleep 3 } until (((& $script:adbExe shell getprop sys.boot_completed 2>$null) -join '').Trim() -eq '1')
        $global:LASTEXITCODE = 0
      }
    }
    Invoke-Step 'Інструментальні тести' {
      $serials = @(& $script:adbExe devices | Select-String '^(\S+)\s+\S+' | ForEach-Object { $_.Matches[0].Groups[1].Value } | Where-Object { $_ -ne 'List' })
      $physical = @($serials | Where-Object { $_ -notlike 'emulator-*' })
      if ($physical.Count) { throw "Підключено фізичний пристрій ($($physical.Count)). Відʼєднайте його: тести видалили б з нього додаток і нотатки." }
      if (-not $serials.Count) { throw 'Немає запущеного емулятора: додайте -Avd <назва>.' }
      # Pinned to the emulator even if a phone gets plugged in while Gradle is building
      $previousSerial = $env:ANDROID_SERIAL
      $env:ANDROID_SERIAL = $serials[0]
      try { .\gradlew.bat connectedDebugAndroidTest } finally { $env:ANDROID_SERIAL = $previousSerial }
    }
  }

  Write-Summary
  Write-Host "`nУсе зелене." -ForegroundColor Green
}
catch {
  Write-Summary
  Write-Host "`n$($_.Exception.Message)" -ForegroundColor Red
  exit 1
}
finally {
  if ($emulator -and -not $emulator.HasExited) {
    & $script:adbExe emu kill 2>$null | Out-Null
  }
}
