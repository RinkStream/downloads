"""
Hill Enhancer 9000 - processing engine.

Everything that touches files lives here.  SAFETY RULES (enforced in code):

  1. Original files are only ever *read* (by ffmpeg/ffprobe).  Nothing in this
     module opens a source file for writing, renames it, or deletes it.
  2. All output goes into "<chosen folder>/New Enhanced Versions/".
  3. Output is first written to a uniquely-named temporary ".partial" file and
     only renamed to its final name once ffmpeg has finished successfully.
  4. An existing file is never overwritten (unique names + ffmpeg "-n").
  5. The only things ever deleted are temporary files/folders that this
     program itself created during the current run, and every delete is
     checked to be inside the output folder first.
"""

from __future__ import annotations

import json
import os
import re
import shutil
import struct
import subprocess
import sys
import threading
import time
import uuid
import zlib
from collections import deque
from dataclasses import dataclass, field
from fractions import Fraction
from pathlib import Path
from typing import Callable, List, Optional

OUTPUT_FOLDER_NAME = "New Enhanced Versions"
WORK_PREFIX = ".hill_enhancer_work_"
PARTIAL_TAG = ".partial"

# Every container a VHS->DVD->PC rip is likely to end up in (and then some).
VIDEO_EXTENSIONS = {
    ".vob", ".mpg", ".mpeg", ".mpe", ".m1v", ".m2v", ".mpv", ".m2p", ".ps",
    ".mp4", ".m4v", ".mov", ".qt", ".avi", ".divx", ".xvid", ".mkv", ".webm",
    ".wmv", ".asf", ".flv", ".f4v", ".3gp", ".3g2", ".ts", ".m2ts", ".mts",
    ".mod", ".tod", ".dv", ".dif", ".ogv", ".ogm", ".rm", ".rmvb", ".vro",
    ".evo", ".h264", ".264", ".hevc", ".265", ".y4m", ".nut", ".mxf",
}
# Things we recognise but can't read directly - we tell the user about them.
UNSUPPORTED_HINTS = {
    ".iso": "DVD disc image - open it with 7-Zip (or double-click in Windows) and copy "
            "the VIDEO_TS folder out, then select that folder.",
    ".img": "Disc image - extract it first (e.g. with 7-Zip).",
    ".bup": None, ".ifo": None,  # DVD helper files: silently ignored
}

IS_WINDOWS = os.name == "nt"
_CREATE_NO_WINDOW = 0x08000000
_BELOW_NORMAL_PRIORITY = 0x00004000

# MPEG program streams (.mpg/.vob) often only reveal their audio stream or picture size
# some way into the file, so look further than ffmpeg's default before deciding.
PROBE_ARGS = ["-probesize", "50M", "-analyzeduration", "100M"]

VTS_RE = re.compile(r"^VTS_(\d\d)_(\d)\.VOB$", re.IGNORECASE)


# --------------------------------------------------------------------------- #
#  Tool discovery
# --------------------------------------------------------------------------- #
def app_dir() -> Path:
    if getattr(sys, "frozen", False):
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parent


def _exe(name: str) -> str:
    return name + ".exe" if IS_WINDOWS else name


def _find_tool(name: str, extra_subdirs=()) -> Optional[str]:
    base = app_dir()
    candidates = [base / "tools" / _exe(name), base / _exe(name),
                  base / "tools" / "ffmpeg" / "bin" / _exe(name)]
    for sub in extra_subdirs:
        candidates.append(base / "tools" / sub / _exe(name))
    mei = getattr(sys, "_MEIPASS", None)
    if mei:
        candidates.append(Path(mei) / "tools" / _exe(name))
    for c in candidates:
        if c.is_file():
            return str(c)
    return shutil.which(name)


@dataclass
class Tools:
    ffmpeg: Optional[str]
    ffprobe: Optional[str]
    realesrgan: Optional[str]
    filters: set = field(default_factory=set)
    encoders: set = field(default_factory=set)

    @property
    def ok(self) -> bool:
        return bool(self.ffmpeg and self.ffprobe)

    def has(self, filt: str) -> bool:
        return filt in self.filters


def discover_tools() -> Tools:
    t = Tools(
        ffmpeg=_find_tool("ffmpeg"),
        ffprobe=_find_tool("ffprobe"),
        realesrgan=_find_tool("realesrgan-ncnn-vulkan", extra_subdirs=("realesrgan",)),
    )
    if t.ffmpeg:
        try:
            out = _run_capture([t.ffmpeg, "-hide_banner", "-filters"])
            for line in out.splitlines():
                parts = line.split()
                if len(parts) >= 3 and "->" in parts[2]:
                    t.filters.add(parts[1])
            out = _run_capture([t.ffmpeg, "-hide_banner", "-encoders"])
            for line in out.splitlines():
                parts = line.split()
                if len(parts) >= 2 and len(parts[0]) == 6:
                    t.encoders.add(parts[1])
        except Exception:
            pass
    return t


def _popen_kwargs() -> dict:
    kw = {}
    if IS_WINDOWS:
        kw["creationflags"] = _CREATE_NO_WINDOW | _BELOW_NORMAL_PRIORITY
    return kw


