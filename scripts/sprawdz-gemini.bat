@echo off
rem Checks the scanner's AI step: this PC -> our server (api.php) -> Google Gemini. Details: sprawdz-gemini.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0sprawdz-gemini.ps1"
echo.
pause
