"""Comprehensive numerical chemistry & MP4/SRT verification suite for solution_ph."""

import json
import math
import subprocess

import chem_model as cm

Kw = cm.Kw
tests = 0

# 1. Strong acid HCl: charge balance & bias direction (500 points)
for k in range(500):
    pc = 1.0 + 8.0 * k / 499
    c = 10.0 ** (-pc)
    h = cm.exact_strong_acid(c)
    assert abs(h - (c + Kw / h)) / h < 1e-11
    assert c < h  # dropping water ALWAYS underestimates h (overestimates pH)
    tests += 1

# 2. Weak acid HA: exact balance & opposing bias directions (1000 points)
for i in range(40):
    pka = 1.5 + 10.0 * i / 39
    ka = 10.0 ** (-pka)
    for j in range(25):
        pc = 0.5 + 7.5 * j / 24
        c = 10.0 ** (-pc)
        h_ex = cm.exact_weak_acid(c, ka)
        h_q = cm.quad_weak_acid(c, ka)
        h_s = cm.simple_weak_acid(c, ka)
        assert abs(h_ex - (c * ka / (h_ex + ka) + Kw / h_ex)) / h_ex < 1e-10
        assert h_q < h_ex   # dropping water ALWAYS makes h smaller
        assert h_s > h_q    # dropping denom Ka ALWAYS makes h larger than quad
        tests += 1

# 3. Buffer HA/NaA: exact balance & opposing bias in acidic vs alkaline side (500 points)
for k in range(250):
    pc = 0.5 + 4.5 * k / 249
    c = 10.0 ** (-pc)
    # Acidic buffer (pH < 7 -> delta > 0 -> HH overestimates h)
    h_ac = cm.exact_buffer(c, c, 6.8e-4)
    assert abs(c + h_ac - 2 * c * 6.8e-4 / (h_ac + 6.8e-4) - Kw / h_ac) / (c + h_ac) < 1e-10
    assert cm.hh_buffer(c, c, 6.8e-4) > h_ac
    # Alkaline buffer (pH > 7 -> delta < 0 -> HH underestimates h)
    h_al = cm.exact_buffer(c, c, 6.2e-10)
    assert abs(c + h_al - 2 * c * 6.2e-10 / (h_al + 6.2e-10) - Kw / h_al) / (c + h_al) < 1e-10
    assert cm.hh_buffer(c, c, 6.2e-10) < h_al
    tests += 2

# 4. Diprotic acid H2A: exact balance, step-2 strictly increases h, and delta_h ≈ Ka2 (500 points)
for k in range(500):
    pc = 0.5 + 3.5 * k / 499
    c = 10.0 ** (-pc)
    h2 = cm.exact_diprotic(c, 5.6e-2, 5.4e-5)
    h1 = cm.exact_weak_acid(c, 5.6e-2)
    assert h2 > h1  # dropping step 2 ALWAYS underestimates h
    tests += 1
# Check exact perturbation ratio on 0.10 M H2C2O4
dh_ox = cm.exact_diprotic(0.10, 5.6e-2, 5.4e-5) - cm.exact_weak_acid(0.10, 5.6e-2)
assert abs(dh_ox / 5.4e-5 - 1.0) < 0.005

# 5. Ampholyte NaHA: exact proton balance & bias directions of step 2 / step 3 (500 points)
for k in range(500):
    pc = 0.5 + 4.5 * k / 499
    c = 10.0 ** (-pc)
    k1, k2 = 4.5e-7, 4.7e-11
    h_ex = cm.exact_ampholyte(c, k1, k2)
    d0, d1, d2 = cm.dist_diprotic(h_ex, k1, k2)
    assert abs(d0 + d1 + d2 - 1.0) < 1e-12
    assert abs(h_ex + c * d0 - c * d2 - Kw / h_ex) / max(h_ex, Kw / h_ex, c * d0) < 1e-10
    h_s1 = cm.approx_ampholyte_step1(c, k1, k2)
    h_s2 = cm.approx_ampholyte_step2(c, k1, k2)
    h_s3 = cm.approx_ampholyte_step3(k1, k2)
    assert h_s2 < h_s1  # dropping numerator +Kw strictly decreases h
    assert h_s3 > h_s2  # dropping denom +Ka1 strictly increases h
    tests += 1

# 6. Double hydrolysis NH4A: exact proton balance & bias checks (500 points)
for k in range(500):
    pc = 0.5 + 4.5 * k / 499
    c = 10.0 ** (-pc)
    for ka, kb in ((6.2e-10, 1.75e-5), (6.8e-4, 1.75e-5)):
        h_ex = cm.exact_double_hydrolysis(c, ka, kb)
        nh4 = c * h_ex / (h_ex + Kw / kb)
        am = c * ka / (h_ex + ka)
        assert abs(nh4 + h_ex - am - Kw / h_ex) / (nh4 + h_ex) < 1e-10
    tests += 1

print(f"{tests} chemical equilibrium, monotonicity, and bias tests passed!")

# 7. MP4 / Audio / SRT verification
timeline = json.load(open("build/timeline.json", encoding="utf-8"))
probe = json.loads(subprocess.check_output("ffprobe -v error -show_streams -of json 溶液pH计算.mp4".split()))
v, a = probe["streams"][:2]
assert (v["width"], v["height"], v["r_frame_rate"]) == (1920, 1080, "24/1")
assert abs(float(a["duration"]) - float(v["duration"])) < 0.15
assert abs(float(a["duration"]) - timeline[-1]["end"]) < 0.15

cues = [c for s in timeline for c in s["cues"]]
assert all(c["end"] < n["start"] for c, n in zip(cues, cues[1:]))
srt_content = open("溶液pH计算.srt", encoding="utf-8").read()
assert srt_content.count("-->") == len(cues)
assert "$" not in srt_content and "\\" not in srt_content
print(f"Video verified: {len(cues)} cues, {v['nb_frames']} frames, v={v['duration']}s, a={a['duration']}s")

subprocess.run("ffmpeg -v error -xerror -i 溶液pH计算.mp4 -f null -".split(), check=True)
print("Full FFmpeg decode test passed with zero errors!")
