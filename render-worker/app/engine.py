"""Drawing primitives, theme and animation helpers shared by every scene type (pycairo)."""
from __future__ import annotations

import math
import os
import sys
from contextlib import contextmanager

import cairo

W, H = 1080, 1920
FPS = 30

# Vertical layout. Instagram's caption/buttons cover roughly the bottom 400 px,
# so nothing important goes below UI_BOTTOM. Captions sit in a band just above it.
SAFE_TOP = 190
CONTENT_BOTTOM = 1330
CAPTION_TOP = 1345
CAPTION_H = 175
UI_BOTTOM = H - 400
MARGIN = 70
CX = W / 2

FONT = os.environ.get("REEL_FONT") or ("Avenir Next" if sys.platform == "darwin" else "Noto Sans")


def hex_rgb(h: str) -> tuple[float, float, float]:
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))


C = {k: hex_rgb(v) for k, v in {
    "bg1": "#0B1020", "bg2": "#161236", "card": "#1A2140", "card2": "#252E55", "line": "#34407A",
    "text": "#F5F7FF", "muted": "#9AA3C7", "dim": "#5D6694",
    "saffron": "#FF9933", "saffron_dark": "#1E1205", "green": "#22C55E", "red": "#EF4444",
    "blue": "#3B82F6", "amber": "#F5B014", "purple": "#A78BFA",
}.items()}


# ---------- easing / time ----------

def clamp(x, lo=0.0, hi=1.0):
    return lo if x < lo else hi if x > hi else x


def lerp(a, b, p):
    return a + (b - a) * p


def prog(t, start, dur):
    """0→1 progress of an animation that starts at `start` and lasts `dur`."""
    if dur <= 0:
        return 1.0 if t >= start else 0.0
    return clamp((t - start) / dur)


def ease_out(p):
    return 1 - (1 - p) ** 3


def ease_in_out(p):
    return 4 * p ** 3 if p < 0.5 else 1 - (-2 * p + 2) ** 3 / 2


def ease_back(p, s=1.70158):
    p -= 1
    return 1 + (s + 1) * p ** 3 + s * p ** 2


def lerp_color(a, b, p):
    return tuple(lerp(x, y, p) for x, y in zip(a, b))


def kf_smooth(frames, t, key, trans=0.6, default=0.0):
    """Value of `key` at time t: holds each keyframe, easing to the next over `trans` seconds."""
    pts = [(f.t, getattr(f, key)) for f in sorted(frames, key=lambda f: f.t)]
    if not pts or t < pts[0][0]:
        return pts[0][1] if pts else default
    val = pts[0][1]
    for i, (kt, kv) in enumerate(pts):
        if t < kt:
            break
        prev = pts[i - 1][1] if i else kv
        val = lerp(prev, kv, ease_in_out(prog(t, kt, trans)))
    return val


def kf_current(frames, t):
    """Latest keyframe whose time has passed (or None)."""
    cur = None
    for f in sorted(frames, key=lambda f: f.t):
        if f.t <= t:
            cur = f
    return cur


def hash01(*xs) -> float:
    """Deterministic pseudo-random in [0,1) so every render of a frame is identical."""
    h = 2166136261
    for x in xs:
        for ch in str(x).encode():
            h = ((h ^ ch) * 16777619) & 0xFFFFFFFF
    return (h % 100000) / 100000


# ---------- drawing ----------

def set_color(ctx, c, a=1.0):
    ctx.set_source_rgba(c[0], c[1], c[2], a)


def background(ctx, gt):
    """Static gradient + dot grid + a slow glow driven by GLOBAL time so cuts feel continuous."""
    g = cairo.LinearGradient(0, 0, 0, H)
    g.add_color_stop_rgb(0, *C["bg1"])
    g.add_color_stop_rgb(1, *C["bg2"])
    ctx.set_source(g)
    ctx.paint()
    gx = CX + math.sin(gt * 0.25) * 260
    gy = 700 + math.cos(gt * 0.18) * 220
    rg = cairo.RadialGradient(gx, gy, 0, gx, gy, 620)
    rg.add_color_stop_rgba(0, *C["saffron"], 0.10)
    rg.add_color_stop_rgba(1, *C["saffron"], 0)
    ctx.set_source(rg)
    ctx.paint()
    set_color(ctx, C["line"], 0.35)
    for y in range(60, H, 60):
        for x in range(60, W, 60):
            ctx.rectangle(x - 1.5, y - 1.5, 3, 3)
    ctx.fill()


def rrect(ctx, x, y, w, h, r):
    r = min(r, w / 2, h / 2)
    ctx.new_sub_path()
    ctx.arc(x + w - r, y + r, r, -math.pi / 2, 0)
    ctx.arc(x + w - r, y + h - r, r, 0, math.pi / 2)
    ctx.arc(x + r, y + h - r, r, math.pi / 2, math.pi)
    ctx.arc(x + r, y + r, r, math.pi, 3 * math.pi / 2)
    ctx.close_path()


