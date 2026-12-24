"""Cached MathJax-SVG + rsvg-convert LaTeX rendering engine for Pillow."""

import hashlib
import json
import os
import subprocess
from PIL import Image

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
CACHE_DIR = os.path.join(BASE_DIR, "build", "tex_cache")
BATCH_SCRIPT = os.path.join(BASE_DIR, "tex_tools", "render_batch.cjs")

# Default supersampling factor (synced with render.py S)
DEFAULT_SCALE = 2
_MEM_CACHE = {}
_BASELINE_CACHE = {}
_PENDING = {}
_META = {}


def _hex(color):
    return "#{:02X}{:02X}{:02X}".format(int(color[0]), int(color[1]), int(color[2]))


def _svg_key(tex, display, color_hex):
    return hashlib.sha1(f"{tex}|{int(bool(display))}|{color_hex}".encode("utf-8")).hexdigest()[:16]


def _png_key(svg_k, size_pt, scale):
    return hashlib.sha1(f"{svg_k}|{round(float(size_pt), 2)}|{round(float(scale), 2)}".encode("utf-8")).hexdigest()[:16]


def register_tex(tex, size=16.0, color=(28, 34, 48), display=True, scale=DEFAULT_SCALE):
    """Queue a formula for batch MathJax + rsvg-convert compilation."""
    col_hex = _hex(color)
    sk = _svg_key(tex, display, col_hex)
    pk = _png_key(sk, size, scale)
    png_path = os.path.join(CACHE_DIR, f"{pk}.png")
    if not os.path.exists(png_path):
        svg_path = os.path.join(CACHE_DIR, f"{sk}.svg")
        _PENDING[pk] = {
            "key": sk,
            "png_key": pk,
            "tex": tex,
            "display": bool(display),
            "color": col_hex,
            "size": float(size),
            "scale": float(scale),
            "svgPath": svg_path,
            "pngPath": png_path,
        }
    return pk


def flush_tex():
    """Compile all queued formulas via one Node MathJax batch + rsvg-convert."""
    if not _PENDING:
        return
    os.makedirs(CACHE_DIR, exist_ok=True)
    # Deduplicate SVG jobs
    svg_jobs = {}
    for item in _PENDING.values():
        sk = item["key"]
        if sk not in svg_jobs and not os.path.exists(item["svgPath"]):
            svg_jobs[sk] = {
                "key": sk,
                "tex": item["tex"],
                "display": item["display"],
                "color": item["color"],
                "svgPath": item["svgPath"],
            }

    if svg_jobs:
        spec_path = os.path.join(CACHE_DIR, "batch_spec.json")
        meta_path = os.path.join(CACHE_DIR, "batch_meta.json")
        with open(spec_path, "w", encoding="utf-8") as f:
            json.dump(list(svg_jobs.values()), f, ensure_ascii=False, indent=2)
        subprocess.run(["node", BATCH_SCRIPT, spec_path, meta_path], check=True)
        with open(meta_path, encoding="utf-8") as f:
            _META.update(json.load(f))

    # Rasterize SVGs to target PNG pixel widths normalized by ex-height
    for pk, item in list(_PENDING.items()):
        png_path = item["pngPath"]
        if not os.path.exists(png_path):
            svg_path = item["svgPath"]
            sk = item["key"]
            if sk in _META:
                w_ex = _META[sk]["w_ex"]
            else:
                import re
                s_txt = open(svg_path, encoding="utf-8").read()
                m = re.search(r'\bwidth="([0-9.]+)ex"', s_txt)
                w_ex = float(m.group(1)) if m else 1.0
            px_per_ex = item["size"] * 0.48 * item["scale"]
            target_w = max(2, int(round(w_ex * px_per_ex)))
            tmp_png = png_path + f".tmp.{os.getpid()}.png"
            subprocess.run(
                ["rsvg-convert", "-w", str(target_w), "-o", tmp_png, svg_path],
                check=True,
            )
            os.replace(tmp_png, png_path)
    _PENDING.clear()


def tex_img(tex, size=16.0, color=(28, 34, 48), display=True, scale=DEFAULT_SCALE):
    """Return cached transparent RGBA PIL.Image for the given LaTeX formula."""
    col_hex = _hex(color)
    sk = _svg_key(tex, display, col_hex)
    pk = _png_key(sk, size, scale)
    if pk in _MEM_CACHE:
        return _MEM_CACHE[pk]
    png_path = os.path.join(CACHE_DIR, f"{pk}.png")
    if not os.path.exists(png_path):
        register_tex(tex, size=size, color=color, display=display, scale=scale)
        flush_tex()
    im = Image.open(png_path).convert("RGBA")
    _MEM_CACHE[pk] = im
    return im


def tex_baseline_ratio(tex, color=(28, 34, 48), display=True):
    """Return baseline position from top of rendered formula image as fraction of height."""
    import re
    col_hex = _hex(color)
    sk = _svg_key(tex, display, col_hex)
    if sk in _BASELINE_CACHE:
        return _BASELINE_CACHE[sk]
    svg_path = os.path.join(CACHE_DIR, f"{sk}.svg")
    ratio = 0.78
    if os.path.exists(svg_path):
        s_txt = open(svg_path, encoding="utf-8").read()
        m = re.search(r'viewBox="([^"]+)"', s_txt)
        if m:
            parts = [float(x) for x in m.group(1).split()]
            if len(parts) == 4 and parts[3] > 0:
                # MathJax SVG coordinates place the math baseline at y = 0
                ratio = (-parts[1]) / parts[3]
    _BASELINE_CACHE[sk] = ratio
    return ratio


def tex_img_with_baseline(tex, size=16.0, color=(28, 34, 48), display=False, scale=DEFAULT_SCALE):
    """Return (RGBA PIL.Image, baseline_y_from_top_px) for inline math alignment."""
    im = tex_img(tex, size=size, color=color, display=display, scale=scale)
    ratio = tex_baseline_ratio(tex, color=color, display=display)
    return im, im.height * ratio


def measure_tex(tex, size=16.0, color=(28, 34, 48), display=True, scale=DEFAULT_SCALE):
    """Return (logical_width, logical_height) in 1280x720 coordinates."""
    im = tex_img(tex, size=size, color=color, display=display, scale=scale)
    return im.size[0] / scale, im.size[1] / scale


def paste_tex(main_img, x, y, tex, size=16.0, color=(28, 34, 48), anchor="lm", a=1.0, display=True, scale=DEFAULT_SCALE):
    """Paste cached RGBA LaTeX formula onto main_img at logical (x, y); returns (w, h)."""
    if a <= 0.01:
        return measure_tex(tex, size=size, color=color, display=display, scale=scale)
    im = tex_img(tex, size=size, color=color, display=display, scale=scale)
    pw, ph = im.size
    if a < 0.99:
        im = im.copy()
        im.putalpha(im.getchannel("A").point(lambda v: int(v * a)))

    ox = {"l": 0.0, "m": pw / 2.0, "r": float(pw)}[anchor[0]]
    oy = {"t": 0.0, "m": ph / 2.0, "b": float(ph)}[anchor[1]]
    px = int(round(x * scale - ox))
    py = int(round(y * scale - oy))

    if main_img.mode == "RGBA":
        main_img.alpha_composite(im, (px, py))
    else:
        main_img.paste(im, (px, py), im)
    return pw / scale, ph / scale
