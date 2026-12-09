"""Scene rendering: cairo frames -> ffmpeg (one mp4 per scene) -> concat -> mux with music/SFX bed."""
from __future__ import annotations

import hashlib
import io
import json
import multiprocessing as mp
import os
import subprocess
import time
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import cairo

from . import audio
from .engine import CX, FPS, H, W, background, ease_in_out, group_alpha, prog, scaled
from .scenes import SCENES
from .schema import Storyboard
from .storage import SCENE_CACHE, WORK, new_file

RENDERER_VERSION = "1"  # bump to invalidate the scene cache after visual changes
X264 = ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"]
PUSH_CENTER_Y = 760


def draw_frame(ctx, sb: Storyboard, i: int, t: float, scene_start: float) -> None:
    sc = sb.scenes[i]
    background(ctx, scene_start + t)
    fade = min(1.0, prog(t, 0, 0.2), 1 - prog(t, sc.duration - 0.2, 0.2))
    push = 1.0 + 0.06 * ease_in_out(t / sc.duration) if sb.push_enabled(i) else 1.0
    draw, _ = SCENES[sc.type]
    with group_alpha(ctx, fade), scaled(ctx, CX, PUSH_CENTER_Y, push):
        draw(ctx, sc, t, sb)


def preview_png(sb: Storyboard, i: int, t: float) -> bytes:
    if not 0 <= i < len(sb.scenes):
        raise ValueError(f"scene {i} does not exist (reel has {len(sb.scenes)} scenes)")
    t = max(0.0, min(t, sb.scenes[i].duration - 1 / FPS))
    surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, H)
    ctx = cairo.Context(surface)
    draw_frame(ctx, sb, i, t, sb.timeline()[i][0])
    buf = io.BytesIO()
    surface.write_to_png(buf)
    return buf.getvalue()


def scene_key(sb: Storyboard, i: int) -> str:
    """Cache key: scene data + everything outside the scene that changes its pixels."""
    start = sb.timeline()[i][0]
    payload = {"v": RENDERER_VERSION, "scene": sb.scenes[i].model_dump(mode="json"), "start": round(start, 3),
               "push": sb.push_enabled(i), "handle": sb.handle if sb.scenes[i].type == "outro" else None}
    return hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest()[:24]


def _render_scene(sb_json: dict, i: int, out: str, progress_file: str) -> str:
    """Runs in a worker process. Streams raw BGRA frames into ffmpeg; writes *.part.mp4 then renames."""
    sb = Storyboard.model_validate(sb_json)
    sc = sb.scenes[i]
    start = sb.timeline()[i][0]
    n = round(sc.duration * FPS)
    part = out.replace(".mp4", ".part.mp4")
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", f"{W}x{H}",
           "-r", str(FPS), "-i", "-", *X264, "-r", str(FPS), "-movflags", "+faststart", part]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    surface = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, H)
    ctx = cairo.Context(surface)
    try:
        for f in range(n):
            ctx.save()
            draw_frame(ctx, sb, i, f / FPS, start)
            ctx.restore()
            surface.flush()
            proc.stdin.write(surface.get_data())
            if f % 15 == 0:
                Path(progress_file).write_text(str(f / n))
        proc.stdin.close()
        err = proc.stderr.read().decode()
        if proc.wait() != 0:
            raise RuntimeError(f"ffmpeg failed on scene {i}: {err[-400:]}")
    except BaseException:
        proc.kill()
        Path(part).unlink(missing_ok=True)
        raise
    os.replace(part, out)
    Path(progress_file).write_text("1")
    return out


def run(cmd: list[str]) -> str:
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"{cmd[0]} failed: {r.stderr[-600:]}")
    return r.stdout


def render_job(payload: dict, progress) -> tuple[dict, list[str]]:
    """Full render. progress(0..100). Returns (result, warnings)."""
    sb = Storyboard.model_validate(payload["storyboard"])
    sb_json = sb.model_dump(mode="json")
    work = WORK / f"render-{int(time.time() * 1000)}"
    work.mkdir(parents=True)
    keys = [scene_key(sb, i) for i in range(len(sb.scenes))]
    outs = [str(SCENE_CACHE / f"{k}.mp4") for k in keys]
    todo = [i for i, o in enumerate(outs) if not Path(o).exists()]
    weights = {i: sb.scenes[i].duration for i in todo}
    total_w = sum(weights.values()) or 1
    progress(2)

    if todo:
        ctx = mp.get_context("spawn")
        with ProcessPoolExecutor(max_workers=2, mp_context=ctx) as ex:
            futs = {i: ex.submit(_render_scene, sb_json, i, outs[i], str(work / f"p{i}")) for i in todo}
            while True:
                done = 0.0
                for i in todo:
                    pf = work / f"p{i}"
                    try:
                        done += float(pf.read_text()) * weights[i] if pf.exists() else 0
                    except ValueError:
                        pass
                progress(2 + 83 * done / total_w)
                if all(f.done() for f in futs.values()):
                    break
                time.sleep(0.5)
            for f in futs.values():
                f.result()  # re-raise worker errors
    progress(86)

    # concat scenes (identical encode settings -> stream copy)
    lst = work / "scenes.txt"
    lst.write_text("".join(f"file '{o}'\n" for o in outs))
    vid_id, vid_path = new_file("mp4")
    part = str(vid_path).replace(".mp4", ".part.mp4")
    run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(lst), "-c", "copy",
         "-movflags", "+faststart", "-f", "mp4", part])
    os.replace(part, vid_path)
    progress(90)

    bed_id, bed_path = new_file("wav")
    audio.render_bed(sb, str(bed_path))
    progress(95)

    prev_id, prev_path = new_file("mp4")
    part = str(prev_path).replace(".mp4", ".part.mp4")
    run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(vid_path), "-i", str(bed_path), "-map", "0:v", "-map", "1:a",
         "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-t", f"{sb.total:.3f}", "-movflags", "+faststart",
         "-f", "mp4", part])
    os.replace(part, prev_path)
    progress(100)

    result = {
        "video_file": vid_id, "bed_file": bed_id, "preview_file": prev_id, "duration": sb.total,
        "scenes": [{"start": s, "duration": d, "type": sc.type} for (s, d), sc in zip(sb.timeline(), sb.scenes)],
        "scenes_rendered": len(todo), "scenes_cached": len(outs) - len(todo),
    }
    return result, []
