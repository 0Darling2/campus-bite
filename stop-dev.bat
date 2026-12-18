@echo off
chcp 65001 >nul
powershell -NoProfile -File "%~dp0scripts\stop-dev.ps1" %*
if "%~1"=="" pause
