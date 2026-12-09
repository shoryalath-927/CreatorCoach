"""Procedural music bed + sound effects synced to storyboard events (numpy, 44.1 kHz stereo)."""
from __future__ import annotations

import wave
import zlib

import numpy as np

from .scenes import SCENES
from .schema import Storyboard

SR = 44100


def _t(dur):
    return np.arange(int(dur * SR)) / SR


def _midi(n):
    return 440.0 * 2 ** ((n - 69) / 12)


def _rng(seed):
    # crc32, not hash(): str hashing is salted per process and renders must be reproducible
    return np.random.default_rng(zlib.crc32(repr(seed).encode()))


def _smooth(x, k):
    if k <= 1:
        return x
    return np.convolve(x, np.ones(k) / k, mode="same")


# ---------------------------------------------------------------- music

CHORDS = [(57, [57, 60, 64]), (53, [53, 57, 60]), (48, [55, 60, 64]), (55, [55, 59, 62])]  # Am F C G


def music_bed(total: float, bpm: float = 100) -> np.ndarray:
    n = int(total * SR)
    out = np.zeros(n)
    beat = 60 / bpm
    chord_len = beat * 8
    t_all = np.arange(n) / SR

    # pads: soft sines, crossfaded per chord
    for ci, start in enumerate(np.arange(0, total, chord_len)):
        root, notes = CHORDS[ci % len(CHORDS)]
        a, b = int(start * SR), min(n, int((start + chord_len + 0.6) * SR))
        tt = t_all[a:b] - start
        env = np.minimum(1, tt / 0.5) * np.minimum(1, np.maximum(0, (chord_len + 0.6 - tt) / 0.6))
        seg = np.zeros(b - a)
        for note in notes:
            f = _midi(note)
            for det in (0.997, 1.003):
                seg += np.sin(2 * np.pi * f * det * tt) + 0.25 * np.sin(4 * np.pi * f * det * tt)
        out[a:b] += 0.05 * seg * env
        # bass on eighths
        for k in range(16):
            bs = start + k * beat / 2
            if bs >= total:
                break
            s0, s1 = int(bs * SR), min(n, int((bs + beat / 2) * SR))
            bt = t_all[s0:s1] - bs
            fb = _midi(root - 12)
            out[s0:s1] += 0.16 * (np.sin(2 * np.pi * fb * bt) + 0.3 * np.sin(4 * np.pi * fb * bt)) * np.exp(-bt * 7)
        # pluck arpeggio on 16ths
        arp = [notes[0] + 12, notes[1] + 12, notes[2] + 12, notes[1] + 12]
        for k in range(32):
            ps = start + k * beat / 4
            if ps >= total:
                break
            s0, s1 = int(ps * SR), min(n, int((ps + 0.25) * SR))
            pt = t_all[s0:s1] - ps
            out[s0:s1] += 0.035 * np.sin(2 * np.pi * _midi(arp[k % 4]) * pt) * np.exp(-pt * 18)

    # drums
    rng = _rng("hats")
    for k, bs in enumerate(np.arange(0, total, beat / 2)):
        s0 = int(bs * SR)
        if k % 2 == 0 and (k // 2) % 2 == 0:  # kick on 1 and 3
            kt = _t(0.3)
            f = 45 + 70 * np.exp(-kt * 30)
            kick = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-kt * 9)
            e = min(n, s0 + len(kick))
            out[s0:e] += 0.35 * kick[: e - s0]
        if k % 2 == 1:  # off-beat hat
            ht = _t(0.05)
            hat = np.diff(rng.standard_normal(len(ht) + 1)) * np.exp(-ht * 90)
            e = min(n, s0 + len(hat))
            out[s0:e] += 0.03 * hat[: e - s0]

    rms = np.sqrt(np.mean(out ** 2)) or 1
    out *= 0.08 / rms  # ~ -22 dBFS RMS: a bed, not a song
    fade_in, fade_out = int(0.8 * SR), int(1.5 * SR)
    out[:fade_in] *= np.linspace(0, 1, min(fade_in, n))
    out[-fade_out:] *= np.linspace(1, 0, min(fade_out, n))
    return out


# ---------------------------------------------------------------- sfx