def _run_capture(cmd: List[str], timeout: float = 120) -> str:
    r = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                       stdin=subprocess.DEVNULL, timeout=timeout, **_popen_kwargs())
    return r.stdout.decode("utf-8", "replace")


# --------------------------------------------------------------------------- #
#  Scanning
# --------------------------------------------------------------------------- #
@dataclass
class VideoItem:
    name: str                 # what the user sees in the list
    sources: List[Path]       # 1 file, or several VOBs that form one DVD title
    rel_dir: Path             # folder relative to the chosen root
    size: int
    info: Optional["MediaInfo"] = None
    probe_error: Optional[str] = None
    stem: str = ""            # base name for the output file

    @property
    def input_spec(self) -> str:
        if len(self.sources) == 1:
            return str(self.sources[0])
        # ffmpeg concat protocol: reads the VOB parts as one continuous stream.
        return "concat:" + "|".join(str(p) for p in self.sources)


def scan_folder(root: Path, recursive: bool = True):
    """Return (items, notes).  Never touches the output folder."""
    root = Path(root)
    items: List[VideoItem] = []
    notes: List[str] = []

    for dirpath, dirnames, filenames in os.walk(root):
        # Never look inside our own output / work folders, or hidden folders.
        dirnames[:] = sorted(d for d in dirnames
                             if d != OUTPUT_FOLDER_NAME and not d.startswith("."))
        if not recursive:
            dirnames[:] = []
        d = Path(dirpath)
        rel = d.relative_to(root)

        vts_groups = {}
        singles = []
        for fn in sorted(filenames, key=str.lower):
            if fn.startswith(".") or PARTIAL_TAG in fn:
                continue
            ext = Path(fn).suffix.lower()
            if ext in UNSUPPORTED_HINTS:
                if UNSUPPORTED_HINTS[ext]:
                    notes.append(f"{rel / fn}: {UNSUPPORTED_HINTS[ext]}")
                continue
            if ext not in VIDEO_EXTENSIONS:
                continue
            if fn.upper() == "VIDEO_TS.VOB":      # DVD main menu
                continue
            m = VTS_RE.match(fn)
            if m:
                vts_groups.setdefault(m.group(1), []).append((int(m.group(2)), d / fn))
            else:
                singles.append(d / fn)

        for p in singles:
            items.append(VideoItem(p.name, [p], rel, _size(p), stem=p.stem))

        for title, parts in sorted(vts_groups.items()):
            parts.sort()
            body = [p for n, p in parts if n > 0]   # _0.VOB is the title's menu
            if not body:
                body = [p for _, p in parts]
            label_base = d.parent.name if d.name.upper() == "VIDEO_TS" and d != root else ""
            label = f"{label_base + ' - ' if label_base else ''}DVD Title {int(title)}"
            if len(body) > 1:
                label_list = f"{label} ({len(body)} VOB parts joined)"
            else:
                label_list = f"{label} ({body[0].name})"
            out_rel = rel.parent if d.name.upper() == "VIDEO_TS" and d != root else rel
            items.append(VideoItem(label_list, body, out_rel, sum(_size(p) for p in body),
                                   stem=label))

    return items, notes


def _size(p: Path) -> int:
    try:
        return p.stat().st_size
    except OSError:
        return 0


def item_stem(item: VideoItem) -> str:
    return item.stem or Path(item.sources[0]).stem


# --------------------------------------------------------------------------- #
#  Probing
# --------------------------------------------------------------------------- #
@dataclass
class MediaInfo:
    width: int
    height: int
    dar: Fraction             # display aspect ratio
    fps: Fraction
    duration: float           # seconds (0 if unknown)
    field_order: str          # 'progressive', 'tt', 'bb', 'tb', 'bt', 'unknown'
    has_audio: bool
    vcodec: str
    acodec: str
    audio_channels: int

    @property
    def summary(self) -> str:
        return f"{self.width}x{self.height}"


def _frac(s, default=None) -> Optional[Fraction]:
    try:
        if not s or s in ("0/0", "N/A"):
            return default
        s = str(s).replace(":", "/")
        f = Fraction(s)
        return f if f > 0 else default
    except (ValueError, ZeroDivisionError):
        return default


