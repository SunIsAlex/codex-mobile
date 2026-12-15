#!/data/data/com.termux/files/usr/bin/bash
# Manage the local `codex app-server` WebSocket daemon in Termux and pair with codex-mobile.
#
# Usage:
#   codex-server.sh start [--port 8780] [--host 127.0.0.1] [--pair] [--replace] [--no-auth]
#   codex-server.sh restart [--port 8780] [--host 127.0.0.1] [--pair] [--no-auth]
#   codex-server.sh stop
#   codex-server.sh status [--port 8780] [--host 127.0.0.1]
#   codex-server.sh url
#   codex-server.sh pair
#   codex-server.sh logs [lines]
set -euo pipefail

STATE_DIR="${HOME}/.local/state/codex-mobile"
PID_FILE="${STATE_DIR}/server.pid"
LOG_FILE="${STATE_DIR}/server.log"
TOKEN_FILE="${STATE_DIR}/ws.token"
META_FILE="${STATE_DIR}/server.meta"

mkdir -p "$STATE_DIR"
chmod 700 "$STATE_DIR" 2>/dev/null || true

cmd="${1:-start}"
if [ $# -gt 0 ]; then shift; fi

HOST="${CODEX_MOBILE_HOST:-127.0.0.1}"
PORT="${CODEX_MOBILE_PORT:-8780}"
DO_PAIR=0
DO_REPLACE=0
USE_AUTH=1
[ "$cmd" = "restart" ] && DO_REPLACE=1

if [ "$cmd" = "logs" ]; then
  LINES="${1:-100}"
  if [ -f "$LOG_FILE" ]; then
    tail -n "$LINES" "$LOG_FILE"
  else
    echo "No log file at $LOG_FILE"
  fi
  exit 0
fi

while [ $# -gt 0 ]; do
  case "$1" in
    --host)
      HOST="${2:?missing value for --host}"
      shift 2
      ;;
    --port)
      PORT="${2:?missing value for --port}"
      shift 2
      ;;
    --pair)
      DO_PAIR=1
      shift
      ;;
    --replace)
      DO_REPLACE=1
      shift
      ;;
    --no-auth)
      USE_AUTH=0
      shift
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 2
      ;;
  esac
done

ensure_token() {
  if [ ! -s "$TOKEN_FILE" ]; then
    umask 077
    if command -v openssl >/dev/null 2>&1; then
      openssl rand -hex 24 > "$TOKEN_FILE"
    elif command -v python3 >/dev/null 2>&1; then
      python3 -c 'import secrets; print(secrets.token_hex(24), end="")' > "$TOKEN_FILE"
    else
      node -e 'process.stdout.write(require("node:crypto").randomBytes(24).toString("hex"))' > "$TOKEN_FILE"
    fi
  fi
  chmod 600 "$TOKEN_FILE"
}

read_token() {
  if [ "$USE_AUTH" -eq 1 ] && [ -s "$TOKEN_FILE" ]; then
    tr -d '\r\n' < "$TOKEN_FILE"
  fi
}

probe_http() {
  local path="$1"
  node -e '
    const http = require("node:http");
    const req = http.get({ host: process.argv[1], port: Number(process.argv[2]), path: process.argv[3], timeout: 1500 }, (res) => {
      res.resume();
      process.exit(res.statusCode >= 200 && res.statusCode < 300 ? 0 : 1);
    });
    req.on("error", () => process.exit(1));
    req.on("timeout", () => { req.destroy(); process.exit(1); });
  ' "$HOST" "$PORT" "$path"
}

probe_tcp() {
  node -e '
    const net = require("node:net");
    const s = net.connect({ host: process.argv[1], port: Number(process.argv[2]) });
    s.setTimeout(1500);
    s.on("connect", () => { s.destroy(); process.exit(0); });
    s.on("error", () => process.exit(1));
    s.on("timeout", () => { s.destroy(); process.exit(1); });
  ' "$HOST" "$PORT"
}

load_meta() {
  if [ -f "$META_FILE" ]; then
    # shellcheck disable=SC1090
    source "$META_FILE" 2>/dev/null || true
  fi
}

save_meta() {
  umask 077
  cat > "$META_FILE" <<EOF
HOST='${HOST}'
PORT='${PORT}'
USE_AUTH='${USE_AUTH}'
EOF
  chmod 600 "$META_FILE"
}

build_ws_url() {
  printf 'ws://%s:%s' "$HOST" "$PORT"
}

build_pair_link() {
  local tok
  tok=$(read_token)
  if [ -n "$tok" ]; then
    printf 'codexmobile://pair?host=%s&port=%s&token=%s' "$HOST" "$PORT" "$tok"
  else
    printf 'codexmobile://pair?host=%s&port=%s' "$HOST" "$PORT"
  fi
}

pair_app() {
  local deep_link
  deep_link=$(build_pair_link)
  echo "Pairing codex-mobile with ws://${HOST}:${PORT}"
  # Target app.codexmobile explicitly so token never leaks to unintended handlers.
  am start -a android.intent.action.VIEW -p app.codexmobile -d "$deep_link" >/dev/null 2>&1 \
    || am start -a android.intent.action.VIEW -d "$deep_link" >/dev/null 2>&1 \
    || true
}

