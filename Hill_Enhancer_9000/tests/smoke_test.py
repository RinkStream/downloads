"""
Smoke + safety test for the Hill Enhancer 9000 engine.

    python tests/smoke_test.py <folder containing at least one video>

Checks that:
  * videos are found and enhanced into "New Enhanced Versions"
  * the original files are byte-for-byte unchanged afterwards
  * an existing output is never overwritten (a second run makes "... (2).mp4")
  * the program refuses to write over a source file or outside the output folder
  * cancelling leaves no temporary files behind
"""
import hashlib
import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import enhancer_core as core  # noqa: E402


def digest(root: Path):
    return {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in root.rglob("*")
            if p.is_file() and core.OUTPUT_FOLDER_NAME not in p.parts}


def main():
    root = Path(sys.argv[1])
    before = digest(root)
    tools = core.discover_tools()
    assert tools.ok, "ffmpeg/ffprobe not found"
    items, notes = core.scan_folder(root)
    assert items, "no videos found"
    print(f"found {len(items)} item(s): {[i.name for i in items]}")

    eng = core.Enhancer(tools, print)
    s = core.Settings(quality="fast", target_height=720)
    item = items[0]

    out1 = eng.enhance(root, item, s, lambda f, t: None)
    out2 = eng.enhance(root, item, s, lambda f, t: None)
    print("outputs:", out1.name, "|", out2.name)
    assert out1.exists() and out2.exists() and out1 != out2, "second run must not overwrite"
    assert core.OUTPUT_FOLDER_NAME in out1.parts

    # Safety guards
    out_root = core.output_root(root)
    for bad in (item.sources[0], root / "outside.mp4", out1):
        try:
            core.check_safe_target(bad, out_root, item.sources)
        except core.SafetyError as e:
            print("refused as expected:", e)
        else:
            raise AssertionError(f"should have refused {bad}")
    # The delete helper must never remove anything that isn't our own temp file.
    core.safe_remove_own_temp(item.sources[0], out_root)
    core.safe_remove_own_temp(out1, out_root)
    assert item.sources[0].exists() and out1.exists()

    # Cancel mid-way: nothing temporary may be left behind.
    eng.reset()
    err = []
    slow = core.Settings(quality="max", denoise="strong", target_height=1080)
    th = threading.Thread(target=lambda: _run_catch(eng, root, item, slow, err))
    th.start()
    time.sleep(3)
    eng.cancel()
    th.join(60)
    assert err and isinstance(err[0], core.Cancelled), f"expected Cancelled, got {err}"
    leftovers = [p for p in out_root.rglob("*") if core.PARTIAL_TAG in p.name
                 or p.name.startswith(core.WORK_PREFIX)]
    assert not leftovers, f"temp files left behind: {leftovers}"

    assert digest(root) == before, "ORIGINAL FILES CHANGED!"
    print("ALL CHECKS PASSED - originals untouched:", len(before), "file(s)")


def _run_catch(eng, root, item, s, err):
    try:
        eng.enhance(root, item, s, lambda f, t: None)
    except Exception as e:  # noqa: BLE001
        err.append(e)


if __name__ == "__main__":
    main()