def probe(tools: Tools, item: VideoItem) -> MediaInfo:
    cmd = [tools.ffprobe, "-v", "error", *PROBE_ARGS, "-print_format", "json",
           "-show_streams", "-show_format", item.input_spec]
    raw = _run_capture(cmd, timeout=180)
    try:
        data = json.loads(raw[raw.find("{"):])
    except ValueError:
        raise RuntimeError("Could not read this file (ffprobe: %s)" % raw.strip()[:300])
    streams = data.get("streams", [])
    v = next((s for s in streams if s.get("codec_type") == "video"
              and not (s.get("disposition") or {}).get("attached_pic")), None)
    if not v:
        raise RuntimeError("No video stream found in this file.")
    a = next((s for s in streams if s.get("codec_type") == "audio"), None)

    w, h = int(v.get("width") or 0), int(v.get("height") or 0)
    if not w or not h:
        raise RuntimeError("Could not determine the video size.")
    dar = _frac(v.get("display_aspect_ratio"))
    if not dar:
        sar = _frac(v.get("sample_aspect_ratio"), Fraction(1))
        dar = Fraction(w, h) * sar
    # Sanity: a DVD of a VHS tape is 4:3 or 16:9; reject nonsense values.
    if not (Fraction(1, 1) <= dar <= Fraction(3, 1)):
        dar = Fraction(w, h)

    fps = _frac(v.get("avg_frame_rate")) or _frac(v.get("r_frame_rate")) or Fraction(30000, 1001)
    if fps > 120 or fps < 5:
        fps = _frac(v.get("r_frame_rate")) or Fraction(30000, 1001)

    dur = 0.0
    for src in (data.get("format", {}).get("duration"), v.get("duration")):
        try:
            dur = float(src)
            if dur > 0:
                break
        except (TypeError, ValueError):
            pass
    if len(item.sources) > 1:
        # The concat protocol only estimates length; add the parts up instead.
        total = 0.0
        for part in item.sources:
            out = _run_capture([tools.ffprobe, "-v", "error", "-show_entries", "format=duration",
                                "-of", "default=nw=1:nk=1", str(part)], timeout=120)
            try:
                total += float(out.strip().splitlines()[-1])
            except (ValueError, IndexError):
                pass
        if total > 0:
            dur = total

    if not _duration_plausible(dur, item.size):
        measured = _measure_duration(tools, item, fps)
        if measured > 0:
            dur = measured

    return MediaInfo(
        width=w, height=h, dar=dar, fps=fps, duration=max(dur, 0.0),
        field_order=v.get("field_order", "unknown"),
        has_audio=a is not None,
        vcodec=v.get("codec_name", "?"), acodec=(a or {}).get("codec_name", ""),
        audio_channels=int((a or {}).get("channels") or 2),
    )


def _duration_plausible(dur: float, size: int) -> bool:
    """
    .mpg files from DVD recorders / capture cards often contain timestamp jumps
    (e.g. two recordings joined together), which makes ffprobe report a length
    of hours for a few minutes of video.  Even a low-quality VCD uses about
    1.1 Mbit/s, so a length implying less than 0.25 Mbit/s is not real.
    """
    if dur <= 0 or dur > 48 * 3600:
        return False
    if size > 0 and size * 8 / dur < 250_000:
        return False
    return True


def _measure_duration(tools: Tools, item: VideoItem, fps: Fraction) -> float:
    """Count the video frames (fast - no decoding) to get the true length."""
    cmd = [tools.ffprobe, "-v", "error", *PROBE_ARGS, "-select_streams", "v:0",
           "-count_packets", "-show_entries", "stream=nb_read_packets",
           "-of", "default=nw=1:nk=1", item.input_spec]
    try:
        out = _run_capture(cmd, timeout=1800)
        frames = int(out.strip().splitlines()[-1])
        return frames / float(fps) if frames > 0 else 0.0
    except (ValueError, IndexError, subprocess.SubprocessError, OSError):
        return 0.0


def detect_interlace(tools: Tools, item: VideoItem, info: MediaInfo):
    """Return (is_interlaced, parity) where parity is 'tff', 'bff' or 'auto'."""
    start = max(0.0, info.duration * 0.15) if info.duration > 60 else 0
    cmd = [tools.ffmpeg, "-hide_banner", "-nostdin", *PROBE_ARGS, "-ss", f"{start:.2f}",
           "-i", item.input_spec, "-map", "0:v:0", "-frames:v", "500",
           "-vf", "idet", "-an", "-f", "null", "-"]
    try:
        out = _run_capture(cmd, timeout=300)
        m = None
        for m in re.finditer(r"Multi frame detection:\s*TFF:\s*(\d+)\s*BFF:\s*(\d+)\s*"
                             r"Progressive:\s*(\d+)", out):
            pass
        if m:
            tff, bff, prog = (int(x) for x in m.groups())
            if tff + bff + prog > 20:
                inter = (tff + bff) > prog * 0.6
                return inter, ("tff" if tff >= bff else "bff")
    except Exception:
        pass
    fo = info.field_order
    if fo in ("tt", "bt"):
        return True, "tff"
    if fo in ("bb", "tb"):
        return True, "bff"
    if fo == "progressive":
        return False, "auto"
    # Unknown: standard-definition video from a VHS tape is virtually always interlaced.
    return info.height <= 576, "auto"


# --------------------------------------------------------------------------- #
#  Settings & filter graph
# --------------------------------------------------------------------------- #
RESOLUTIONS = {
    "Keep original size": 0,
    "720p HD": 720,
    "1080p Full HD (recommended)": 1080,
    "4K Ultra HD": 2160,
}
QUALITIES = {
    "Fast": "fast",
    "High (recommended)": "high",
    "Maximum (slowest)": "max",
}
DENOISE = {
    "Off": "off",
    "Light": "light",
    "Medium (recommended)": "medium",
    "Strong (very noisy tapes)": "strong",
}
DEINTERLACE = {
    "Auto-detect (recommended)": "auto",
    "Always deinterlace": "on",
    "Never (video is already progressive)": "off",
}
AI_MODELS = {
    "Realistic - best for home video (slow)": "realesrgan-x4plus",
    "Fast video model (much faster, softer look)": "realesr-animevideov3",
}