stop_existing() {
  if [ -f "$PID_FILE" ]; then
    local old_pid
    old_pid=$(cat "$PID_FILE" 2>/dev/null || true)
    if [ -n "$old_pid" ] && kill -0 "$old_pid" 2>/dev/null; then
      kill "$old_pid" 2>/dev/null || true
      local w=0
      while kill -0 "$old_pid" 2>/dev/null && [ $w -lt 20 ]; do
        sleep 0.15
        w=$((w + 1))
      done
      if kill -0 "$old_pid" 2>/dev/null; then
        kill -9 "$old_pid" 2>/dev/null || true
      fi
    fi
    rm -f "$PID_FILE"
  fi

  if [ "$DO_REPLACE" -eq 1 ]; then
    local pids p w=0
    pids=$(ps -eo pid=,args= 2>/dev/null | awk -v pat="ws://${HOST}:${PORT}" '$0 ~ /codex.*app-server/ && index($0, pat) > 0 {print $1}' || true)
    for p in $pids; do
      [ "$p" != "$$" ] && kill "$p" 2>/dev/null || true
    done
    while probe_tcp && [ $w -lt 25 ]; do
      sleep 0.2
      w=$((w + 1))
    done
    if probe_tcp; then
      pids=$(ps -eo pid=,args= 2>/dev/null | awk -v pat="ws://${HOST}:${PORT}" '$0 ~ /codex.*app-server/ && index($0, pat) > 0 {print $1}' || true)
      for p in $pids; do
        [ "$p" != "$$" ] && kill -9 "$p" 2>/dev/null || true
      done
      sleep 0.4
    fi
  fi
}

do_start() {
  # Serialize concurrent start/revive calls from Android + Termux
  if command -v flock >/dev/null 2>&1; then
    exec 9>"${STATE_DIR}/server.lock"
    flock -w 15 9 || { echo "codex-server.sh: another start is in progress" >&2; return 1; }
  fi

  if [ "$USE_AUTH" -eq 1 ]; then
    ensure_token
  fi

  if [ "$DO_REPLACE" -eq 0 ] && probe_http "/readyz"; then
    save_meta
    echo "codex app-server already running on $(build_ws_url)"
    if [ "$DO_PAIR" -eq 1 ]; then
      pair_app
    fi
    return 0
  fi

  stop_existing
  if probe_tcp; then
    echo "codex-server.sh: port ${HOST}:${PORT} is already in use (pass --replace or run 'restart')" >&2
    return 1
  fi

  local codex_bin
  codex_bin=$(command -v codex || echo "${PREFIX:-/data/data/com.termux/files/usr}/bin/codex")
  if [ ! -x "$codex_bin" ]; then
    echo "codex-server.sh: codex binary not found at $codex_bin" >&2
    return 1
  fi

  if [ -f "$LOG_FILE" ] && [ "$(wc -c < "$LOG_FILE")" -gt 2097152 ]; then
    tail -n 200 "$LOG_FILE" > "${LOG_FILE}.tmp" && mv "${LOG_FILE}.tmp" "$LOG_FILE"
  fi

  local ver
  ver=$("$codex_bin" --version 2>/dev/null || echo "unknown")
  printf '\n--- codex-server start %s (%s) listen=ws://%s:%s auth=%s ---\n' \
    "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$ver" "$HOST" "$PORT" "$USE_AUTH" >> "$LOG_FILE"
  chmod 600 "$LOG_FILE" 2>/dev/null || true

  local -a args=(app-server --listen "ws://${HOST}:${PORT}")
  if [ "$USE_AUTH" -eq 1 ]; then
    args+=(--ws-auth capability-token --ws-token-file "$TOKEN_FILE")
  fi

  setsid nohup "$codex_bin" "${args[@]}" >> "$LOG_FILE" 2>&1 </dev/null 9>&- &
  local pid=$!
  echo "$pid" > "$PID_FILE"
  chmod 600 "$PID_FILE"

  local i=0
  while [ $i -lt 80 ]; do
    if probe_http "/readyz"; then
      save_meta
      echo "codex app-server started (pid $pid) on $(build_ws_url)"
      if [ "$DO_PAIR" -eq 1 ]; then
        pair_app
      fi
      return 0
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
      echo "codex-server.sh: codex app-server exited early:" >&2
      tail -n 20 "$LOG_FILE" >&2
      return 1
    fi
    sleep 0.25
    i=$((i + 1))
  done

  echo "codex-server.sh: timed out waiting for /readyz on ${HOST}:${PORT}:" >&2
  tail -n 20 "$LOG_FILE" >&2
  return 1
}

do_stop() {
  if [ -f "$PID_FILE" ]; then
    local pid
    pid=$(cat "$PID_FILE" 2>/dev/null || true)
    if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
      kill "$pid" 2>/dev/null || true
      echo "Stopped codex app-server (pid $pid)"
    else
      echo "No live tracked codex app-server process"
    fi
    rm -f "$PID_FILE"
  else
    echo "Not running (no pid file)"
  fi
}

case "$cmd" in
  start|restart)
    do_start
    ;;
  stop)
    do_stop
    ;;
  status)
    load_meta
    if probe_http "/healthz"; then
      echo "Running on $(build_ws_url) (healthy)"
    else
      echo "Not running on $(build_ws_url)"
      exit 1
    fi
    ;;
  url)
    load_meta
    echo "$(build_ws_url)"
    ;;
  pair)
    load_meta
    if [ "$USE_AUTH" -eq 1 ]; then ensure_token; fi
    pair_app
    ;;
  *)
    echo "Usage: $0 {start|restart|stop|status|url|pair|logs} [--host HOST] [--port PORT] [--pair] [--replace] [--no-auth]" >&2
    exit 2
    ;;
esac
