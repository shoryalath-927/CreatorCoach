"""Generic scene renderers. Each scene type has:
  draw(ctx, scene, t, sb)   -> paints the scene's content at scene-local time t
  events(scene)             -> [(t, sfx_name, opts)] sound effects derived from the same data
"""
from __future__ import annotations

import math

from .engine import (C, CX, MARGIN, SAFE_TOP, W, arrow, block_height, box_label, check, clamp, cross, dot,
                     ease_back, ease_in_out, ease_out, fill_rrect, group_alpha, hash01, header,
                     kf_current, kf_smooth, lerp, lerp_color, measure, pill, pop_scale, prog, rrect,
                     scaled, server, set_color, spinner, text, text_block, wrap)

SCENES: dict[str, tuple] = {}


def scene(name):
    def deco(cls):
        SCENES[name] = (cls.draw, cls.events)
        return cls
    return deco


# ============================================================ interview_hook

def _hook_layout(ctx, p):
    size, pad, max_w = 40, 28, 620
    q_lines = wrap(ctx, p.question, size, max_w)
    a_lines = wrap(ctx, p.answer, size, max_w)
    lh = size * 1.25
    q_w = max(measure(ctx, ln, size) for ln in q_lines) + 2 * pad
    a_w = max(measure(ctx, ln, size) for ln in a_lines) + 2 * pad
    q_top = 500
    q_h = len(q_lines) * lh + 2 * pad - 8
    a_top = q_top + q_h + 44
    a_h = len(a_lines) * lh + 2 * pad - 8
    typing_end = 0.6 + len(p.question) / p.typing_cps
    answer_at = typing_end + p.answer_delay
    return dict(size=size, pad=pad, lh=lh, q_lines=q_lines, a_lines=a_lines, q_w=q_w, a_w=a_w,
                q_top=q_top, q_h=q_h, a_top=a_top, a_h=a_h, typing_end=typing_end, answer_at=answer_at)


@scene("interview_hook")
class InterviewHook:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        L = _hook_layout(ctx, p)
        s = pop_scale(t, 0.0, 0.35)
        if s > 0:
            with scaled(ctx, CX, 260, s):
                pill(ctx, p.label, CX, 260, 28)

        card_top, card_bottom = 330, max(L["a_top"] + L["a_h"] + 50, 900)
        cs = ease_out(prog(t, 0.1, 0.45))
        with group_alpha(ctx, cs), scaled(ctx, CX, card_top, lerp(0.94, 1, cs)):
            fill_rrect(ctx, MARGIN, card_top, W - 2 * MARGIN, card_bottom - card_top, 36, C["card"])
            dot(ctx, 150, 395, 36, C["saffron"])
            text(ctx, p.interviewer[:1].upper(), 150, 409, 38, C["saffron_dark"], True, "center")
            text(ctx, p.interviewer, 205, 390, 34)
            dot(ctx, 214, 424, 7, C["green"])
            text(ctx, "online", 230, 433, 24, C["muted"], False)
            set_color(ctx, C["line"])
            ctx.rectangle(MARGIN, 465, W - 2 * MARGIN, 2)
            ctx.fill()

            # question bubble, typed character by character
            n = int(max(0.0, t - 0.6) * p.typing_cps)
            if t >= 0.6:
                x, top = 110, L["q_top"]
                fill_rrect(ctx, x, top, L["q_w"], L["q_h"], 28, C["card2"])
                left = n
                last_end = None
                for i, ln in enumerate(L["q_lines"]):
                    if left <= 0:
                        break
                    shown = ln[:left]
                    left -= len(ln) + 1
                    by = top + L["pad"] + L["size"] * 0.85 + i * L["lh"]
                    w = text(ctx, shown, x + L["pad"], by, L["size"])
                    last_end = (x + L["pad"] + w, by)
                if t < L["typing_end"] + 0.4 and last_end and int(t * 2.5) % 2 == 0:
                    set_color(ctx, C["saffron"])
                    ctx.rectangle(last_end[0] + 4, last_end[1] - L["size"] * 0.8, 4, L["size"] * 0.95)
                    ctx.fill()

            # "typing…" dots, then the answer bubble pops in from the right
            right = W - 110
            if L["typing_end"] + 0.15 < t < L["answer_at"]:
                bw, bh = 130, 70
                fill_rrect(ctx, right - bw, L["a_top"], bw, bh, 35, C["saffron"], 0.9)
                for i in range(3):
                    ph = math.sin(t * 9 - i * 0.9)
                    dot(ctx, right - bw + 38 + i * 27, L["a_top"] + bh / 2 - max(0, ph) * 7, 7, C["saffron_dark"])
            sa = pop_scale(t, L["answer_at"], 0.45)
            if sa > 0:
                with scaled(ctx, right, L["a_top"], sa):
                    fill_rrect(ctx, right - L["a_w"], L["a_top"], L["a_w"], L["a_h"], 28, C["saffron"])
                    for i, ln in enumerate(L["a_lines"]):
                        text(ctx, ln, right - L["a_w"] + L["pad"],
                             L["a_top"] + L["pad"] + L["size"] * 0.85 + i * L["lh"], L["size"], C["saffron_dark"])

    @staticmethod
    def events(sc):
        p = sc.params
        ev = []
        for i, ch in enumerate(p.question):
            if not ch.isspace():
                ev.append((0.6 + i / p.typing_cps, "type", {"seed": i}))
        typing_end = 0.6 + len(p.question) / p.typing_cps
        ev.append((typing_end + p.answer_delay, "pop", {}))
        return ev


