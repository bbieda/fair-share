# Checks the app's AI models end to end, the same way the app calls them:
#   this PC -> our server (api.php?action=gemini, which adds the Gemini key) -> Google -> back.
#
#   scripts\sprawdz-gemini.bat
#
# Logs in with your FairShare account (the password is typed here and goes only to our server), sends one tiny text
# request through the server to every model the app uses: the scanner's, the item-name ones and the weekly summary
# ones (docs/ai.md). Shows what came back and logs out again. Each model costs one of the account's daily requests
# for that purpose (scanner 60, item names 150, summaries 6 per day).
# The result, without the password or the login token, also goes to sprawdz-gemini.log in the project folder.
$ErrorActionPreference = "Stop"
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}
# Windows PowerShell 5.1 may still default to TLS 1.0, which the server refuses
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

$root = Split-Path $PSScriptRoot -Parent
$log = Join-Path $root "sprawdz-gemini.log"
"=== $(Get-Date -Format s) ===" | Out-File $log -Encoding utf8

function Say([string]$text) {
    Write-Host $text
    $text | Out-File $log -Append -Encoding utf8
}

# ---- Server address and models, as the app is built with them (app/build.gradle.kts) ----
function Get-ApiUrl {
    foreach ($file in @((Join-Path $root "local.properties"), (Join-Path $root "gradle.properties"))) {
        if (-not (Test-Path $file)) { continue }
        $line = Get-Content $file | Where-Object { $_ -match '^\s*fairshare\.apiUrl\s*=\s*\S' } | Select-Object -First 1
        if ($line) { return (($line -replace '^\s*fairshare\.apiUrl\s*=\s*', '') -replace '\\:', ':').Trim() }
    }
    return $null
}
$apiUrl = Get-ApiUrl
if (-not $apiUrl) {
    Say "Brak adresu serwera: ustaw fairshare.apiUrl w gradle.properties (opis w docs\chmura.md)."
    exit 1
}
# purpose on the server -> (name for the output, field in app/build.gradle.kts, models when the field is missing)
$purposes = [ordered]@{
    scan     = @("skaner (zdjecie paragonu)", "GEMINI_MODELS", @("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"))
    polish   = @("porzadkowanie nazw pozycji", "POLISH_MODELS", @("gemma-4-26b-a4b-it", "gemma-4-31b-it", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"))
    insights = @("podsumowanie tygodnia", "INSIGHTS_MODELS", @("gemini-4-hydrogen", "gemini-3.8-flash", "gemma-4-31b-it", "gemini-3.5-flash-lite"))
}
$gradle = Join-Path $root "app\build.gradle.kts"
$gradleText = if (Test-Path $gradle) { Get-Content $gradle -Raw } else { "" }
function Get-Models([string]$field, $fallback) {
    $match = [regex]::Match($gradleText, $field + '",\s*"\\"([^\\"]+)\\"')
    if ($match.Success) { return @($match.Groups[1].Value.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ }) }
    return $fallback
}

# ---- One call to api.php: (HTTP status, parsed JSON answer or the raw text) ----
function Call-Api([string]$action, $body, [string]$token = "", [int]$timeoutSec = 40) {
    $headers = @{}
    if ($token) { $headers["X-FairShare-Token"] = $token }
    $json = if ($null -eq $body) { "{}" } else { $body | ConvertTo-Json -Depth 10 -Compress }
    $status = 0
    $text = ""
    try {
        $response = Invoke-WebRequest -Uri "$($apiUrl)?action=$action" -Method Post -UseBasicParsing `
            -Body ([Text.Encoding]::UTF8.GetBytes($json)) -ContentType "application/json; charset=utf-8" `
            -Headers $headers -TimeoutSec $timeoutSec
        $status = [int]$response.StatusCode
        $text = $response.Content
    } catch {
        $httpResponse = $_.Exception.Response
        if ($null -eq $httpResponse) { return @{ status = 0; json = $null; text = $_.Exception.Message } }
        $status = [int]$httpResponse.StatusCode
        $text = $_.ErrorDetails.Message
        if (-not $text -and $httpResponse -is [System.Net.HttpWebResponse]) {
            try {
                $reader = New-Object System.IO.StreamReader($httpResponse.GetResponseStream(), [Text.Encoding]::UTF8)
                $text = $reader.ReadToEnd()
            } catch {}
        }
    }
    $parsed = $null
    try { $parsed = $text | ConvertFrom-Json } catch {}
    return @{ status = $status; json = $parsed; text = "$text" }
}

function Error-Text($result) {
    if ($result.json -and $result.json.error) { return "$($result.json.error)" }
    if ($result.text) { return $result.text.Substring(0, [Math]::Min(200, $result.text.Length)) }
    return "brak odpowiedzi"
}

# ---- 1. Is the server there at all ----
Say "Serwer: $apiUrl"
try {
    $null = Invoke-WebRequest -Uri "$($apiUrl)?action=ping" -UseBasicParsing -TimeoutSec 20
    Say "  odpowiada (ping OK)"
} catch {
    Say "BLAD: serwer nie odpowiada ($($_.Exception.Message)). Bez niego nie ma ani synchronizacji, ani Gemini."
    exit 1
}

# ---- 2. Log in, like the app ----
$email = Read-Host "E-mail konta FairShare (tego z aplikacji)"
$secure = Read-Host "Haslo" -AsSecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try { $password = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
$login = Call-Api "login" @{ email = $email.Trim(); password = $password }
$password = $null
if ($login.status -ne 200 -or -not $login.json.token) {
    Say "BLAD logowania: HTTP $($login.status): $(Error-Text $login)"
    exit 1
}
$token = "$($login.json.token)"
Say "  zalogowano jako $($login.json.email)"

# ---- 3. One tiny request per model and purpose, through the server ----
# Set up like the app's (data/ai/AiClient.kt): Gemma thinks "minimal", flash-lite keeps its default, the other
# Gemini models think "low"; the scanner sends no thinking setting.
function Request-For([string]$purpose, [string]$model) {
    $config = '"temperature":0'
    if ($purpose -ne "scan") {
        if ($model.StartsWith("gemma")) { $config += ',"thinking_config":{"thinking_level":"minimal"}' }
        elseif (-not $model.Contains("flash-lite")) { $config += ',"thinking_config":{"thinking_level":"low"}' }
    }
    return '{"contents":[{"role":"user","parts":[{"text":"Odpowiedz jednym slowem: OK"}]}],"generation_config":{' + $config + '}}'
}
$working = @{}
foreach ($purpose in $purposes.Keys) {
    $label, $field, $fallback = $purposes[$purpose]
    Say ""
    Say "$($label):"
    $working[$purpose] = @()
    foreach ($model in (Get-Models $field $fallback)) {
        $clock = [Diagnostics.Stopwatch]::StartNew()
        $result = Call-Api "gemini" @{ purpose = $purpose; model = $model; request_json = (Request-For $purpose $model); timeout_ms = 30000 } $token 60
        $seconds = "{0:0.0}" -f $clock.Elapsed.TotalSeconds
        if ($result.status -ne 200) {
            # the server refused before asking Google: not logged in, AI off (no key), daily limit, model not allowed
            Say "  $($model): serwer odmowil, HTTP $($result.status): $(Error-Text $result)"
            continue
        }
        $googleStatus = [int]$result.json.status
        $google = $null
        try { $google = $result.json.response | ConvertFrom-Json } catch {}
        if ($googleStatus -eq 200) {
            $answer = ($google.candidates[0].content.parts | Where-Object { -not $_.thought } | ForEach-Object { $_.text }) -join ""
            $thoughts = $google.usageMetadata.thoughtsTokenCount
            $thinking = if ($thoughts) { " (myslenie: $thoughts tokenow)" } else { "" }
            Say "  $($model): DZIALA, odpowiedz w $seconds s$($thinking): $($answer.Trim())"
            $working[$purpose] += $model
        } else {
            $message = if ($google -and $google.error) { $google.error.message } else { "$($result.json.response)" }
            Say "  $($model): Google odpowiedzial HTTP $googleStatus po $seconds s: $message"
        }
    }
}

# ---- 4. Log out: the token from this check is not needed any more ----
$null = Call-Api "logout" @{} $token

Say ""
foreach ($purpose in $purposes.Keys) {
    $label = $purposes[$purpose][0]
    if ($working[$purpose].Count -gt 0) {
        Say "WYNIK, $($label): dziala ($($working[$purpose] -join ', '))."
    } else {
        Say "WYNIK, $($label): NIE dziala. Przyczyna wyzej; opis w docs\ai.md i docs\skaner.md."
    }
}
