"""Voiceover: Sarvam TTS (or uploaded clips) -> fit each line to its slot -> duck music -> loudnorm -> mux.
Optional word-by-word captions burned into the bottom-middle safe area."""
from __future__ import annotations

import base64
import json
import os
import re
import subprocess
import time
from pathlib import Path

import numpy as np
import httpx
from PIL import Image, ImageDraw, ImageFont, features

from .engine import CAPTION_H, CAPTION_TOP, FPS, W
from .render import X264, run
from .storage import WORK, file_path, new_file

SARVAM_URL = "https://api.sarvam.ai/text-to-speech"
MAX_TEMPO = 1.3
SLOT_GAP = 0.08          # breathing room before the next line
DUCK = "sidechaincompress=threshold=0.02:ratio=10:attack=15:release=350"
VOICE_WEIGHT = 1.6
LOUDNORM = "loudnorm=I=-14:TP=-1.5:LRA=11"
TRIM = ("silenceremove=start_periods=1:start_threshold=-45dB:start_silence=0.04,areverse,"
        "silenceremove=start_periods=1:start_threshold=-45dB:start_silence=0.04,areverse")
SAFFRON = (255, 153, 51, 255)

# ---------------------------------------------------------------- caption sanitization

_GLYPH_MAP = str.maketrans({
    "→": "->",   # → RIGHTWARDS ARROW
    "←": "<-",   # ← LEFTWARDS ARROW
    "↑": "^",    # ↑
    "↓": "v",    # ↓
    "↔": "<->",  # ↔
    "✓": "(ok)", # ✓
    "✔": "(ok)", # ✔
    "✕": "x",    # ✕
    "✖": "x",    # ✖
    "₹": "Rs",   # ₹
    "€": "EUR",  # €
    "°": "deg",  # °
    "…": "...",  # …
    "‘": "'", "’": "'",   # ' '
    "“": '"', "”": '"',   # " "
    "–": "-",    # –
    "—": "--",   # —
    "×": "x",    # ×
    "÷": "/",    # ÷
    "≈": "~",    # ≈
    "≠": "!=",   # ≠
    "≤": "<=",   # ≤
    "≥": ">=",   # ≥
})

_TOFU_RE = re.compile(
    "["
    "\U0001F300-\U0001FFFF"
    "\U00002700-\U000027BF"
    "\U0001F900-\U0001F9FF"
    "\U00002600-\U000026FF"
    "\U0001FA00-\U0001FAFF"
    "]+",
    flags=re.UNICODE,
)


def sanitize_caption(text: str) -> str:
    """Replace glyphs unsupported by Noto/Avenir with ASCII equivalents; strip emoji.

    Devanagari (U+0900–U+097F) and standard Latin are left untouched.
    """
    text = text.translate(_GLYPH_MAP)
    text = _TOFU_RE.sub("", text)
    return re.sub(r"  +", " ", text).strip()


# ---------------------------------------------------------------- audio helpers

def duration_of(path: str) -> float:
    out = run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path])
    return float(out.strip())


def normalize_clip(src: str, dst: str) -> float:
    """44.1 kHz stereo WAV with leading/trailing silence trimmed. Returns duration."""
    run(["ffmpeg", "-y", "-loglevel", "error", "-i", src, "-af", TRIM, "-ar", "44100", "-ac", "2", dst])
    return duration_of(dst)


def tts_sarvam(text: str, out: str, speaker: str, pace: float | None, language: str, model: str) -> None:
    key = os.environ.get("SARVAM_API_KEY")
    if not key:
        raise RuntimeError("SARVAM_API_KEY is not set on the render worker. Set it, or upload your own voice clips.")
    body = {"text": text, "target_language_code": language, "speaker": speaker, "model": model}
    if pace:
        body["pace"] = pace
    for attempt in range(3):
        r = httpx.post(SARVAM_URL, headers={"api-subscription-key": key}, json=body, timeout=90)
        if r.status_code == 429 or r.status_code >= 500:
            time.sleep(1.5 * (attempt + 1))
            continue
        break
    if r.status_code >= 400:
        raise RuntimeError(f"Sarvam TTS failed ({r.status_code}): {r.text[:300]}")
    audios = r.json().get("audios") or []
    if not audios:
        raise RuntimeError("Sarvam TTS returned no audio")
    parts = []
    for i, b64 in enumerate(audios):
        p = f"{out}.{i}.wav"
        Path(p).write_bytes(base64.b64decode(b64))
        parts.append(p)
    if len(parts) == 1:
        os.replace(parts[0], out)
    else:
        inputs = sum((["-i", p] for p in parts), [])
        run(["ffmpeg", "-y", "-loglevel", "error", *inputs, "-filter_complex",
             "".join(f"[{i}:a]" for i in range(len(parts))) + f"concat=n={len(parts)}:v=0:a=1", out])


