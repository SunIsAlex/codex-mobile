"""Synthesize Chinese narration via edge-tts, measure durations, and write build/timeline.json."""

import asyncio
import hashlib
import json
import os
import subprocess
import edge_tts
from script import SCENES

VOICE = "zh-CN-YunxiNeural"
RATE = "-2%"
OUT = "build/audio"
LEAD = 0.70   # silence before first cue in each scene
GAP = 0.42    # pause between cues
TAIL = 1.10   # silence after last cue in each scene


def clip(si, li):
    """Clip path keyed by voice + rate + spoken text so edits invalidate stale audio."""
    ln = SCENES[si]["lines"][li]
    spoken = ln[1] if len(ln) >= 2 else ln[0]
    key = hashlib.sha1((VOICE + RATE + spoken).encode("utf-8")).hexdigest()[:14]
    return spoken, f"{OUT}/{key}.mp3"


def duration(path):
    return float(
        subprocess.check_output(
            [
                "ffprobe",
                "-v", "error",
                "-show_entries", "format=duration",
                "-of", "csv=p=0",
                path,
            ]
        ).decode().strip()
    )


async def synth(text, path, sem):
    async with sem:
        if os.path.exists(path) and os.path.getsize(path) > 0:
            return
        for attempt in range(5):
            tmp = path + ".tmp"
            try:
                await edge_tts.Communicate(text, VOICE, rate=RATE).save(tmp)
                if os.path.exists(tmp) and os.path.getsize(tmp) > 0:
                    os.replace(tmp, path)
                    await asyncio.sleep(0.15)
                    return
            except Exception as exc:
                if os.path.exists(tmp):
                    os.remove(tmp)
                if attempt == 4:
                    raise RuntimeError(f"TTS failed after 5 attempts for: {text}") from exc
                await asyncio.sleep(1.0 + attempt * 0.8)


async def main():
    os.makedirs(OUT, exist_ok=True)
    for fname in os.listdir(OUT):
        p = os.path.join(OUT, fname)
        if fname.endswith(".tmp") or os.path.getsize(p) == 0:
            os.remove(p)

    sem = asyncio.Semaphore(2)
    jobs = []
    for si, sc in enumerate(SCENES):
        for li in range(len(sc["lines"])):
            spoken, path = clip(si, li)
            jobs.append(synth(spoken, path, sem))
    await asyncio.gather(*jobs)

    timeline = []
    t = 0.0
    for si, sc in enumerate(SCENES):
        start = t
        cur = t + LEAD
        cues = []
        for li, ln in enumerate(sc["lines"]):
            sub_text = ln[0]
            _, p = clip(si, li)
            d = duration(p)
            cues.append(dict(file=p, start=cur, end=cur + d, text=sub_text))
            cur += d + GAP
        t = cur - GAP + TAIL
        timeline.append(
            dict(
                kind=sc["kind"],
                tag=sc["tag"],
                title=sc["title"],
                start=start,
                end=t,
                cues=cues,
            )
        )
        print(f"Scene {si:02d} ({sc['kind']:14s}): {len(cues)} cues, {t - start:5.1f}s")

    os.makedirs("build", exist_ok=True)
    with open("build/timeline.json", "w", encoding="utf-8") as f:
        json.dump(timeline, f, ensure_ascii=False, indent=2)
    print(f"Total video duration: {t:.2f}s ({t / 60:.2f} min)")


if __name__ == "__main__":
    asyncio.run(main())
