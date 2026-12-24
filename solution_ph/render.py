"""3Blue1Brown-style 1080p mathematical animation renderer for solution_ph."""

import functools
import json
import math
import os
import re
import subprocess
import sys
import wave
from PIL import Image, ImageColor, ImageDraw, ImageFont

import chem_model as cm
import tex_engine as tex

os.environ.setdefault(
    "NODE_PATH",
    os.path.expanduser("~/video/equivalent_source/tex_tools/node_modules"),
)

# 3Blue1Brown-inspired dark palette (matching self_induction)
BG = "#030508"
GRID = "#182332"
SEP = "#20303E"
B = "#58C4DD"   # cyan (primary curve / H+)
Y = "#FFDC59"   # gold (water / lower shift / highlight)
R = "#FF6B73"   # coral red (denominator drop / upper shift / HCl)
G = "#82D897"   # mint green (safe / ampholyte / exact)
P = "#C490FF"   # violet (buffer / distribution)
O = "#FF9F5A"   # warm orange (double hydrolysis / NH4F)
W = "#F1F5FA"   # crisp white
M = "#96A6BA"   # muted slate

# Right-panel step-by-step LaTeX formulas per chapter (1..10)
FORMS = [
    # 01: Unified principle
    [
        (r"\mathrm{pH} = -\lg h,\quad h = [\mathrm{H}^+]", W),
        (r"\Delta\mathrm{pH} \approx -0.434\,\frac{\Delta h}{h}", B),
        (r"\left|\frac{\Delta h}{h}\right| \le 5\% \iff |\Delta\mathrm{pH}| \le 0.02", G),
        (r"f(h)=h \text{ (递增)} \;=\; g(h) \text{ (递减)}", W),
        (r"g_{\rm approx} < g \;\Rightarrow\; h\downarrow,\; \mathrm{pH}\uparrow", Y),
        (r"g_{\rm approx} > g \;\Rightarrow\; h\uparrow,\; \mathrm{pH}\downarrow", R),
    ],
    # 02: Dilute strong acid HCl
    [
        (r"h = c + [\mathrm{OH}^-] = c + \frac{K_w}{h}", W),
        (r"h^2 - ch - K_w = 0", B),
        (r"h = \frac{c + \sqrt{c^2 + 4K_w}}{2}", B),
        (r"\text{省 }+\frac{K_w}{h} \;\Rightarrow\; h\downarrow,\; \mathrm{pH}\uparrow", Y),
        (r"c=10^{-7}:\; h = \frac{1+\sqrt5}{2}\times10^{-7}\;(\mathrm{pH}=6.79)", G),
        (r"\frac{K_w}{c^2}\le 5\% \iff c \ge \sqrt{20K_w}\approx 4.5\times10^{-7}", R),
    ],
    # 03: Weak acid HA
    [
        (r"[\mathrm{HA}]:[\mathrm{A}^-]=h:K_a \;\Rightarrow\; \delta_1=\frac{K_a}{h+K_a}", P),
        (r"h = \frac{cK_a}{h+K_a} + \frac{K_w}{h}", W),
        (r"\text{① 省 }+\frac{K_w}{h}:\; h\downarrow,\;\mathrm{pH}\uparrow\;\;(cK_a\ge 20K_w)", Y),
        (r"\text{水不可省}:\; h = \sqrt{cK_a + K_w}", G),
        (r"\text{② 省分母 }+K_a:\; h\uparrow,\;\mathrm{pH}\downarrow\;\;(c/K_a\ge 400)", R),
        (r"\text{最简式}:\; h = \sqrt{cK_a}", B),
    ],
    # 04: Error phase diagram, weak base, single hydrolysis
    [
        (r"\mathrm{p}c + \mathrm{p}K_a \le 12.7 \iff cK_a \ge 20K_w", Y),
        (r"\mathrm{p}K_a - \mathrm{p}c \ge 2.6 \iff c/K_a \ge 400", R),
        (r"\text{弱碱对偶}:\; [\mathrm{OH}^-] = \frac{cK_b}{[\mathrm{OH}^-]+K_b} + \frac{K_w}{[\mathrm{OH}^-]}", B),
        (r"\text{省水}\Rightarrow\mathrm{pH}\downarrow,\quad \text{省 }K_b\Rightarrow\mathrm{pH}\uparrow", W),
        (r"\mathrm{NaA}:\; K_h = \frac{K_w}{K_a},\quad \mathrm{NH_4Cl}:\; K_h = \frac{K_w}{K_b}", G),
        (r"0.10\,\mathrm{M}\ \mathrm{NaAc}:\; [\mathrm{OH}^-]=\sqrt{cK_h}\Rightarrow \mathrm{pH}=8.88", P),
    ],
    # 05: Buffer HA / NaA
    [
        (r"\delta \equiv h - [\mathrm{OH}^-] = h - \frac{K_w}{h}", W),
        (r"[\mathrm{HA}] = c_a - \delta,\quad [\mathrm{A}^-] = c_b + \delta", B),
        (r"h = K_a\,\frac{c_a - \delta}{c_b + \delta} \;\longrightarrow\; h_0 = K_a\frac{c_a}{c_b}", W),
        (r"\mathrm{pH}<7\;(\delta>0):\; \text{省 }\delta\Rightarrow h_0\uparrow,\;\mathrm{pH}_0\downarrow", R),
        (r"\mathrm{pH}>7\;(\delta<0):\; \text{省 }\delta\Rightarrow h_0\downarrow,\;\mathrm{pH}_0\uparrow", Y),
        (r"\text{条件}:\; \frac{|\delta|}{c_a} + \frac{|\delta|}{c_b} \le 5\%", G),
    ],
    # 06: Diprotic weak acid H2A
    [
        (r"[\mathrm{H_2A}]:[\mathrm{HA}^-]:[\mathrm{A}^{2-}] = h^2 : K_{a1}h : K_{a1}K_{a2}", P),
        (r"h = c\,\frac{K_{a1}h + 2K_{a1}K_{a2}}{h^2 + K_{a1}h + K_{a1}K_{a2}} + \frac{K_w}{h}", W),
        (r"g - g_1 = \frac{cK_{a1}K_{a2}(2h+K_{a1})}{(h+K_{a1})D} > 0", Y),
        (r"\text{省二级电离}\;\Rightarrow\; h\downarrow,\; \mathrm{pH}\uparrow", Y),
        (r"\Delta h = \frac{\Delta g}{F'(h_1)} \approx K_{a2}", B),
        (r"\frac{\Delta h}{h_1}\le 5\% \iff h_1 \ge 20K_{a2}", G),
    ],
    # 07: Ampholyte NaHA
    [
        (r"h + [\mathrm{H_2A}] = [\mathrm{A}^{2-}] + [\mathrm{OH}^-]", W),
        (r"h = \sqrt{\frac{K_{a1}(K_{a2}[\mathrm{HA}^-] + K_w)}{K_{a1} + [\mathrm{HA}^-]}}", B),
        (r"\text{① }[\mathrm{HA}^-]\approx c:\; h = \sqrt{\frac{K_{a1}(K_{a2}c + K_w)}{K_{a1} + c}}", P),
        (r"\text{② 省 }+K_w:\; h\downarrow,\;\mathrm{pH}\uparrow\;\;(cK_{a2}\ge 20K_w)", Y),
        (r"\text{③ 省 }+K_{a1}:\; h\uparrow,\;\mathrm{pH}\downarrow\;\;(c\ge 20K_{a1})", R),
        (r"h = \sqrt{K_{a1}K_{a2}} \iff \mathrm{pH} = \frac{\mathrm{p}K_{a1}+\mathrm{p}K_{a2}}{2}", G),
    ],
    # 08: Double hydrolysis NH4A
    [
        (r"h + [\mathrm{HA}] = [\mathrm{NH_3}] + [\mathrm{OH}^-]", W),
        (r"h = \sqrt{\frac{K_a K_w\,(1 + [\mathrm{NH_4^+}]/K_b)}{K_a + [\mathrm{A}^-]}}", B),
        (r"[\mathrm{NH_4^+}]\approx[\mathrm{A}^-]=c'\;\;(\text{1:1 约消！})", P),
        (r"\text{省 }+1:\; h\downarrow,\;\mathrm{pH}\uparrow\;\;(c'\ge 20K_b)", Y),
        (r"\text{省 }+K_a:\; h\uparrow,\;\mathrm{pH}\downarrow\;\;(c'\ge 20K_a)", R),
        (r"h = \sqrt{\frac{K_a K_w}{K_b}} \iff \mathrm{pH} = 7 + \frac{\mathrm{p}K_a-\mathrm{p}K_b}{2}", G),
    ],
    # 09: Dilution map
    [
        (r"\mathrm{HCl}:\; \text{斜率 }1 \;\to\; \mathrm{pH}=7", R),
        (r"\mathrm{HAc}:\; \text{斜率 }\tfrac{1}{2} \;\to\; 1 \;\to\; 7", B),
        (r"\text{缓冲}:\; \mathrm{pH}\approx\mathrm{p}K_a \;\to\; 7", P),
        (r"\mathrm{NaHCO_3}:\; 8.34 \;\to\; 7\;\;(cK_{a2}\lesssim 20K_w)", G),
        (r"\mathrm{NH_4F}:\; 6.21 \;\to\; 7\;\;(c\lesssim 20K_a)", O),
        (r"\lim_{c\to 0}\,\mathrm{pH}(c) = 7.00\;\;(\text{一切曲线的终点})", Y),
    ],
    # 10: Three-step mathematical loop (narrower right panel)
    [
        (r"\text{① 写精确守恒}", B),
        (r"f(h)=h \;=\; g(h)", W),
        (r"\text{② 判偏差方向}", Y),
        (r"\text{分子省正项}\Rightarrow h\downarrow\;\mathrm{pH}\uparrow", Y),
        (r"\text{分母省正项}\Rightarrow h\uparrow\;\mathrm{pH}\downarrow", R),
        (r"\text{③ 查 }5\%\text{ 门槛}\;(|\Delta\mathrm{pH}|\le 0.02)", G),
    ],
]

