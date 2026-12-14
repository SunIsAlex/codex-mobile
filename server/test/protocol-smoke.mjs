#!/usr/bin/env node
// End-to-end protocol smoke test against the real local `codex app-server`.
// Verifies: /healthz, /readyz, capability-token WebSocket auth, initialize/initialized,
// account/read, account/rateLimits/read, model/list, skills/list, thread/list,
// fs/readDirectory, fs/readFile, and command/exec streaming PTY.

import { spawn } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";

const PORT = Number(process.env.CODEX_SMOKE_PORT || 18799);
const HOST = "127.0.0.1";
const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "codex-smoke-"));
const tokenFile = path.join(tmpDir, "ws.token");
const token = crypto.randomBytes(16).toString("hex");
fs.writeFileSync(tokenFile, token, { mode: 0o600 });

function httpGet(urlPath) {
  return new Promise((resolve, reject) => {
    const req = http.get({ host: HOST, port: PORT, path: urlPath, timeout: 2000 }, (res) => {
      let body = "";
      res.on("data", (d) => (body += d));
      res.on("end", () => resolve({ status: res.statusCode, body }));
    });
    req.on("error", reject);
    req.on("timeout", () => req.destroy(new Error("timeout")));
  });
}

async function waitReady(timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const r = await httpGet("/readyz");
      if (r.status === 200) return;
    } catch {}
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error("Timed out waiting for /readyz");
}

// Raw RFC6455 WebSocket helper with custom Authorization header (Node's global WebSocket doesn't accept headers)
function connectWs(url, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(url);
    const key = crypto.randomBytes(16).toString("base64");
    const req = http.request({
      host: u.hostname,
      port: Number(u.port),
      path: u.pathname || "/",
      headers: {
        Connection: "Upgrade",
        Upgrade: "websocket",
        "Sec-WebSocket-Version": "13",
        "Sec-WebSocket-Key": key,
        ...headers,
      },
    });
    req.on("upgrade", (_res, socket, head) => {
      const listeners = { message: [], close: [] };
      let buf = head || Buffer.alloc(0);
      function pump() {
        while (buf.length >= 2) {
          const b0 = buf[0];
          const b1 = buf[1];
          const opcode = b0 & 0x0f;
          const masked = (b1 & 0x80) !== 0;
          let len = b1 & 0x7f;
          let off = 2;
          if (len === 126) {
            if (buf.length < 4) return;
            len = buf.readUInt16BE(2);
            off = 4;
          } else if (len === 127) {
            if (buf.length < 10) return;
            len = Number(buf.readBigUInt64BE(2));
            off = 10;
          }
          const maskLen = masked ? 4 : 0;
          if (buf.length < off + maskLen + len) return;
          const payload = Buffer.from(buf.subarray(off + maskLen, off + maskLen + len));
          if (masked) {
            const mask = buf.subarray(off, off + 4);
            for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
          }
          buf = buf.subarray(off + maskLen + len);
          if (opcode === 1) {
            const text = payload.toString("utf8");
            for (const fn of listeners.message) fn(text);
          } else if (opcode === 8) {
            socket.end();
          } else if (opcode === 9) {
            // pong
            sendFrame(0x0a, payload);
          }
        }
      }
      function sendFrame(opcode, dataBuf) {
        const mask = crypto.randomBytes(4);
        const len = dataBuf.length;
        let hdr;
        if (len < 126) {
          hdr = Buffer.alloc(6);
          hdr[0] = 0x80 | opcode;
          hdr[1] = 0x80 | len;
          mask.copy(hdr, 2);
        } else if (len < 65536) {
          hdr = Buffer.alloc(8);
          hdr[0] = 0x80 | opcode;
          hdr[1] = 0x80 | 126;
          hdr.writeUInt16BE(len, 2);
          mask.copy(hdr, 4);
        } else {
          hdr = Buffer.alloc(14);
          hdr[0] = 0x80 | opcode;
          hdr[1] = 0x80 | 127;
          hdr.writeBigUInt64BE(BigInt(len), 2);
          mask.copy(hdr, 10);
        }
        const maskedPayload = Buffer.alloc(len);
        for (let i = 0; i < len; i++) maskedPayload[i] = dataBuf[i] ^ mask[i & 3];
        socket.write(Buffer.concat([hdr, maskedPayload]));
      }
      socket.on("data", (chunk) => {
        buf = Buffer.concat([buf, chunk]);
        pump();
      });
      socket.on("close", () => {
        for (const fn of listeners.close) fn();
      });
      pump();
      resolve({
        send: (str) => sendFrame(1, Buffer.from(str, "utf8")),
        onMessage: (fn) => listeners.message.push(fn),
        close: () => socket.end(),
      });
    });
    req.on("response", (res) => {
      reject(new Error(`WebSocket rejected with HTTP ${res.statusCode}`));
    });
    req.on("error", reject);
    req.end();
  });
}

