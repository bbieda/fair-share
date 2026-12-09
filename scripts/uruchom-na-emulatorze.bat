@echo off
rem Starts an Android emulator on this PC (a second "phone" in a window) and installs FairShare on it. Details: uruchom-na-emulatorze.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0uruchom-na-emulatorze.ps1" %*
echo.
pause
