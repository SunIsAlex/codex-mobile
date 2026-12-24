"""Upload 溶液pH计算.mp4 + cover.jpg to Bilibili via Web UPOS API."""

import base64
import json
import math
import os
import time
import requests

CRED_PATH = "/data/data/com.termux/files/home/.config/bilibili-panel/web_session.json"
VIDEO_PATH = "/data/data/com.termux/files/home/codex-mobile/solution_ph/溶液pH计算.mp4"
COVER_PATH = "/data/data/com.termux/files/home/codex-mobile/solution_ph/cover.jpg"

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

TITLE = "别再死背 pH 公式！用数学思维逐步推导弱酸、缓冲、酸式盐、双水解与误差边界【高中化学】"
TAG = "高中化学,高考化学,溶液pH计算,弱酸弱碱,缓冲溶液,酸式盐,双水解,分布分数,化学平衡,知识科普"
TID = 201  # 知识 · 科学科普
DESC = """高中与大学衔接的溶液 pH 计算（强酸极稀、一元弱酸弱碱、单水解、缓冲溶液、多元弱酸、酸式盐、弱酸弱碱盐双水解）总有一长串近似公式，但什么时候该用哪一条、省去哪一项会让算出的 pH 偏大还是偏小？
本片采用 3Blue1Brown 风格数学动画 + 全程精确数值求解 + 真 LaTeX 推导，从电荷/物料/质子守恒与分布分数出发，用“单调交点定理”严格证明每一步近似的偏差方向与 5%（|ΔpH| ≤ 0.02）适用门槛，最后用一张五体系稀释地图和速查总表彻底打通全部公式！

00:00 01 · 别再死背 pH 公式：先看精确方程
01:21 02 · 强酸极稀溶液：水的电离何时不能省？
02:45 03 · 一元弱酸（上）：分布分数与两步近似
04:45 04 · 误差相图、一元弱碱与单水解盐
06:15 05 · 缓冲溶液：酸碱两侧，偏差恰好相反
07:51 06 · 多元弱酸：分布分数连比与二级电离贡献
09:40 07 · 酸式盐：√(Ka1·Ka2) 是怎样三步“砍”出来的？
11:32 08 · 双水解盐：为什么和酸式盐同构？
13:04 09 · 一张稀释地图，看穿所有公式的崩溃点
14:37 10 · 数学思维三步闭环：一张表带走全部公式"""


def load_session():
    with open(CRED_PATH, encoding="utf-8") as f:
        data = json.load(f)
    cookies = data["cookies"]
    sess = requests.Session()
    sess.headers.update({
        "User-Agent": UA,
        "Referer": "https://member.bilibili.com/platform/upload/video/frame",
        "Origin": "https://member.bilibili.com",
    })
    for k, v in cookies.items():
        sess.cookies.set(k, v, domain=".bilibili.com", path="/")
    csrf = cookies.get("bili_jct", "")
    if not csrf:
        raise RuntimeError("Missing bili_jct CSRF cookie.")
    return sess, csrf


def upload_cover(sess, csrf, cover_path):
    with open(cover_path, "rb") as f:
        b64 = base64.b64encode(f.read()).decode("ascii")
    r = sess.post(
        "https://member.bilibili.com/x/vu/web/cover/up",
        data={"csrf": csrf, "cover": f"data:image/jpeg;base64,{b64}"},
        timeout=30,
    )
    r.raise_for_status()
    res = r.json()
    if res.get("code") != 0:
        raise RuntimeError(f"Cover upload failed: {res}")
    url = res["data"]["url"]
    print(f"Cover uploaded: {url}", flush=True)
    return url


def put_chunk_with_retry(upload_url, params, chunk, auth, max_attempts=3, backoff=2.0):
    last_exc = None
    for attempt in range(1, max_attempts + 1):
        try:
            r_put = requests.put(
                upload_url,
                params=params,
                data=chunk,
                headers={
                    "X-Upos-Auth": auth,
                    "User-Agent": UA,
                    "Content-Type": "application/octet-stream",
                },
                timeout=120,
            )
            r_put.raise_for_status()
            return r_put
        except Exception as exc:
            last_exc = exc
            if attempt < max_attempts:
                print(
                    f"  Chunk {params['partNumber']} attempt {attempt} failed ({exc}), retrying in {backoff:.0f}s...",
                    flush=True,
                )
                time.sleep(backoff)
    raise last_exc


