"""Parallel 10-chapter renderer and MP4/SRT muxer for solution_ph."""

import json
import os
import subprocess
import sys
import time
from multiprocessing import Pool
from pathlib import Path

import render
import tts


def build_timeline():
    timeline = []
    start = 0.0
    for si, sc in enumerate(tts.SCENES):
        cur = start + tts.LEAD
        cues = []
        for li, ln in enumerate(sc["lines"]):
            text = ln[0]
            _, path = tts.clip(si, li)
            if not os.path.exists(path):
                raise FileNotFoundError(f"Missing audio clip: {path}")
            dur = tts.duration(path)
            cues.append(dict(file=path, start=cur, end=cur + dur, text=text))
            cur += dur + tts.GAP
        end = cur - tts.GAP + tts.TAIL
        timeline.append(dict(kind=sc["kind"], title=sc["title"], cues=cues, start=start, end=end))
        start = end
    return timeline


def render_part(args):
    si, s = args
    path = "build/part%02d.mp4" % si
    start, end = s["start"], s["end"]
    print(f"Rendering {si:02d} ({end - start:.2f}s)", flush=True)
    tmp = path + ".tmp.mp4"
    enc = subprocess.Popen(
        (
            "ffmpeg -y -loglevel error -f rawvideo -pixel_format rgb24 "
            "-video_size 1920x1080 -framerate 24 -i - "
            "-c:v libx264 -preset ultrafast -crf 16 -pix_fmt yuv420p " + tmp
        ).split(),
        stdin=subprocess.PIPE,
    )
    for n in range(round(start * 24), round(end * 24)):
        enc.stdin.write(render.frame(s, n / 24).tobytes())
    enc.stdin.close()
    assert enc.wait() == 0
    os.replace(tmp, path)
    print(f"Done {si:02d} {time.ctime()}", flush=True)
    return si


def run(force=False, workers=4):
    timeline = build_timeline()
    Path("build/timeline.json").write_text(json.dumps(timeline, ensure_ascii=False, indent=2), encoding="utf-8")
    # Precompile all MathJax formulas and in-plot labels before forking workers!
    render.precompile_all(timeline)
    # Warm-up one frame per scene across all acts so every in-plot MathJax label is cached on disk before Pool fork!
    for s in timeline:
        for frac in (0.12, 0.45, 0.84):
            render.frame(s, s["start"] + frac * (s["end"] - s["start"]))

    parts = ["file 'part%02d.mp4'" % si for si in range(len(timeline))]
    Path("build/parts.txt").write_text("\n".join(parts), encoding="utf-8")

    jobs = []
    for si, s in enumerate(timeline):
        path = "build/part%02d.mp4" % si
        if force or not os.path.exists(path):
            jobs.append((si, s))

    if jobs:
        with Pool(min(workers, len(jobs))) as pool:
            pool.map(render_part, jobs)

    render.audio(timeline)
    subprocess.run(
        "ffmpeg -loglevel warning -y -f concat -safe 0 -i build/parts.txt -i build/voice.wav "
        "-c:v copy -c:a aac -b:a 128k -movflags +faststart 溶液pH计算.mp4".split(),
        check=True,
    )
    subprocess.run(["python3", "render.py", "preview"], check=True)
    print("ALL DONE:", round(timeline[-1]["end"], 2))


if __name__ == "__main__":
    run(force="--force" in sys.argv)