def fill_rrect(ctx, x, y, w, h, r, color, a=1.0, stroke=None, stroke_w=3):
    rrect(ctx, x, y, w, h, r)
    set_color(ctx, color, a)
    if stroke:
        ctx.fill_preserve()
        set_color(ctx, stroke, a)
        ctx.set_line_width(stroke_w)
        ctx.stroke()
    else:
        ctx.fill()


def _font(ctx, size, bold=True):
    ctx.select_font_face(FONT, cairo.FONT_SLANT_NORMAL,
                         cairo.FONT_WEIGHT_BOLD if bold else cairo.FONT_WEIGHT_NORMAL)
    ctx.set_font_size(size)


def measure(ctx, s, size, bold=True):
    _font(ctx, size, bold)
    return ctx.text_extents(s).x_advance


def text(ctx, s, x, y, size, color=None, bold=True, align="left", a=1.0):
    """Draw one line with its BASELINE at y. Returns the advance width."""
    _font(ctx, size, bold)
    w = ctx.text_extents(s).x_advance
    if align == "center":
        x -= w / 2
    elif align == "right":
        x -= w
    set_color(ctx, color or C["text"], a)
    ctx.move_to(x, y)
    ctx.show_text(s)
    return w


def wrap(ctx, s, size, max_w, bold=True):
    _font(ctx, size, bold)
    lines = []
    for para in s.split("\n"):
        cur = ""
        for word in para.split():
            trial = f"{cur} {word}".strip()
            if cur and ctx.text_extents(trial).x_advance > max_w:
                lines.append(cur)
                cur = word
            else:
                cur = trial
        lines.append(cur)
    return lines


def text_block(ctx, s, x, y, size, max_w, color=None, bold=True, align="left", a=1.0, lh=1.22):
    """Wrapped text whose FIRST baseline is y. Returns total height used."""
    lines = wrap(ctx, s, size, max_w, bold)
    for i, ln in enumerate(lines):
        text(ctx, ln, x, y + i * size * lh, size, color, bold, align, a)
    return len(lines) * size * lh


def block_height(ctx, s, size, max_w, bold=True, lh=1.22):
    return len(wrap(ctx, s, size, max_w, bold)) * size * lh


def pill(ctx, label, x, y, size=28, fg=None, bg=None, align="center", a=1.0):
    """Rounded label; (x, y) is the centre (align=center) or left-middle. Returns (w, h)."""
    w = measure(ctx, label, size) + size * 1.3
    h = size * 1.75
    left = x - w / 2 if align == "center" else x
    fill_rrect(ctx, left, y - h / 2, w, h, h / 2, bg or C["saffron"], a)
    text(ctx, label, left + w / 2, y + size * 0.36, size, fg or C["saffron_dark"], True, "center", a)
    return w, h


def check(ctx, cx, cy, r, color, p=1.0, a=1.0, ring=True):
    """Animated tick inside a circle; p = draw progress 0..1."""
    if p <= 0:
        return
    if ring:
        ctx.arc(cx, cy, r * ease_back(min(1, p * 1.6)), 0, 2 * math.pi)
        set_color(ctx, color, a)
        ctx.fill()
    pts = [(cx - r * 0.45, cy + r * 0.02), (cx - r * 0.1, cy + r * 0.36), (cx + r * 0.5, cy - r * 0.32)]
    q = clamp((p - 0.25) / 0.75)
    if q <= 0:
        return
    ctx.set_line_width(max(3, r * 0.22))
    ctx.set_line_cap(cairo.LINE_CAP_ROUND)
    ctx.set_line_join(cairo.LINE_JOIN_ROUND)
    set_color(ctx, C["bg1"] if ring else color, a)
    seg1 = math.dist(pts[0], pts[1])
    seg2 = math.dist(pts[1], pts[2])
    d = q * (seg1 + seg2)
    ctx.move_to(*pts[0])
    if d <= seg1:
        f = d / seg1
        ctx.line_to(lerp(pts[0][0], pts[1][0], f), lerp(pts[0][1], pts[1][1], f))
    else:
        ctx.line_to(*pts[1])
        f = (d - seg1) / seg2
        ctx.line_to(lerp(pts[1][0], pts[2][0], f), lerp(pts[1][1], pts[2][1], f))
    ctx.stroke()


def cross(ctx, cx, cy, r, color, p=1.0, a=1.0):
    if p <= 0:
        return
    ctx.arc(cx, cy, r * ease_back(min(1, p * 1.6)), 0, 2 * math.pi)
    set_color(ctx, color, a)
    ctx.fill()
    q = clamp((p - 0.3) / 0.7)
    k = r * 0.38 * q
    ctx.set_line_width(max(3, r * 0.22))
    ctx.set_line_cap(cairo.LINE_CAP_ROUND)
    set_color(ctx, C["text"], a)
    ctx.move_to(cx - k, cy - k)
    ctx.line_to(cx + k, cy + k)
    ctx.move_to(cx + k, cy - k)
    ctx.line_to(cx - k, cy + k)
    ctx.stroke()


