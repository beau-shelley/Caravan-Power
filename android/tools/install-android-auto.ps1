# Installs the newest Caravan app build on the phone (plugged in by USB) marked as
# from Google Play, through the phone's own installer, so Android Auto in the car
# shows it. Keeps the app's settings (no uninstall).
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
$rels = Invoke-RestMethod "https://api.github.com/repos/$repo/releases?per_page=30" -Headers @{ 'User-Agent' = 'caravan-install' } -ErrorAction Stop
$rel = $rels | Where-Object { $_.tag_name -like 'app-build-*' } |
    Sort-Object { [int]($_.tag_name -replace 'app-build-', '') } -Descending | Select-Object -First 1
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
# Android Auto in a real car trusts the "installed by Play" mark only when the phone's own
# installer screen did the install (not adb). So: copy the APK to the phone and open the
# phone's installer on it, asking it to record Google Play as the installer. adb's shell
# is allowed to ask for that. You tap Update on the phone.
function Dump { (& $adb shell dumpsys package $pkg) | Out-String }
function Field($d, $name) { if ($d -match "$name=(\S+)") { $Matches[1] } else { '' } }
$before = Field (Dump) 'lastUpdateTime'
$onPhone = '/sdcard/Download/caravan-android-auto.apk'
& $adb push $apk $onPhone | Out-Null
$installer = 'com.google.android.packageinstaller'
function OpenInstaller($uri, $extra) {
    $cmd = "am start -a android.intent.action.VIEW -t application/vnd.android.package-archive -d '$uri' " +
        "-p $installer --es android.intent.extra.INSTALLER_PACKAGE_NAME com.android.vending $extra"
    & $adb shell $cmd
}
OpenInstaller "file://$onPhone" ''
Write-Host ''
Write-Host 'On the phone: tap UPDATE (or Install) on the screen that just opened.' -ForegroundColor Yellow
Write-Host 'If it says it can''t open the file or nothing appears, just wait: another way is tried after 40 s.'
$done = $false
for ($k = 0; $k -lt 60 -and -not $done; $k++) {
    Start-Sleep -Seconds 2
    if ((Field (Dump) 'lastUpdateTime') -ne $before) { $done = $true }
    if ($k -eq 20 -and -not $done) {
        # Fallback: the same file through the phone's media store, with read access granted.
        & $adb shell "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$onPhone" | Out-Null
        Start-Sleep -Seconds 2
        $id = ((& $adb shell "content query --uri content://media/external/file --projection _id --where `"_data='/storage/emulated/0/Download/caravan-android-auto.apk'`"") | Out-String)
        if ($id -match '_id=(\d+)') {
            Write-Host 'Trying again through the phone''s Downloads. Tap UPDATE on the phone.' -ForegroundColor Yellow
            OpenInstaller "content://media/external/file/$($Matches[1])" '--grant-read-uri-permission'
        }
    }
}

# 5. Check.
Step 'Checking'
$d = Dump
$installing = Field $d 'installerPackageName'
$initiating = Field $d 'initiatingPackageName'
Write-Host "  versionName=$(Field $d 'versionName')"
Write-Host "  installerPackageName=$installing"
Write-Host "  initiatingPackageName=$initiating"
& $adb shell rm $onPhone | Out-Null
if ($done -and $installing -eq 'com.android.vending' -and $initiating -match 'packageinstaller') {
    Write-Host ''
    Write-Host 'DONE. Caravan is installed the way Android Auto accepts.' -ForegroundColor Green
    Write-Host 'Now on the phone: Settings > Apps > Android Auto > Force stop, then connect to the car.'
} else {
    Write-Host ''
    Write-Host 'Not done yet. Copy everything above and send it to Claude.' -ForegroundColor Red
}
