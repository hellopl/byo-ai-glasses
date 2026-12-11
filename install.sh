#!/usr/bin/env bash
# Claude Glasses: server installer (Linux, macOS, Windows through WSL2).
# Safe to run any number of times: finished steps are not redone. Help: ./install.sh --help
set -uo pipefail
ROOT=$(cd "$(dirname "$0")" && pwd)
SRV="$ROOT/server"
ENV_FILE="$SRV/.env"
TOKEN_FILE="$SRV/.token"
NAME=claude-glasses
LABEL=io.github.claude-glasses
OS=$(uname -s)

if [ -t 1 ]; then G=$'\e[32m'; R=$'\e[31m'; Y=$'\e[33m'; B=$'\e[1m'; N=$'\e[0m'; else G=; R=; Y=; B=; N=; fi
ok()   { echo "  ${G}✓${N} $*"; }
warn() { echo "  ${Y}!${N} $*"; }
bad()  { echo "  ${R}✗${N} $*"; }
step() { echo; echo "${B}$*${N}"; }
die()  { echo; bad "$*"; exit 1; }

usage() { cat <<'USAGE'
Claude Glasses server installer.

  ./install.sh               install or update the settings (access through Tailscale)
  ./install.sh --check       only check what is missing; changes nothing
  ./install.sh --connect     show the connection string for the app
  ./install.sh --restart     restart the server after editing server/.env
  ./install.sh --uninstall   remove autostart (files and settings stay)

Install options:
  --voice        Silero natural Russian voice (~1 GB)
  --lang ru      Claude's instructions in Russian (it answers in your language either way)
  --lan          access from the home Wi-Fi instead of Tailscale (no encryption!)
  --local        access from this computer only (for testing)
  --no-service   do not set up autostart
USAGE
}

MODE=install ACCESS="" VOICE=0 SERVICE=1 GLANG=""
while [ $# -gt 0 ]; do
  case "$1" in
    --check|--connect|--restart|--uninstall) MODE=${1#--} ;;
    --lan|--local|--tailscale) ACCESS=${1#--} ;;
    --voice) VOICE=1 ;;
    --no-service) SERVICE=0 ;;
    --lang) shift; GLANG=${1:-}; case "$GLANG" in ru|en) ;; *) die "--lang: ru or en" ;; esac ;;
    -h|--help) usage; exit 0 ;;
    *) usage; die "Unknown option: $1" ;;
  esac
  shift
done

get_env() { [ -f "$ENV_FILE" ] && sed -n "s/^$1=//p" "$ENV_FILE" | tail -1; }
set_env() { # replace or append KEY=VALUE
  local tmp; tmp=$(mktemp "$SRV/.env.XXXXXX") || die "Cannot write to $SRV"
  { [ -f "$ENV_FILE" ] && grep -v "^$1=" "$ENV_FILE"; echo "$1=$2"; } > "$tmp"
  chmod 600 "$tmp"; mv "$tmp" "$ENV_FILE"
}

# ---- Tailscale ----
tailscale_bin() {
  command -v tailscale 2>/dev/null && return
  local mac=/Applications/Tailscale.app/Contents/MacOS/Tailscale
  if [ -x "$mac" ]; then echo "$mac"; fi
}
ts_ip() { local t; t=$(tailscale_bin); [ -n "$t" ] && "$t" ip -4 2>/dev/null | grep -m1 -E '^100\.'; }
has_addr() { { ip -4 addr 2>/dev/null || ifconfig 2>/dev/null; } | grep -qE "inet (addr:)?$1([/ ]|$)"; }
lan_ip() {
  if [ "$OS" = Darwin ]; then ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null
  else ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p'; fi
}

# Access mode: from the option, otherwise from the last install, otherwise Tailscale.
[ -n "$ACCESS" ] || ACCESS=$(get_env GLASSES_ACCESS)
[ -n "$ACCESS" ] || ACCESS=tailscale

# ---- requirements ----
MISSING=0
prereq() {
  step "Requirements"
  case "$OS" in
    Linux|Darwin) ok "System: $OS" ;;
    *) bad "$OS is not supported. On Windows install WSL2: wsl --install"; MISSING=1 ;;
  esac
  if command -v curl >/dev/null; then ok "curl"; else bad "curl is missing (Debian/Ubuntu: sudo apt install curl)"; MISSING=1; fi
  if command -v node >/dev/null; then
    local v; v=$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)
    if [ "$v" -ge 20 ]; then ok "Node.js $(node --version)"
    else bad "Node.js $(node --version) is too old, 20 or newer is needed: https://nodejs.org"; MISSING=1; fi
  else bad "Node.js 20+ is missing: https://nodejs.org (macOS: brew install node)"; MISSING=1; fi
  if command -v claude >/dev/null; then
    ok "Claude Code $(claude --version 2>/dev/null | cut -d' ' -f1)"
    if claude auth status 2>/dev/null | grep -q '"loggedIn": *true'; then ok "Signed in to Claude"
    else bad "Claude Code is not signed in. Run: claude auth login"; MISSING=1; fi
  else
    bad "Claude Code is missing. Install: curl -fsSL https://claude.ai/install.sh | bash, then: claude auth login"; MISSING=1
  fi
  if [ "$ACCESS" = tailscale ]; then
    if [ -z "$(tailscale_bin)" ]; then
      bad "Tailscale is missing: https://tailscale.com/download (or use --lan)"; MISSING=1
    elif [ -z "$(ts_ip)" ]; then bad "Tailscale is not connected. Run: sudo tailscale up"; MISSING=1
    else ok "Tailscale: $(ts_ip)"; fi
  fi
}