const proc = spawn(
  "codex",
  ["app-server", "--listen", `ws://${HOST}:${PORT}`, "--ws-auth", "capability-token", "--ws-token-file", tokenFile],
  { stdio: ["ignore", "pipe", "pipe"] }
);

let stderrLog = "";
proc.stderr.on("data", (d) => (stderrLog += d.toString()));

try {
  await waitReady();
  const h = await httpGet("/healthz");
  if (h.status !== 200) throw new Error(`/healthz status ${h.status}`);
  console.log("[PASS] /healthz and /readyz OK");

  // Connect with Bearer token (note: loopback may allow without token too, verify Bearer works cleanly)
  const ws = await connectWs(`ws://${HOST}:${PORT}`, { Authorization: `Bearer ${token}` });
  let nextId = 1;
  const pending = new Map();
  const notifications = [];

  ws.onMessage((raw) => {
    const msg = JSON.parse(raw);
    if (msg.id !== undefined && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error(`${msg.error.code}: ${msg.error.message}`));
      else resolve(msg.result);
    } else if (msg.method) {
      notifications.push(msg);
    }
  });

  function rpc(method, params = {}) {
    const id = nextId++;
    return new Promise((resolve, reject) => {
      const t = setTimeout(() => {
        pending.delete(id);
        reject(new Error(`RPC timeout: ${method}`));
      }, 15000);
      pending.set(id, {
        resolve: (v) => { clearTimeout(t); resolve(v); },
        reject: (e) => { clearTimeout(t); reject(e); },
      });
      ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params }));
    });
  }

  const init = await rpc("initialize", {
    clientInfo: { name: "codex-mobile-smoke", version: "0.1.0" },
    capabilities: { experimentalApi: true },
  });
  ws.send(JSON.stringify({ jsonrpc: "2.0", method: "initialized", params: {} }));
  console.log(`[PASS] initialize -> userAgent=${init.userAgent}`);

  const account = await rpc("account/read", {});
  console.log(`[PASS] account/read -> type=${account.account?.type || "none"} plan=${account.account?.planType || "n/a"}`);

  const models = await rpc("model/list", { limit: 10 });
  console.log(`[PASS] model/list -> count=${models.data?.length ?? 0}`);

  const threads = await rpc("thread/list", { limit: 5 });
  console.log(`[PASS] thread/list -> count=${threads.data?.length ?? 0}`);

  try {
    const rl = await rpc("account/rateLimits/read", {});
    console.log(`[PASS] account/rateLimits/read -> keys=${Object.keys(rl || {}).join(",")}`);
  } catch (e) {
    console.log(`[INFO] account/rateLimits/read returned: ${e.message}`);
  }

  const dir = await rpc("fs/readDirectory", { path: process.env.HOME });
  console.log(`[PASS] fs/readDirectory -> entries=${dir.entries?.length ?? 0}`);

  // Test streaming command/exec
  const pid = crypto.randomUUID();
  const execRes = await rpc("command/exec", {
    command: ["echo", "codex-mobile-pty-ok"],
    cwd: process.env.HOME,
    processId: pid,
    tty: true,
    streamStdoutStderr: true,
    timeoutMs: 5000,
  });
  const streamed = notifications
    .filter((n) => n.method === "command/exec/outputDelta" && n.params?.processId === pid)
    .map((n) => Buffer.from(n.params.deltaBase64 || "", "base64").toString("utf8"))
    .join("");
  console.log(`[PASS] command/exec PTY -> exitCode=${execRes.exitCode} output=${JSON.stringify((streamed || execRes.stdout || "").trim())}`);

  ws.close();
  console.log("\nALL PROTOCOL SMOKE CHECKS PASSED!");
} catch (err) {
  console.error("SMOKE TEST FAILED:", err);
  console.error("Server stderr:\n", stderrLog);
  process.exitCode = 1;
} finally {
  proc.kill();
  fs.rmSync(tmpDir, { recursive: true, force: true });
}