def spinner(ctx, cx, cy, r, color, t, a=1.0):
    ctx.set_line_width(r * 0.28)
    ctx.set_line_cap(cairo.LINE_CAP_ROUND)
    set_color(ctx, color, a)
    start = t * 6
    ctx.arc(cx, cy, r, start, start + 4.2)
    ctx.stroke()


def server(ctx, x, y, w, h, color, t, a=1.0, label=None, glow=0.0, seed=0):
    """Rack server: rounded body, 3 bays with blinking LEDs."""
    if glow > 0:
        fill_rrect(ctx, x - 8, y - 8, w + 16, h + 16, 22, color, 0.25 * glow * a)
    fill_rrect(ctx, x, y, w, h, 16, C["card2"], a, stroke=color, stroke_w=4)
    bay_h = (h - 24 - (28 if label else 0)) / 3
    for i in range(3):
        by = y + 12 + i * bay_h
        fill_rrect(ctx, x + 12, by + 4, w - 24, bay_h - 8, 6, C["bg1"], a)
        on = math.sin(t * 7 + i * 1.9 + seed * 2.3) > -0.2
        ctx.arc(x + w - 28, by + bay_h / 2, 6, 0, 2 * math.pi)
        set_color(ctx, color if on else C["dim"], a)
        ctx.fill()
    if label:
        text(ctx, label, x + w / 2, y + h - 12, 22, C["text"], True, "center", a)


def box_label(ctx, label, cx, cy, w, h, fill, fg, size=34, a=1.0, stroke=None):
    fill_rrect(ctx, cx - w / 2, cy - h / 2, w, h, 20, fill, a, stroke=stroke)
    text(ctx, label, cx, cy + size * 0.36, size, fg, True, "center", a)


def arrow(ctx, x1, y1, x2, y2, color, width=5, a=1.0, head=18):
    ang = math.atan2(y2 - y1, x2 - x1)
    set_color(ctx, color, a)
    ctx.set_line_width(width)
    ctx.set_line_cap(cairo.LINE_CAP_ROUND)
    ctx.move_to(x1, y1)
    ctx.line_to(x2 - math.cos(ang) * head * 0.6, y2 - math.sin(ang) * head * 0.6)
    ctx.stroke()
    ctx.move_to(x2, y2)
    ctx.line_to(x2 - head * math.cos(ang - 0.45), y2 - head * math.sin(ang - 0.45))
    ctx.line_to(x2 - head * math.cos(ang + 0.45), y2 - head * math.sin(ang + 0.45))
    ctx.close_path()
    ctx.fill()


def bezier_point(p0, p1, p2, p3, u):
    v = 1 - u
    return (v ** 3 * p0[0] + 3 * v * v * u * p1[0] + 3 * v * u * u * p2[0] + u ** 3 * p3[0],
            v ** 3 * p0[1] + 3 * v * v * u * p1[1] + 3 * v * u * u * p2[1] + u ** 3 * p3[1])


def dot(ctx, x, y, r, color, a=1.0):
    ctx.arc(x, y, r, 0, 2 * math.pi)
    set_color(ctx, color, a)
    ctx.fill()


@contextmanager
def group_alpha(ctx, a):
    """Draw the block into a group and composite it with alpha a (for fades of whole widgets)."""
    if a >= 0.999:
        yield
        return
    ctx.push_group()
    try:
        yield
    finally:
        ctx.pop_group_to_source()
        ctx.paint_with_alpha(max(0.0, a))


@contextmanager
def scaled(ctx, cx, cy, s):
    ctx.save()
    ctx.translate(cx, cy)
    ctx.scale(s, s)
    ctx.translate(-cx, -cy)
    try:
        yield
    finally:
        ctx.restore()


def pop_scale(t, at, dur=0.4):
    """Scale for a 'pop in' at time `at` (0 before, overshoot, then 1)."""
    p = prog(t, at, dur)
    return 0.0 if p <= 0 else ease_back(p)


def header(ctx, t, kicker, title, y=SAFE_TOP + 60):
    """Kicker pill + big title at the top of a scene. Returns the y below it."""
    if kicker:
        s = pop_scale(t, 0.05, 0.35)
        if s > 0:
            with scaled(ctx, CX, y, s):
                pill(ctx, kicker, CX, y, 26)
        y += 70
    if title:
        p = ease_out(prog(t, 0.15, 0.5))
        with group_alpha(ctx, p):
            h = text_block(ctx, title, CX, y + 40 + (1 - p) * 40, 64, W - 2 * MARGIN, C["text"], True, "center")
        y += h + 30
    return y