@dataclass
class Settings:
    target_height: int = 1080
    quality: str = "high"
    denoise: str = "medium"
    fix_colors: bool = True
    crop_edges: bool = True
    deinterlace: str = "auto"      # 'auto' | 'on' | 'off'
    smooth_motion: bool = True     # double-rate deinterlace: 60 fps (NTSC) / 50 fps (PAL)
    clean_audio: bool = True
    ai_upscale: bool = False
    ai_model: str = "realesrgan-x4plus"


@dataclass
class Plan:
    pre: List[str]            # filters before scaling (deinterlace, clean-up, colour)
    post: List[str]           # scaling / sharpening / output format
    deint: Optional[str]      # bwdif filter string or None (used for preview "before")
    crop: Optional[str]
    out_w: int
    out_h: int
    pre_w: int                # frame size after the 'pre' filters
    pre_h: int
    out_fps: Fraction
    color_tags: List[str]
    audio_filter: str
    interlaced: bool


def _even(x: float) -> int:
    return max(2, int(round(x / 2.0)) * 2)


def build_plan(tools: Tools, info: MediaInfo, s: Settings, interlaced: bool, parity: str) -> Plan:
    pre: List[str] = []
    w, h = info.width, info.height
    fps = info.fps

    # 1. Deinterlace FIRST - every other step works better on whole frames.
    deint = None
    if interlaced:
        par = {"tff": "tff", "bff": "bff"}.get(parity, "auto")
        mode = "send_field" if s.smooth_motion else "send_frame"
        if tools.has("bwdif"):
            deint = f"bwdif=mode={mode}:parity={par}:deint=all"
        else:
            deint = f"yadif=mode={mode}:parity={par}:deint=all"
        pre.append(deint)
        if s.smooth_motion:
            fps = fps * 2

    # 2. Remove DVD/MPEG compression blockiness (before cropping so the 8x8
    #    block grid is still aligned).
    if s.quality in ("high", "max") and tools.has("deblock"):
        pre.append("deblock=filter=weak:block=8")

    # 3. Trim the ragged edges VHS tapes always have: head-switching noise at
    #    the bottom, and the fuzzy/black side borders.
    crop = None
    if s.crop_edges:
        cl = _even(w * 0.012) if w >= 320 else 0
        ct = _even(h * 0.008) if h >= 240 else 0
        cb = _even(h * 0.022) if h >= 240 else 0
        cw, ch = w - 2 * cl, h - ct - cb
        crop = f"crop={cw}:{ch}:{cl}:{ct}"
        pre.append(crop)
    else:
        cw, ch = w, h
    dar = info.dar * Fraction(cw, w) / Fraction(ch, h)

    # 4. Noise / "snow" / tape dropouts.
    lvl = s.denoise
    if lvl != "off":
        if lvl == "strong" and tools.has("tmedian"):
            # A temporal median removes one-frame specks, sparkles and dropout lines.
            pre.append("tmedian=radius=1:percentile=0.5")
        hq = {"light": "2:2:4:3", "medium": "3:3.5:6:5", "strong": "4.5:5:9:7.5"}[lvl]
        if s.quality == "max" and tools.has("nlmeans"):
            nl = {"light": 1.8, "medium": 2.8, "strong": 4.0}[lvl]
            pre.append(f"nlmeans=s={nl}:p=7:r=9:pc=5:rc=7")
            # Lighter temporal pass on top of NL-means for flicker/snow.
            hq = {"light": "0:2:0:3", "medium": "0:3:0:4.5", "strong": "1:4:2:6"}[lvl]
        pre.append(f"hqdn3d={hq}")

    # 5. Colour: faded tapes -> auto levels / white balance, then a bit of saturation.
    if s.fix_colors:
        if tools.has("normalize"):
            pre.append("normalize=blackpt=black:whitept=white:smoothing=48:"
                       "independence=0.35:strength=0.55")
        pre.append("eq=saturation=1.12:contrast=1.02:gamma=1.0")

    # 6. Output size (square pixels, original aspect ratio preserved).
    out_h = s.target_height or ch
    out_w = _even(out_h * float(dar))
    out_h = _even(out_h)

    post: List[str] = []
    hd = out_h >= 720
    matrix = "in_color_matrix=bt601:out_color_matrix=bt709" if hd else ""
    flags = "lanczos+accurate_rnd+full_chroma_int"
    post.append(f"scale={out_w}:{out_h}:flags={flags}" + (":" + matrix if matrix else ""))
    post.append("setsar=1")
    # 7. Gentle detail restoration after scaling.
    upscale_ratio = out_h / ch
    if s.ai_upscale:
        sharp = 0.0
    elif upscale_ratio > 1.3:
        sharp = {"fast": 0.35, "high": 0.45, "max": 0.5}[s.quality]
    else:
        sharp = 0.25
    if sharp > 0:
        if tools.has("cas"):
            post.append(f"cas=strength={sharp}")
        else:
            post.append(f"unsharp=5:5:{sharp * 1.6:.2f}:5:5:0.0")
    post.append("format=yuv420p")

    if hd:
        tags = ["-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709"]
    elif info.height == 576:
        tags = ["-colorspace", "bt470bg", "-color_primaries", "bt470bg", "-color_trc", "gamma28"]
    else:
        tags = ["-colorspace", "smpte170m", "-color_primaries", "smpte170m",
                "-color_trc", "smpte170m"]

    af = ["aresample=async=1:first_pts=0"]
    if s.clean_audio:
        af.insert(0, "highpass=f=50")
        if tools.has("afftdn"):
            af.insert(1, "afftdn=nr=10:nf=-40:tn=1")
    return Plan(pre=pre, post=post, deint=deint, crop=crop, out_w=out_w, out_h=out_h,
                pre_w=cw, pre_h=ch, out_fps=fps, color_tags=tags,
                audio_filter=",".join(af), interlaced=interlaced)


