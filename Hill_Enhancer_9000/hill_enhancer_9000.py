"""
Hill Enhancer 9000 - simple Windows GUI for restoring home videos that went
VHS tape -> DVD -> computer.

Your original files are NEVER modified, moved or deleted.  Enhanced copies
are written to a new "New Enhanced Versions" folder inside the folder you pick.
"""

from __future__ import annotations

import os
import queue
import subprocess
import sys
import threading
import time
import traceback
from datetime import datetime
from pathlib import Path

import tkinter as tk
from tkinter import filedialog, messagebox, ttk

import enhancer_core as core

APP_NAME = "Hill Enhancer 9000"
APP_VERSION = "1.0"
CHECK_ON, CHECK_OFF = "☑", "☐"


class App:
    def __init__(self, root: tk.Tk):
        self.root = root
        self.tools = core.discover_tools()
        self.enhancer = core.Enhancer(self.tools, self._log_threadsafe)
        self.folder: Path | None = None
        self.items: list[core.VideoItem] = []
        self.checked: set[int] = set()
        self.q: queue.Queue = queue.Queue()
        self.worker: threading.Thread | None = None
        self.busy = False
        self.log_file: Path | None = None

        root.title(f"{APP_NAME} {APP_VERSION}")
        root.geometry("1000x760")
        root.minsize(820, 620)
        try:
            root.iconbitmap(default=str(core.app_dir() / "icon.ico"))
        except Exception:
            pass
        self._build_ui()
        self.root.after(100, self._poll_queue)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)

        if not self.tools.ok:
            messagebox.showerror(
                APP_NAME,
                "FFmpeg could not be found.\n\nPut ffmpeg.exe and ffprobe.exe in the "
                "'tools' folder next to this program (the official download already "
                "includes them), then restart.")

    # ------------------------------------------------------------------ UI --
    def _build_ui(self):
        style = ttk.Style()
        if "vista" in style.theme_names():
            style.theme_use("vista")
        style.configure("Big.TButton", font=("Segoe UI", 11, "bold"), padding=(14, 8))
        style.configure("Treeview", rowheight=24)

        pad = dict(padx=10, pady=6)

        # --- Step 1: folder -------------------------------------------------
        top = ttk.Frame(self.root)
        top.pack(fill="x", **pad)
        self.btn_folder = ttk.Button(top, text="\U0001F4C2  Select Folder...", style="Big.TButton",
                                     command=self.choose_folder)
        self.btn_folder.pack(side="left")
        self.var_recursive = tk.BooleanVar(value=True)
        ttk.Checkbutton(top, text="Include subfolders", variable=self.var_recursive,
                        command=self.rescan).pack(side="left", padx=12)
        self.lbl_folder = ttk.Label(top, text="No folder selected", foreground="#555")
        self.lbl_folder.pack(side="left", padx=6, fill="x", expand=True)

        # --- Step 2: file list ---------------------------------------------
        mid = ttk.LabelFrame(self.root, text=" Videos found  (click a row to tick / untick it) ")
        mid.pack(fill="both", expand=True, **pad)
        self.root.update_idletasks()
        cols = ("sel", "name", "folder", "size", "res", "dur", "status")
        self.tree = ttk.Treeview(mid, columns=cols, show="headings", selectmode="none", height=8)
        heads = {"sel": ("", 34), "name": ("File", 300), "folder": ("Subfolder", 130),
                 "size": ("Size", 80), "res": ("Resolution", 90), "dur": ("Length", 70),
                 "status": ("Status", 220)}
        for c, (txt, w) in heads.items():
            self.tree.heading(c, text=txt)
            self.tree.column(c, width=w, anchor="center" if c in ("sel", "size", "res", "dur") else "w",
                             stretch=c in ("name", "status"))
        self.tree.heading("sel", text=CHECK_OFF, command=self.toggle_all)
        sb = ttk.Scrollbar(mid, orient="vertical", command=self.tree.yview)
        self.tree.configure(yscrollcommand=sb.set)
        self.tree.pack(side="left", fill="both", expand=True)
        sb.pack(side="right", fill="y")
        self.tree.bind("<Button-1>", self._on_tree_click)
        self.tree.bind("<space>", lambda e: self._toggle_focused())

        selrow = ttk.Frame(self.root)
        selrow.pack(fill="x", padx=10)
        ttk.Button(selrow, text="Select All", command=lambda: self.set_all(True)).pack(side="left")
        ttk.Button(selrow, text="Select None", command=lambda: self.set_all(False)).pack(side="left", padx=6)
        self.lbl_count = ttk.Label(selrow, text="")
        self.lbl_count.pack(side="left", padx=10)

        # --- Step 3: options -----------------------------------------------
        opt = ttk.LabelFrame(self.root, text=" Enhancement settings  (the defaults are a good choice) ")
        opt.pack(fill="x", **pad)

        def combo(parent, label, mapping, default, row, col):
            ttk.Label(parent, text=label).grid(row=row, column=col, sticky="e", padx=(8, 4), pady=3)
            var = tk.StringVar(value=default)
            cb = ttk.Combobox(parent, textvariable=var, values=list(mapping), state="readonly", width=30)
            cb.grid(row=row, column=col + 1, sticky="w", pady=3)
            return var, cb

        self.var_res, _ = combo(opt, "Output resolution:", core.RESOLUTIONS,
                                "1080p Full HD (recommended)", 0, 0)
        self.var_quality, _ = combo(opt, "Quality:", core.QUALITIES, "High (recommended)", 1, 0)
        self.var_denoise, _ = combo(opt, "Remove noise / snow:", core.DENOISE, "Medium (recommended)", 2, 0)
        self.var_deint, _ = combo(opt, "Interlacing:", core.DEINTERLACE, "Auto-detect (recommended)", 3, 0)

        self.var_colors = tk.BooleanVar(value=True)
        self.var_crop = tk.BooleanVar(value=True)
        self.var_smooth = tk.BooleanVar(value=True)
        self.var_audio = tk.BooleanVar(value=True)
        checks = [
            (self.var_colors, "Fix faded / washed-out colours"),
            (self.var_crop, "Trim noisy VHS edges (bottom 'tracking' lines)"),
            (self.var_smooth, "Smooth motion (60 fps, like the original TV picture)"),
            (self.var_audio, "Reduce tape hiss in audio"),
        ]
        for i, (v, t) in enumerate(checks):
            ttk.Checkbutton(opt, text=t, variable=v).grid(row=i, column=2, sticky="w", padx=(30, 6))

        self.var_ai = tk.BooleanVar(value=False)
        ai_text = "AI upscaling (Real-ESRGAN - sharpest result, needs a graphics card, VERY slow)"
        self.chk_ai = ttk.Checkbutton(opt, text=ai_text, variable=self.var_ai, command=self._ai_toggled)
        self.chk_ai.grid(row=4, column=0, columnspan=3, sticky="w", padx=8, pady=(6, 2))
        self.var_ai_model, self.cb_ai_model = combo(opt, "AI model:", core.AI_MODELS,
                                                    list(core.AI_MODELS)[0], 5, 0)
        if not self.tools.realesrgan:
            self.chk_ai.configure(state="disabled",
                                  text=ai_text + "  [not installed - see README]")
        self._ai_toggled()

        # --- Step 4: run ---------------------------------------------------
        run = ttk.Frame(self.root)
        run.pack(fill="x", **pad)
        self.btn_start = ttk.Button(run, text="✨  Start Enhancing", style="Big.TButton",
                                    command=self.start)
        self.btn_start.pack(side="left")
        self.btn_preview = ttk.Button(run, text="Make 20-second Preview",
                                      command=lambda: self.start(preview=True))
        self.btn_preview.pack(side="left", padx=8)
        self.btn_cancel = ttk.Button(run, text="Cancel", command=self.cancel, state="disabled")
        self.btn_cancel.pack(side="left")
        self.btn_open = ttk.Button(run, text="Open Output Folder", command=self.open_output,
                                   state="disabled")
        self.btn_open.pack(side="right")

        prog = ttk.Frame(self.root)
        prog.pack(fill="x", padx=10)
        self.lbl_current = ttk.Label(prog, text="Ready.")
        self.lbl_current.grid(row=0, column=0, columnspan=2, sticky="w")
        ttk.Label(prog, text="This file:").grid(row=1, column=0, sticky="w")
        self.pb_file = ttk.Progressbar(prog, maximum=1000)
        self.pb_file.grid(row=1, column=1, sticky="ew", pady=2)
        ttk.Label(prog, text="All files:").grid(row=2, column=0, sticky="w")
        self.pb_all = ttk.Progressbar(prog, maximum=1000)
        self.pb_all.grid(row=2, column=1, sticky="ew", pady=2)
        prog.columnconfigure(1, weight=1)

        logf = ttk.Frame(self.root)
        logf.pack(fill="both", expand=True, padx=10, pady=(4, 10))
        self.txt_log = tk.Text(logf, height=7, wrap="word", state="disabled",
                               font=("Consolas", 9), background="#f7f7f7")
        lsb = ttk.Scrollbar(logf, orient="vertical", command=self.txt_log.yview)
        self.txt_log.configure(yscrollcommand=lsb.set)
        self.txt_log.pack(side="left", fill="both", expand=True)
        lsb.pack(side="right", fill="y")

        self._log("Welcome! 1) Select the folder with your videos  2) Tick the ones you want  "
                  "3) Press Start Enhancing.")
        self._log("Your original files are never changed or deleted - enhanced copies go into a "
                  f"new '{core.OUTPUT_FOLDER_NAME}' folder.")
        if self.tools.ok:
            self._log(f"FFmpeg: {self.tools.ffmpeg}")
        if self.tools.realesrgan:
            self._log(f"AI upscaler: {self.tools.realesrgan}")

    def _ai_toggled(self):
        on = self.var_ai.get() and self.tools.realesrgan
        self.cb_ai_model.configure(state="readonly" if on else "disabled")

    # ------------------------------------------------------------- folder --
    def choose_folder(self):
        if self.busy:
            return
        d = filedialog.askdirectory(title="Select the folder that contains your videos")
        if not d:
            return
        self.folder = Path(d)
        self.lbl_folder.configure(text=str(self.folder), foreground="#000")
        self.btn_open.configure(state="normal" if core.output_root(self.folder).exists() else "disabled")
        self.rescan()

    def rescan(self):
        if not self.folder or self.busy:
            return
        self.tree.delete(*self.tree.get_children())
        self.items, notes = core.scan_folder(self.folder, self.var_recursive.get())
        self.checked = set(range(len(self.items)))
        for i, it in enumerate(self.items):
            self.tree.insert("", "end", iid=str(i), values=(
                CHECK_ON, it.name, "" if str(it.rel_dir) == "." else str(it.rel_dir),
                core.fmt_size(it.size), "...", "...", "Waiting"))
        self._update_count()
        self._log(f"Found {len(self.items)} video(s) in {self.folder}")
        for n in notes:
            self._log("NOTE: " + n)
        if not self.items:
            messagebox.showinfo(APP_NAME, "No video files were found in this folder."
                                + ("\n\n" + "\n".join(notes) if notes else ""))
        # Read resolution / length in the background.
        threading.Thread(target=self._probe_all, args=(self.items,), daemon=True).start()

    def _probe_all(self, items):
        if not self.tools.ok:
            return
        for i, it in enumerate(items):
            if items is not self.items:
                return
            try:
                it.info = core.probe(self.tools, it)
                self.q.put(("probe", i, it.info.summary, core.fmt_duration(it.info.duration), None))
            except Exception as e:
                it.probe_error = str(e)
                self.q.put(("probe", i, "?", "?", "Cannot read: " + str(e)[:80]))

    # ---------------------------------------------------------- selection --
    def _on_tree_click(self, event):
        if self.busy:
            return
        region = self.tree.identify_region(event.x, event.y)
        if region == "heading":
            return
        row = self.tree.identify_row(event.y)
        if row:
            self._toggle(int(row))

    def _toggle_focused(self):
        f = self.tree.focus()
        if f and not self.busy:
            self._toggle(int(f))

    def _toggle(self, i: int):
        if i in self.checked:
            self.checked.discard(i)
        else:
            self.checked.add(i)
        self.tree.set(str(i), "sel", CHECK_ON if i in self.checked else CHECK_OFF)
        self._update_count()

    def set_all(self, on: bool):
        if self.busy:
            return
        self.checked = set(range(len(self.items))) if on else set()
        for i in range(len(self.items)):
            self.tree.set(str(i), "sel", CHECK_ON if on else CHECK_OFF)
        self._update_count()

    def toggle_all(self):
        self.set_all(len(self.checked) != len(self.items))

    def _update_count(self):
        total = sum(self.items[i].size for i in self.checked)
        self.lbl_count.configure(text=f"{len(self.checked)} of {len(self.items)} selected "
                                      f"({core.fmt_size(total)})")
        self.tree.heading("sel", text=CHECK_ON if self.items and len(self.checked) == len(self.items)
                          else CHECK_OFF)

    # ----------------------------------------------------------- settings --
    def _settings(self) -> core.Settings:
        return core.Settings(
            target_height=core.RESOLUTIONS[self.var_res.get()],
            quality=core.QUALITIES[self.var_quality.get()],
            denoise=core.DENOISE[self.var_denoise.get()],
            fix_colors=self.var_colors.get(),
            crop_edges=self.var_crop.get(),
            deinterlace=core.DEINTERLACE[self.var_deint.get()],
            smooth_motion=self.var_smooth.get(),
            clean_audio=self.var_audio.get(),
            ai_upscale=bool(self.var_ai.get() and self.tools.realesrgan),
            ai_model=core.AI_MODELS[self.var_ai_model.get()],
        )

    # ---------------------------------------------------------------- run --
    def start(self, preview: bool = False):
        if self.busy:
            return
        if not self.tools.ok:
            messagebox.showerror(APP_NAME, "FFmpeg is missing - see the README.")
            return
        if not self.folder:
            messagebox.showinfo(APP_NAME, "Please select a folder first.")
            return
        sel = sorted(self.checked)
        if not sel:
            messagebox.showinfo(APP_NAME, "Please tick at least one video.")
            return
        if preview:
            sel = sel[:1]
        s = self._settings()

        out_root = core.output_root(self.folder)
        try:
            out_root.mkdir(exist_ok=True)
        except OSError as e:
            messagebox.showerror(APP_NAME, f"Could not create the output folder:\n{out_root}\n\n{e}\n\n"
                                 "If the videos are on a DVD or a read-only drive, copy them to "
                                 "your computer first.")
            return
        self.log_file = out_root / "Enhancement log.txt"

        if s.ai_upscale and not preview:
            if not messagebox.askyesno(APP_NAME,
                    "AI upscaling gives the sharpest picture but is VERY slow - a one-hour "
                    "tape can take a day or more, depending on your graphics card.\n\n"
                    "Tip: make a Preview first to see if you like it.\n\nContinue?"):
                return

        self.busy = True
        self.enhancer.reset()
        self._set_running(True)
        for i in sel:
            self.tree.set(str(i), "status", "Queued")
        self.worker = threading.Thread(target=self._work, args=(sel, s, preview), daemon=True)
        self.worker.start()

    def _work(self, sel, s: core.Settings, preview: bool):
        ok = fail = 0
        t_start = time.time()
        self._log_threadsafe(f"=== {'Preview' if preview else 'Enhancement'} started "
                             f"{datetime.now():%Y-%m-%d %H:%M} - {len(sel)} file(s) ===")
        with core.KeepAwake():
            for n, i in enumerate(sel):
                it = self.items[i]
                self.q.put(("current", f"[{n + 1}/{len(sel)}] {it.name}"))
                self.q.put(("status", i, "Starting..."))
                self._log_threadsafe(f"[{n + 1}/{len(sel)}] {it.name}")

                def progress(frac, text, i=i, n=n):
                    self.q.put(("progress", i, frac, (n + frac) / len(sel), text))

                try:
                    out = self.enhancer.enhance(self.folder, it, s, progress,
                                                preview_seconds=20.0 if preview else 0.0)
                    ok += 1
                    self.q.put(("status", i, "Done ✔"))
                    self._log_threadsafe(f"  Saved: {out}")
                except core.Cancelled:
                    self.q.put(("status", i, "Cancelled"))
                    self._log_threadsafe("  Cancelled.")
                    break
                except Exception as e:
                    fail += 1
                    self.q.put(("status", i, "Failed - see log"))
                    self._log_threadsafe(f"  FAILED: {e}")
                    if not isinstance(e, (RuntimeError, core.SafetyError, OSError)):
                        self._log_threadsafe(traceback.format_exc())
        took = core.fmt_duration(time.time() - t_start)
        self._log_threadsafe(f"=== Finished: {ok} done, {fail} failed (took {took}) ===")
        self.q.put(("finished", ok, fail, preview))

    def cancel(self):
        if self.busy and messagebox.askyesno(APP_NAME, "Stop the current job?\n\n"
                                             "Your original files are not affected."):
            self.enhancer.cancel()
            self.lbl_current.configure(text="Cancelling...")

    def _set_running(self, on: bool):
        st = "disabled" if on else "normal"
        for w in (self.btn_start, self.btn_preview, self.btn_folder):
            w.configure(state=st)
        self.btn_cancel.configure(state="normal" if on else "disabled")
        if not on:
            self.pb_file["value"] = 0

    def open_output(self):
        if not self.folder:
            return
        p = core.output_root(self.folder)
        if not p.exists():
            return
        if core.IS_WINDOWS:
            os.startfile(str(p))  # type: ignore[attr-defined]
        elif sys.platform == "darwin":
            subprocess.Popen(["open", str(p)])
        else:
            subprocess.Popen(["xdg-open", str(p)])

    # ------------------------------------------------------------- queue --
    def _poll_queue(self):
        try:
            while True:
                msg = self.q.get_nowait()
                kind = msg[0]
                if kind == "probe":
                    _, i, res, dur, err = msg
                    if str(i) in self.tree.get_children() and i < len(self.items):
                        self.tree.set(str(i), "res", res)
                        self.tree.set(str(i), "dur", dur)
                        if err:
                            self.tree.set(str(i), "status", err)
                elif kind == "status":
                    self.tree.set(str(msg[1]), "status", msg[2])
                elif kind == "progress":
                    _, i, frac, overall, text = msg
                    self.pb_file["value"] = frac * 1000
                    self.pb_all["value"] = overall * 1000
                    self.tree.set(str(i), "status", text)
                elif kind == "current":
                    self.lbl_current.configure(text=msg[1])
                elif kind == "log":
                    self._log(msg[1])
                elif kind == "finished":
                    _, ok, fail, preview = msg
                    self.busy = False
                    self._set_running(False)
                    self.pb_all["value"] = 1000 if ok and not fail else self.pb_all["value"]
                    self.btn_open.configure(state="normal")
                    self.lbl_current.configure(text=f"Finished: {ok} done, {fail} failed.")
                    if preview and ok:
                        messagebox.showinfo(APP_NAME, "Preview ready! It shows the ORIGINAL on the left "
                                            "and the ENHANCED version on the right.\n\n"
                                            "Opening the output folder now.")
                        self.open_output()
                    elif ok or fail:
                        messagebox.showinfo(APP_NAME, f"All done!\n\n{ok} video(s) enhanced"
                                            + (f", {fail} failed (see the log)" if fail else "")
                                            + f".\n\nThey are in the '{core.OUTPUT_FOLDER_NAME}' folder.")
        except queue.Empty:
            pass
        self.root.after(150, self._poll_queue)

    # --------------------------------------------------------------- log --
    def _log_threadsafe(self, text: str):
        self.q.put(("log", text))

    def _log(self, text: str):
        self.txt_log.configure(state="normal")
        self.txt_log.insert("end", text + "\n")
        self.txt_log.see("end")
        self.txt_log.configure(state="disabled")
        if self.log_file:
            try:
                with open(self.log_file, "a", encoding="utf-8") as f:
                    f.write(f"{datetime.now():%H:%M:%S}  {text}\n")
            except OSError:
                pass

    def _on_close(self):
        if self.busy:
            if not messagebox.askyesno(APP_NAME, "A video is still being processed. Stop and quit?\n\n"
                                       "Your original files are not affected."):
                return
            self.enhancer.cancel()
            if self.worker:
                self.worker.join(timeout=10)
        self.root.destroy()


def main():
    if core.IS_WINDOWS:
        try:
            import ctypes
            ctypes.windll.shcore.SetProcessDpiAwareness(1)   # crisp text on HiDPI screens
        except Exception:
            pass
    root = tk.Tk()
    App(root)
    root.mainloop()


if __name__ == "__main__":
    main()
