#!/usr/bin/env bash
set -euo pipefail

# Expose one TCP port from the Android emulator to a phone on the laptop's LAN.
# This is deliberately a test bridge, not a CarPlay implementation: adb forwards
# TCP only, and the emulator still cannot provide Bluetooth/iAP2 or MFi.

ADB_BIN="${ADB_BIN:-${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb}"
SERIAL="${ANDROID_SERIAL:-emulator-5554}"
REMOTE_PORT="${REMOTE_PORT:-7000}"
LOCAL_PORT="${LOCAL_PORT:-17000}"
LISTEN_PORT="${LISTEN_PORT:-7000}"

usage() {
  cat <<'EOF'
Usage: tools/phone-emulator-bridge.sh [--remote PORT] [--listen PORT] [--local-forward PORT]

Forwards one TCP test port from the Android emulator to the laptop LAN:
  phone -> laptop:<listen> -> adb -> emulator:<remote>

The phone must be on the same Wi-Fi/LAN as the laptop. This does not make an
Android emulator a native CarPlay head unit: Bonjour/mDNS, Bluetooth/iAP2,
dynamic AirPlay RTP ports, and MFi authentication are not bridged here.
EOF
}

while (($#)); do
  case "$1" in
    --remote) REMOTE_PORT="$2"; shift 2 ;;
    --listen) LISTEN_PORT="$2"; shift 2 ;;
    --local-forward) LOCAL_PORT="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
done

command -v socat >/dev/null || { echo "socat is required" >&2; exit 1; }
[[ -x "$ADB_BIN" ]] || { echo "adb not found: $ADB_BIN" >&2; exit 1; }
"$ADB_BIN" -s "$SERIAL" get-state >/dev/null

"$ADB_BIN" -s "$SERIAL" forward --remove "tcp:$LOCAL_PORT" >/dev/null 2>&1 || true
"$ADB_BIN" -s "$SERIAL" forward "tcp:$LOCAL_PORT" "tcp:$REMOTE_PORT"

LAN_IPS=$(ip -o -4 addr show scope global | awk '{print $4}' | cut -d/ -f1 | paste -sd' ' -)
echo "Phone bridge is ready: <laptop-lan-ip>:$LISTEN_PORT -> emulator:$REMOTE_PORT"
echo "Laptop LAN IPv4 addresses: ${LAN_IPS:-none}"
echo "Press Ctrl-C to stop the bridge."

cleanup() {
  "$ADB_BIN" -s "$SERIAL" forward --remove "tcp:$LOCAL_PORT" >/dev/null 2>&1 || true
}
trap cleanup EXIT INT TERM

socat "TCP-LISTEN:$LISTEN_PORT,bind=0.0.0.0,reuseaddr,fork" "TCP:127.0.0.1:$LOCAL_PORT"