# Cue index at which each right-panel formula appears
STARTS = [
    [2, 5, 6, 7, 7, 7],
    [1, 1, 2, 3, 5, 7],
    [0, 2, 4, 5, 7, 3],
    [0, 1, 4, 5, 6, 7],
    [2, 2, 3, 5, 7, 8],
    [0, 2, 4, 5, 6, 8],
    [1, 3, 4, 5, 7, 0],
    [1, 2, 3, 5, 6, 7],
    [2, 3, 5, 5, 6, 7],
    [1, 1, 2, 2, 2, 3],
]


def precompile_forms():
    for ci, flist in enumerate(FORMS):
        sz = 36 if ci in (6, 7) else 38 if ci == 9 else 42
        for formula, col in flist:
            tex.register_tex(formula, sz, ImageColor.getrgb(col), display=True, scale=1)
    tex.flush_tex()


@functools.lru_cache(None)
def font(size):
    return ImageFont.truetype("/system/fonts/NotoSansCJK-Regular.ttc", size, index=2)


@functools.lru_cache(None)
def _notdef_sig(size):
    m = font(size).getmask("\u0378")
    return m.size, bytes(m)


@functools.lru_cache(4096)
def _verify_char(ch, size):
    if ch.isspace():
        return
    m = font(size).getmask(ch)
    nd_sz, nd_b = _notdef_sig(size)
    if m.size == (0, 0) or (m.size == nd_sz and bytes(m) == nd_b):
        raise ValueError(f"Missing glyph in NotoSansCJK for {ch!r} (U+{ord(ch):04X}) — wrap it in $...$ LaTeX!")


@functools.lru_cache(4096)
def label(s, n, c):
    for ch in s:
        _verify_char(ch, n)
    f = font(n)
    w = math.ceil(f.getlength(s)) + 16
    a = Image.new("RGBA", (max(2, w), n * 2), (0, 0, 0, 0))
    ImageDraw.Draw(a).text((8, n), s, font=f, fill=c, anchor="lm")
    return a


def txt(x, y, s, n=32, c=W, anchor="mm", max_w=1780):
    s = str(s)
    if "$" in s:
        draw_rich(x, y, s, n, c, max_w=max_w, anchor=anchor)
        return
    a = label(s, n, c)
    if anchor == "lm":
        ox = 8
    elif anchor == "rm":
        ox = a.width - 8
    else:
        ox = a.width / 2
    im.paste(a, (int(round(x - ox)), int(round(y - a.height / 2))), a)


_MATH_SPLIT = re.compile(r"(\$[^$]+\$)")


def split_math(s):
    parts = []
    for tok in _MATH_SPLIT.split(str(s)):
        if not tok:
            continue
        if tok.startswith("$") and tok.endswith("$") and len(tok) > 2:
            parts.append(("math", tok[1:-1]))
        else:
            parts.append(("text", tok))
    return parts


def precompile_rich_texts(texts, sizes=(42, 48), colors=(W,)):
    for c in colors:
        rgb = ImageColor.getrgb(c)
        for sz in sizes:
            for s in texts:
                for kind, val in split_math(s):
                    if kind == "math":
                        tex.register_tex(val, size=sz * 1.02, color=rgb, display=False, scale=1)
    tex.flush_tex()


@functools.lru_cache(2048)
def rich_text_img(s, n=42, c=W, max_w=1780):
    parts = split_math(s)
    rgb = ImageColor.getrgb(c)
    f = font(n)
    ascent, descent = f.getmetrics()
    pad_math = max(3, round(n * 0.10))
    items = []
    total_w = 0.0
    max_above = float(ascent)
    max_below = float(descent)
    for kind, val in parts:
        if kind == "text":
            for ch in val:
                _verify_char(ch, n)
            w = f.getlength(val)
            items.append(("text", val, w, 0.0))
            total_w += w
        else:
            pic, base = tex.tex_img_with_baseline(val, size=n * 1.02, color=rgb, display=False, scale=1)
            items.append(("math", pic, pic.width + 2 * pad_math, base))
            total_w += pic.width + 2 * pad_math
            max_above = max(max_above, base)
            max_below = max(max_below, pic.height - base)
    w_px = max(2, math.ceil(total_w) + 16)
    h_px = max(2, math.ceil(max_above + max_below) + 10)
    baseline_y = math.ceil(max_above) + 5
    canvas = Image.new("RGBA", (w_px, h_px), (0, 0, 0, 0))
    dr = ImageDraw.Draw(canvas)
    cur_x = 8.0
    for kind, val, seg_w, base in items:
        if kind == "text":
            dr.text((cur_x, baseline_y), val, font=f, fill=c, anchor="ls")
        else:
            y_top = int(round(baseline_y - base))
            canvas.alpha_composite(val, (int(round(cur_x + pad_math)), y_top))
        cur_x += seg_w
    if canvas.width > max_w:
        scale = max_w / canvas.width
        canvas = canvas.resize((max_w, max(2, round(canvas.height * scale))), Image.Resampling.LANCZOS)
    return canvas


def draw_rich(x, y, s, n=42, c=W, max_w=1780, anchor="mm"):
    img = rich_text_img(str(s), n, c, max_w)
    ox = 8 if anchor == "lm" else (img.width - 8) if anchor == "rm" else img.width / 2
    im.paste(img, (int(round(x - ox)), int(round(y - img.height / 2))), img)


def _extract_brace_arg(s, pos):
    assert s[pos] == "{", (s, pos)
    depth = 0
    for i in range(pos, len(s)):
        if s[i] == "{":
            depth += 1
        elif s[i] == "}":
            depth -= 1
            if depth == 0:
                return s[pos + 1 : i], i + 1
    raise ValueError(f"Unclosed brace in {s}")


def _replace_cmd_1(s, cmd, fn):
    out = []
    i = 0
    while i < len(s):
        if s.startswith(cmd + "{", i):
            arg, nxt = _extract_brace_arg(s, i + len(cmd))
            out.append(fn(_replace_cmd_1(arg, cmd, fn)))
            i = nxt
        else:
            out.append(s[i])
            i += 1
    return "".join(out)


def _replace_frac(s):
    out = []
    i = 0
    while i < len(s):
        if s.startswith(r"\frac{", i):
            num, p1 = _extract_brace_arg(s, i + 5)
            den, p2 = _extract_brace_arg(s, p1)
            num = _replace_frac(num)
            den = _replace_frac(den)
            n_s = f"({num})" if any(ch in num for ch in "+- ") else num
            d_s = f"({den})" if any(ch in den for ch in "+- ") else den
            out.append(f"{n_s}/{d_s}")
            i = p2
        else:
            out.append(s[i])
            i += 1
    return "".join(out)


def srt_text(s):
    def conv_math(m):
        t = m.group(1)
        t = _replace_frac(t)
        t = _replace_cmd_1(t, r"\sqrt", lambda a: f"√({a})" if len(a) > 1 else f"√{a}")
        t = _replace_cmd_1(t, r"\mathrm", lambda a: a)
        t = _replace_cmd_1(t, r"\text", lambda a: a)
        t = t.replace(r"^\circ", "°")
        t = t.replace(r"\implies", "⇒")
        t = t.replace(r"\Rightarrow", "⇒")
        t = t.replace(r"\iff", "⇔")
        t = t.replace(r"\to", "→")
        t = t.replace(r"\approx", "≈")
        t = t.replace(r"\neq", "≠")
        t = t.replace(r"\gg", "≫")
        t = t.replace(r"\ll", "≪")
        t = t.replace(r"\le", "≤")
        t = t.replace(r"\ge", "≥")
        t = t.replace(r"\times", "×")
        t = t.replace(r"\sim", "~")
        t = t.replace(r"\lg", "lg")
        t = t.replace(r"\Delta", "Δ")
        t = t.replace(r"\delta", "δ")
        t = t.replace(r"\alpha", "α")
        t = t.replace(r"\,", " ")
        t = t.replace(r"\;", " ")
        t = t.replace(r"\ ", " ")
        t = t.replace(r"\%", "%")
        t = re.sub(
            r"\^\{([^}]+)\}",
            lambda mm: "^(" + mm.group(1) + ")" if len(mm.group(1)) > 1 and mm.group(1) not in ("2-",) else "^" + mm.group(1),
            t,
        )
        t = re.sub(r"_\{([^}]+)\}", r"_\1", t)
        t = t.replace("^2", "²").replace("^+", "⁺").replace("^-", "⁻")
        t = t.replace("{", "").replace("}", "")
        t = re.sub(r"\s+", " ", t).strip()
        return t

    out = re.sub(r"\$([^$]+)\$", conv_math, str(s))
    assert "$" not in out and "\\" not in out, f"Unconverted LaTeX in SRT: {out}"
    return out


# Drawing primitives
def line(pts, c=W, w=4):
    if len(pts) >= 2:
        d.line(pts, fill=c, width=w, joint="curve")