def sfx(name: str, opts: dict) -> np.ndarray:
    seed = opts.get("seed", 0)
    if name == "type":
        t = _t(0.022)
        r = _rng(("type", seed))
        x = np.diff(r.standard_normal(len(t) + 1)) * np.exp(-t * 260)
        return 0.16 * (0.75 + 0.25 * r.random()) * x
    if name == "whoosh":
        d = 0.32 if opts.get("short") else 0.5
        t = _t(d)
        r = _rng(("whoosh", d))
        env = np.sin(np.pi * t / d) ** 2
        noise = _smooth(r.standard_normal(len(t)), 16) * 2.2 - _smooth(r.standard_normal(len(t)), 60) * 1.5
        sweep = np.sin(2 * np.pi * np.cumsum(300 + 900 * t / d) / SR) * 0.12
        return 0.3 * env * (noise + sweep)
    if name == "pop":
        t = _t(0.13)
        pitch = opts.get("pitch", 1.0)
        f = (480 + 700 * np.minimum(1, t / 0.05)) * pitch
        return 0.32 * np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t * 32) * np.minimum(1, t / 0.004)
    if name == "tick":
        t = _t(0.06)
        return 0.22 * (np.sin(2 * np.pi * 2400 * t) + 0.3 * np.sin(2 * np.pi * 4800 * t)) * np.exp(-t * 110)
    if name == "chime":
        t = _t(1.5)
        out = np.zeros(len(t))
        for i, f in enumerate((1046.5, 1318.5, 1568.0)):
            d = int(i * 0.07 * SR)
            tt = t[: len(t) - d]
            out[d:] += (np.sin(2 * np.pi * f * tt) + 0.2 * np.sin(2 * np.pi * f * 2.76 * tt)) * np.exp(-tt * 3)
        return (0.08 if opts.get("soft") else 0.14) * out
    if name == "riser":
        d = max(0.2, opts.get("dur", 1.0))
        t = _t(d)
        r = _rng("riser")
        f = 200 + 1100 * (t / d) ** 2
        tone = np.sin(2 * np.pi * np.cumsum(f) / SR)
        return 0.2 * (t / d) ** 2 * (0.6 * tone + 0.4 * _smooth(r.standard_normal(len(t)), 3))
    if name == "alarm":
        d = opts.get("dur", 0.8)
        t = _t(d)
        f = np.where((t // 0.2) % 2 == 0, 880, 660)
        ph = 2 * np.pi * np.cumsum(f) / SR
        env = np.minimum(1, t / 0.01) * np.minimum(1, (d - t) / 0.08)
        return 0.13 * (np.sin(ph) + 0.25 * np.sin(3 * ph)) * env
    if name == "fail":
        out = []
        for f0 in (392.0, 311.1):
            t = _t(0.32)
            f = f0 * (1 - 0.06 * t / 0.32)
            ph = 2 * np.pi * np.cumsum(f) / SR
            out.append((np.sin(ph) + 0.3 * np.sin(3 * ph)) * np.exp(-t * 4) * np.minimum(1, t / 0.01))
        return 0.22 * np.concatenate(out)
    raise ValueError(f"unknown sfx {name}")


def sfx_events(sb: Storyboard) -> list[tuple[float, str, dict]]:
    """All sound effects on the global clock, derived from the storyboard (nothing hand-placed)."""
    ev = []
    for i, ((start, dur), sc) in enumerate(zip(sb.timeline(), sb.scenes)):
        if i > 0:
            ev.append((max(0.0, start - 0.12), "whoosh", {}))
        _, events = SCENES[sc.type]
        for t, name, opts in events(sc):
            if 0 <= t < dur:
                ev.append((start + t, name, opts))
    return sorted(ev, key=lambda e: e[0])


def render_bed(sb: Storyboard, path: str) -> None:
    n = int(round(sb.total * SR))
    mono = np.zeros(n)
    if sb.music and sb.music_volume > 0:
        mono += music_bed(sb.total)[:n] * sb.music_volume
    left = mono.copy()
    right = mono.copy()
    if sb.sfx:
        for t, name, opts in sfx_events(sb):
            x = sfx(name, opts)
            s = int(t * SR)
            e = min(n, s + len(x))
            if e <= s:
                continue
            pan = 0.0 if name != "type" else (opts.get("seed", 0) % 5 - 2) * 0.08
            left[s:e] += x[: e - s] * (1 - pan)
            right[s:e] += x[: e - s] * (1 + pan)
    stereo = np.stack([left, right], axis=1)
    peak = np.max(np.abs(stereo)) or 1
    if peak > 0.95:
        stereo *= 0.95 / peak
    pcm = (stereo * 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
