# codex-mobile

Native Android client (Kotlin + Jetpack Compose) for **OpenAI Codex CLI** (`codex app-server`), built to speak directly to Codex's official WebSocket JSON-RPC 2.0 protocol — no custom proxy or CLI stdout scraping required.

## Architecture

```text
Android · codex-mobile (Kotlin + Jetpack Compose)
  Home · Session · In-App SVG/HTML/Image Preview · Diff · Files · Terminal · Usage · Settings
  Foreground Service (CodexService) → Android 16 Live Update progress & approval notifications
          │
          │ WebSocket JSON-RPC 2.0 (ws://127.0.0.1:8780, Bearer capability-token)
          │
Termux / Host · codex app-server (codex-cli 0.156+ / 0.177.4+)
  Threads · Turns · Models · Skills · Rate Limits · FS · Interactive PTY
```

## Features

- **Dual Mode — Agent + Lean Direct Chat**:
  - **Agent Mode**: Speaks native `codex app-server` JSON-RPC 2.0 over WebSocket (`initialize` → `initialized`, `thread/*`, `turn/*`, `model/list`, `skills/list`, `account/read`, `account/rateLimits/read`, `fs/*`, `fuzzyFileSearch`, `command/exec*`).
  - **Direct Chat Mode (Low-Token API)**: Independent streaming client for OpenAI's `POST /v1/responses` SSE API — works even when Termux & `codex app-server` are completely stopped, with ~20-token baseline overhead (no agent prompts or tool schemas), local JSON + image persistence, per-turn token breakdown (`input / cached / output / reasoning`), Keystore AES-GCM API key storage, and full Markdown/LaTeX/SVG/HTML rendering.
- **Live Streaming Chat & Reasoning**: Real-time token streaming with Markdown + KaTeX LaTeX math (`RichText`), collapsible reasoning blocks, command execution cards, file change cards, MCP/WebSearch/sub-agent cards, turn plan banner, and Steer / Interrupt / Fork / Rename / Compact / Archive actions.
- **In-App SVG, HTML, Image & File Previews**:
  - Automatically renders Markdown image embeds (`![alt](./chart.svg)`, PNG/JPG/WebP/GIF) and fenced `svg` / `html` code blocks inline with **Preview / Code** toggle and **Expand** fullscreen viewer.
  - Local file links (`[Download the SVG](./intelligence.svg)`) and workspace files open directly in a zoomable fullscreen WebView / image / source viewer.
- **Interactive Approvals & User Input**: Handles `item/commandExecution/requestApproval`, `item/fileChange/requestApproval`, `item/permissions/requestApproval`, `item/tool/requestUserInput`, and `mcpServer/elicitation/request` both inline (Allow once / Allow session / Decline / Cancel) and from background Android notifications.
- **Diffs & Workspace File Browser**: Per-turn unified hunk diff viewer, directory browser with breadcrumbs, debounced fuzzy search (`fuzzyFileSearch`), and file preview.
- **Interactive Multi-Tab PTY Terminal**: Bundled `xterm.js` WebView backed by `command/exec*` PTY with a 2-row Termux extra-keys bar (`ESC`, `TAB`, sticky `CTRL`/`ALT`, arrows, `HOME`/`END`, `PGUP`/`PGDN`, `^C`, `^D`, paste, font sizing).
- **Secure Pairing & Auto-Revive**: `server/codex-server.sh` manages a `0600` capability token, pairs via `codexmobile://pair?host=...&port=...&token=...` with explicit confirmation, protects stored tokens with Android Keystore AES-GCM, and supports one-tap local server launch via Termux `RUN_COMMAND`.

## Quick Start (Termux on Android)

1. Install the APK from [Releases](../../releases).
2. Ensure `codex` (`codex-cli >= 0.156`, tested up to `0.177.4` with `gpt-6.3-astra` / `gpt-6.2-sol`) is installed and authenticated in Termux (`codex login` or API key in `~/.codex/auth.json`).
3. Start the server and pair automatically:

```bash
bash server/codex-server.sh start --port 8780 --pair
```

Other server commands:

```bash
bash server/codex-server.sh status
bash server/codex-server.sh restart --pair
bash server/codex-server.sh logs 100
bash server/codex-server.sh stop
```

To enable one-tap launch and automatic local server revival from the Android app, add this line to `~/.termux/termux.properties` and run `termux-reload-settings`:

```properties
allow-external-apps = true
```

## Build & Verification

Live protocol smoke test against local `codex app-server`:

```bash
node server/test/protocol-smoke.mjs
```

JVM unit & `MockWebServer` bidirectional wire tests:

```bash
./tools/build testDebugUnitTest
```

Build APKs (uses Termux `aapt2` via `tools/build`, or `./gradlew` on desktop):

```bash
./tools/build assembleDebug
./tools/build assembleRelease
```

## License

[MIT](LICENSE)