def dashed_line(pts, c=W, w=3, dash=14, gap=10):
    if len(pts) < 2:
        return
    acc = 0.0
    drawing = True
    seg = dash
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        dx, dy = x1 - x0, y1 - y0
        dist = math.hypot(dx, dy)
        if dist < 1e-6:
            continue
        ux, uy = dx / dist, dy / dist
        pos = 0.0
        while pos < dist:
            step = min(seg - acc, dist - pos)
            if drawing:
                d.line(
                    [(x0 + ux * pos, y0 + uy * pos), (x0 + ux * (pos + step), y0 + uy * (pos + step))],
                    fill=c,
                    width=w,
                )
            pos += step
            acc += step
            if acc >= seg - 1e-6:
                acc = 0.0
                drawing = not drawing
                seg = dash if drawing else gap


def dot(x, y, c, r=8):
    d.ellipse((x - r, y - r, x + r, y + r), fill=c)


def ring(x, y, c, r=12, w=3):
    d.ellipse((x - r, y - r, x + r, y + r), outline=c, width=w)


def arrow(x0, y0, x1, y1, c=Y, w=4, head=14):
    line([(x0, y0), (x1, y1)], c, w)
    ang = math.atan2(y1 - y0, x1 - x0)
    a1, a2 = ang + 2.65, ang - 2.65
    d.polygon(
        [
            (x1, y1),
            (x1 + head * math.cos(a1), y1 + head * math.sin(a1)),
            (x1 + head * math.cos(a2), y1 + head * math.sin(a2)),
        ],
        fill=c,
    )


def clamp01(x):
    return 0.0 if x < 0.0 else 1.0 if x > 1.0 else x


def ease(x):
    x = clamp01(x)
    return x * x * (3.0 - 2.0 * x)


def draw_axes(x0, y0, x1, y1, xticks, yticks, xlabel="", ylabel=""):
    for gx, lab in xticks:
        line([(gx, y0), (gx, y1)], GRID, 2)
        if lab != "":
            txt(gx, y1 + 26, lab, 22, M)
    for gy, lab in yticks:
        line([(x0, gy), (x1, gy)], GRID, 2)
        if lab != "":
            txt(x0 - 16, gy, lab, 22, M, anchor="rm")
    line([(x0, y0 - 10), (x0, y1), (x1 + 16, y1)], M, 3)
    if xlabel:
        txt(x1 + 12, y1 + 58, xlabel, 23, M, anchor="rm")
    if ylabel:
        txt(x0 - 10, y0 - 24, ylabel, 21, M, anchor="lm")


# --- Precomputed heavy visuals (computed once per process) ---
@functools.lru_cache(1)
def phase_diagram_img():
    """Real numerical 2D (pKa, pc) error map for monoprotic weak acid HA."""
    W_PX, H_PX = 820, 520
    img = Image.new("RGB", (W_PX, H_PX), "#070B12")
    px = img.load()
    step = 4
    for iy in range(0, H_PX, step):
        pc = (iy + step / 2) / H_PX * 9.0
        c = 10.0 ** (-pc)
        for ix in range(0, W_PX, step):
            pka = 1.0 + (ix + step / 2) / W_PX * 11.0
            ka = 10.0 ** (-pka)
            h_ex = cm.exact_weak_acid(c, ka)
            h_ap = cm.simple_weak_acid(c, ka)
            dpH = cm.ph_of(h_ap) - cm.ph_of(h_ex)
            ad = abs(dpH)
            if ad <= 0.02:
                col = (14, 48, 42)
            elif dpH < 0:
                t = min(1.0, (ad - 0.02) / 0.35)
                col = (int(28 + 85 * t), int(18 + 14 * t), int(26 + 16 * t))
            else:
                t = min(1.0, (ad - 0.02) / 0.35)
                col = (int(34 + 78 * t), int(30 + 58 * t), int(16 + 10 * t))
            for dy in range(min(step, H_PX - iy)):
                for dx in range(min(step, W_PX - ix)):
                    px[ix + dx, iy + dy] = col
    return img


@functools.lru_cache(1)
def dilution_map_data():
    """Precompute exact & approx pH(pc) curves for 5 systems on pc in [0, 9]."""
    N = 220
    pcs = [9.0 * i / (N - 1) for i in range(N)]
    Ka_hac = 1.75e-5
    Ka1_c, Ka2_c = 4.5e-7, 4.7e-11
    Ka_hf, Kb_nh3 = 6.8e-4, 1.75e-5
    data = {k: [] for k in ("hcl", "hcl_a", "hac", "hac_a", "buf", "buf_a", "nahco3", "nahco3_a", "nh4f", "nh4f_a")}
    for pc in pcs:
        c = 10.0 ** (-pc)
        data["hcl"].append(cm.ph_of(cm.exact_strong_acid(c)))
        data["hcl_a"].append(pc)
        data["hac"].append(cm.ph_of(cm.exact_weak_acid(c, Ka_hac)))
        data["hac_a"].append(cm.ph_of(cm.simple_weak_acid(c, Ka_hac)))
        data["buf"].append(cm.ph_of(cm.exact_buffer(c, c, Ka_hac)))
        data["buf_a"].append(-math.log10(Ka_hac))
        data["nahco3"].append(cm.ph_of(cm.exact_ampholyte(c, Ka1_c, Ka2_c)))
        data["nahco3_a"].append(0.5 * (-math.log10(Ka1_c) - math.log10(Ka2_c)))
        data["nh4f"].append(cm.ph_of(cm.exact_double_hydrolysis(c, Ka_hf, Kb_nh3)))
        data["nh4f_a"].append(cm.ph_of(cm.simple_double_hydrolysis(Ka_hf, Kb_nh3)))
    return pcs, data


@functools.lru_cache(1)
def buffer_bias_data():
    pcs = [1.0 + 4.5 * i / 120 for i in range(121)]
    Ka_hf = 6.8e-4
    Ka_hcn = 6.2e-10
    hf_ex = [cm.ph_of(cm.exact_buffer(10.0 ** (-pc), 10.0 ** (-pc), Ka_hf)) for pc in pcs]
    hcn_ex = [cm.ph_of(cm.exact_buffer(10.0 ** (-pc), 10.0 ** (-pc), Ka_hcn)) for pc in pcs]
    return pcs, hf_ex, hcn_ex


@functools.lru_cache(1)
def double_hydrolysis_data():
    pcs = [1.0 + 4.5 * i / 120 for i in range(121)]
    Ka_cn, Ka_f, Ka_ac, Kb = 6.2e-10, 6.8e-4, 1.75e-5, 1.75e-5
    cn = [cm.ph_of(cm.exact_double_hydrolysis(10.0 ** (-pc), Ka_cn, Kb)) for pc in pcs]
    ac = [cm.ph_of(cm.exact_double_hydrolysis(10.0 ** (-pc), Ka_ac, Kb)) for pc in pcs]
    fl = [cm.ph_of(cm.exact_double_hydrolysis(10.0 ** (-pc), Ka_f, Kb)) for pc in pcs]
    return pcs, cn, ac, fl


# --- Per-chapter Left-Panel Visual Renderers (all non-ASCII math wrapped in $...$) ---

def draw_scene_01(q, now, cue):
    x0, y0, x1, y1 = 150, 245, 970, 745
    X = lambda h: x0 + (h / 3.0) * (x1 - x0)
    Y_ = lambda v: y1 - (v / 3.0) * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), f"{v:.1f}" if v > 0 else "0") for v in (0, 1, 2, 3)],
        [(Y_(v), f"{v:.1f}" if v > 0 else "") for v in (0, 1, 2, 3)],
        xlabel=r"$h = [\mathrm{H}^+]$（相对标度）",
        ylabel="方程两侧值",
    )

    g_exact = lambda h: 2.3 / (h + 0.55) + 0.28 / h
    g_low = lambda h: 2.3 / (h + 0.55)
    g_high = lambda h: 2.3 / h + 0.28 / h

    def root_of(fn):
        a, b = 0.2, 2.9
        for _ in range(50):
            m = 0.5 * (a + b)
            if m - fn(m) < 0:
                a = m
            else:
                b = m
        return 0.5 * (a + b)

    h_ex = root_of(g_exact)
    h_lo = root_of(g_low)
    h_hi = root_of(g_high)

    prog = ease(min(1.0, q * 3.2))
    h_max = 0.12 + 2.88 * prog
    line([(X(0), Y_(0)), (X(h_max), Y_(h_max))], B, 5)
    txt(X(2.42), Y_(2.75), r"$f(h) = h$（严格递增）", 24, B)

    pts_ex = [(X(h), Y_(g_exact(h))) for h in [0.22 + (h_max - 0.22) * k / 120 for k in range(121)] if g_exact(h) <= 3.05]
    line(pts_ex, W, 5)
    if prog > 0.6:
        line([(X(h_ex), Y_(h_ex)), (X(h_ex), y1)], "#566173", 2)
        dot(X(h_ex), Y_(h_ex), W, 9)
        txt(X(h_ex), y1 + 58, r"精确根 $h^*$", 24, W)

    p_lo = ease((now - cue(4)) / 4.0) if now >= cue(4) else 0.0
    if p_lo > 0.02:
        pts_lo = [(X(h), Y_(g_exact(h) * (1 - p_lo) + g_low(h) * p_lo)) for h in [0.22 + 2.75 * k / 120 for k in range(121)] if (g_exact(h) * (1 - p_lo) + g_low(h) * p_lo) <= 3.05]
        dashed_line(pts_lo, Y, 4)
        h_cur = h_ex * (1 - p_lo) + h_lo * p_lo
        line([(X(h_cur), Y_(h_cur)), (X(h_cur), y1)], Y, 2)
        dot(X(h_cur), Y_(h_cur), Y, 9)
        if p_lo > 0.65:
            arrow(X(h_ex) - 6, y1 - 36, X(h_lo) + 8, y1 - 36, Y, 4, 12)
            txt(X(h_lo) - 58, Y_(h_lo) + 46, "下移 → 根左移", 23, Y)
            txt(X(h_lo) - 58, Y_(h_lo) + 78, r"$h$ 偏小 · pH 偏大", 22, Y)

    p_hi = ease((now - cue(6)) / 3.5) if now >= cue(6) else 0.0
    if p_hi > 0.02:
        pts_hi = [(X(h), Y_(g_exact(h) * (1 - p_hi) + g_high(h) * p_hi)) for h in [0.85 + 2.12 * k / 120 for k in range(121)] if (g_exact(h) * (1 - p_hi) + g_high(h) * p_hi) <= 3.05]
        dashed_line(pts_hi, R, 4)
        h_cur2 = h_ex * (1 - p_hi) + h_hi * p_hi
        line([(X(h_cur2), Y_(h_cur2)), (X(h_cur2), y1)], R, 2)
        dot(X(h_cur2), Y_(h_cur2), R, 9)
        if p_hi > 0.65:
            arrow(X(h_ex) + 6, y1 - 36, X(h_hi) - 8, y1 - 36, R, 4, 12)
            txt(X(h_hi) + 52, Y_(h_hi) - 56, "上移 → 根右移", 23, R)
            txt(X(h_hi) + 52, Y_(h_hi) - 24, r"$h$ 偏大 · pH 偏小", 22, R)

    txt(560, 175, r"单调交点定理：曲线上下移动 $\iff$ 根左右移动", 28, B)
    txt(560, 855, r"递增直线 $y = h$ 与递减曲线 $y = g(h)$ 有唯一正交点", 25, M)


