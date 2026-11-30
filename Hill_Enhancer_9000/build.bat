@echo off
rem Double-click this file to build "Hill Enhancer 9000.exe" (needs Python from python.org).
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build.ps1" %*
echo.
pause
