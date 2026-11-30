# Downloads the helper programs Hill Enhancer 9000 uses into the "tools" folder:
#   - FFmpeg / FFprobe  (required - does all the video processing)
#   - Real-ESRGAN       (optional - AI upscaling, needs a Vulkan-capable graphics card)
#
# Usage (PowerShell):   powershell -ExecutionPolicy Bypass -File get_tools.ps1
#                       powershell -ExecutionPolicy Bypass -File get_tools.ps1 -NoAI

param([switch]$NoAI)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"   # makes Invoke-WebRequest much faster
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$here  = Split-Path -Parent $MyInvocation.MyCommand.Path
$tools = Join-Path $here "tools"
$tmp   = Join-Path $here "_download_tmp"
New-Item -ItemType Directory -Force -Path $tools, $tmp | Out-Null

function Get-Zip($urls, $name) {
    $zip = Join-Path $tmp "$name.zip"
    foreach ($u in $urls) {
        try {
            Write-Host "Downloading $name from $u ..."
            Invoke-WebRequest -Uri $u -OutFile $zip -UseBasicParsing
            $dest = Join-Path $tmp $name
            if (Test-Path $dest) { Remove-Item -Recurse -Force $dest }
            Expand-Archive -Path $zip -DestinationPath $dest -Force
            return $dest
        } catch {
            Write-Warning "  failed: $($_.Exception.Message)"
        }
    }
    throw "Could not download $name"
}

# ---------------------------------------------------------------- FFmpeg --
if (-not (Test-Path (Join-Path $tools "ffmpeg.exe"))) {
    $dir = Get-Zip @(
        "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip",
        "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip"
    ) "ffmpeg"
    foreach ($exe in "ffmpeg.exe", "ffprobe.exe") {
        $f = Get-ChildItem -Path $dir -Recurse -Filter $exe | Select-Object -First 1
        if (-not $f) { throw "$exe not found in the FFmpeg download" }
        Copy-Item $f.FullName (Join-Path $tools $exe) -Force
    }
    $lic = Get-ChildItem -Path $dir -Recurse -Filter "LICENSE*" | Select-Object -First 1
    if ($lic) { Copy-Item $lic.FullName (Join-Path $tools "FFMPEG-LICENSE.txt") -Force }
    Write-Host "FFmpeg installed." -ForegroundColor Green
} else {
    Write-Host "FFmpeg already present."
}

# ----------------------------------------------------------- Real-ESRGAN --
if (-not $NoAI) {
    $esrDir = Join-Path $tools "realesrgan"
    if (-not (Test-Path (Join-Path $esrDir "realesrgan-ncnn-vulkan.exe"))) {
        try {
            $dir = Get-Zip @(
                "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesrgan-ncnn-vulkan-20220424-windows.zip"
            ) "realesrgan"
            $exe = Get-ChildItem -Path $dir -Recurse -Filter "realesrgan-ncnn-vulkan.exe" | Select-Object -First 1
            if (-not $exe) { throw "realesrgan-ncnn-vulkan.exe not found in download" }
            New-Item -ItemType Directory -Force -Path $esrDir | Out-Null
            Copy-Item -Path (Join-Path $exe.DirectoryName "*") -Destination $esrDir -Recurse -Force
            # The sample images/videos in the zip are not needed.
            Get-ChildItem $esrDir -Include *.jpg, *.png, *.mp4, *.gif -Recurse | Remove-Item -Force
            Write-Host "Real-ESRGAN installed." -ForegroundColor Green
        } catch {
            Write-Warning "Real-ESRGAN (optional AI upscaling) could not be installed: $($_.Exception.Message)"
        }
    } else {
        Write-Host "Real-ESRGAN already present."
    }
}

Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
Write-Host "Done. Tools are in: $tools"
