@echo off
rem Double-click: installs the newest Caravan app on the USB-connected phone so Android Auto shows it.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-android-auto.ps1"
echo.
pause