# ============================================================ save_cta

def _bookmark(ctx, cx, cy, s, color, filled, a=1.0):
    w, h = s * 0.7, s
    ctx.move_to(cx - w / 2 + 14, cy - h / 2)
    ctx.line_to(cx + w / 2 - 14, cy - h / 2)
    ctx.curve_to(cx + w / 2, cy - h / 2, cx + w / 2, cy - h / 2, cx + w / 2, cy - h / 2 + 14)
    ctx.line_to(cx + w / 2, cy + h / 2)
    ctx.line_to(cx, cy + h / 2 - w * 0.42)
    ctx.line_to(cx - w / 2, cy + h / 2)
    ctx.line_to(cx - w / 2, cy - h / 2 + 14)
    ctx.curve_to(cx - w / 2, cy - h / 2, cx - w / 2, cy - h / 2, cx - w / 2 + 14, cy - h / 2)
    ctx.close_path()
    set_color(ctx, color, a)
    ctx.set_line_width(14)
    ctx.set_line_join(1)
    if filled > 0:
        ctx.stroke_preserve()
        set_color(ctx, color, a * filled)
        ctx.fill()
    else:
        ctx.stroke()


def _plane(ctx, cx, cy, s, color, filled, a=1.0):
    ctx.move_to(cx - s / 2, cy - s * 0.05)
    ctx.line_to(cx + s / 2, cy - s / 2)
    ctx.line_to(cx + s * 0.1, cy + s / 2)
    ctx.line_to(cx - s * 0.05, cy + s * 0.08)
    ctx.close_path()
    set_color(ctx, color, a)
    ctx.set_line_width(14)
    ctx.set_line_join(1)
    ctx.stroke_preserve()
    set_color(ctx, color, a * filled)
    ctx.fill()


@scene("save_cta")
class SaveCta:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        cx, cy = CX, 600
        s = pop_scale(t, 0.15, 0.5)
        tap = prog(t, p.tap_at, 0.35)
        if tap > 0:  # ripple
            r = lerp(120, 330, ease_out(tap))
            ctx.arc(cx, cy, r, 0, 2 * math.pi)
            set_color(ctx, C["saffron"], 0.35 * (1 - tap))
            ctx.set_line_width(10)
            ctx.stroke()
        pulse = 1 + 0.04 * math.sin(max(0, t - p.tap_at - 0.4) * 4) if t > p.tap_at + 0.4 else 1
        tap_squash = 1 - 0.12 * math.sin(math.pi * tap) if 0 < tap < 1 else 1
        if s > 0:
            with scaled(ctx, cx, cy, s * pulse * tap_squash):
                icon = _bookmark if p.icon == "bookmark" else _plane
                icon(ctx, cx, cy, 300, C["saffron"] if tap > 0 else C["text"], ease_out(tap))
        a = ease_out(prog(t, 0.45, 0.5))
        with group_alpha(ctx, a):
            y = 900 + (1 - a) * 40
            y += text_block(ctx, p.headline, CX, y + 70, 76, W - 2 * MARGIN, C["text"], True, "center")
            if p.sub:
                y += text_block(ctx, p.sub, CX, y + 60, 42, W - 2 * MARGIN, C["muted"], False, "center")
        if p.hint:
            hs = pop_scale(t, 0.9, 0.4)
            if hs > 0:
                with scaled(ctx, CX, 1250, hs):
                    pill(ctx, p.hint, CX, 1250, 32, C["text"], C["card2"])

    @staticmethod
    def events(sc):
        ev = [(0.15, "pop", {}), (sc.params.tap_at, "tick", {})]
        if sc.params.hint:
            ev.append((0.9, "pop", {"pitch": 1.2}))
        return ev


# ============================================================ concept_title

