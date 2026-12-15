[CmdletBinding()]
param(
    [string]$Serial,
    [switch]$Build,
    [switch]$Install,
    [switch]$Restart,
    [switch]$BackendOnly
)
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    if ($Build) {
        Push-Location mobile
        try {
            & .\gradlew.bat :app:assembleDebug --console=plain
            if ($LASTEXITCODE -ne 0) { throw 'Android build failed' }
        } finally { Pop-Location }
        New-Item dist -ItemType Directory -Force | Out-Null
        Copy-Item -LiteralPath mobile/app/build/outputs/apk/debug/app-debug.apk -Destination dist/Atlas-Calls-debug.apk
    }
    $node = (Get-Command node.exe).Source
    if ([int](& $node -p 'process.versions.node.split(".")[0]') -lt 24) { throw 'Use Node 24 or newer.' }
    if (!(Test-Path backend/node_modules/onnxruntime-web/package.json) -or !(Test-Path backend/node_modules/ws/package.json) -or !(Test-Path backend/node_modules/ipaddr.js/package.json) -or !(Test-Path backend/node_modules/htmlparser2/package.json)) {
        & npm.cmd ci --ignore-scripts --prefix backend
        if ($LASTEXITCODE -ne 0) { throw 'Backend dependency installation failed' }
    }
    if (!(Test-Path backend/local/minilm/weights.onnx) -or !(Test-Path backend/local/minilm/vocab.txt)) {
        & $node backend/install-model.mjs
        if ($LASTEXITCODE -ne 0) { Write-Warning "Local model unavailable. Using keyword matching." }
    }
    if (!(Test-Path backend/swap-lib/node_modules/@orca-so/whirlpools-sdk/package.json) -or
        !(Test-Path backend/swap-lib/node_modules/@orca-so/common-sdk/package.json) -or
        !(Test-Path backend/swap-lib/node_modules/@coral-xyz/anchor/package.json) -or
        !(Test-Path backend/swap-lib/node_modules/@solana/web3.js/package.json) -or
        !(Test-Path backend/swap-lib/node_modules/@solana/spl-token/package.json)) {
        & npm.cmd ci --ignore-scripts --prefix backend/swap-lib
        if ($LASTEXITCODE -ne 0) { throw 'Swap dependency installation failed' }
    }
    $root = Join-Path $PSScriptRoot 'backend/local'
    New-Item -Path $root -ItemType Directory -Force | Out-Null
    $record = Join-Path $root 'server.pid'
    $server = Join-Path $PSScriptRoot 'backend\server.mjs'
    $health = 'http://127.0.0.1:8787/health'
    if ($Restart -and (Test-Path $record)) {
        $number = [int](Get-Content -LiteralPath $record -Raw)
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$number"
        if ($proc -and $proc.Name -eq 'node.exe' -and $proc.CommandLine.Contains($server)) {
            Stop-Process -Id $number
            Start-Sleep -Milliseconds 400
        } elseif ($proc) { throw 'The previous PID is not the Atlas server for this folder.' }
    }
    function Test-AtlasService {
        try {
            $status = Invoke-RestMethod $health -TimeoutSec 2
            return ($status.ok -and $status.modules -ge 8 -and $status.build -eq 2)
        } catch { return $false }
    }
    if (!(Test-AtlasService)) {
        $proc = Start-Process -FilePath $node -ArgumentList ('"'+$server+'"') -WorkingDirectory $PSScriptRoot -PassThru -WindowStyle Hidden -RedirectStandardOutput "$root/server.log" -RedirectStandardError "$root/server-err.log"
        Set-Content -LiteralPath $record -Value $proc.Id
        for ($i=0; $i -lt 12; $i++) {
            Start-Sleep -Milliseconds 500
            if ($proc.HasExited) { throw 'Check backend/local/server-err.log and port 8787.' }
            if (Test-AtlasService) { break }
        }
        if (!(Test-AtlasService)) { throw 'The local service did not become ready on port 8787.' }
    }
    Write-Host 'Atlas is running on 127.0.0.1:8787'
    if ($BackendOnly) { return }
    $adb = Get-Command adb.exe -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -First 1
    if (!$adb) {
        $sdkPaths = @($env:ANDROID_HOME,$env:ANDROID_SDK_ROOT,"$env:LOCALAPPDATA\Android\Sdk",'D:\Android\Sdk')
        foreach ($sdk in $sdkPaths) {
            if ($sdk -and (Test-Path "$sdk\platform-tools\adb.exe")) { $adb = "$sdk\platform-tools\adb.exe"; break }
        }
    }
    if (!$adb) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
    $devices = @(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device$') { $Matches[1] } })
    if (!$Serial -and $devices.Count -eq 1) { $Serial = $devices[0] }
    if (!$Serial -or $Serial -notin $devices) { throw 'Choose a connected, authorized Android device with -Serial.' }
    & $adb -s $Serial reverse tcp:8787 tcp:8787
    if ($LASTEXITCODE -ne 0) { throw 'ADB port forwarding failed.' }
    if ($Install) {
        if (!(Test-Path dist/Atlas-Calls-debug.apk)) { throw 'Run again with -Build to create the APK.' }
        & $adb -s $Serial install -r dist/Atlas-Calls-debug.apk
        if ($LASTEXITCODE -ne 0) { throw 'APK installation failed.' }
    }
    & $adb -s $Serial shell am start -n com.atlascalls.app/.MainActivity
    if ($LASTEXITCODE -ne 0) { throw 'Unable to launch Atlas Calls. Check installation.' }
} finally { Pop-Location }
