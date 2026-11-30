# Builds a ready-to-use Windows package:
#
#   dist\VHS Enhancer\VHS Enhancer.exe
#   dist\VHS Enhancer\tools\ffmpeg.exe, ffprobe.exe, realesrgan\...
#   dist\VHS-Enhancer-Windows.zip
#
# Requirements: Windows 10/11 with Python 3.9+ installed from python.org
# (tick "Add python to PATH").  Run:   build.bat   (or this script in PowerShell)

param([switch]$NoAI)

$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here

Write-Host "== 1/4  Getting FFmpeg (and Real-ESRGAN) ==" -ForegroundColor Cyan
if ($NoAI) { & "$here\get_tools.ps1" -NoAI } else { & "$here\get_tools.ps1" }

Write-Host "== 2/4  Installing PyInstaller ==" -ForegroundColor Cyan
python -m pip install --upgrade pip pyinstaller
if ($LASTEXITCODE -ne 0) { throw "pip failed - is Python installed and on PATH?" }

Write-Host "== 3/4  Building VHS Enhancer.exe ==" -ForegroundColor Cyan
python -m PyInstaller --noconfirm --clean --onefile --windowed `
    --name "VHS Enhancer" `
    --distpath "build_out" --workpath "build_tmp" --specpath "build_tmp" `
    vhs_enhancer.py
if ($LASTEXITCODE -ne 0) { throw "PyInstaller failed" }

Write-Host "== 4/4  Packaging ==" -ForegroundColor Cyan
$pkg = Join-Path $here "dist\VHS Enhancer"
if (Test-Path $pkg) { Remove-Item -Recurse -Force $pkg }
New-Item -ItemType Directory -Force -Path $pkg | Out-Null
Copy-Item "build_out\VHS Enhancer.exe" $pkg
Copy-Item -Recurse "tools" (Join-Path $pkg "tools")
Copy-Item "README.md" (Join-Path $pkg "README.txt")

$zip = Join-Path $here "dist\VHS-Enhancer-Windows.zip"
if (Test-Path $zip) { Remove-Item -Force $zip }
Compress-Archive -Path $pkg -DestinationPath $zip

Remove-Item -Recurse -Force "build_out", "build_tmp" -ErrorAction SilentlyContinue
Write-Host ""
Write-Host "Finished!  Program folder: $pkg" -ForegroundColor Green
Write-Host "           Zip to share:   $zip" -ForegroundColor Green