def video_encoder_args(tools: Tools, s: Settings, out_h: int) -> List[str]:
    preset = {"fast": "medium", "high": "slow", "max": "slower"}[s.quality]
    crf = {"fast": "18", "high": "16", "max": "15"}[s.quality]
    if "libx264" in tools.encoders or not tools.encoders:
        return ["-c:v", "libx264", "-preset", preset, "-crf", crf, "-tune", "film",
                "-profile:v", "high", "-pix_fmt", "yuv420p"]
    # Very unusual ffmpeg build without x264: fall back to a high-bitrate MPEG-4.
    return ["-c:v", "mpeg4", "-q:v", "2", "-pix_fmt", "yuv420p"]


def audio_encoder_args(info: MediaInfo) -> List[str]:
    br = "384k" if info.audio_channels > 2 else "256k"
    return ["-c:a", "aac", "-b:a", br]


# --------------------------------------------------------------------------- #
#  Safe output handling
# --------------------------------------------------------------------------- #
class SafetyError(RuntimeError):
    pass


def output_root(root: Path) -> Path:
    return Path(root) / OUTPUT_FOLDER_NAME


def _is_inside(child: Path, parent: Path) -> bool:
    try:
        child.resolve().relative_to(parent.resolve())
        return True
    except ValueError:
        return False


def _sanitize(name: str) -> str:
    name = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name).strip(" .")
    return name or "video"


def unique_output_path(out_dir: Path, stem: str, suffix: str = ".mp4") -> Path:
    stem = _sanitize(stem)
    p = out_dir / f"{stem}{suffix}"
    n = 2
    while p.exists():
        p = out_dir / f"{stem} ({n}){suffix}"
        n += 1
    return p


def check_safe_target(target: Path, out_root: Path, sources: List[Path]):
    if not _is_inside(target, out_root):
        raise SafetyError(f"Refusing to write outside the output folder: {target}")
    t = target.resolve()
    for src in sources:
        if Path(src).resolve() == t:
            raise SafetyError("Refusing to write over an original file.")
    if target.exists():
        raise SafetyError(f"Refusing to overwrite existing file: {target}")


def safe_remove_own_temp(path: Path, out_root: Path):
    """Delete a temp file/folder WE created.  Refuses anything else."""
    if not path or not path.exists():
        return
    if not _is_inside(path, out_root):
        return
    name = path.name
    if path.is_dir():
        if name.startswith(WORK_PREFIX):
            shutil.rmtree(path, ignore_errors=True)
    elif PARTIAL_TAG in name:
        try:
            path.unlink()
        except OSError:
            pass


def free_space(path: Path) -> int:
    try:
        return shutil.disk_usage(path).free
    except OSError:
        return -1


def estimate_output_bytes(info: MediaInfo, s: Settings) -> int:
    mbps = {0: 5, 720: 9, 1080: 14, 2160: 40}.get(s.target_height, 14)
    if s.smooth_motion:
        mbps *= 1.4
    return int((info.duration or 3600) * mbps * 1e6 / 8)


# --------------------------------------------------------------------------- #
#  Running jobs
# --------------------------------------------------------------------------- #
class Cancelled(Exception):
    pass


ProgressCb = Callable[[float, str], None]   # (fraction 0..1, status text)
LogCb = Callable[[str], None]


class _Proc:
    """Wraps a subprocess, drains stderr in the background, supports cancel."""

    def __init__(self, cmd, stdin=None, stdout=None):
        self.cmd = cmd
        self.tail = deque(maxlen=40)
        self.p = subprocess.Popen(cmd, stdin=stdin, stdout=stdout, stderr=subprocess.PIPE,
                                  **_popen_kwargs())
        self._t = threading.Thread(target=self._drain, daemon=True)
        self._t.start()

    def _drain(self):
        for line in iter(self.p.stderr.readline, b""):
            self.tail.append(line.decode("utf-8", "replace").rstrip())

    def kill(self):
        try:
            if self.p.poll() is None:
                self.p.kill()
        except OSError:
            pass

    def wait(self):
        rc = self.p.wait()
        self._t.join(timeout=5)
        return rc

    def error_text(self):
        lines = [l for l in self.tail if l.strip()]
        return "\n".join(lines[-12:])


