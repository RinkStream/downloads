# Hill Enhancer 9000

A simple Windows program that restores old home videos that went
**VHS tape → DVD → computer**. It makes them sharper, cleaner, more colourful
and smoother, and saves them as modern HD MP4 files that play everywhere
(Windows, Mac, phones, smart TVs, YouTube).

> **Your original files are never changed, moved or deleted.**
> Enhanced copies are saved in a new folder called **`New Enhanced Versions`**
> inside the folder you choose.

## ⬇️ Download

**[Download Hill Enhancer 9000 for Windows](https://github.com/RinkStream/downloads/releases/download/hill-enhancer/Hill-Enhancer-9000-Windows.zip)**

Unzip it anywhere, then double-click **`Hill Enhancer 9000.exe`**. Nothing else needs to be installed.
If Windows says *"Windows protected your PC"*, click **More info**, then **Run anyway**. This appears because the
program isn't code-signed.

---

## How to use it

1. Double-click **`Hill Enhancer 9000.exe`**.
2. Click **Select Folder...** and choose the folder that holds the videos.
   Every video in it (and its subfolders) is listed.
3. Tick the videos you want (or use **Select All**). By default all are ticked.
4. *(Optional, recommended)* Click **Make 20-second Preview**. This makes a short clip
   with the **original on the left and the enhanced version on the right**, so you
   can see the result before starting a long job.
5. Click **Start Enhancing**. You can watch progress and the time left.
   When it's done, click **Open Output Folder**.

The default settings are a good choice for VHS tapes. Leave the computer
plugged in. It won't go to sleep while it's working.

### How long does it take?
With the default settings, expect roughly **1–3× the length of the video**
on a typical modern PC. For example, a 1-hour tape takes 1–3 hours. "Maximum" quality is
slower, and **AI upscaling** is much slower (see below).

---

## What it does to the video

| Step | What it fixes |
|---|---|
| **Deinterlacing** (auto-detected) | Removes the "comb" / jagged lines that VHS→DVD video shows on computer screens. With *Smooth motion* on, the video plays at 60 frames per second (50 in Europe), just like the original TV picture. |
| **DVD de-blocking** | Smooths out the square "blocky" compression artifacts from the DVD. |
| **Edge trim** | Removes the noisy, flickering band at the bottom of the picture (VHS "head-switching" noise) and the ragged side borders. |
| **Noise / snow removal** | Removes tape grain, "snow", sparkles and colour noise. *Strong* also removes one-frame white specks and dropout lines. |
| **Colour fix** | Automatically corrects faded, washed-out or dull colour and improves contrast, gradually from scene to scene. |
| **Upscaling** | Resizes to 720p, 1080p or 4K with high-quality resampling and gentle sharpening. The correct 4:3 or 16:9 shape is kept. |
| **Audio clean-up** | Reduces tape hiss and low rumble. |
| **Output** | H.264 MP4 at very high quality settings. |

### AI upscaling (optional)
If you tick **AI upscaling**, the program uses **Real-ESRGAN**, an AI model
that rebuilds fine detail. This gives the sharpest result but:

* it needs a graphics card with up-to-date drivers (NVIDIA, AMD or Intel with Vulkan support);
* it is **very slow**. One hour of video can take many hours, or even a day or more on
  a modest card. Turning *Smooth motion* off halves the time.

Make a Preview first to decide whether it's worth it for your tapes.

### A note on expectations
VHS holds only about 240 lines of real detail. No software can fully recover
detail that was never recorded. The result is a much cleaner, steadier and more
pleasant picture that looks good on a modern TV, but it won't look like it was filmed
in HD.

---

## Supported files

Almost everything: **VOB** (DVD), MPG/MPEG, MP4, M4V, AVI, MKV, MOV, WMV, ASF,
FLV, TS/M2TS/MTS, MOD/TOD, DV, 3GP, WebM, OGV, RM/RMVB, VRO (DVD-recorder) and more.

* **DVD folders (`VIDEO_TS`)**: a DVD splits a recording into several 1 GB
  `VTS_01_1.VOB`, `VTS_01_2.VOB` ... files. The program recognises them and joins them into **one**
  enhanced video per title. DVD menu files are skipped automatically.
* **ISO disc images** can't be read directly. Open the `.iso` with Windows
  Explorer (double-click) or 7-Zip, copy the `VIDEO_TS` folder to your computer, and select that folder.
* If the videos are still on a DVD or a read-only drive, copy them to your
  computer first. The program needs to create the output folder next to them.

---

## How your files are kept safe

* Original files are only ever **read**. Nothing in the program writes to,
  renames or deletes them.
* Everything is written inside `New Enhanced Versions`. The program's own
  output folder is never scanned or processed again.
* Each video is first saved under a temporary name and only gets its final
  name after it has finished **and** been checked: it must have picture and sound and
  the right length. If anything goes wrong or you press Cancel, only that
  temporary file is removed.
* Existing files are never overwritten. If you enhance the same video twice, the second copy is named
  `... - Enhanced (2).mp4`.
* The program checks free disk space before starting.
* A log of everything it did is saved as `New Enhanced Versions\Enhancement log.txt`.

---

## For the person building it

### Option A: download a ready build (easiest)
Every push to this repository builds the Windows program automatically with
GitHub Actions (**Actions** tab → *Build Hill Enhancer 9000 (Windows)* → latest run →
**Artifacts** → `Hill-Enhancer-9000-Windows`). Unzip it anywhere and run
`Hill Enhancer 9000.exe`. FFmpeg and Real-ESRGAN are already included in the `tools` folder.

### Option B: build it yourself on Windows
1. Install Python 3.9+ from <https://python.org>. Tick **"Add python.exe to PATH"**.
2. Double-click **`build.bat`**. It downloads FFmpeg and Real-ESRGAN into `tools\`,
   builds the exe with PyInstaller and creates `dist\Hill Enhancer 9000\` and
   `dist\Hill-Enhancer-9000-Windows.zip`.
   Use `build.bat -NoAI` to leave out Real-ESRGAN (smaller download).

### Option C: run from source
Double-click `run_from_source.bat` (downloads FFmpeg the first time), or run
`python hill_enhancer_9000.py` with `ffmpeg`/`ffprobe` on your PATH or in `tools\`.

### Files
| File | Purpose |
|---|---|
| `hill_enhancer_9000.py` | The window (Tkinter GUI) |
| `enhancer_core.py` | Scanning, analysis, filter settings, safe file handling, FFmpeg/AI pipeline |
| `get_tools.ps1` | Downloads FFmpeg and Real-ESRGAN into `tools\` |
| `build.ps1` / `build.bat` | Builds the Windows package |
| `tests/smoke_test.py` | Automated check that videos are enhanced and originals stay untouched |

Third-party tools: FFmpeg (GPL build, <https://ffmpeg.org>) and
Real-ESRGAN ncnn Vulkan (BSD-3, <https://github.com/xinntao/Real-ESRGAN>).