def _concept_text(ctx, p, t):
    y = 330
    s = pop_scale(t, 0.0, 0.35)
    if s > 0:
        with scaled(ctx, CX, y, s):
            pill(ctx, p.kicker, CX, y, 28)
    a = ease_out(prog(t, 0.15, 0.55))
    with group_alpha(ctx, a):
        h = text_block(ctx, p.title, CX, y + 140 + (1 - a) * 50, 84, W - 2 * MARGIN, C["text"], True, "center", lh=1.12)
    y += 140 + h
    if p.subtitle:
        a2 = ease_out(prog(t, 0.5, 0.5))
        with group_alpha(ctx, a2):
            y += text_block(ctx, p.subtitle, CX, y + 20, 40, W - 2 * MARGIN, C["muted"], False, "center")
    return y


def _concept_area_top(ctx, p):
    h = 140 + block_height(ctx, p.title, 84, W - 2 * MARGIN, lh=1.12)
    if p.subtitle:
        h += block_height(ctx, p.subtitle, 40, W - 2 * MARGIN, bold=False)
    return max(330 + h + 70, 820)


def _split_bar(ctx, sp, t, top):
    x, w, h, y = MARGIN, W - 2 * MARGIN, 120, top + 60
    fill_rrect(ctx, x, y, w, h, 30, C["card2"])
    p = ease_in_out(prog(t, 0.9, 1.3))
    lw = w * sp.left_pct / 100 * p
    if lw > 1:
        ctx.save()
        rrect(ctx, x, y, w, h, 30)
        ctx.clip()
        set_color(ctx, C["saffron"])
        ctx.rectangle(x, y, lw, h)
        ctx.fill()
        ctx.restore()
    left_val = sp.left_pct * p
    right_val = 100 - sp.left_pct if p >= 1 else 100 - left_val
    if lw > 170:
        text(ctx, f"{left_val:.0f}%", x + 30, y + 78, 52, C["saffron_dark"])
    if w - lw > 170:
        text(ctx, f"{right_val:.0f}%", x + w - 30, y + 78, 52, C["text"], True, "right")
    la = ease_out(prog(t, 1.2, 0.5))
    text(ctx, sp.left_label, x, y + h + 64, 36, C["saffron"], True, "left", la)
    text(ctx, sp.right_label, x + w, y + h + 64, 36, C["muted"], True, "right", la)


def _toll_cars(period, duration):
    period = max(period, 1.5)
    n = int((duration - 0.8) / period) + 1
    return [0.8 + i * period for i in range(n)]


def _toll_booth(ctx, tb, t, top, duration, a):
    road_y, road_h = top + 170, 170
    set_color(ctx, C["card"])
    ctx.rectangle(0, road_y, W, road_h)
    ctx.fill()
    set_color(ctx, C["dim"], 0.8)
    for x in range(-40, W, 90):
        ctx.rectangle(x + (t * 0) % 90, road_y + road_h / 2 - 4, 46, 8)
    ctx.fill()
    booth_x = 660
    fill_rrect(ctx, booth_x, road_y - 150, 130, 170, 18, C["card2"], 1, stroke=C["saffron"])
    fill_rrect(ctx, booth_x + 22, road_y - 125, 86, 56, 8, C["bg1"])
    pill(ctx, tb.label, booth_x + 65, road_y - 205, 28)

    starts = _toll_cars(tb.period, duration)
    open_amt = 0.0
    for s in starts:
        open_amt = max(open_amt, ease_in_out(prog(t, s + 0.6, 0.25)) * (1 - ease_in_out(prog(t, s + 1.25, 0.25))))
    # cars
    for i, s in enumerate(starts):
        if t < s:
            continue
        if t < s + 0.6:
            x = lerp(-260, 380, ease_out(prog(t, s, 0.6)))
        elif t < s + 0.85:
            x = 380
        else:
            x = lerp(380, 1300, ease_in_out(prog(t, s + 0.85, 0.9)) ** 1.3)
        col = [C["blue"], C["purple"], C["green"], C["amber"]][i % 4]
        cy = road_y + road_h / 2
        fill_rrect(ctx, x, cy - 46, 200, 72, 22, col)
        fill_rrect(ctx, x + 110, cy - 38, 64, 30, 8, C["bg1"], 0.7)
        dot(ctx, x + 45, cy + 28, 18, C["bg1"])
        dot(ctx, x + 155, cy + 28, 18, C["bg1"])
    # barrier arm, pivot at booth
    ang = math.pi / 2 * 0.85 * open_amt  # arm points left (-x); positive rotation lifts its tip
    px, py = booth_x - 6, road_y + 18
    ctx.save()
    ctx.translate(px, py)
    ctx.rotate(ang)
    for k in range(6):
        set_color(ctx, C["red"] if k % 2 == 0 else C["text"])
        ctx.rectangle(-(k + 1) * 42, -8, 42, 16)
        ctx.fill()
    ctx.restore()
    dot(ctx, px, py, 14, C["text"])