class Enhancer:
    def __init__(self, tools: Tools, log: LogCb):
        self.tools = tools
        self.log = log
        self._cancel = threading.Event()
        self._procs: List[_Proc] = []
        self._lock = threading.Lock()

    # -- control --------------------------------------------------------- #
    def cancel(self):
        self._cancel.set()
        with self._lock:
            for p in self._procs:
                p.kill()

    def reset(self):
        self._cancel.clear()

    def _check(self):
        if self._cancel.is_set():
            raise Cancelled()

    def _spawn(self, cmd, **kw) -> _Proc:
        self._check()
        p = _Proc(cmd, **kw)
        with self._lock:
            self._procs.append(p)
        return p

    def _forget(self, p: _Proc):
        with self._lock:
            if p in self._procs:
                self._procs.remove(p)

    # -- public ---------------------------------------------------------- #
    def enhance(self, root: Path, item: VideoItem, s: Settings, progress: ProgressCb,
                preview_seconds: float = 0.0) -> Path:
        """Enhance one item.  Returns the final output path."""
        self._check()
        out_root = output_root(root)
        out_dir = out_root / item.rel_dir
        if not _is_inside(out_dir, out_root):
            raise SafetyError("Bad output folder")
        out_dir.mkdir(parents=True, exist_ok=True)

        info = item.info or probe(self.tools, item)
        item.info = info
        progress(0.0, "Analysing...")
        if s.deinterlace == "off":
            interlaced, parity = False, "auto"
        else:
            interlaced, parity = detect_interlace(self.tools, item, info)
            if s.deinterlace == "on":
                interlaced = True
        plan = build_plan(self.tools, info, s, interlaced, parity)
        self.log(f"  Source: {info.width}x{info.height} {info.vcodec}, "
                 f"{float(info.fps):.3f} fps, {'interlaced (' + parity + ')' if interlaced else 'progressive'}, "
                 f"aspect {float(info.dar):.3f}, {fmt_duration(info.duration)}")
        self.log(f"  Output: {plan.out_w}x{plan.out_h} @ {float(plan.out_fps):.3f} fps, H.264 MP4"
                 + (" (AI upscaled)" if s.ai_upscale else ""))

        stem = item_stem(item) + (" - PREVIEW (before vs after)" if preview_seconds and not s.ai_upscale
                                  else " - PREVIEW" if preview_seconds else " - Enhanced")
        final = unique_output_path(out_dir, stem)
        partial = out_dir / f".{_sanitize(stem)}.{uuid.uuid4().hex[:8]}{PARTIAL_TAG}.mp4"
        check_safe_target(final, out_root, item.sources)
        check_safe_target(partial, out_root, item.sources)

        need = estimate_output_bytes(info, s) if not preview_seconds else 50_000_000
        free = free_space(out_dir)
        if 0 <= free < need:
            raise RuntimeError(f"Not enough free disk space: about {need / 1e9:.1f} GB needed, "
                               f"{free / 1e9:.1f} GB free.")

        start = 0.0
        if preview_seconds:
            start = max(0.0, min(info.duration * 0.3, info.duration - preview_seconds - 1))
            if start < 2:
                start = 0.0
        work = None
        try:
            if s.ai_upscale:
                if not self.tools.realesrgan:
                    raise RuntimeError("AI upscaler (Real-ESRGAN) was not found in the tools folder.")
                work = out_dir / f"{WORK_PREFIX}{uuid.uuid4().hex[:8]}"
                work.mkdir()
                self._run_ai(item, info, plan, s, partial, work, progress, start, preview_seconds)
            else:
                self._run_ffmpeg(item, info, plan, s, partial, progress, start, preview_seconds)
            self._check()
            warning = self._verify_output(partial, info, preview_seconds)
            if warning:
                self.log("  WARNING: " + warning)
            # Final, atomic-ish rename - only if the name is still free.
            final = unique_output_path(out_dir, stem)
            check_safe_target(final, out_root, item.sources)
            os.rename(partial, final)
            progress(1.0, "Done")
            return final
        finally:
            safe_remove_own_temp(partial, out_root)
            if work:
                safe_remove_own_temp(work, out_root)

    def _verify_output(self, path: Path, info: MediaInfo, preview: float) -> Optional[str]:
        """
        Make sure the new file really is a playable video (raises if not).
        Returns a warning text if it looks shorter than expected - the file is
        still kept, because the source's reported length can be wrong.
        """
        if not path.exists() or path.stat().st_size < 1024:
            raise RuntimeError("Processing finished but produced no output.")
        out = _run_capture([self.tools.ffprobe, "-v", "error", "-show_entries",
                            "stream=codec_type:format=duration", "-of", "json", str(path)])
        try:
            data = json.loads(out[out.find("{"):])
        except ValueError:
            raise RuntimeError("The new file could not be read back - it may be damaged.")
        types = [st.get("codec_type") for st in data.get("streams", [])]
        if "video" not in types:
            raise RuntimeError("The new file has no picture - processing failed.")
        if info.has_audio and "audio" not in types:
            raise RuntimeError("The new file has no sound - processing failed.")
        try:
            dur = float(data.get("format", {}).get("duration", 0))
        except (TypeError, ValueError):
            dur = 0
        expected = preview or info.duration
        if expected > 10 and dur < expected * 0.9:
            return (f"the new file is {fmt_duration(dur)} long but the original reported "
                    f"{fmt_duration(expected)}. The original may be damaged or have a timestamp "
                    "jump - please check the end of the new file.")
        return None

    # -- plain ffmpeg path ----------------------------------------------- #
    def _input_args(self, item: VideoItem, start: float, dur: float) -> List[str]:
        a = ["-fflags", "+genpts+discardcorrupt", *PROBE_ARGS]
        if start > 0:
            a += ["-ss", f"{start:.3f}"]
        if dur:
            a += ["-t", f"{dur:.3f}"]
        a += ["-i", item.input_spec]
        return a

    def _run_ffmpeg(self, item, info, plan: Plan, s, partial, progress, start, preview):
        t = self.tools
        enhanced = ",".join(plan.pre + plan.post)
        cmd = [t.ffmpeg, "-hide_banner", "-nostdin", "-n", "-progress", "pipe:1", "-nostats"]
        cmd += self._input_args(item, start, preview)
        if preview:
            # Side-by-side: original (just deinterlaced + resized) | enhanced.
            before = [f for f in (plan.deint, plan.crop) if f]
            before += [f"scale={plan.out_w}:{plan.out_h}:flags=bicubic"
                       + (":in_color_matrix=bt601:out_color_matrix=bt709" if plan.out_h >= 720 else ""),
                       "setsar=1", "format=yuv420p"]
            graph = (f"[0:v:0]split=2[a][b];[a]{','.join(before)}[orig];[b]{enhanced}[enh];"
                     f"[orig][enh]hstack=inputs=2[v]")
            cmd += ["-filter_complex", graph, "-map", "[v]"]
        else:
            cmd += ["-map", "0:v:0", "-vf", enhanced]
        if info.has_audio:
            cmd += ["-map", "0:a:0", "-af", plan.audio_filter] + audio_encoder_args(info)
        cmd += ["-fps_mode", "cfr"]
        cmd += video_encoder_args(t, s, plan.out_h) + plan.color_tags
        cmd += ["-map_metadata", "0", "-movflags", "+faststart", "-max_muxing_queue_size", "4096",
                str(partial)]

        total = preview or info.duration or 0
        p = self._spawn(cmd, stdout=subprocess.PIPE, stdin=subprocess.DEVNULL)
        t0 = time.time()
        try:
            for raw in iter(p.p.stdout.readline, b""):
                if self._cancel.is_set():
                    p.kill()
                    break
                line = raw.decode("utf-8", "replace").strip()
                if line.startswith("out_time_us=") or line.startswith("out_time_ms="):
                    try:
                        sec = int(line.split("=", 1)[1]) / 1e6
                    except ValueError:
                        continue
                    if total > 0:
                        frac = min(sec / total, 0.999)
                        progress(frac, _eta_text(frac, t0))
            rc = p.wait()
        finally:
            p.kill()
            self._forget(p)
        self._check()
        if rc != 0:
            raise RuntimeError("ffmpeg failed:\n" + p.error_text())

    # -- AI upscaling path ----------------------------------------------- #
    def _run_ai(self, item, info, plan: Plan, s, partial, work: Path, progress, start, preview):
        """
        decoder ffmpeg  -> raw frames (cleaned, deinterlaced) -> PNG batch on disk
        -> Real-ESRGAN (GPU) -> upscaled PNGs -> encoder ffmpeg (scales to target,
        muxes original audio).  Only one small batch of frames is ever on disk.
        """
        t = self.tools
        fps = plan.out_fps
        fw, fh = plan.pre_w, plan.pre_h
        fsize = fw * fh * 3
        total_sec = preview or info.duration or 0
        total_frames = int(total_sec * float(fps)) if total_sec else 0
        batch_size = 120

        dec_cmd = [t.ffmpeg, "-hide_banner", "-nostdin", "-loglevel", "error"]
        dec_cmd += self._input_args(item, start, preview)
        dec_cmd += ["-map", "0:v:0", "-vf", ",".join(plan.pre + ["format=rgb24"]),
                    "-fps_mode", "cfr", "-r", f"{fps.numerator}/{fps.denominator}",
                    "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1"]

        enc_cmd = [t.ffmpeg, "-hide_banner", "-nostdin", "-n", "-loglevel", "error",
                   "-f", "image2pipe", "-framerate", f"{fps.numerator}/{fps.denominator}",
                   "-c:v", "png", "-i", "pipe:0"]
        if info.has_audio:
            enc_cmd += self._input_args(item, start, preview)
        # Real-ESRGAN output keeps the source's (non-square) pixel shape; the
        # scale filter below maps it to the correct square-pixel output size.
        post = [f.replace("in_color_matrix=bt601:out_color_matrix=bt709", "out_color_matrix=bt709")
                for f in plan.post]
        enc_cmd += ["-map", "0:v:0", "-vf", ",".join(post)]
        if info.has_audio:
            enc_cmd += ["-map", "1:a:0", "-af", plan.audio_filter] + audio_encoder_args(info)
        enc_cmd += ["-fps_mode", "cfr"] + video_encoder_args(t, s, plan.out_h) + plan.color_tags
        enc_cmd += ["-movflags", "+faststart", "-max_muxing_queue_size", "4096", str(partial)]

        in_dir, out_dir = work / "in", work / "out"
        in_dir.mkdir()
        out_dir.mkdir()

        dec = self._spawn(dec_cmd, stdout=subprocess.PIPE, stdin=subprocess.DEVNULL)
        enc = self._spawn(enc_cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL)
        done = 0
        t0 = time.time()
        try:
            eof = False
            while not eof:
                self._check()
                names = []
                for i in range(batch_size):
                    buf = _read_exact(dec.p.stdout, fsize)
                    if buf is None:
                        eof = True
                        break
                    name = f"{i:06d}.png"
                    (in_dir / name).write_bytes(_png_rgb24(buf, fw, fh))
                    names.append(name)
                if not names:
                    break
                self._upscale_batch(in_dir, out_dir, s.ai_model)
                for name in names:
                    self._check()
                    data = (out_dir / name).read_bytes()
                    try:
                        enc.p.stdin.write(data)
                    except (BrokenPipeError, OSError):
                        raise RuntimeError("Encoder stopped unexpectedly:\n" + enc.error_text())
                for d in (in_dir, out_dir):
                    for f in d.iterdir():
                        f.unlink()
                done += len(names)
                if total_frames:
                    frac = min(done / total_frames, 0.999)
                    progress(frac, f"AI frame {done:,}/{total_frames:,}  " + _eta_text(frac, t0))
                else:
                    progress(0.0, f"AI frame {done:,}")
            enc.p.stdin.close()
            rc_dec = dec.wait()
            rc_enc = enc.wait()
        finally:
            dec.kill()
            enc.kill()
            self._forget(dec)
            self._forget(enc)
        self._check()
        if rc_dec != 0:
            raise RuntimeError("Decoding failed:\n" + dec.error_text())
        if rc_enc != 0:
            raise RuntimeError("Encoding failed:\n" + enc.error_text())

    def _upscale_batch(self, in_dir: Path, out_dir: Path, model: str):
        exe = self.tools.realesrgan
        cmd = [exe, "-i", str(in_dir), "-o", str(out_dir), "-n", model, "-s", "4", "-f", "png"]
        models = Path(exe).parent / "models"
        if models.is_dir():
            cmd += ["-m", str(models)]
        p = self._spawn(cmd, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL)
        try:
            rc = p.wait()
        finally:
            self._forget(p)
        self._check()
        n_in = sum(1 for _ in in_dir.iterdir())
        n_out = sum(1 for _ in out_dir.iterdir())
        if rc != 0 or n_out < n_in:
            raise RuntimeError("AI upscaler failed. It needs a graphics card with Vulkan support "
                               "and up-to-date drivers. Try again with AI upscaling turned off.\n"
                               + p.error_text())