def draw_scene_02(q, now, cue):
    x0, y0, x1, y1 = 150, 245, 970, 745
    X = lambda pc: x0 + (pc - 5.0) / 3.5 * (x1 - x0)
    Y_ = lambda ph: y1 - (ph - 5.0) / 3.5 * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), f"{v:.1f}") for v in (5.0, 6.0, 7.0, 8.0)],
        [(Y_(v), f"{v:.1f}") for v in (5.0, 6.0, 7.0, 8.0)],
        xlabel=r"$\mathrm{p}c = -\lg c$（越往右越稀）",
        ylabel="pH",
    )

    dashed_line([(x0, Y_(7.0)), (x1, Y_(7.0))], "#4A5A6E", 2, 10, 8)
    txt(x0 + 18, Y_(7.0) - 20, "纯水 pH = 7.00", 21, M, anchor="lm")

    pc_thr = -math.log10(math.sqrt(20 * cm.Kw))
    if now >= cue(7):
        dashed_line([(X(pc_thr), y0), (X(pc_thr), y1)], R, 3, 10, 8)
        txt(X(pc_thr) - 10, y0 + 24, "5% 门槛", 21, R, anchor="rm")
        txt(X(pc_thr) - 10, y0 + 52, r"$c = 4.5\times 10^{-7}$", 20, R, anchor="rm")

    if now < cue(5):
        pc_cur = 5.1 + 1.9 * ease((now - cue(0)) / max(1.0, cue(5) - cue(0)))
    elif now < cue(6):
        pc_cur = 7.0
    elif now < cue(7):
        pc_cur = 7.0 + 1.0 * ease((now - cue(6)) / 3.0)
    else:
        pc_cur = 8.0

    pts_n = [(X(pc), Y_(pc)) for pc in [5.0 + (pc_cur - 5.0) * k / 100 for k in range(101)]]
    dashed_line(pts_n, Y, 4)

    pts_e = [(X(pc), Y_(cm.ph_of(cm.exact_strong_acid(10.0 ** (-pc))))) for pc in [5.0 + (pc_cur - 5.0) * k / 120 for k in range(121)]]
    line(pts_e, B, 6)

    c_val = 10.0 ** (-pc_cur)
    h_ex = cm.exact_strong_acid(c_val)
    ph_ex = cm.ph_of(h_ex)
    ph_na = pc_cur

    line([(X(pc_cur), Y_(ph_ex)), (X(pc_cur), Y_(ph_na))], R, 3)
    dot(X(pc_cur), Y_(ph_ex), B, 10)
    dot(X(pc_cur), Y_(ph_na), Y, 8)

    if pc_cur >= 6.99:
        dot(X(7.0), Y_(6.791), G, 8)
        line([(X(7.0), Y_(6.791) + 10), (X(7.0), Y_(6.25))], G, 2)
        txt(X(7.0) - 8, Y_(6.10), r"$10^{-7}\,\mathrm{M} \to 6.79$（黄金比）", 21, G, anchor="rm")
    if pc_cur >= 7.99:
        dot(X(8.0), Y_(6.978), B, 9)
        line([(X(8.0), Y_(6.978) + 10), (X(8.0), Y_(6.50))], B, 2)
        txt(X(8.0) + 16, Y_(6.36), r"$10^{-8}\,\mathrm{M} \to 6.98 \neq 8.00$", 21, B, anchor="rm")

    txt(340, 172, f"精确 pH = {ph_ex:.2f}", 29, B)
    txt(745, 172, f"忽略水 pH = {ph_na:.2f}（偏大）", 27, Y)
    txt(560, 855, "蓝线：精确解（考虑水）     黄虚线：忽略水（偏高且越过 7）", 25, M)


def draw_scene_03(q, now, cue):
    if now < cue(2):
        txt(560, 178, r"按比分配总浓度 $c$：分布分数 $\delta_0$ 与 $\delta_1$", 29, P)
        p_sw = ease((now - cue(0)) / max(1.0, cue(2) - cue(0)))
        rel = -1.6 + 3.2 * p_sw
        ratio = 10.0 ** (-rel)
        d0 = ratio / (ratio + 1.0)
        d1 = 1.0 / (ratio + 1.0)

        bx0, bx1, by0, by1 = 145, 960, 298, 388
        split_x = bx0 + int(round((bx1 - bx0) * d0))
        d.rectangle((bx0, by0, split_x, by1), fill="#264D6B", outline=B, width=3)
        d.rectangle((split_x, by0, bx1, by1), fill="#4E3B6E", outline=P, width=3)
        txt(bx0, by0 - 30, rf"$[\mathrm{{HA}}]=c\delta_0$ ({d0*100:.0f}%)", 23, B, anchor="lm")
        txt(bx1, by0 - 30, rf"$[\mathrm{{A}}^-]=c\delta_1$ ({d1*100:.0f}%)", 23, P, anchor="rm")

        x0, y0, x1, y1 = 160, 488, 950, 745
        X = lambda u: x0 + (u + 2.0) / 4.0 * (x1 - x0)
        Y_ = lambda v: y1 - v * (y1 - y0)
        draw_axes(
            x0, y0, x1, y1,
            [(X(u), rf"$\mathrm{{p}}K_a{u:+.0f}$" if u != 0 else r"$\mathrm{p}K_a$") for u in (-2, -1, 0, 1, 2)],
            [(Y_(v), f"{v:.1f}") for v in (0, 0.5, 1.0)],
            xlabel="pH",
            ylabel=r"分布分数 $\delta$",
        )
        pts0 = [(X(u), Y_(10.0 ** (-u) / (10.0 ** (-u) + 1.0))) for u in [-2.0 + 4.0 * k / 100 for k in range(101)]]
        pts1 = [(X(u), Y_(1.0 / (10.0 ** (-u) + 1.0))) for u in [-2.0 + 4.0 * k / 100 for k in range(101)]]
        line(pts0, B, 5)
        line(pts1, P, 5)
        line([(X(rel), y0), (X(rel), y1)], Y, 2)
        dot(X(rel), Y_(d0), B, 8)
        dot(X(rel), Y_(d1), P, 8)
        txt(560, 855, r"$[\mathrm{HA}]:[\mathrm{A}^-] = h:K_a \;\Rightarrow\; \delta_1 = \frac{K_a}{h+K_a}$", 26, M)
        return

    x0, y0, x1, y1 = 150, 245, 970, 745
    if now < cue(7):
        c, Ka = 1e-4, 6.2e-10
        scale = 1e7
        X = lambda u: x0 + (u / 4.5) * (x1 - x0)
        Y_ = lambda v: y1 - (v / 4.5) * (y1 - y0)
        draw_axes(
            x0, y0, x1, y1,
            [(X(v), f"{v:.1f}" if v > 0 else "0") for v in (0, 1, 2, 3, 4)],
            [(Y_(v), f"{v:.1f}" if v > 0 else "") for v in (0, 1, 2, 3, 4)],
            xlabel=r"$h\;/\;(10^{-7}\,\mathrm{mol/L})$",
            ylabel=r"两侧值 / $10^{-7}$",
        )
        g_ex = lambda u: (c * Ka / (u / scale + Ka) + cm.Kw / (u / scale)) * scale
        g_nw = lambda u: (c * Ka / (u / scale + Ka)) * scale
        h_ex = cm.exact_weak_acid(c, Ka) * scale
        h_nw = cm.quad_weak_acid(c, Ka) * scale
        line([(X(0), Y_(0)), (X(4.4), Y_(4.4))], B, 5)
        pts_e = [(X(u), Y_(g_ex(u))) for u in [1.45 + 2.95 * k / 100 for k in range(101)] if g_ex(u) <= 4.55]
        pts_n = [(X(u), Y_(g_nw(u))) for u in [1.25 + 3.15 * k / 100 for k in range(101)] if g_nw(u) <= 4.55]
        line(pts_e, W, 5)
        p_drop = ease((now - cue(4)) / 2.5) if now >= cue(4) else 0.0
        if p_drop > 0.02:
            dashed_line(pts_n, Y, 4)
            dot(X(h_nw), Y_(h_nw), Y, 9)
            arrow(X(h_ex) - 4, Y_(h_ex) + 42, X(h_nw) + 4, Y_(h_ex) + 42, Y, 4, 11)
        dot(X(h_ex), Y_(h_ex), W, 10)
        txt(340, 172, r"例 1：$10^{-4}\,\mathrm{M\ HCN}\;(cK_a=6.2K_w)$", 25, Y)
        txt(825, 172, "省水：6.57 → 6.60（偏大）", 24, Y)
        txt(560, 855, r"删去 $+K_w/h$（正和项）→ 曲线下移 → 交点左移 → $h$ 偏小、pH 偏大", 24, M)
    else:
        c, Ka = 0.01, 6.8e-4
        scale = 1e3
        X = lambda u: x0 + (u / 4.0) * (x1 - x0)
        Y_ = lambda v: y1 - (v / 4.0) * (y1 - y0)
        draw_axes(
            x0, y0, x1, y1,
            [(X(v), f"{v:.1f}" if v > 0 else "0") for v in (0, 1, 2, 3, 4)],
            [(Y_(v), f"{v:.1f}" if v > 0 else "") for v in (0, 1, 2, 3, 4)],
            xlabel=r"$h\;/\;(10^{-3}\,\mathrm{mol/L})$",
            ylabel=r"两侧值 / $10^{-3}$",
        )
        g_ex = lambda u: (c * Ka / (u / scale + Ka)) * scale
        g_sp = lambda u: (c * Ka / (u / scale)) * scale
        h_ex = cm.exact_weak_acid(c, Ka) * scale
        h_sp = cm.simple_weak_acid(c, Ka) * scale
        line([(X(0), Y_(0)), (X(3.9), Y_(3.9))], B, 5)
        pts_e = [(X(u), Y_(g_ex(u))) for u in [1.0 + 2.9 * k / 100 for k in range(101)] if g_ex(u) <= 4.05]
        pts_s = [(X(u), Y_(g_sp(u))) for u in [1.65 + 2.25 * k / 100 for k in range(101)] if g_sp(u) <= 4.05]
        line(pts_e, W, 5)
        dashed_line(pts_s, R, 4)
        dot(X(h_ex), Y_(h_ex), W, 10)
        dot(X(h_sp), Y_(h_sp), R, 10)
        arrow(X(h_ex) + 6, Y_(h_ex) - 42, X(h_sp) - 6, Y_(h_ex) - 42, R, 4, 12)
        txt(X(h_sp) + 68, Y_(h_sp) - 36, "+14% 偏大!", 24, R)
        txt(335, 172, r"例 2：$0.01\,\mathrm{M\ HF}\;(c/K_a=14.7)$", 25, R)
        txt(825, 172, r"省分母 $K_a$：2.64 → 2.58（偏小）", 24, R)
        txt(560, 855, r"删去分母 $+K_a$ → 曲线上移 → 交点右移 → $h$ 偏大、pH 偏小", 24, M)


