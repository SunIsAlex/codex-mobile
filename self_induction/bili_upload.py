"""Upload 自感.mp4 + cover.jpg to Bilibili via Web UPOS API."""

import base64
import json
import math
import os
import time
import requests

CRED_PATH = "/data/data/com.termux/files/home/.config/bilibili-panel/web_session.json"
VIDEO_PATH = "/data/data/com.termux/files/home/codex-mobile/self_induction/自感.mp4"
COVER_PATH = "/data/data/com.termux/files/home/codex-mobile/self_induction/cover.jpg"

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

TITLE = "断电的一瞬间，谁的电流反向了？用高中导数定量讲透通电自感与断电自感【物理动画】"
TAG = "高中物理,高考物理,电磁感应,自感,通电自感,断电自感,电感,RL电路,物理动画,知识科普"
TID = 201  # 知识 · 科学科普
DESC = """高中物理讲通电自感与断电自感，往往只停留在“阻碍电流变化”的定性口诀。本片从定量角度出发，用 3Blue1Brown 风格动画 + 高中一元函数导数直觉，带你一步步猜出 RL 电路的指数规律、算清通断电瞬间电感与线圈两端截然不同的电压读数、彻底分清“电流反向”与“灯泡闪亮”的严格条件，并推导出磁场储能公式 W = (1/2)Li² 与一阶线性电路三要素法！

00:00 01 · 断电的一瞬间，谁的电流反向了？
00:49 02 · 电压藏在斜率里
01:42 03 · 让斜率画出电流
02:35 04 · 离终点还差多少？
03:46 05 · 0.5 s 之后
04:46 06 · 电源离场，电流改道
05:44 07 · 为什么快了 4 倍？
06:38 08 · 反向就一定更亮吗？
07:47 09 · 磁场里的 4.5 J
08:45 10 · 换一张电路图怎么办？"""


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