def speech_segments(path: str, dur: float) -> list[tuple[float, float]]:
    r = subprocess.run(["ffmpeg", "-i", path, "-af", "silencedetect=noise=-32dB:d=0.12", "-f", "null", "-"],
                       capture_output=True, text=True)
    starts = [float(x) for x in re.findall(r"silence_start: ([\d.]+)", r.stderr)]
    ends = [float(x) for x in re.findall(r"silence_end: ([\d.]+)", r.stderr)]
    segs, cur = [], 0.0
    for i, s in enumerate(starts):
        if s - cur > 0.05:
            segs.append((cur, s))
        cur = ends[i] if i < len(ends) else dur
    if dur - cur > 0.05:
        segs.append((cur, dur))
    return segs or [(0.0, dur)]


def word_timings(words: list[str], dur: float, segs: list[tuple[float, float]]) -> list[tuple[str, float, float]]:
    """Spread words over the clip's SPEECH time in proportion to their length; pauses get no words."""
    if not words:
        return []
    speech = sum(e - s for s, e in segs)
    weights = [len(w) + 1 for w in words]
    total = sum(weights)

    def at(frac):
        x = frac * speech
        for s, e in segs:
            if x <= e - s:
                return s + x
            x -= e - s
        return segs[-1][1]

    out, cum = [], 0
    for w, wt in zip(words, weights):
        a = at(cum / total + 1e-6)
        cum += wt
        b = at(cum / total - 1e-6)
        out.append((w, a, max(b, a + 0.05)))
    return out


# ---------------------------------------------------------------- slots

def resolve_slots(lines: list[dict], scenes: list[dict], total: float) -> list[tuple[float, float]]:
    def scene_of(t):
        for sc in scenes:
            if sc["start"] <= t < sc["start"] + sc["duration"]:
                return sc
        return scenes[-1]

    starts = []
    for i, ln in enumerate(lines):
        if ln.get("start") is not None:
            starts.append(float(ln["start"]))
        elif ln.get("scene") is not None:
            if not 0 <= ln["scene"] < len(scenes):
                raise ValueError(f"line {i + 1}: scene {ln['scene']} does not exist")
            starts.append(scenes[ln["scene"]]["start"] + float(ln.get("offset") or 0))
        else:
            raise ValueError(f"line {i + 1}: give either 'scene' (+ optional 'offset') or 'start'")
    slots = []
    for i, s in enumerate(starts):
        if ln_end := lines[i].get("end"):
            end = float(ln_end)
        else:
            sc = scene_of(s)
            end = sc["start"] + sc["duration"]
            later = [x for x in starts if x > s]
            if later:
                end = min(end, min(later))
        slots.append((s, min(end, total)))
    return slots


# ---------------------------------------------------------------- captions

def _find_font(env: str, candidates: list[str], size: int):
    paths = [os.environ[env]] if os.environ.get(env) else candidates
    engine = ImageFont.Layout.RAQM if features.check("raqm") else ImageFont.Layout.BASIC
    for p in paths:
        if not Path(p).exists():
            continue
        if p.endswith(".ttc"):
            best = None
            for idx in range(24):
                try:
                    f = ImageFont.truetype(p, size, index=idx, layout_engine=engine)
                except OSError:
                    break
                style = f.getname()[1] or ""
                if "Italic" in style:
                    continue
                if style in ("Bold", "Demi Bold", "Semibold", "SemiBold"):
                    if style == "Bold" or best is None:
                        best = f
                    if style == "Bold":
                        break
            if best:
                return best
        return ImageFont.truetype(p, size, layout_engine=engine)
    return ImageFont.load_default(size)