def draw_scene_04(q, now, cue):
    x0, y0, x1, y1 = 150, 245, 970, 745
    pmap = phase_diagram_img().resize((x1 - x0, y1 - y0), Image.Resampling.BILINEAR)
    im.paste(pmap, (x0, y0))

    X = lambda pka: x0 + (pka - 1.0) / 11.0 * (x1 - x0)
    Y_ = lambda pc: y0 + (pc / 9.0) * (y1 - y0)

    draw_axes(
        x0, y0, x1, y1,
        [(X(v), str(v)) for v in (2, 4, 6, 8, 10, 12)],
        [(Y_(v), str(v)) for v in (0, 2, 4, 6, 8)],
        xlabel=r"$\mathrm{p}K_a$（越往右越弱）",
        ylabel=r"$\mathrm{p}c$（越往下越稀）",
    )

    line([(X(3.7), Y_(9.0)), (X(12.0), Y_(0.7))], Y, 4)
    line([(X(2.6), Y_(0.0)), (X(11.6), Y_(9.0))], R, 4)

    txt(X(6.9), Y_(2.2), "最简区", 27, G)
    txt(X(6.9), Y_(3.0), r"$h = \sqrt{cK_a}$", 23, G)
    txt(X(2.9), Y_(5.4), "二次方程区", 23, R)
    txt(X(2.9), Y_(6.2), r"省 $K_a$ 会偏大", 20, R)
    txt(X(10.3), Y_(5.6), "保留水区", 23, Y)
    txt(X(10.3), Y_(6.4), r"$\sqrt{cK_a+K_w}$", 21, Y)
    txt(X(7.65), Y_(7.8), "精确三次方程区", 21, W)

    pts_chem = [
        (4.76, 1.0, r"$0.1\,\mathrm{M\ HAc}$", G, 0, 14, 0, "lm"),
        (3.17, 2.0, r"$0.01\,\mathrm{M\ HF}$", R, 1, -14, 0, "rm"),
        (9.21, 4.0, r"$10^{-4}\,\mathrm{M\ HCN}$", Y, 1, 14, -4, "lm"),
        (9.24, 1.0, r"$0.1\,\mathrm{M\ NaAc}$(对偶)", P, 6, -14, 0, "rm"),
    ]
    for pka, pc, name, col, min_c, ox, oy, anc in pts_chem:
        if now >= cue(min_c):
            dot(X(pka), Y_(pc), col, 8)
            ring(X(pka), Y_(pc), W, 11, 2)
            txt(X(pka) + ox, Y_(pc) + oy, name, 20, col, anchor=anc)

    if cue(3) <= now < cue(5):
        ring(X(7.65), Y_(5.05), W, 24, 3)
        txt(X(7.65), Y_(5.05) - 38, "正负误差抵消区!", 22, W)

    txt(560, 172, "一元弱酸 / 弱碱 / 单水解 · 通用误差相图", 28, B)
    txt(560, 855, r"绿：$|\Delta\mathrm{pH}| \le 0.02$     红：最简式 pH 偏小     黄：最简式 pH 偏大", 24, M)


def draw_scene_05(q, now, cue):
    pcs, hf_ex, hcn_ex = buffer_bias_data()
    x0, x1 = 150, 970
    X = lambda pc: x0 + (pc - 1.0) / 4.5 * (x1 - x0)

    ty0, ty1 = 232, 445
    Yt = lambda ph: ty1 - (ph - 8.5) / 0.9 * (ty1 - ty0)
    draw_axes(
        x0, ty0, x1, ty1,
        [(X(v), "") for v in (1, 2, 3, 4, 5)],
        [(Yt(v), f"{v:.1f}") for v in (8.6, 9.0, 9.4)],
        ylabel="碱性缓冲 (HCN/NaCN)",
    )
    pka_hcn = -math.log10(6.2e-10)
    dashed_line([(x0, Yt(pka_hcn)), (x1, Yt(pka_hcn))], Y, 3)
    prog_t = ease((now - cue(7)) / 3.0) if now >= cue(7) else (0.35 if now >= cue(4) else 0.0)
    n_t = max(2, int(len(pcs) * max(0.05, prog_t)))
    if prog_t > 0.02:
        pts = [(X(pcs[i]), Yt(hcn_ex[i])) for i in range(n_t)]
        line(pts, P, 5)
        if prog_t > 0.7:
            ph4 = cm.ph_of(cm.exact_buffer(1e-4, 1e-4, 6.2e-10))
            dot(X(4.0), Yt(ph4), P, 9)
            dot(X(4.0), Yt(pka_hcn), Y, 7)
            arrow(X(4.0), Yt(ph4) - 5, X(4.0), Yt(pka_hcn) + 5, Y, 3, 10)
            txt(X(4.0) - 18, Yt(8.85), r"$10^{-4}\,\mathrm{M}$：9.21 > 9.10 (HH 偏大)", 21, Y, anchor="rm")
    txt(x1 - 10, ty0 + 18, r"$\delta < 0 \Rightarrow$ 虚线偏高（pH 偏大）", 21, Y, anchor="rm")

    by0, by1 = 525, 745
    Yb = lambda ph: by1 - (ph - 3.0) / 1.3 * (by1 - by0)
    draw_axes(
        x0, by0, x1, by1,
        [(X(v), rf"$10^{{-{v}}}\,\mathrm{{M}}$") for v in (1, 2, 3, 4, 5)],
        [(Yb(v), f"{v:.1f}") for v in (3.0, 3.5, 4.0)],
        xlabel=r"缓冲液浓度 $c_a = c_b$",
        ylabel="酸性缓冲 (HF/NaF)",
    )
    pka_hf = -math.log10(6.8e-4)
    dashed_line([(x0, Yb(pka_hf)), (x1, Yb(pka_hf))], R, 3)
    prog_b = ease((now - cue(5)) / 3.5) if now >= cue(5) else ease((now - cue(0)) / max(1.0, cue(5) - cue(0))) * 0.45
    n_b = max(2, int(len(pcs) * max(0.05, prog_b)))
    pts_b = [(X(pcs[i]), Yb(hf_ex[i])) for i in range(n_b) if hf_ex[i] <= 4.32]
    line(pts_b, B, 5)
    if prog_b > 0.35:
        ph2 = cm.ph_of(cm.exact_buffer(1e-2, 1e-2, 6.8e-4))
        dot(X(2.0), Yb(ph2), B, 9)
        dot(X(2.0), Yb(pka_hf), R, 7)
        line([(X(2.0), Yb(ph2) - 8), (X(2.0), Yb(3.62))], R, 2)
        txt(X(2.0) - 6, Yb(3.76), "0.01 M：HH 3.17 < 精确 3.22 (偏小)", 21, R, anchor="lm")
    txt(x1 - 10, by0 + 20, r"$\delta > 0 \Rightarrow$ 虚线偏低（pH 偏小）", 21, R, anchor="rm")

    txt(560, 166, "缓冲溶液：酸性与碱性侧，公式偏差方向完全相反", 27, W)
    txt(560, 855, r"实线：精确解     虚线：Henderson–Hasselbalch 公式（令 $\delta = 0$）", 24, M)


