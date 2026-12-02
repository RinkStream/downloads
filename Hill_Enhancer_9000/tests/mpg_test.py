"""
Regression test for .mpg files (user report: ".mpg files fail").

    python tests/mpg_test.py <empty work folder>

Generates the kinds of .mpg files a VHS -> DVD -> PC rip produces, then
enhances each one and checks it succeeds and the originals are unchanged:

  * MPEG-2 program stream with MP2 audio (DVD recorders, capture cards)
  * MPEG-1 "VCD" file (352x240)
  * VOB-style stream saved as .mpg (AC-3 audio)
  * timestamp JUMP mid-file (two recordings joined) - made ffprobe report
    ~1 hour for 8 seconds of video, so the finished file was thrown away
  * 33-bit timestamp wrap-around mid-file
  * raw MPEG-2 elementary stream named .mpg, and video without audio
  * upper-case .MPG extension
"""
import hashlib
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import enhancer_core as core  # noqa: E402

SRC = "testsrc2=size=720x480:rate=30000/1001,noise=alls=25:allf=t"


def ff(tools, *args):
    subprocess.run([tools.ffmpeg, "-hide_banner", "-loglevel", "fatal", "-y", *args], check=True)


def make_files(tools, d: Path):
    sine = ["-f", "lavfi", "-i", "sine=sample_rate=48000"]
    m2 = ["-vf", "setdar=4/3", "-c:v", "mpeg2video", "-b:v", "6M"]
    ff(tools, "-f", "lavfi", "-i", SRC, *sine, "-t", "5", *m2, "-flags", "+ilme+ildct",
       "-c:a", "mp2", "-f", "mpeg", str(d / "mpeg2_mp2.mpg"))
    ff(tools, "-f", "lavfi", "-i", "testsrc2=size=352x240:rate=30000/1001",
       "-f", "lavfi", "-i", "sine=sample_rate=44100", "-t", "5", "-c:v", "mpeg1video",
       "-b:v", "1150k", "-c:a", "mp2", "-f", "mpeg", str(d / "vcd_mpeg1.mpg"))
    ff(tools, "-f", "lavfi", "-i", SRC, *sine, "-t", "5", *m2, "-c:a", "ac3",
       "-f", "vob", str(d / "vob_style.mpg"))
    # Two recordings glued together, the second one's clock 1 hour later.
    p1, p2 = d.parent / "_p1.tmp", d.parent / "_p2.tmp"
    ff(tools, "-f", "lavfi", "-i", SRC, *sine, "-t", "4", *m2, "-c:a", "mp2", "-f", "mpeg", str(p1))
    ff(tools, "-f", "lavfi", "-i", SRC, *sine, "-t", "4", "-output_ts_offset", "3600", *m2,
       "-c:a", "mp2", "-f", "mpeg", str(p2))
    (d / "timestamp_jump.mpg").write_bytes(p1.read_bytes() + p2.read_bytes())
    p1.unlink()
    p2.unlink()
    ff(tools, "-f", "lavfi", "-i", SRC, *sine, "-t", "5", "-output_ts_offset", "95441", *m2,
       "-c:a", "mp2", "-f", "mpeg", str(d / "clock_wrap.mpg"))
    ff(tools, "-f", "lavfi", "-i", SRC, "-t", "4", "-c:v", "mpeg2video", "-b:v", "6M",
       "-f", "mpeg2video", str(d / "elementary.mpg"))
    ff(tools, "-f", "lavfi", "-i", SRC, "-t", "4", "-c:v", "mpeg2video", "-b:v", "6M",
       "-f", "mpeg", str(d / "no_audio.mpg"))
    (d / "UPPER_CASE.MPG").write_bytes((d / "vcd_mpeg1.mpg").read_bytes())


def main():
    work = Path(sys.argv[1])
    d = work / "mpg_cases"
    d.mkdir(parents=True, exist_ok=True)
    tools = core.discover_tools()
    assert tools.ok, "ffmpeg/ffprobe not found"
    make_files(tools, d)
    before = {p: hashlib.sha256(p.read_bytes()).hexdigest() for p in d.iterdir() if p.is_file()}

    items, _ = core.scan_folder(d, recursive=False)
    assert len(items) == len(before), f"scan found {len(items)} of {len(before)} files"
    s = core.Settings(quality="fast", target_height=720)
    failed = []
    for it in items:
        info = core.probe(tools, it)
        try:
            out = core.Enhancer(tools, lambda m: print("   ", m)).enhance(d, it, s, lambda f, t: None)
            print(f"OK    {it.name:22} length {core.fmt_duration(info.duration)} -> {out.name}")
        except Exception as e:  # noqa: BLE001
            failed.append(it.name)
            print(f"FAIL  {it.name:22} {e}")
    jump = next(i for i in items if i.name == "timestamp_jump.mpg")
    assert jump.info.duration < 60, f"timestamp-jump length misdetected: {jump.info.duration}s"
    assert all(hashlib.sha256(p.read_bytes()).hexdigest() == h for p, h in before.items()), \
        "ORIGINAL FILES CHANGED!"
    assert not failed, f"failed: {failed}"
    print(f"ALL {len(items)} .mpg CASES PASSED - originals untouched")


if __name__ == "__main__":
    main()
