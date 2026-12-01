# Starts an Android emulator on this PC (a second "phone" in a window), installs FairShare and opens it. Together with
# the real phone on USB that makes two devices for testing accounts, profiles and shared groups: a different account
# on each, one creates a group and an invite code, the other joins it (docs\chmura.md, "Test na emulatorze").
#
#   scripts\uruchom-na-emulatorze.bat                               emulator + build + install + start
#   powershell -File scripts\uruchom-na-emulatorze.ps1 -NoBuild     install the last build again
#   powershell -File scripts\uruchom-na-emulatorze.ps1 -Second      one more emulator: two accounts without the phone
#   powershell -File scripts\uruchom-na-emulatorze.ps1 -Gpu swiftshader_indirect   if the emulator window stays black
#   powershell -File scripts\uruchom-na-emulatorze.ps1 -Stop        close all emulators
#
# It uses the emulator from the ML Kit benchmark (D:\Android\avd\mlkit_test: Pixel 6, Android 15, Google APIs) and
# creates it when missing. A few receipt photos from ..\receipts go to its gallery, for "Wybierz z galerii".
# Everything the script prints also goes to run-emulator.log in the project folder.
param(
    [switch]$NoBuild,
    [switch]$Second,
    [switch]$Stop,
    [string]$Gpu = "auto"
)
# adb, the emulator and Gradle write normal progress to stderr; with "Stop" Windows PowerShell 5.1 would treat it as an error
$ErrorActionPreference = "Continue"
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
$log = Join-Path $root "run-emulator.log"
"=== $(Get-Date -Format s) ===" | Out-File $log -Encoding utf8

function Say([string]$text) {
    Write-Host $text
    $text | Out-File $log -Append -Encoding utf8
}
function Fail([string]$text) {
    Say ""
    Say "BLAD: $text"
    exit 1
}