# ---- server ----
listen_host() {
  case "$ACCESS" in
    lan) echo 0.0.0.0 ;;
    local) echo 127.0.0.1 ;;
    # Tailscale without a network interface (userspace mode) forwards connections to 127.0.0.1 itself.
    *) local ip; ip=$(ts_ip); if has_addr "$ip"; then echo "$ip"; else echo 127.0.0.1; fi ;;
  esac
}
public_host() { case "$ACCESS" in lan) lan_ip ;; local) echo 127.0.0.1 ;; *) ts_ip ;; esac; }
port() { local p; p=$(get_env PORT); echo "${p:-8787}"; }
probe_url() { local h; h=$(get_env HOST); [ -n "$h" ] && [ "$h" != 0.0.0.0 ] || h=127.0.0.1; echo "http://$h:$(port)"; }
# The token goes through stdin so that it does not show up in the process list.
api() { printf 'header = "Authorization: Bearer %s"\n' "$(cat "$TOKEN_FILE" 2>/dev/null)" | curl -sS -m "${T:-10}" -K - "$@"; }
alive() { T=4 api -f "$(probe_url)/check" >/dev/null 2>&1; }

unit_dir() { if [ "$(id -u)" = 0 ]; then echo /etc/systemd/system; else echo "$HOME/.config/systemd/user"; fi; }
sctl() { if [ "$(id -u)" = 0 ]; then systemctl "$@"; else systemctl --user "$@"; fi; }
has_systemd() { [ "$OS" = Linux ] && command -v systemctl >/dev/null && sctl show-environment >/dev/null 2>&1; }
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"
xml() { printf '%s' "$1" | sed 's/&/\&amp;/g; s/</\&lt;/g; s/>/\&gt;/g'; }
service_kind() {
  if [ "$OS" = Darwin ]; then [ -f "$PLIST" ] && echo launchd
  elif [ -f "$(unit_dir)/$NAME.service" ]; then echo systemd; fi
}

install_service() {
  if [ "$OS" = Darwin ]; then
    mkdir -p "$(dirname "$PLIST")"
    cat > "$PLIST" <<XML
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key><array><string>$(xml "$(command -v node)")</string><string>$(xml "$SRV/server.mjs")</string></array>
  <key>WorkingDirectory</key><string>$(xml "$SRV")</string>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>$(xml "$PATH")</string></dict>
  <key>RunAtLoad</key><true/><key>KeepAlive</key><true/><key>ThrottleInterval</key><integer>5</integer>
  <key>StandardOutPath</key><string>$(xml "$SRV/server.log")</string>
  <key>StandardErrorPath</key><string>$(xml "$SRV/server.log")</string>
</dict></plist>
XML
    launchctl bootout "gui/$(id -u)/$LABEL" >/dev/null 2>&1
    launchctl bootstrap "gui/$(id -u)" "$PLIST" || die "launchd rejected the autostart entry ($PLIST)"
    ok "Autostart: launchd"
  elif has_systemd; then
    mkdir -p "$(unit_dir)"
    cat > "$(unit_dir)/$NAME.service" <<UNIT
[Unit]
Description=Claude Glasses server
After=network-online.target

[Service]
WorkingDirectory=$SRV
ExecStart="$(command -v node)" "$SRV/server.mjs"
Environment="PATH=$PATH"
Environment="HOME=$HOME"
Restart=always
RestartSec=5

[Install]
WantedBy=$([ "$(id -u)" = 0 ] && echo multi-user.target || echo default.target)
UNIT
    sctl daemon-reload && sctl enable "$NAME" >/dev/null 2>&1 && sctl restart "$NAME" || die "systemd could not start the service: $NAME"
    ok "Autostart: systemd"
    if [ "$(id -u)" != 0 ] && ! loginctl enable-linger "$USER" >/dev/null 2>&1; then
      warn "To keep the server running while you are logged out: sudo loginctl enable-linger $USER"
    fi
  else
    warn "No systemd/launchd: set up autostart yourself, the command is $SRV/run.sh"
    SERVICE=0
  fi
}