def draw_scene_06(q, now, cue):
    x0, y0, x1, y1 = 150, 245, 970, 745
    Ka1, Ka2 = 5.6e-2, 5.4e-5
    pKa1, pKa2 = -math.log10(Ka1), -math.log10(Ka2)

    if now < cue(3):
        X = lambda ph: x0 + (ph / 7.0) * (x1 - x0)
        Y_ = lambda v: y1 - v * (y1 - y0)
        draw_axes(
            x0, y0, x1, y1,
            [(X(v), str(v)) for v in range(8)],
            [(Y_(v), f"{v:.1f}") for v in (0.0, 0.5, 1.0)],
            xlabel="pH",
            ylabel=r"分布分数 $\delta$",
        )
        p_scan = ease((now - cue(0)) / max(1.0, cue(3) - cue(0)))
        ph_max = 0.2 + 6.8 * p_scan
        phs = [ph_max * k / 150 for k in range(151)]
        p0, p1, p2 = [], [], []
        for ph in phs:
            d0, d1, d2 = cm.dist_diprotic(10.0 ** (-ph), Ka1, Ka2)
            p0.append((X(ph), Y_(d0)))
            p1.append((X(ph), Y_(d1)))
            p2.append((X(ph), Y_(d2)))
        line(p0, R, 5)
        line(p1, B, 5)
        line(p2, G, 5)

        if ph_max >= pKa1:
            dashed_line([(X(pKa1), y0), (X(pKa1), y1)], Y, 2)
            dot(X(pKa1), Y_(0.5), Y, 8)
            txt(X(pKa1) + 10, Y_(0.5) - 28, rf"$\mathrm{{p}}K_{{a1}}={pKa1:.2f}$", 21, Y, anchor="lm")
        if ph_max >= pKa2:
            dashed_line([(X(pKa2), y0), (X(pKa2), y1)], Y, 2)
            dot(X(pKa2), Y_(0.5), Y, 8)
            txt(X(pKa2) + 10, Y_(0.5) - 28, rf"$\mathrm{{p}}K_{{a2}}={pKa2:.2f}$", 21, Y, anchor="lm")

        txt(X(0.55), Y_(0.94), r"$\delta_0\;(\mathrm{H_2A})$", 22, R, anchor="lm")
        txt(X(2.75), Y_(0.78), r"$\delta_1\;(\mathrm{HA}^-)$", 22, B)
        txt(X(6.10), Y_(0.78), r"$\delta_2\;(\mathrm{A}^{2-})$", 22, G)
        txt(560, 172, r"二元弱酸（草酸）分布分数：$h^2 : K_{a1}h : K_{a1}K_{a2}$", 26, P)
        txt(560, 855, r"相邻曲线交于 $\delta = 0.5$，横坐标恰好是 $\mathrm{p}K_{a1}$ 与 $\mathrm{p}K_{a2}$", 24, M)
        return

    c = 1e-3
    h_ex = cm.exact_diprotic(c, Ka1, Ka2) * 1e3
    h_1 = cm.exact_weak_acid(c, Ka1) * 1e3
    X = lambda u: x0 + (u - 0.86) / 0.28 * (x1 - x0)
    Y_ = lambda v: y1 - (v - 0.86) / 0.28 * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), f"{v:.2f}") for v in (0.90, 0.98, 1.06, 1.14)],
        [(Y_(v), f"{v:.2f}") for v in (0.90, 0.98, 1.06, 1.14)],
        xlabel=r"$h\;/\;(10^{-3}\,\mathrm{mol/L})$",
        ylabel=r"两侧值 / $10^{-3}$",
    )
    g1 = lambda u: (c * Ka1 / (u * 1e-3 + Ka1)) * 1e3
    g2 = lambda u: (c * (Ka1 * u * 1e-3 + 2 * Ka1 * Ka2) / ((u * 1e-3) ** 2 + Ka1 * u * 1e-3 + Ka1 * Ka2)) * 1e3

    line([(X(0.86), Y_(0.86)), (X(1.14), Y_(1.14))], B, 5)
    us = [0.86 + 0.28 * k / 100 for k in range(101)]
    dashed_line([(X(u), Y_(g1(u))) for u in us], Y, 4)
    line([(X(u), Y_(g2(u))) for u in us], W, 5)

    line([(X(h_1), Y_(h_1)), (X(h_1), y1)], Y, 2)
    line([(X(h_ex), Y_(h_ex)), (X(h_ex), y1)], W, 2)
    dot(X(h_1), Y_(h_1), Y, 9)
    dot(X(h_ex), Y_(h_ex), W, 10)

    arrow(X(h_1), Y_(g1(h_1)) - 4, X(h_1), Y_(g2(h_1)) + 4, G, 4, 10)
    txt(X(h_1) - 16, (Y_(g1(h_1)) + Y_(g2(h_1))) / 2, r"$\Delta g > 0$", 22, G, anchor="rm")
    arrow(X(h_1) + 4, y1 - 38, X(h_ex) - 4, y1 - 38, B, 4, 11)
    txt((X(h_1) + X(h_ex)) / 2, y1 - 66, r"$\Delta h \approx K_{a2}$", 23, B)

    if now >= cue(7):
        d.rounded_rectangle((525, 255, 960, 375), radius=12, fill="#0D1622", outline=G, width=2)
        txt(742, 286, "0.10 M 草酸实测验证", 22, G)
        txt(742, 320, r"$h_{\rm 精确} - h_1 = 5.39\times 10^{-5}$", 21, W)
        txt(742, 352, r"$K_{a2} = 5.40\times 10^{-5}$（吻合 99.8%!）", 20, B)

    txt(560, 172, r"局部放大（$10^{-3}\,\mathrm{M}$ 草酸）：省二级电离使交点左移 $K_{a2}$", 25, W)
    txt(560, 855, r"黄虚线：按一元算（$h$ 偏小、pH 偏大）     白线：含二级电离精确解", 24, M)


def draw_scene_07(q, now, cue):
    txt(560, 175, "三种典型酸式盐：精确 pH vs 三步近似对比", 29, W)

    cases = [
        (
            r"① $0.10\,\mathrm{M\ NaHCO_3}$（两条件皆满足）",
            4.5e-7, 4.7e-11, 0.10, (7.9, 8.7), G, "精确 8.34 = 最简 8.34（误差 0.00）", 0,
        ),
        (
            r"② $0.10\,\mathrm{M\ NaHS}$（踩雷：$cK_{a2} = 1.2K_w < 20K_w$）",
            1.0e-7, 1.2e-13, 0.10, (9.5, 10.2), Y, r"省分子 $+K_w \Rightarrow 9.96$ 偏大（精确 9.83）", 5,
        ),
        (
            r"③ $0.01\,\mathrm{M\ NaHSO_3}$（踩雷：$c = 0.01 < 20K_{a1}$）",
            1.4e-2, 6.0e-8, 0.01, (4.3, 5.0), R, r"省分母 $+K_{a1} \Rightarrow 4.54$ 偏小（精确 4.73）", 7,
        ),
    ]

    for idx, (title, k1, k2, c, (lo, hi), col, note, min_c) in enumerate(cases):
        cy0 = 230 + idx * 200
        alpha = 1.0 if now >= cue(min_c) else 0.25
        border = col if alpha > 0.5 else "#1E2B3B"
        d.rounded_rectangle((105, cy0, 995, cy0 + 172), radius=14, fill="#0A1019", outline=border, width=3 if alpha > 0.5 else 2)
        txt(130, cy0 + 30, title, 24, col if alpha > 0.5 else M, anchor="lm")

        bx0, bx1, by = 160, 940, cy0 + 95
        X = lambda ph: bx0 + (ph - lo) / (hi - lo) * (bx1 - bx0)
        line([(bx0, by), (bx1, by)], "#2D3E52", 5)
        for t_i in range(5):
            v = lo + (hi - lo) * t_i / 4
            line([(X(v), by - 7), (X(v), by + 7)], M, 2)
            txt(X(v), by + 24, f"{v:.2f}", 19, M)

        if alpha > 0.5:
            ph_ex = cm.ph_of(cm.exact_ampholyte(c, k1, k2))
            ph_s3 = cm.ph_of(cm.approx_ampholyte_step3(k1, k2))
            dot(X(ph_ex), by, B, 11)
            txt(X(ph_ex), by - 28, f"精确 {ph_ex:.2f}", 21, B)
            if abs(ph_s3 - ph_ex) > 0.02:
                dot(X(ph_s3), by, col, 10)
                arrow(X(ph_ex) + (12 if ph_s3 > ph_ex else -12), by, X(ph_s3) - (12 if ph_s3 > ph_ex else -12), by, col, 4, 12)
                txt(X(ph_s3), by - 28, f"最简 {ph_s3:.2f}", 21, col)
            txt(550, cy0 + 150, note, 22, col)

    txt(560, 855, r"分子省 $+K_w \to$ pH 偏大     分母省 $+K_{a1} \to$ pH 偏小     两门槛齐备 $\to \sqrt{K_{a1}K_{a2}}$", 23, M)