# ---- Android SDK and emulator, set up the same way as for the ML Kit benchmark ----
$props = Join-Path $root "local.properties"
$sdkFromProps = $null
if (Test-Path $props) {
    $line = Get-Content $props | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
    if ($line) { $sdkFromProps = (($line -replace '^\s*sdk\.dir\s*=\s*', '') -replace '\\:', ':') -replace '\\\\', '\' }
}
$sdk = @($sdkFromProps, $env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "D:\Android\sdk", "$env:LOCALAPPDATA\Android\Sdk") |
    Where-Object { $_ -and (Test-Path (Join-Path $_ "platform-tools\adb.exe")) } | Select-Object -First 1
if (-not $sdk) { Fail "Nie znalazlem Android SDK (platform-tools\adb.exe). Najpierw uruchom scripts\uruchom-na-telefonie.bat." }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
if (Test-Path "D:\Android\avd") { $env:ANDROID_AVD_HOME = "D:\Android\avd" }
if (Test-Path "D:\Android\home") { $env:ANDROID_USER_HOME = "D:\Android\home" }
if (-not $env:GRADLE_USER_HOME -and (Test-Path "D:\gradle\home")) { $env:GRADLE_USER_HOME = "D:\gradle\home" }
$adb = Join-Path $sdk "platform-tools\adb.exe"
$emulator = Join-Path $sdk "emulator\emulator.exe"
$avd = "mlkit_test"
$image = "system-images;android-35;google_apis;x86_64"

# serials of the emulators that are up, e.g. emulator-5554
function Get-Emulators {
    @(& $adb devices 2>$null | ForEach-Object { if ("$_" -match '^(emulator-\d+)\s+device$') { $Matches[1] } })
}

& $adb start-server *> $null
if ($Stop) {
    $all = @(Get-Emulators)
    foreach ($serial in $all) { & $adb -s $serial emu kill *> $null; Say "Zamkniety: $serial" }
    if ($all.Count -eq 0) { Say "Zaden emulator nie dziala." }
    exit 0
}

if (-not (Test-Path $emulator)) {
    Fail "W SDK nie ma emulatora. Doinstaluj go: $sdk\cmdline-tools\latest\bin\sdkmanager.bat emulator"
}
$avdHome = if ($env:ANDROID_AVD_HOME) { $env:ANDROID_AVD_HOME } else { Join-Path $env:USERPROFILE ".android\avd" }
if (-not (Test-Path (Join-Path $avdHome "$avd.ini"))) {
    if (-not (Test-Path (Join-Path $sdk "system-images\android-35\google_apis\x86_64"))) {
        Fail "Brak obrazu systemu dla emulatora. Doinstaluj go: $sdk\cmdline-tools\latest\bin\sdkmanager.bat `"$image`""
    }
    Say "Tworze emulator '$avd' (Pixel 6, Android 15)..."
    # avdmanager prints harmless warnings on stderr; run it through cmd so they do not look like errors
    cmd /c "echo no| `"$sdk\cmdline-tools\latest\bin\avdmanager.bat`" create avd -n $avd -k `"$image`" -d pixel_6 2>&1" | Out-Null
    if (-not (Test-Path (Join-Path $avdHome "$avd.ini"))) { Fail "Nie udalo sie utworzyc emulatora '$avd'." }
}

# ---- Start the emulator (it boots while the app is being built) ----
$running = @(Get-Emulators)
$serial = $null
if ($running.Count -gt 0 -and -not $Second) {
    $serial = $running[0]
    Say "Emulator juz dziala: $serial"
} else {
    $emuArgs = @("-avd", $avd, "-no-audio", "-no-boot-anim", "-memory", "3072", "-gpu", $Gpu)
    # the same emulator twice: the second copy must not write to the disk image the first one is using
    if ($running.Count -gt 0) { $emuArgs += "-read-only" }
    Say "Uruchamiam emulator. Okno pojawi sie za chwile, pierwszy start trwa 1-3 minuty."
    Start-Process $emulator -ArgumentList $emuArgs
}

# ---- Build ----
$apk = Join-Path $root "app\build\outputs\apk\debug\app-debug.apk"
if (-not $NoBuild) {
    Say "Buduje aplikacje..."
    & .\gradlew.bat assembleDebug --console=plain 2>&1 | ForEach-Object { Say "$_" }
    if ($LASTEXITCODE -ne 0) { Fail "Budowanie nie powiodlo sie. Caly przebieg jest w run-emulator.log." }
}
if (-not (Test-Path $apk)) { Fail "Brak $apk. Uruchom bez -NoBuild." }

# ---- Wait until the emulator has booted ----
$deadline = (Get-Date).AddMinutes(6)
while (-not $serial) {
    if ((Get-Date) -gt $deadline) { Fail "Emulator nie wystartowal w 6 minut (przebieg w run-emulator.log). Sprobuj z -Gpu swiftshader_indirect." }
    Start-Sleep -Seconds 3
    $serial = Get-Emulators | Where-Object { $running -notcontains $_ } | Select-Object -First 1
}
while ((& $adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim() -ne "1") {
    if ((Get-Date) -gt $deadline) { Fail "System w emulatorze $serial nie uruchomil sie w 6 minut." }
    Start-Sleep -Seconds 3
}
Say "Emulator gotowy: $serial"

# ---- Install + receipt photos + start ----
function Install-Apk { @(& $adb -s $serial install -r $apk 2>&1 | ForEach-Object { "$_" }) }
$result = @(Install-Apk)
if ($result -match "INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match") {
    # only on the emulator: a copy signed with another key; the account and groups stay on the server
    Say "Na emulatorze byla aplikacja podpisana innym kluczem: odinstalowuje ja i instaluje od nowa."
    & $adb -s $serial uninstall com.fairshare *> $null
    $result = @(Install-Apk)
}
$result | ForEach-Object { Say $_ }
if (-not ($result -match "^Success")) { Fail "Instalacja na emulatorze nie powiodla sie (komunikat adb wyzej)." }

$gallery = "/sdcard/Pictures/Paragony"
$already = (& $adb -s $serial shell "ls $gallery 2>/dev/null" | Out-String).Trim()
$receipts = Join-Path (Split-Path $root -Parent) "receipts"
if (-not $already -and (Test-Path $receipts)) {
    $photos = @(Get-ChildItem $receipts -Filter *.jpg | Sort-Object Name | Select-Object -First 6)
    & $adb -s $serial shell mkdir -p $gallery *> $null
    foreach ($photo in $photos) { & $adb -s $serial push $photo.FullName "$gallery/$($photo.Name)" *> $null }
    # let the gallery and the photo picker see the new files
    & $adb -s $serial shell content call --uri content://media/ --method scan_volume --arg external_primary *> $null
    Say "W galerii emulatora jest $($photos.Count) zdjec paragonow (folder Paragony)."
}

& $adb -s $serial shell am start -n com.fairshare/.MainActivity *> $null
Say ""
Say "Gotowe: FairShare dziala na emulatorze $serial."
Say "Test grup: na telefonie i na emulatorze zaloz dwa rozne konta (Nowe konto). Na jednym: grupa -> Zapros -> kod,"
Say "na drugim: Grupy -> Dolacz z kodu. Wydatek dodany na jednym pojawi sie na drugim w ciagu 30 s (opis: docs\chmura.md)."
Say "Skaner na emulatorze: 'Wybierz z galerii' (aparat emulatora pokazuje tylko wirtualny pokoj)."
Say "Zamkniecie emulatora: powershell -File scripts\uruchom-na-emulatorze.ps1 -Stop"