def _belt(ctx, bt, t, top):
    y = top + 200
    fill_rrect(ctx, 40, y, W - 80, 54, 27, C["card2"])
    for i in range(9):
        rx = 80 + i * 115
        dot(ctx, rx, y + 27, 18, C["bg1"])
        ang = t * 4 + i
        set_color(ctx, C["dim"])
        ctx.set_line_width(4)
        ctx.move_to(rx, y + 27)
        ctx.line_to(rx + math.cos(ang) * 16, y + 27 + math.sin(ang) * 16)
        ctx.stroke()
    items = bt.items or ["box"]
    spacing, speed = 270, 170
    span = spacing * max(len(items), 5)
    for k in range(max(len(items), 5)):
        x = (k * spacing + t * speed) % span - 200
        label = items[k % len(items)]
        bw = max(150, measure(ctx, label, 32) + 40)
        fill_rrect(ctx, x, y - 104, bw, 100, 16, C["saffron"])
        text(ctx, label, x + bw / 2, y - 42, 32, C["saffron_dark"], True, "center")


@scene("concept_title")
class ConceptTitle:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        _concept_text(ctx, p, t)
        if p.illustration == "none":
            return
        top = _concept_area_top(ctx, p)
        a = ease_out(prog(t, 0.8, 0.5))
        with group_alpha(ctx, a):
            if p.illustration == "split_bar":
                _split_bar(ctx, p.split, t, top)
            elif p.illustration == "toll_booth":
                _toll_booth(ctx, p.toll or _default_toll(), t, top, sc.duration, a)
            elif p.illustration == "belt":
                _belt(ctx, p.belt or _default_belt(), t, top)

    @staticmethod
    def events(sc):
        p = sc.params
        ev = [(0.0, "pop", {"pitch": 0.9})]
        if p.illustration != "none":
            ev.append((0.8, "pop", {}))
        if p.illustration == "split_bar":
            ev.append((2.2, "tick", {}))
        if p.illustration == "toll_booth":
            for s in _toll_cars((p.toll or _default_toll()).period, sc.duration):
                if s + 0.6 < sc.duration:
                    ev.append((s + 0.6, "tick", {}))
        return ev


def _default_toll():
    from .schema import TollBooth
    return TollBooth()


def _default_belt():
    from .schema import Belt
    return Belt()


# ============================================================ pipeline_steps

def _station_states(steps, t):
    st = {}
    for s in sorted(steps, key=lambda s: s.t):
        if s.t <= t:
            st[s.station] = (s.status, s.t)
    return st


def _artifact_pos(steps, t, trans=0.6):
    """Float station index; -0.7 before the first step so the artifact rolls in."""
    pts = [(0.0, -0.7)] + [(s.t, float(s.station)) for s in sorted(steps, key=lambda s: s.t)]
    val = pts[0][1]
    for i, (kt, kv) in enumerate(pts):
        if t < kt:
            break
        prev = pts[i - 1][1] if i else kv
        val = lerp(prev, kv, ease_in_out(prog(t, kt, trans)))
    return val