def draw_scene_08(q, now, cue):
    pcs, cn, ac, fl = double_hydrolysis_data()

    d.rounded_rectangle((110, 210, 990, 315), radius=12, fill="#0B131E", outline=P if now >= cue(4) else "#1E2B3B", width=2)
    txt(135, 238, r"$0.10\,\mathrm{M\ NH_4CN}$ 双水解 49%：分子分母的 $c'=0.051\,\mathrm{M}$ 一比一约消！", 22, P if now >= cue(4) else M, anchor="lm")
    bx0, bx1, by0, by1 = 135, 760, 266, 296
    mid = bx0 + int((bx1 - bx0) * 0.51)
    d.rectangle((bx0, by0, mid, by1), fill="#264D6B", outline=B, width=2)
    d.rectangle((mid, by0, bx1, by1), fill="#4E3B6E", outline=P, width=2)
    txt((bx0 + mid) / 2, (by0 + by1) / 2, "剩余离子 51%", 19, W)
    txt((mid + bx1) / 2, (by0 + by1) / 2, "已水解 49%", 19, W)
    txt(875, 281, "精确 = 9.23", 23, G)

    x0, y0, x1, y1 = 150, 360, 970, 745
    X = lambda pc: x0 + (pc - 1.0) / 4.5 * (x1 - x0)
    Y_ = lambda ph: y1 - (ph - 5.8) / 3.8 * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), rf"$10^{{-{v}}}\,\mathrm{{M}}$") for v in (1, 2, 3, 4, 5)],
        [(Y_(v), f"{v:.1f}") for v in (6.0, 7.0, 8.0, 9.0)],
        xlabel=r"盐浓度 $c$（越往右越稀）",
        ylabel="pH",
    )

    p_g = ease(min(1.0, (now - cue(2)) / 8.0)) if now >= cue(2) else 0.25
    n_pts = max(2, int(len(pcs) * p_g))

    ph_cn0 = cm.ph_of(cm.simple_double_hydrolysis(6.2e-10, 1.75e-5))
    ph_f0 = cm.ph_of(cm.simple_double_hydrolysis(6.8e-4, 1.75e-5))
    dashed_line([(x0, Y_(ph_cn0)), (x1, Y_(ph_cn0))], Y, 3)
    dashed_line([(x0, Y_(7.0)), (x1, Y_(7.0))], "#4A5A6E", 2)
    dashed_line([(x0, Y_(ph_f0)), (x1, Y_(ph_f0))], R, 3)

    line([(X(pcs[i]), Y_(cn[i])) for i in range(n_pts)], P, 5)
    line([(X(pcs[i]), Y_(ac[i])) for i in range(n_pts)], G, 4)
    line([(X(pcs[i]), Y_(fl[i])) for i in range(n_pts)], O, 5)

    txt(x0 + 16, Y_(ph_cn0) - 22, r"$\mathrm{NH_4CN}\;(K_a<K_b)$ 显碱 9.23", 21, P, anchor="lm")
    txt(x0 + 16, Y_(7.0) - 20, r"$\mathrm{NH_4Ac}\;(K_a=K_b)$ 中性 7.00", 20, G, anchor="lm")
    txt(x0 + 16, Y_(ph_f0) + 24, r"$\mathrm{NH_4F}\;(K_a>K_b)$ 显酸 6.21", 21, O, anchor="lm")

    if now >= cue(5):
        ph_cn4 = cm.ph_of(cm.exact_double_hydrolysis(1e-4, 6.2e-10, 1.75e-5))
        dot(X(4.0), Y_(ph_cn4), P, 9)
        txt(X(4.0) - 18, Y_(8.62), r"$10^{-4}\,\mathrm{M}$：9.11（虚线偏大）", 20, Y, anchor="rm")
    if now >= cue(6):
        ph_f3 = cm.ph_of(cm.exact_double_hydrolysis(1e-3, 6.8e-4, 1.75e-5))
        dot(X(3.0), Y_(ph_f3), O, 9)
        txt(X(3.0) + 12, Y_(6.62), r"$10^{-3}\,\mathrm{M}$：6.31（虚线偏小）", 20, R, anchor="lm")

    txt(560, 172, "弱酸弱碱盐（双水解）：与酸式盐同构，严格导出“谁弱谁显性”", 26, W)
    txt(560, 855, r"实线：精确解     黄/红虚线：最简式 $\sqrt{K_a K_w/K_b}$ 在极稀区偏离方向", 23, M)


def draw_scene_09(q, now, cue):
    pcs, data = dilution_map_data()
    x0, y0, x1, y1 = 150, 245, 970, 745
    X = lambda pc: x0 + (pc / 9.0) * (x1 - x0)
    Y_ = lambda ph: y1 - (ph / 10.0) * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), str(v)) for v in range(0, 10, 1)],
        [(Y_(v), str(v)) for v in (0, 2, 4, 6, 7, 8, 10)],
        xlabel=r"$\mathrm{p}c = -\lg c$（每右移 1 格稀释 10 倍）",
        ylabel="pH",
    )

    dashed_line([(x0, Y_(7.0)), (x1, Y_(7.0))], "#5C718A", 3, 12, 8)
    txt(x1 - 10, Y_(7.0) - 22, "所有曲线的终点：pH = 7", 22, Y, anchor="rm")

    prog = ease(min(1.0, (now - cue(0)) / max(1.0, cue(7) - cue(0))))
    n_pts = max(2, int(len(pcs) * max(0.08, prog)))

    def plot_pair(key, col):
        pts_a = [(X(pcs[i]), Y_(data[key + "_a"][i])) for i in range(n_pts) if 0.0 <= data[key + "_a"][i] <= 9.8]
        dashed_line(pts_a, col, 2, 9, 8)
        pts = [(X(pcs[i]), Y_(data[key][i])) for i in range(n_pts)]
        line(pts, col, 5)
        dot(*pts[-1], col, 7)

    plot_pair("hcl", R)
    if now >= cue(3):
        plot_pair("hac", B)
    if now >= cue(5):
        plot_pair("buf", P)
        plot_pair("nahco3", G)
    if now >= cue(6):
        plot_pair("nh4f", O)

    leg = [("HCl", R), ("HAc", B), ("缓冲", P), (r"$\mathrm{NH_4F}$", O), (r"$\mathrm{NaHCO_3}$", G)]
    for i, (nm, col) in enumerate(leg):
        lx = 165 + i * 168
        line([(lx, 178), (lx + 28, 178)], col, 5)
        txt(lx + 36, 178, nm, 24, col, anchor="lm")

    if now >= cue(3) and prog > 0.55:
        txt(X(1.7), Y_(3.9), "斜率 1/2", 21, B)
        txt(X(6.1), Y_(4.7), "斜率 1", 21, B)

    txt(560, 855, "实线：精确数值解     虚线：教科书最简式（虚实分叉即公式失效处）", 24, M)


def draw_scene_10(q, now, cue):
    x0, y0 = 64, 185
    col_ws = [188, 260, 362, 366]  # sum = 1176 -> x1 = 1240
    row_h = 88
    headers = ["溶液体系", "最简公式", "被省项与偏差方向", "5% 适用门槛"]

    cx = x0
    d.rounded_rectangle((x0, y0, x0 + sum(col_ws), y0 + 58), radius=10, fill="#122033", outline=B, width=2)
    for w_c, h_txt in zip(col_ws, headers):
        txt(cx + w_c / 2, y0 + 29, h_txt, 24, B)
        cx += w_c

    rows = [
        ("强酸极稀", r"$h = c$", r"省水：$h$偏小 · pH偏大", r"$c \ge 4.5\times 10^{-7}\,\mathrm{M}$", R),
        ("一元弱酸", r"$h = \sqrt{cK_a}$", r"省水 pH偏大｜省$K_a$ pH偏小", r"$cK_a\ge 20K_w$ 且 $c/K_a\ge 400$", B),
        ("弱碱 / 单水解", r"$[\mathrm{OH}^-]=\sqrt{cK_b}$", r"省水 pH偏小｜省$K_b$ pH偏大", r"$cK_b\ge 20K_w$ 且 $c/K_b\ge 400$", B),
        ("缓冲溶液", r"$h = K_a\frac{c_a}{c_b}$", "酸性 pH偏小｜碱性 pH偏大", r"$|\delta|/c_a + |\delta|/c_b \le 5\%$", P),
        ("多元弱酸(一级)", "按一元酸算", r"省二级：$h$偏小 · pH偏大", r"$h_1 \ge 20 K_{a2}$", Y),
        (r"酸式盐 $\mathrm{NaHA}$", r"$h = \sqrt{K_{a1}K_{a2}}$", r"省$K_w$ pH偏大｜省$K_{a1}$ pH偏小", r"$cK_{a2}\ge 20K_w$ 且 $c\ge 20K_{a1}$", G),
        (r"双水解 $\mathrm{NH_4A}$", r"$h = \sqrt{\frac{K_a K_w}{K_b}}$", r"省水 pH偏大｜省$K_a$ pH偏小", r"$c'\ge 20K_b$ 且 $c'\ge 20K_a$", O),
    ]

    active_row = -1
    if now >= cue(4):
        active_row = int(((now - cue(4)) / 2.2) % len(rows))

    for ri, (sys_n, form_s, bias_s, cond_s, col) in enumerate(rows):
        ry = y0 + 66 + ri * row_h
        is_hi = (ri == active_row)
        bg_c = "#142436" if is_hi else ("#0A111B" if ri % 2 == 0 else "#070C14")
        bd_c = col if is_hi else "#1A2736"
        d.rounded_rectangle((x0, ry, x0 + sum(col_ws), ry + row_h - 8), radius=8, fill=bg_c, outline=bd_c, width=3 if is_hi else 1)
        vals = [
            (sys_n, col, 22),
            (form_s, W, 22),
            (bias_s, Y if "偏大" in bias_s and "偏小" not in bias_s else W, 20),
            (cond_s, G, 20),
        ]
        cx = x0
        for (val, vc, fsz), w_c in zip(vals, col_ws):
            txt(cx + w_c / 2, ry + (row_h - 8) / 2, val, fsz, vc, max_w=w_c - 14)
            cx += w_c

    txt(652, 875, "核心口诀：先写守恒 → 看省去项在分子还是分母 → 验 5% 门槛（不达标就退回上一级）", 23, M)


