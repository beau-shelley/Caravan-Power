# Installs the newest Caravan app build on the phone (plugged in by USB) marked as
# from Google Play, so Android Auto shows it. Keeps the app's settings (no uninstall).
# NOTE: a real car also checks who started the install (adb counts as the shell), so this
# makes Caravan show on the Desktop Head Unit test screen but not in a real car.
# Run install-android-auto.cmd (double-click) rather than this file directly.
# 'Continue': Windows PowerShell 5 treats adb's stderr output as an error under 'Stop'.
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$repo = 'beau-shelley/Caravan-Power'
$pkg = 'com.caravan.monitor'
$work = Join-Path $env:LOCALAPPDATA 'CaravanInstall'
New-Item -ItemType Directory -Force -Path $work | Out-Null

function Step($t) { Write-Host ''; Write-Host "== $t" -ForegroundColor Cyan }

# 1. adb (Google's platform-tools), downloaded once.
Step 'Getting adb'
$adb = (Get-Command adb -ErrorAction SilentlyContinue).Source
if (-not $adb) {
    $adb = Join-Path $work 'platform-tools\adb.exe'
    if (-not (Test-Path $adb)) {
        $zip = Join-Path $work 'platform-tools.zip'
        Invoke-WebRequest 'https://dl.google.com/android/repository/platform-tools-latest-windows.zip' -OutFile $zip -ErrorAction Stop
        Expand-Archive $zip -DestinationPath $work -Force -ErrorAction Stop
    }
}
Write-Host "adb: $adb"

# 2. Newest app build from GitHub releases.
Step 'Downloading the newest Caravan app'
$raw = Invoke-RestMethod "https://api.github.com/repos/$repo/releases?per_page=30" -Headers @{ 'User-Agent' = 'caravan-install' } -ErrorAction Stop
# Windows PowerShell 5 hands the whole JSON array on as one item; unroll it before sorting.
$rels = @($raw | ForEach-Object { $_ })
$rel = $rels | Where-Object { $_.tag_name -match '^app-build-\d+$' } |
    Sort-Object -Property @{ Expression = { [int]($_.tag_name -replace 'app-build-', '') } } -Descending | Select-Object -First 1
$asset = $rel.assets | Where-Object { $_.name -like '*.apk' } | Select-Object -First 1
if (-not $asset) { throw 'No app build found on GitHub.' }
$apk = Join-Path $work $asset.name
if (-not (Test-Path $apk)) { Invoke-WebRequest $asset.browser_download_url -OutFile $apk -ErrorAction Stop }
Write-Host "$($rel.tag_name): $($asset.name)"

# 3. Phone.
Step 'Waiting for the phone'
Write-Host 'Plug the phone in by USB. On the phone: Settings > Developer options > USB debugging ON.'
Write-Host 'If the phone asks "Allow USB debugging?", tick "Always allow" and tap Allow.'
& $adb start-server | Out-Null
while ($true) {
    $state = (& $adb get-state 2>$null)
    if ($state -eq 'device') { break }
    $list = (& $adb devices) -join ' '
    if ($list -match 'unauthorized') { Write-Host '  ...waiting for you to tap Allow on the phone' }
    else { Write-Host '  ...no phone yet' }
    Start-Sleep -Seconds 3
}
Write-Host 'Phone connected.'

# 4. Install over the top, marked as from Google Play.
Step 'Installing'
& $adb install -r -i com.android.vending $apk
if ($LASTEXITCODE -ne 0) {
    Write-Host 'Direct install failed; trying through the phone''s shell.' -ForegroundColor Yellow
    & $adb push $apk /data/local/tmp/caravan.apk
    & $adb shell pm install -r -i com.android.vending /data/local/tmp/caravan.apk
    & $adb shell rm /data/local/tmp/caravan.apk
}

# 5. Check.
Step 'Checking'
$info = (& $adb shell dumpsys package $pkg) | Select-String 'installerPackageName|installingPackageName|versionName' | Select-Object -First 4
$info | ForEach-Object { Write-Host "  $($_.Line.Trim())" }
if (($info | Out-String) -match 'com\.android\.vending') {
    Write-Host ''
    Write-Host 'DONE. Caravan is installed as a Play install.' -ForegroundColor Green
    Write-Host 'Now on the phone: Settings > Apps > Android Auto > Force stop, then connect to the car.'
} else {
    Write-Host ''
    Write-Host 'The install did not get the Play mark. Copy everything above and send it to Claude.' -ForegroundColor Red
}