restart() {
  case "$(service_kind)" in
    systemd) sctl restart "$NAME" ;;
    launchd) launchctl kickstart -k "gui/$(id -u)/$LABEL" ;;
    *) return 1 ;;
  esac
}

show_log() {
  if [ "$(service_kind)" = systemd ]; then
    if [ "$(id -u)" = 0 ]; then journalctl -u "$NAME" -n 15 --no-pager -o cat; else journalctl --user -u "$NAME" -n 15 --no-pager -o cat; fi
  else tail -15 "$SRV/server.log" 2>/dev/null; fi
}

wait_alive() { for _ in $(seq 20); do alive && return 0; sleep 1; done; return 1; }

health() {
  step "Server"
  if ! alive; then
    bad "No response at $(probe_url). Last log lines:"; show_log | sed 's/^/      /'
    return 1
  fi
  ok "Responds at $(probe_url)"
  local reply
  reply=$(T=95 api -H 'content-type: application/json' --data '{"text":"Connection check. Reply with one word: ready"}' "$(probe_url)/ask" 2>&1)
  case "$reply" in
    *'"answer"'*) ok "Claude replies: $(printf '%s' "$reply" | sed -n 's/.*"answer":"\([^"]*\)".*/\1/p' | head -c 60)" ;;
    *) bad "Claude did not reply: $(printf '%s' "$reply" | head -c 200)"; return 1 ;;
  esac
}

connect() {
  local host; host=$(public_host)
  if [ -z "$host" ] || [ ! -s "$TOKEN_FILE" ]; then die "Run ./install.sh first"; fi
  local line; line="http://$host:$(port)#$(cat "$TOKEN_FILE")"
  step "Connection string: paste it in the app, card Claude → Server"
  echo; echo "  $line"; echo
  if command -v qrencode >/dev/null; then qrencode -t ANSIUTF8 "$line"; fi
  warn "This is the key to your server: do not show it to anyone."
  case "$ACCESS" in
    tailscale) echo "  Tailscale must be on on the phone, with the same account." ;;
    lan) warn "Works only on the home Wi-Fi, and the data is not encrypted." ;;
    local) warn "--local mode: the phone cannot reach the server." ;;
  esac
}

case "$MODE" in
  check)
    prereq
    if [ -s "$TOKEN_FILE" ]; then health || MISSING=1; else step "Server"; warn "Not installed yet: ./install.sh"; fi
    echo; if [ "$MISSING" = 0 ]; then ok "All good"; else bad "Fix the items marked ✗"; fi
    exit "$MISSING" ;;
  connect) connect; exit 0 ;;
  restart)
    restart || die "Autostart is not installed: restart $SRV/run.sh yourself"
    wait_alive; health; exit $? ;;
  uninstall)
    case "$(service_kind)" in
      systemd) sctl disable --now "$NAME"; rm -f "$(unit_dir)/$NAME.service"; sctl daemon-reload ;;
      launchd) launchctl bootout "gui/$(id -u)/$LABEL"; rm -f "$PLIST" ;;
      *) warn "There is no autostart"; exit 0 ;;
    esac
    ok "Autostart removed. Files and settings are still in $ROOT"; exit 0 ;;
esac

prereq
[ "$MISSING" = 0 ] || die "Install the items marked ✗ and run ./install.sh again."

step "Settings"
if [ ! -f "$ENV_FILE" ]; then cp "$SRV/.env.example" "$ENV_FILE" && chmod 600 "$ENV_FILE"; fi
set_env GLASSES_ACCESS "$ACCESS"
set_env HOST "$(listen_host)"
[ -z "$GLANG" ] || set_env GLASSES_LANG "$GLANG"
ok "Access: $ACCESS (listening on $(get_env HOST):$(port)), file server/.env"
if [ ! -s "$TOKEN_FILE" ]; then
  ( umask 077; node -e 'process.stdout.write(require("crypto").randomBytes(24).toString("hex")+"\n")' > "$TOKEN_FILE" ) || die "Could not create the token"
fi
ok "Access token: server/.token"
if [ "$VOICE" = 1 ]; then
  step "Silero voice (a few minutes)"
  if bash "$SRV/silero/setup.sh"; then ok "Voice installed"; else warn "The voice did not install: the phone will read the answers"; fi
fi
if [ "$SERVICE" = 1 ]; then
  step "Autostart"
  install_service
fi
if [ "$SERVICE" = 1 ]; then
  wait_alive
  health || die "The server did not start. See docs/INSTALL.md → Troubleshooting"
else
  step "Server"; echo "  Start it yourself: $SRV/run.sh"
fi
connect
echo "  Next, the phone: docs/INSTALL.md, step 3."