SCENE_DRAWERS = {
    1: draw_scene_01,
    2: draw_scene_02,
    3: draw_scene_03,
    4: draw_scene_04,
    5: draw_scene_05,
    6: draw_scene_06,
    7: draw_scene_07,
    8: draw_scene_08,
    9: draw_scene_09,
    10: draw_scene_10,
}


def frame(s, now):
    global im, d
    im = Image.new("RGB", (1920, 1080), BG)
    d = ImageDraw.Draw(im)
    k = int(s["kind"])
    q = clamp01((now - s["start"]) / max(1e-6, s["end"] - s["start"]))

    def cue(j):
        return s["cues"][min(j, len(s["cues"]) - 1)]["start"]

    txt(100, 72, "%02d" % k, 39, B)
    draw_rich(960, 72, s["title"], 48, W, max_w=1600)
    line([(65, 124), (1855, 124)], SEP, 2)

    SCENE_DRAWERS[k](q, now, cue)

    flist = FORMS[k - 1]
    starts = STARTS[k - 1]
    panel_cx = 1565 if k == 10 else 1465
    max_fw = 560 if k == 10 else 760
    tex_sz = 36 if k in (7, 8) else 38 if k == 10 else 42
    n_f = len(flist)
    y_top, y_bot = 210, 830
    step_y = (y_bot - y_top) / max(1, n_f - 1)

    for j, (formula, col) in enumerate(flist):
        t_start = cue(starts[j])
        alpha = clamp01((now - t_start + 0.15) / 0.55)
        if alpha <= 0.01:
            continue
        pic = tex.tex_img(formula, tex_sz, ImageColor.getrgb(col), display=True, scale=1)
        if pic.width > max_fw:
            pic = pic.resize((max_fw, max(2, round(pic.height * max_fw / pic.width))), Image.Resampling.LANCZOS)
        if alpha < 0.99:
            pic = pic.copy()
            pic.putalpha(pic.getchannel("A").point(lambda v: int(v * alpha)))
        fy = y_top + j * step_y + 18 * (1.0 - alpha)
        im.paste(pic, (int(round(panel_cx - pic.width / 2)), int(round(fy - pic.height / 2))), pic)

    for c_item in s["cues"]:
        if c_item["start"] <= now < c_item["end"]:
            draw_rich(960, 970, c_item["text"], 42, W, max_w=1800)
            break

    line([(70, 1045), (1850, 1045)], "#23313E", 4)
    line([(70, 1045), (70 + 1780 * q, 1045)], B, 4)
    return im


def render_cover():
    global im, d
    im = Image.new("RGB", (1920, 1080), BG)
    d = ImageDraw.Draw(im)

    txt(960, 102, "别再死背 pH 公式！用数学思维打通溶液 pH 计算", 56, W)
    txt(960, 174, "弱酸弱碱 · 单双水解 · 缓冲溶液 · 酸式盐 · 精确误差边界", 33, B)
    line([(90, 222), (1830, 222)], SEP, 3)

    pcs, data = dilution_map_data()
    x0, y0, x1, y1 = 155, 305, 985, 890
    X = lambda pc: x0 + (pc / 9.0) * (x1 - x0)
    Y_ = lambda ph: y1 - (ph / 10.0) * (y1 - y0)
    draw_axes(
        x0, y0, x1, y1,
        [(X(v), str(v)) for v in range(0, 10, 1)],
        [(Y_(v), str(v)) for v in (0, 2, 4, 6, 7, 8, 10)],
        xlabel=r"$\mathrm{p}c = -\lg c$",
        ylabel="pH",
    )
    dashed_line([(x0, Y_(7.0)), (x1, Y_(7.0))], "#5C718A", 3, 12, 8)
    for key, col in (("hcl", R), ("hac", B), ("buf", P), ("nh4f", O), ("nahco3", G)):
        pts_a = [(X(pcs[i]), Y_(data[key + "_a"][i])) for i in range(len(pcs)) if 0.0 <= data[key + "_a"][i] <= 9.8]
        dashed_line(pts_a, col, 2, 9, 8)
        pts = [(X(pcs[i]), Y_(data[key][i])) for i in range(len(pcs))]
        line(pts, col, 6)
    txt(570, 990, "实线：精确数值解     虚线：教科书最简式", 29, M)

    cover_forms = [
        (r"h = \frac{cK_a}{h + K_a} + \frac{K_w}{h}", B, 48),
        (r"h = K_a\,\frac{c_a - \delta}{c_b + \delta}", P, 48),
        (r"h = \sqrt{\frac{K_{a1}(K_{a2}[\mathrm{HA}^-] + K_w)}{K_{a1} + [\mathrm{HA}^-]}}", G, 44),
        (r"\text{分子省正项}\Rightarrow \mathrm{pH}\uparrow\quad|\quad \text{分母省正项}\Rightarrow \mathrm{pH}\downarrow", Y, 34),
    ]
    for idx, (f_tex, col, fsz) in enumerate(cover_forms):
        pic = tex.tex_img(f_tex, fsz, ImageColor.getrgb(col), display=True, scale=1)
        if pic.width > 780:
            pic = pic.resize((780, round(pic.height * 780 / pic.width)), Image.Resampling.LANCZOS)
        fy = 365 + idx * 175
        im.paste(pic, (int(1465 - pic.width / 2), int(fy - pic.height / 2)), pic)

    im.save("封面.png")
    im.save("cover.jpg", quality=95)
    print("Saved 封面.png & cover.jpg")


def stamp(t):
    m = round(t * 1000)
    return "%02d:%02d:%02d,%03d" % (m // 3600000, m // 60000 % 60, m // 1000 % 60, m % 1000)


def audio(scenes):
    with wave.open("build/voice.wav", "wb") as w, open("溶液pH计算.srt", "w", encoding="utf-8") as sub:
        w.setparams((1, 2, 24000, 0, "NONE", "NONE"))
        n = 0
        for s in scenes:
            for a in s["cues"]:
                n += 1
                print(n, stamp(a["start"]) + " --> " + stamp(a["end"]), srt_text(a["text"]), "", sep="\n", file=sub)
                w.writeframes(b"\0\0" * max(0, round(24000 * a["start"]) - w.tell()))
                w.writeframes(
                    subprocess.check_output(
                        ["ffmpeg", "-loglevel", "error", "-i", a["file"], "-ar", "24000", "-ac", "1", "-f", "s16le", "-"]
                    )
                )
        w.writeframes(b"\0\0" * max(0, round(24000 * scenes[-1]["end"]) - w.tell()))


def precompile_all(scenes):
    precompile_forms()
    all_subs = [c["text"] for s in scenes for c in s["cues"]]
    all_titles = [s["title"] for s in scenes]
    precompile_rich_texts(all_subs, sizes=(42,), colors=(W,))
    precompile_rich_texts(all_titles, sizes=(48,), colors=(W,))


if __name__ == "__main__":
    scenes = json.load(open("build/timeline.json", encoding="utf-8"))
    precompile_all(scenes)
    if "subcheck" in sys.argv:
        cues = [c["text"] for s in scenes for c in s["cues"]]
        for c in cues:
            srt_text(c)
        cols = 2
        rows = (len(cues) + cols - 1) // cols
        cell_w, cell_h = 960, 76
        sheet = Image.new("RGB", (cell_w * cols, cell_h * rows), BG)
        dr = ImageDraw.Draw(sheet)
        for idx, text in enumerate(cues):
            img = rich_text_img(text, 42, W, max_w=1800)
            sc = img.resize((round(img.width * 0.48), round(img.height * 0.48)), Image.Resampling.LANCZOS)
            cx = (idx % cols) * cell_w + cell_w // 2
            cy = (idx // cols) * cell_h + cell_h // 2
            sheet.paste(sc, (cx - sc.width // 2, cy - sc.height // 2), sc)
            dr.line(
                [((idx % cols) * cell_w, (idx // cols + 1) * cell_h - 1), ((idx % cols + 1) * cell_w, (idx // cols + 1) * cell_h - 1)],
                fill=GRID,
                width=1,
            )
        sheet.save("build/subcheck.png")
        print(f"Saved build/subcheck.png ({len(cues)} cues, all SRT verified)")
    elif "preview" in sys.argv:
        grid = Image.new("RGB", (1280, 360 * 5), BG)
        for idx, s in enumerate(scenes):
            z = frame(s, s["start"] + 0.84 * (s["end"] - s["start"]))
            grid.paste(z.resize((640, 360), Image.Resampling.LANCZOS), (idx % 2 * 640, idx // 2 * 360))
        grid.save("build/check.jpg", quality=93)
        render_cover()
        frame(scenes[2], scenes[2]["cues"][1]["start"] + 1.5).save("build/ch03_act1.png")
        frame(scenes[2], scenes[2]["cues"][5]["start"] + 1.5).save("build/ch03_act2a.png")
        frame(scenes[5], scenes[5]["cues"][2]["start"] + 1.5).save("build/ch06_act1.png")
        print("Saved build/check.jpg, ch03_act1.png, ch03_act2a.png, ch06_act1.png, cover.jpg")