def upload_video_upos(sess, video_path):
    fsize = os.path.getsize(video_path)
    fname = os.path.basename(video_path)
    r = sess.get(
        "https://member.bilibili.com/preupload",
        params={
            "name": fname,
            "size": fsize,
            "r": "upos",
            "profile": "ugcupos/bup",
            "ssl": 0,
            "version": "2.14.0",
            "build": "2140000",
            "probe_version": "20221109",
        },
        timeout=20,
    )
    r.raise_for_status()
    pre = r.json()
    if "upos_uri" not in pre:
        raise RuntimeError(f"Preupload failed: {pre}")

    upos_uri = pre["upos_uri"]
    endpoint = pre["endpoint"]
    if endpoint.startswith("//"):
        endpoint = "https:" + endpoint
    auth = pre["auth"]
    biz_id = pre["biz_id"]
    chunk_size = int(pre.get("chunk_size", 10485760))

    rel_path = upos_uri.removeprefix("upos://")
    remote_filename = os.path.splitext(os.path.basename(rel_path))[0]
    upload_url = f"{endpoint}/{rel_path}"

    r_init = requests.post(
        upload_url,
        params={
            "uploads": "",
            "output": "json",
            "profile": "ugcupos/bup",
            "filesize": fsize,
            "partsize": chunk_size,
            "biz_id": biz_id,
        },
        headers={"X-Upos-Auth": auth, "User-Agent": UA},
        timeout=20,
    )
    r_init.raise_for_status()
    init_res = r_init.json()
    upload_id = init_res["upload_id"]

    total_chunks = math.ceil(fsize / chunk_size)
    parts = []
    print(f"Uploading {fname} ({fsize / (1024 * 1024):.1f} MB) in {total_chunks} chunks...", flush=True)
    with open(video_path, "rb") as f:
        for idx in range(total_chunks):
            offset = idx * chunk_size
            chunk = f.read(chunk_size)
            clen = len(chunk)
            r_put = put_chunk_with_retry(
                upload_url,
                {
                    "partNumber": idx + 1,
                    "uploadId": upload_id,
                    "chunk": idx,
                    "chunks": total_chunks,
                    "size": clen,
                    "start": offset,
                    "end": offset + clen,
                    "total": fsize,
                },
                chunk,
                auth,
            )
            etag = r_put.headers.get("ETag", "etag").strip('"')
            parts.append({"partNumber": idx + 1, "eTag": etag})
            print(f"  Chunk {idx + 1}/{total_chunks} uploaded ({(offset + clen) * 100 / fsize:.0f}%)", flush=True)

    r_done = requests.post(
        upload_url,
        params={
            "output": "json",
            "name": fname,
            "profile": "ugcupos/bup",
            "uploadId": upload_id,
            "biz_id": biz_id,
        },
        json={"parts": parts},
        headers={"X-Upos-Auth": auth, "User-Agent": UA},
        timeout=30,
    )
    r_done.raise_for_status()
    done_res = r_done.json()
    if done_res.get("OK") != 1:
        raise RuntimeError(f"UPOS complete failed: {done_res}")
    print(f"Video stream uploaded: filename={remote_filename}", flush=True)
    return remote_filename


def submit_archive(sess, csrf, remote_filename, cover_url):
    payload = {
        "copyright": 1,
        "videos": [{"filename": remote_filename, "title": "P1", "desc": ""}],
        "source": "",
        "tid": TID,
        "cover": cover_url,
        "title": TITLE,
        "tag": TAG,
        "desc_format_id": 0,
        "desc": DESC,
        "dynamic": "",
        "interactive": 0,
        "act_reserve_create": 0,
        "no_reprint": 1,
        "open_elec": 0,
        "subtitle": {"open": 0, "lan": ""},
        "dolby": 0,
        "lossless_music": 0,
        "web_os": 3,
        "csrf": csrf,
    }
    r = sess.post(
        "https://member.bilibili.com/x/vu/web/add/v3",
        params={"csrf": csrf},
        json=payload,
        timeout=30,
    )
    r.raise_for_status()
    res = r.json()
    if res.get("code") != 0:
        raise RuntimeError(f"Archive submit failed (code={res.get('code')}): {res}")
    data = res.get("data", {})
    print(f"UPLOAD_SUCCESS bvid={data.get('bvid')} aid={data.get('aid')}", flush=True)
    return data


def main():
    sess, csrf = load_session()
    nav = sess.get("https://api.bilibili.com/x/web-interface/nav", timeout=10).json()
    if not nav.get("data", {}).get("isLogin"):
        raise RuntimeError(f"Session invalid or expired: code={nav.get('code')}")
    print(f"Authenticated as: {nav['data'].get('uname')} (mid={nav['data'].get('mid')})", flush=True)

    cover_url = upload_cover(sess, csrf, COVER_PATH)
    remote_filename = upload_video_upos(sess, VIDEO_PATH)
    submit_archive(sess, csrf, remote_filename, cover_url)


if __name__ == "__main__":
    main()
