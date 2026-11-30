@echo off
rem Runs Hill Enhancer 9000 straight from the Python source (no build needed).
rem Downloads FFmpeg into the "tools" folder the first time.
cd /d "%~dp0"
if not exist "tools\ffmpeg.exe" (
    powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0get_tools.ps1"
)
start "" pythonw hill_enhancer_9000.py