@scene("pipeline_steps")
class PipelineSteps:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        header(ctx, t, p.kicker, p.title)
        n = len(p.stations)
        gap = 16
        sw = (W - 2 * MARGIN - (n - 1) * gap) / n
        top, sh = 560, 170
        centers = [MARGIN + sw / 2 + i * (sw + gap) for i in range(n)]
        states = _station_states(p.steps, t)
        a_in = ease_out(prog(t, 0.3, 0.5))
        with group_alpha(ctx, a_in):
            for i, st in enumerate(p.stations):
                x = MARGIN + i * (sw + gap)
                status, since = states.get(i, (None, 0))
                border = {None: C["line"], "running": C["saffron"], "pass": C["green"], "fail": C["red"]}[status]
                glow = 0.5 + 0.5 * math.sin(t * 6) if status == "running" else 0
                if glow:
                    fill_rrect(ctx, x - 6, top - 6, sw + 12, sh + 12, 26, C["saffron"], 0.18 * glow)
                fill_rrect(ctx, x, top, sw, sh, 22, C["card"], 1, stroke=border, stroke_w=4)
                size = 30
                while measure(ctx, st.label, size) > sw - 20 and size > 18:
                    size -= 2
                text(ctx, st.label, x + sw / 2, top + 62, size, C["text"], True, "center")
                icy = top + 122
                if status == "running":
                    spinner(ctx, x + sw / 2, icy, 20, C["saffron"], t)
                elif status == "pass":
                    check(ctx, x + sw / 2, icy, 24, C["green"], prog(t, since, 0.4))
                elif status == "fail":
                    cross(ctx, x + sw / 2, icy, 24, C["red"], prog(t, since, 0.4))
                else:
                    dot(ctx, x + sw / 2, icy, 8, C["dim"])

            # belt
            by = 770
            fill_rrect(ctx, 40, by, W - 80, 44, 22, C["card2"])
            ctx.save()
            rrect(ctx, 40, by, W - 80, 44, 22)
            ctx.clip()
            set_color(ctx, C["line"])
            off = (t * 90) % 60
            for x in range(-60, W + 60, 60):
                ctx.rectangle(x + off, by + 18, 26, 8)
            ctx.fill()
            ctx.restore()

        # artifact
        deploy = p.deploy_at
        cur = kf_current(p.steps, t)
        failed = cur is not None and cur.status == "fail"
        if deploy is None or t < deploy:
            idx = _artifact_pos(p.steps, t)
            ax = lerp(centers[0], centers[-1], idx / max(n - 1, 1)) if n > 1 else centers[0]
            if idx < 0:
                ax = lerp(-120, centers[0], 1 + idx / 0.7)
            ay = by - 84
            shake = math.sin(t * 50) * 6 * (1 - prog(t, cur.t, 0.5)) if failed else 0
            col = C["red"] if failed else C["saffron"]
            fill_rrect(ctx, ax - 70 + shake, ay, 140, 80, 16, col)
            text(ctx, p.artifact, ax + shake, ay + 52, 34, C["saffron_dark"], True, "center")
        else:
            dp = ease_in_out(prog(t, deploy, 0.7))
            sx = centers[-1]
            ax, ay = lerp(sx, CX, dp), lerp(by - 84, 920, dp)
            with group_alpha(ctx, 1 - prog(t, deploy + 0.55, 0.2)):
                fill_rrect(ctx, ax - 70, ay, 140, 80, 16, C["saffron"])
                text(ctx, p.artifact, ax, ay + 52, 34, C["saffron_dark"], True, "center")

        # servers
        k = p.servers
        sw2, sh2, g2 = 150, 190, 30
        total = k * sw2 + (k - 1) * g2
        sy = 960
        arrow_a = 1.0 if deploy is not None and t >= deploy else 0.35
        if deploy is not None:
            arrow(ctx, CX, by + 70, CX, sy - 24, C["saffron"] if t >= deploy else C["dim"], 5, arrow_a * a_in)
        with group_alpha(ctx, a_in):
            for i in range(k):
                x = CX - total / 2 + i * (sw2 + g2)
                live_t = None if deploy is None else deploy + 0.6 + i * 0.15
                is_live = live_t is not None and t >= live_t
                server(ctx, x, sy, sw2, sh2, C["green"] if is_live else C["dim"], t,
                       glow=1 - prog(t, live_t, 0.8) if is_live else 0, seed=i)
            text(ctx, "production", CX, sy + sh2 + 50, 30, C["muted"], False, "center")
        if deploy is not None:
            ls = pop_scale(t, deploy + 0.7 + k * 0.15, 0.4)
            if ls > 0:
                with scaled(ctx, CX, sy + sh2 + 120, ls):
                    w, _ = pill(ctx, f"   {p.live_label}", CX, sy + sh2 + 120, 34, C["bg1"], C["green"])
                    dot(ctx, CX - w / 2 + 34, sy + sh2 + 120, 9, C["bg1"], 0.6 + 0.4 * math.sin(t * 8))
        if cur is not None and cur.note and (deploy is None or t < deploy + 0.5):
            na = ease_out(prog(t, cur.t, 0.3))
            text(ctx, cur.note, CX, 500, 32, C["muted"], False, "center", na)

    @staticmethod
    def events(sc):
        p = sc.params
        ev, prev_station = [], None
        for s in sorted(p.steps, key=lambda s: s.t):
            if s.station != prev_station:
                ev.append((s.t, "whoosh", {"short": True}))
            if s.status == "pass":
                ev.append((s.t + 0.1, "tick", {}))
            elif s.status == "fail":
                ev.append((s.t, "fail", {}))
            prev_station = s.station
        if p.deploy_at is not None:
            ev.append((p.deploy_at, "whoosh", {}))
            ev.append((p.deploy_at + 0.7 + p.servers * 0.15, "chime", {}))
        return ev


# ============================================================ canary_split

def _row_servers(n, y, w=130, h=150, x0=270, x1=W - MARGIN):
    gap = 14
    total = n * w + (n - 1) * gap
    start = (x0 + x1) / 2 - total / 2
    return [(start + i * (w + gap), y, w, h) for i in range(n)]