_FONTS: dict = {}


def caption_fonts(size: int):
    if size not in _FONTS:
        _FONTS[size] = (
            _find_font("CAPTION_FONT", ["/System/Library/Fonts/Avenir Next.ttc",
                                        "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
                                        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"], size),
            _find_font("CAPTION_FONT_DEVANAGARI", ["/System/Library/Fonts/Kohinoor.ttc",
                                                   "/usr/share/fonts/truetype/noto/NotoSansDevanagari-Bold.ttf",
                                                   "/usr/share/fonts/opentype/noto/NotoSansDevanagari-Bold.ttf"], size),
        )
    return _FONTS[size]


def _is_deva(w):
    return any("ऀ" <= ch <= "ॿ" for ch in w)


def chunk_words(words: list[tuple[str, float, float, int]], max_words=3, max_chars=22):
    chunks, cur = [], []
    for w in words:
        n = sum(len(x[0]) + 1 for x in cur) + len(w[0])
        if cur and (len(cur) >= max_words or n > max_chars or w[3] != cur[-1][3]):
            chunks.append(cur)
            cur = []
        cur.append(w)
        if w[0][-1:] in ".?!,।" and len(cur) >= 2:
            chunks.append(cur)
            cur = []
    if cur:
        chunks.append(cur)
    return chunks


def draw_caption(chunk, hi: int) -> bytes:
    img = Image.new("RGBA", (W, CAPTION_H), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    size = 66
    while True:
        latin, deva = caption_fonts(size)
        fonts = [deva if _is_deva(w[0]) else latin for w in chunk]
        space = d.textlength(" ", font=latin)
        widths = [d.textlength(w[0], font=f) for w, f in zip(chunk, fonts)]
        total = sum(widths) + space * (len(chunk) - 1)
        if total <= W - 140 or size <= 40:
            break
        size -= 4
    x = (W - total) / 2
    cy = CAPTION_H / 2
    pad = 22
    bg = Image.new("RGBA", (W, CAPTION_H), (0, 0, 0, 0))
    ImageDraw.Draw(bg).rounded_rectangle((x - pad, cy - size * 0.72, x + total + pad, cy + size * 0.72),
                                         radius=26, fill=(8, 10, 24, 150))
    img = Image.alpha_composite(img, bg)
    d = ImageDraw.Draw(img)
    for i, ((w, *_), f, ww) in enumerate(zip(chunk, fonts, widths)):
        d.text((x, cy), w, font=f, anchor="lm", fill=SAFFRON if i == hi else (255, 255, 255, 255),
               stroke_width=5, stroke_fill=(10, 10, 20, 255))
        x += ww + space
    return img.tobytes()


def burn_captions(video: str, out: str, words: list[tuple[str, float, float, int]], total: float) -> None:
    chunks = chunk_words(words)
    spans = []
    for ci, ch in enumerate(chunks):
        start = ch[0][1] - 0.05
        end = ch[-1][2] + 0.3
        if ci + 1 < len(chunks):
            end = min(end, chunks[ci + 1][0][1] - 0.05)
        spans.append((start, end))

    # Enforce non-overlapping spans with a minimum 0.15 s gap between captions
    # so that two captions are never drawn in the same frame.
    spans.sort(key=lambda s: s[0])
    MIN_GAP = 0.15
    enforced: list[tuple[float, float]] = []
    for s, e in spans:
        if enforced:
            prev_end = enforced[-1][1]
            if s < prev_end + MIN_GAP:
                s = prev_end + MIN_GAP
            if s >= e:
                continue  # span squeezed out entirely; skip
        enforced.append((s, e))
    spans = enforced

    FADE_IN  = 0.10   # seconds for caption to fade in
    FADE_OUT = 0.15   # seconds for caption to fade out
    empty = bytes(W * CAPTION_H * 4)
    cache: dict = {}
    n = int(round(total * FPS))
    part = out.replace(".mp4", ".part.mp4")
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-i", video, "-f", "rawvideo", "-pix_fmt", "rgba",
           "-s", f"{W}x{CAPTION_H}", "-r", str(FPS), "-i", "-",
           "-filter_complex", f"[0:v][1:v]overlay=0:{CAPTION_TOP}:eof_action=pass[v]", "-map", "[v]",
           *X264, "-r", str(FPS), "-movflags", "+faststart", "-f", "mp4", part]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stderr=subprocess.PIPE)
    ci = 0
    try:
        for f in range(n):
            t = f / FPS
            while ci < len(spans) and t >= spans[ci][1]:
                ci += 1
            frame = empty
            if ci < len(spans) and spans[ci][0] <= t:
                s_start, s_end = spans[ci]
                ch = chunks[ci]
                hi = max((j for j, w in enumerate(ch) if w[1] <= t), default=0)
                key = (ci, hi)
                if key not in cache:
                    cache[key] = draw_caption(ch, hi)
                # Fade in / fade out alpha ramp
                elapsed   = t - s_start
                remaining = s_end - t
                alpha = min(elapsed / FADE_IN if FADE_IN > 0 else 1.0,
                            remaining / FADE_OUT if FADE_OUT > 0 else 1.0,
                            1.0)
                alpha = max(0.0, alpha)
                if alpha >= 0.999:
                    frame = cache[key]
                else:
                    arr = np.frombuffer(cache[key], dtype=np.uint8).copy()
                    arr[3::4] = (arr[3::4].astype(np.float32) * alpha).astype(np.uint8)
                    frame = arr.tobytes()
            proc.stdin.write(frame)
        proc.stdin.close()
        err = proc.stderr.read().decode()
        if proc.wait() != 0:
            raise RuntimeError(f"caption burn failed: {err[-400:]}")
    except BaseException:
        proc.kill()
        Path(part).unlink(missing_ok=True)
        raise
    os.replace(part, out)


# ---------------------------------------------------------------- job

def voice_job(payload: dict, progress) -> tuple[dict, list]:
    render = payload["render"]
    lines = payload["lines"]
    if not lines:
        raise ValueError("Add at least one voice line")
    vo = payload.get("voice") or {}
    speaker = vo.get("speaker") or "shubh"
    pace = vo.get("pace")
    language = vo.get("language") or "hi-IN"
    model = vo.get("model") or "bulbul:v3"
    captions = bool(payload.get("captions", True))
    total = float(render["duration"])
    video, bed = file_path(render["video_file"]), file_path(render["bed_file"])
    if not video or not bed:
        raise ValueError("The rendered video is gone from the worker; render again")

    work = WORK / f"voice-{int(time.time() * 1000)}"
    work.mkdir(parents=True)
    slots = resolve_slots(lines, render["scenes"], total)
    warnings, clips, info, words = [], [], [], []
    for i, (ln, (start, end)) in enumerate(zip(lines, slots)):
        raw = str(work / f"raw{i}.wav")
        if ln.get("audio_file"):
            src = file_path(ln["audio_file"])
            if not src:
                raise ValueError(f"line {i + 1}: uploaded clip not found; upload it again")
            raw = str(src)
        else:
            if not (ln.get("text") or "").strip():
                raise ValueError(f"line {i + 1}: text is empty")
            tts_sarvam(ln["text"], raw, speaker, pace, language, model)
        clean = str(work / f"clean{i}.wav")
        d = normalize_clip(raw, clean)
        slot = max(0.2, end - start - SLOT_GAP)
        tempo = min(MAX_TEMPO, d / slot) if d > slot else 1.0
        fitted = str(work / f"fit{i}.wav")
        if tempo > 1.0:
            run(["ffmpeg", "-y", "-loglevel", "error", "-i", clean, "-af", f"atempo={tempo:.4f}", fitted])
        else:
            os.replace(clean, fitted)
        fd = duration_of(fitted)
        overflow = fd - slot
        if overflow > 0.05:
            warnings.append({"line": i, "line_id": ln.get("id"), "overflow_sec": round(overflow, 2),
                             "message": f"Line {i + 1} is {overflow:.1f}s too long for its slot even at "
                                        f"{MAX_TEMPO}x. Shorten the text or give the scene more time."})
        clips.append((fitted, start))
        info.append({"line": i, "line_id": ln.get("id"), "start": round(start, 3), "slot_end": round(end, 3), "duration": round(fd, 3),
                     "tempo": round(tempo, 3), "overflow_sec": round(max(0.0, overflow), 3)})
        cap = sanitize_caption(ln.get("caption") or ln.get("text") or "").split()
        for w, a, b in word_timings(cap, fd, speech_segments(fitted, fd)):
            words.append((w, start + a, start + b, i))
        progress(5 + 55 * (i + 1) / len(lines))

    # captions on the video (re-encode), or straight copy
    vsrc = str(video)
    if captions and words:
        vsrc = str(work / "captioned.mp4")
        burn_captions(str(video), vsrc, words, total)
    progress(85)

    inputs = ["-i", vsrc, "-i", str(bed)]
    graph = []
    for k, (clip, start) in enumerate(clips):
        inputs += ["-i", clip]
        ms = int(start * 1000)
        graph.append(f"[{k + 2}:a]adelay={ms}|{ms}[v{k}]")
    labels = "".join(f"[v{k}]" for k in range(len(clips)))
    graph.append(f"{labels}amix=inputs={len(clips)}:normalize=0:duration=longest,apad=whole_dur={total:.3f}[voice]")
    graph.append("[voice]asplit=2[vsc][vmix]")
    graph.append(f"[1:a][vsc]{DUCK}[duck]")
    graph.append(f"[duck][vmix]amix=inputs=2:weights=1 {VOICE_WEIGHT}:normalize=0:duration=first,{LOUDNORM}[aout]")
    final_id, final_path = new_file("mp4")
    part = str(final_path).replace(".mp4", ".part.mp4")
    run(["ffmpeg", "-y", "-loglevel", "error", *inputs, "-filter_complex", ";".join(graph),
         "-map", "0:v", "-map", "[aout]", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-ar", "44100",
         "-t", f"{total:.3f}", "-movflags", "+faststart", "-f", "mp4", part])
    os.replace(part, final_path)

    cap_id, cap_path = new_file("json")
    cap_path.write_text(json.dumps([{"word": w, "start": round(a, 3), "end": round(b, 3), "line": l}
                                    for w, a, b, l in words], ensure_ascii=False))
    progress(100)
    return {"final_file": final_id, "captions_file": cap_id, "captions": captions, "lines": info,
            "duration": total}, warnings


def voice_job_on_file(payload: dict, progress) -> tuple[dict, list]:
    """Voice over an uploaded video file — no storyboard render needed."""
    source_path = file_path(payload["source_file"])
    if not source_path:
        raise ValueError("Source video not found; upload it again")
    total = float(payload["duration"])
    lines = payload["lines"]
    if not lines:
        raise ValueError("Add at least one voice line")
    vo = payload.get("voice") or {}
    speaker = vo.get("speaker") or "shubh"
    pace = vo.get("pace")
    language = vo.get("language") or "hi-IN"
    model = vo.get("model") or "bulbul:v3"
    captions = bool(payload.get("captions", True))

    # Lines must have start/end (backend pre-distributes them)
    scenes = [{"start": 0.0, "duration": total}]
    slots = resolve_slots(lines, scenes, total)

    work = WORK / f"voice-file-{int(time.time() * 1000)}"
    work.mkdir(parents=True)
    warnings, clips, info, words = [], [], [], []
    for i, (ln, (start, end)) in enumerate(zip(lines, slots)):
        raw = str(work / f"raw{i}.wav")
        if ln.get("audio_file"):
            src = file_path(ln["audio_file"])
            if not src:
                raise ValueError(f"line {i + 1}: uploaded clip not found; upload it again")
            raw = str(src)
        else:
            if not (ln.get("text") or "").strip():
                raise ValueError(f"line {i + 1}: text is empty")
            tts_sarvam(ln["text"], raw, speaker, pace, language, model)
        clean = str(work / f"clean{i}.wav")
        d = normalize_clip(raw, clean)
        slot = max(0.2, end - start - SLOT_GAP)
        tempo = min(MAX_TEMPO, d / slot) if d > slot else 1.0
        fitted = str(work / f"fit{i}.wav")
        if tempo > 1.0:
            run(["ffmpeg", "-y", "-loglevel", "error", "-i", clean, "-af", f"atempo={tempo:.4f}", fitted])
        else:
            os.replace(clean, fitted)
        fd = duration_of(fitted)
        overflow = fd - slot
        if overflow > 0.05:
            warnings.append({"line": i, "line_id": ln.get("id"), "overflow_sec": round(overflow, 2),
                             "message": f"Line {i + 1} is {overflow:.1f}s too long for its slot even at "
                                        f"{MAX_TEMPO}x. Shorten the text or give more time."})
        clips.append((fitted, start))
        info.append({"line": i, "line_id": ln.get("id"), "start": round(start, 3), "slot_end": round(end, 3),
                     "duration": round(fd, 3), "tempo": round(tempo, 3), "overflow_sec": round(max(0.0, overflow), 3)})
        cap = sanitize_caption(ln.get("caption") or ln.get("text") or "").split()
        for w, a, b in word_timings(cap, fd, speech_segments(fitted, fd)):
            words.append((w, start + a, start + b, i))
        progress(5 + 55 * (i + 1) / len(lines))

    vsrc = str(source_path)
    if captions and words:
        vsrc = str(work / "captioned.mp4")
        burn_captions(str(source_path), vsrc, words, total)
    progress(85)

    # Mix voice clips directly onto the video (no music bed)
    inputs = ["-i", vsrc]
    graph = []
    for k, (clip, start) in enumerate(clips):
        inputs += ["-i", clip]
        ms = int(start * 1000)
        graph.append(f"[{k + 1}:a]adelay={ms}|{ms}[v{k}]")
    labels = "".join(f"[v{k}]" for k in range(len(clips)))
    graph.append(f"{labels}amix=inputs={len(clips)}:normalize=0:duration=longest,"
                 f"apad=whole_dur={total:.3f},{LOUDNORM}[aout]")
    final_id, final_path = new_file("mp4")
    part = str(final_path).replace(".mp4", ".part.mp4")
    run(["ffmpeg", "-y", "-loglevel", "error", *inputs, "-filter_complex", ";".join(graph),
         "-map", "0:v", "-map", "[aout]", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-ar", "44100",
         "-t", f"{total:.3f}", "-movflags", "+faststart", "-f", "mp4", part])
    os.replace(part, final_path)

    cap_id, cap_path = new_file("json")
    cap_path.write_text(json.dumps([{"word": w, "start": round(a, 3), "end": round(b, 3), "line": l}
                                    for w, a, b, l in words], ensure_ascii=False))
    progress(100)
    return {"final_file": final_id, "captions_file": cap_id, "captions": captions, "lines": info,
            "duration": total}, warnings


def store_upload(data: bytes, filename: str) -> dict:
    ext = (Path(filename).suffix.lstrip(".") or "wav").lower()
    if ext not in {"wav", "mp3", "m4a", "aac", "ogg", "opus", "webm", "flac", "aif", "aiff"}:
        raise ValueError("Upload a WAV, MP3, M4A, AAC, OGG, WEBM, FLAC or AIFF file")
    tmp = WORK / f"upload-{int(time.time() * 1000)}.{ext}"
    tmp.write_bytes(data)
    fid, path = new_file("wav")
    try:
        d = normalize_clip(str(tmp), str(path))
    except RuntimeError as e:
        raise ValueError(f"Could not read that audio file: {e}")
    finally:
        tmp.unlink(missing_ok=True)
    return {"file_id": fid, "duration": round(d, 3)}


def store_video_upload(data: bytes, filename: str) -> dict:
    """Store an uploaded reel/video and return its file_id and duration."""
    ext = (Path(filename).suffix.lstrip(".") or "mp4").lower()
    if ext not in {"mp4", "mov", "webm", "mkv", "avi", "m4v"}:
        raise ValueError("Upload an MP4, MOV, WEBM or MKV video file")
    fid, path = new_file(ext)
    path.write_bytes(data)
    try:
        d = duration_of(str(path))
    except Exception as e:
        path.unlink(missing_ok=True)
        raise ValueError(f"Could not read video duration: {e}")
    return {"file_id": fid, "duration": round(d, 3)}