# --------------------------------------------------------------------------- #
#  Helpers
# --------------------------------------------------------------------------- #
def _read_exact(stream, n: int) -> Optional[bytes]:
    chunks, got = [], 0
    while got < n:
        b = stream.read(n - got)
        if not b:
            return None
        chunks.append(b)
        got += len(b)
    return b"".join(chunks)


def _png_rgb24(buf: bytes, w: int, h: int) -> bytes:
    stride = w * 3
    raw = b"".join(b"\x00" + buf[y * stride:(y + 1) * stride] for y in range(h))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 1))
            + chunk(b"IEND", b""))


def _eta_text(frac: float, t0: float) -> str:
    el = time.time() - t0
    if frac < 0.005 or el < 5:
        return f"{frac * 100:.1f}%"
    rem = el * (1 - frac) / frac
    return f"{frac * 100:.1f}%  - about {fmt_duration(rem)} left"


def fmt_duration(sec: float) -> str:
    if not sec or sec <= 0:
        return "?"
    sec = int(sec)
    h, m, s = sec // 3600, (sec % 3600) // 60, sec % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


def fmt_size(n: int) -> str:
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return f"{n:.0f} {unit}" if unit in ("B", "KB") else f"{n:.1f} {unit}"
        n /= 1024
    return str(n)


class KeepAwake:
    """Stop Windows from sleeping while a long job runs."""

    def __enter__(self):
        if IS_WINDOWS:
            try:
                import ctypes
                ctypes.windll.kernel32.SetThreadExecutionState(0x80000000 | 0x00000001)
            except Exception:
                pass
        return self

    def __exit__(self, *a):
        if IS_WINDOWS:
            try:
                import ctypes
                ctypes.windll.kernel32.SetThreadExecutionState(0x80000000)
            except Exception:
                pass