@scene("canary_split")
class CanarySplit:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        header(ctx, t, p.kicker, p.title)
        share = kf_smooth(p.timeline, t, "share")
        cur = kf_current(p.timeline, t)
        state = cur.state if cur else "ok"
        rolled_back = any(k.state == "rollback" and k.t <= t for k in p.timeline)
        a_in = ease_out(prog(t, 0.25, 0.5))

        lb = (CX, 540)
        v1 = _row_servers(p.v1_servers, 680)
        v2 = _row_servers(p.v2_servers, 900)

        # traffic particles
        dt, travel = 0.06, 0.9
        k0 = max(0, int((t - travel) / dt))
        for k in range(k0, int(t / dt) + 1):
            born = k * dt
            u = (t - born) / travel
            if not 0 <= u <= 1:
                continue
            sh = kf_smooth(p.timeline, born, "share")
            to_v2 = hash01("c", k) * 100 < sh
            row = v2 if to_v2 else v1
            x, y, w, h = row[int(hash01("s", k) * len(row)) % len(row)]
            end = (x + w / 2, y + 10)
            pt = (lb[0], lb[1] + 50)
            pos = (lerp(pt[0], end[0], ease_in_out(u)), lerp(pt[1], end[1], u))
            col = C["saffron"] if to_v2 else C["blue"]
            if to_v2 and state == "error":
                col = C["red"]
            dot(ctx, pos[0], pos[1], 8, col, a_in * (1 - u * 0.3))

        with group_alpha(ctx, a_in):
            box_label(ctx, p.lb_label, lb[0], lb[1], 440, 100, C["card2"], C["text"], 34, stroke=C["blue"])
            all_v2 = share >= 99.5
            text(ctx, p.v1_label, MARGIN, 680 + 85, 36, C["blue"])
            for i, (x, y, w, h) in enumerate(v1):
                with group_alpha(ctx, 0.35 if all_v2 else 1):
                    server(ctx, x, y, w, h, C["blue"], t, seed=i)
            text(ctx, p.v2_label.split(" ")[0], MARGIN, 900 + 85, 36, C["saffron"])
            if " " in p.v2_label:
                text(ctx, p.v2_label.split(" ", 1)[1], MARGIN, 900 + 122, 24, C["muted"], False)
            err_blink = state == "error" and int(t * 4) % 2 == 0
            for i, (x, y, w, h) in enumerate(v2):
                col = C["red"] if (err_blink or rolled_back) else C["saffron"]
                with group_alpha(ctx, 0.4 if rolled_back else 1):
                    server(ctx, x, y, w, h, col, t, seed=i + 7)
            if state == "error":
                x, y, w, h = v2[-1]
                pill(ctx, "5xx errors", x + w / 2, y - 26, 24, C["text"], C["red"])

            # share bar
            bx, bw, bh, byy = MARGIN, W - 2 * MARGIN, 66, 1120
            fill_rrect(ctx, bx, byy, bw, bh, 33, C["blue"])
            v2w = bw * share / 100
            if v2w > 1:
                ctx.save()
                rrect(ctx, bx, byy, bw, bh, 33)
                ctx.clip()
                set_color(ctx, C["saffron"])
                ctx.rectangle(bx + bw - v2w, byy, v2w, bh)
                ctx.fill()
                ctx.restore()
            text(ctx, f"v1 {100 - share:.0f}%", bx, byy - 18, 32, C["blue"])
            text(ctx, f"v2 {share:.0f}%", bx + bw, byy - 18, 32, C["saffron"], True, "right")

        if rolled_back:
            rb = next(k for k in p.timeline if k.state == "rollback")
            s = pop_scale(t, rb.t, 0.4)
            if s > 0:
                with scaled(ctx, CX, 1235, s):
                    pill(ctx, "ROLLED BACK", CX, 1235, 34, C["text"], C["red"])
        elif share >= 99.5:
            hit = next((k.t for k in sorted(p.timeline, key=lambda k: k.t) if k.share >= 99.5), 0) + 0.6
            s = pop_scale(t, hit, 0.4)
            if s > 0:
                with scaled(ctx, CX, 1235, s):
                    pill(ctx, "100% on v2", CX, 1235, 34, C["bg1"], C["green"])
        if cur is not None and cur.note:
            text(ctx, cur.note, CX, 1305, 32, C["muted"], False, "center", ease_out(prog(t, cur.t, 0.3)))

    @staticmethod
    def events(sc):
        ev, prev = [], None
        for k in sorted(sc.params.timeline, key=lambda k: k.t):
            if prev is not None and k.share != prev.share:
                ev.append((k.t, "whoosh", {"short": True}))
            if k.state == "error" and (prev is None or prev.state != "error"):
                ev.append((k.t, "alarm", {"dur": 0.6}))
            if k.state == "rollback":
                ev.append((k.t, "fail", {}))
            if k.share >= 99.5 and (prev is None or prev.share < 99.5):
                ev.append((k.t + 0.6, "chime", {}))
            prev = k
        return ev


# ============================================================ autoscaling

def _slot_events(p):
    """[(time, slot, on)] from the server counts in the timeline."""
    out, n = [], None
    for k in sorted(p.timeline, key=lambda k: k.t):
        if n is None:
            for i in range(k.servers):
                out.append((-10.0, i, True))
        elif k.servers > n:
            for j, i in enumerate(range(n, k.servers)):
                out.append((k.t + 0.25 + j * 0.18, i, True))
        elif k.servers < n:
            for j, i in enumerate(reversed(range(k.servers, n))):
                out.append((k.t + 0.25 + j * 0.18, i, False))
        n = k.servers
    return out


def _slot_state(evts, i, t):
    st = (False, -10.0)
    for et, slot, on in evts:
        if slot == i and et <= t:
            st = (on, et)
    return st


@scene("autoscaling")
class Autoscaling:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        header(ctx, t, p.kicker, p.title)
        cpu = kf_smooth(p.timeline, t, "cpu")
        cur = kf_current(p.timeline, t)
        a_in = ease_out(prog(t, 0.25, 0.5))
        lb = (CX, 520)
        cols = 3
        rows = math.ceil(p.max_servers / cols)
        sw, sh, gx, gy = 200, 150, 30, 24
        gx0 = CX - (cols * sw + (cols - 1) * gx) / 2
        gy0 = 640
        slots = [(gx0 + (i % cols) * (sw + gx), gy0 + (i // cols) * (sh + gy)) for i in range(p.max_servers)]
        evts = _slot_events(p)
        active = [i for i in range(p.max_servers) if _slot_state(evts, i, t)[0]]
        hot = cpu >= p.threshold
        col = C["green"] if cpu < 60 else lerp_color(C["amber"], C["red"], clamp((cpu - 60) / max(p.threshold - 60, 1)))

        # particles to active servers; rate grows with CPU
        dt, travel = max(0.04, 0.22 - 0.18 * cpu / 100), 0.8
        k0 = max(0, int((t - travel) / dt))
        for k in range(k0, int(t / dt) + 1):
            u = (t - k * dt) / travel
            if not 0 <= u <= 1 or not active:
                continue
            i = active[int(hash01("a", k) * len(active)) % len(active)]
            x, y = slots[i]
            dot(ctx, lerp(lb[0], x + sw / 2, ease_in_out(u)), lerp(lb[1] + 50, y + 10, u), 8, C["blue"], a_in * 0.9)

        with group_alpha(ctx, a_in):
            box_label(ctx, p.lb_label, lb[0], lb[1], 440, 100, C["card2"], C["text"], 34, stroke=C["blue"])
            for i, (x, y) in enumerate(slots):
                on, since = _slot_state(evts, i, t)
                if on:
                    s = pop_scale(t, since, 0.4) if since > 0 else 1
                    with scaled(ctx, x + sw / 2, y + sh / 2, s):
                        server(ctx, x, y, sw, sh, col, t, seed=i, glow=(1 - prog(t, since, 0.8)) if since > 0 else 0)
                else:
                    fade = 1 - prog(t, since, 0.4) if since > 0 else 0
                    if fade > 0:
                        with group_alpha(ctx, fade):
                            server(ctx, x, y, sw, sh, C["dim"], t, seed=i)
                    rrect(ctx, x, y, sw, sh, 16)
                    ctx.set_dash([14, 10])
                    ctx.set_line_width(3)
                    set_color(ctx, C["line"], 1 - fade)
                    ctx.stroke()
                    ctx.set_dash([])

            # CPU meter
            my = gy0 + rows * (sh + gy) + 50
            text(ctx, "CPU", MARGIN, my - 16, 32, C["muted"])
            text(ctx, f"{cpu:.0f}%", W - MARGIN, my - 16, 40, col, True, "right")
            if hot:
                fill_rrect(ctx, MARGIN - 6, my - 6, W - 2 * MARGIN + 12, 68, 34, C["red"],
                           0.25 + 0.25 * math.sin(t * 10))
            fill_rrect(ctx, MARGIN, my, W - 2 * MARGIN, 56, 28, C["card2"])
            fw = (W - 2 * MARGIN) * cpu / 100
            if fw > 2:
                fill_rrect(ctx, MARGIN, my, max(fw, 56), 56, 28, col)
            tx = MARGIN + (W - 2 * MARGIN) * p.threshold / 100
            set_color(ctx, C["text"], 0.6)
            ctx.rectangle(tx - 2, my - 10, 4, 76)
            ctx.fill()
            text(ctx, f"{len(active)}/{p.max_servers} servers", CX, my - 16, 30, C["text"], False, "center")
            if hot:
                pill(ctx, "SCALE OUT!", CX, my + 115, 32, C["text"], C["red"])
            elif cur is not None and cur.note:
                text(ctx, cur.note, CX, my + 125, 32, C["muted"], False, "center", ease_out(prog(t, cur.t, 0.3)))

    @staticmethod
    def events(sc):
        p = sc.params
        ev, prev = [], None
        for k in sorted(p.timeline, key=lambda k: k.t):
            if prev is not None:
                ev.append((k.t, "whoosh", {"short": True}))
                if k.cpu >= p.threshold > prev.cpu:
                    ev.append((max(0.0, k.t - 1.0), "riser", {"dur": min(1.0, k.t)}))
                    ev.append((k.t + 0.3, "alarm", {}))
                elif k.cpu < p.threshold <= prev.cpu:
                    ev.append((k.t + 0.4, "chime", {"soft": True}))
            prev = k
        for et, _slot, on in _slot_events(p):
            if on and et >= 0:
                ev.append((et, "pop", {}))
        return ev


# ============================================================ info_steps

def _info_times(sc):
    p = sc.params
    n = len(p.steps)
    interval = max(0.6, (sc.duration - 1.8) / n)
    return [s.at if s.at is not None else 0.8 + i * interval for i, s in enumerate(p.steps)]


@scene("info_steps")
class InfoSteps:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        y = header(ctx, t, p.kicker, p.title) + 20
        times = _info_times(sc)
        x, w = MARGIN, W - 2 * MARGIN
        for i, st in enumerate(p.steps):
            tw = w - 150
            th = block_height(ctx, st.text, 40, tw)
            h = th + 56
            at = times[i]
            a = ease_out(prog(t, at, 0.4))
            if a > 0:
                dx = (1 - a) * 80
                with group_alpha(ctx, a):
                    fill_rrect(ctx, x + dx, y, w, h, 24, C["card"])
                    cy = y + h / 2
                    done = p.check and t >= at + 0.5
                    if done:
                        check(ctx, x + dx + 60, cy, 30, C["green"], prog(t, at + 0.5, 0.4))
                    else:
                        dot(ctx, x + dx + 60, cy, 30, C["saffron"])
                        if p.numbered:
                            text(ctx, str(i + 1), x + dx + 60, cy + 13, 34, C["saffron_dark"], True, "center")
                    text_block(ctx, st.text, x + dx + 120, y + 28 + 40 * 0.85, 40, tw, C["text"])
            y += h + 22

    @staticmethod
    def events(sc):
        ev = []
        for at in _info_times(sc):
            ev.append((at, "whoosh", {"short": True}))
            if sc.params.check:
                ev.append((at + 0.5, "tick", {}))
        return ev


# ============================================================ outro

def _outro_times(p):
    pts = [0.5 + i * 0.5 for i in range(len(p.points))]
    teaser = (pts[-1] if pts else 0.5) + 0.7
    return pts, teaser


@scene("outro")
class Outro:
    @staticmethod
    def draw(ctx, sc, t, sb):
        p = sc.params
        pts, teaser = _outro_times(p)
        y = header(ctx, t, "RECAP", p.recap_title if p.recap_title != "Recap" else None) + 30
        for i, s in enumerate(p.points):
            a = ease_out(prog(t, pts[i], 0.35))
            if a <= 0:
                continue
            with group_alpha(ctx, a):
                check(ctx, MARGIN + 30, y + 2, 26, C["green"], prog(t, pts[i] + 0.1, 0.4))
                h = text_block(ctx, s, MARGIN + 80 + (1 - a) * 40, y + 16, 42, W - 2 * MARGIN - 80, C["text"])
            y += max(h, 60) + 26
        if p.next_text:
            a = ease_out(prog(t, teaser, 0.5))
            top = max(y + 40, 960) + (1 - a) * 60
            with group_alpha(ctx, a):
                th = block_height(ctx, p.next_text, 46, W - 2 * MARGIN - 80)
                fill_rrect(ctx, MARGIN, top, W - 2 * MARGIN, th + 130, 30, C["card"], 1, stroke=C["saffron"], stroke_w=4)
                pill(ctx, f"{p.next_title or 'Next'} ›", MARGIN + 40, top + 50, 26, align="left")
                text_block(ctx, p.next_text, MARGIN + 40, top + 128, 46, W - 2 * MARGIN - 80, C["text"])
        handle = p.handle or sb.handle
        if handle:
            hs = pop_scale(t, teaser + 0.5, 0.4)
            if hs > 0:
                with scaled(ctx, CX, 1290, hs):
                    pill(ctx, f"Follow {handle}", CX, 1290, 32, C["text"], C["card2"])

    @staticmethod
    def events(sc):
        p = sc.params
        pts, teaser = _outro_times(p)
        ev = [(x + 0.1, "tick", {}) for x in pts]
        if p.next_text:
            ev.append((teaser, "whoosh", {}))
        if p.handle:
            ev.append((teaser + 0.5, "pop", {}))
        return ev
