#!/usr/bin/env bash
# Reads why Android Auto stops while MotoPlay shows it on the same phone. Run on any Linux machine
# with the phone on a USB cable, or on the same Wi-Fi:  bash <(curl -fsSL <this file>)
# It only reads the log: nothing on the phone is changed except that the old log is cleared.
set -u
AA=com.google.android.projection.gearhead
OUT="$HOME/aa-log.txt"
ask() { local v; read -r -p "$1" v </dev/tty; printf '%s' "$v"; }
command -v adb >/dev/null || { echo "Installing adb…"; sudo apt-get update -qq && sudo apt-get install -y -qq adb || exit 1; }

phone() { adb devices | awk 'NR>1 && $2=="device"{print $1; exit}'; }
adb start-server >/dev/null 2>&1
if [ -z "$(phone)" ]; then
  echo
  case "$(ask "Is the phone plugged into this Pi with a USB cable? (y/n): ")" in
  [Yy]*)
    echo "On the phone: Settings > Additional settings > Developer options > USB debugging > On."
    echo "Then tap Allow on the phone when it asks about this computer. Waiting up to 90 seconds…"
    for _ in $(seq 90); do [ -n "$(phone)" ] && break; sleep 1; done
    [ -n "$(phone)" ] || { echo "No phone yet. Use a cable that carries data, unlock the phone, and re-run."; adb devices; exit 1; } ;;
  *)
  adb help 2>&1 | grep -q "pair " || { echo "This Linux has an older adb that can't pair over Wi-Fi. Use a USB cable."; exit 1; }
  echo "On the phone: Settings > Additional settings > Developer options > Wireless debugging > On."
  echo "Tap 'Pair device with pairing code' and keep that box open."
  at=$(ask "IP address and port in that box (like 192.168.1.5:37123): ")
  code=$(ask "6-digit pairing code: ")
  adb pair "$at" "$code" || { echo "Pairing failed. Open the box again and re-run. If it can't reach the phone, put the phone on 5 GHz Wi-Fi or use a USB cable."; exit 1; }
  echo "Now close the box."
  at=$(ask "IP address and port on the Wireless debugging page itself (the port is different): ")
  adb connect "$at"
  sleep 1 ;;
  esac
fi
D=$(phone); [ -n "$D" ] || { echo "The phone isn't connected. Check the port and re-run."; exit 1; }
a() { adb -s "$D" "$@"; }
pids() { a shell ps -A -o PID,NAME 2>/dev/null | tr -d '\r' | awk -v n="$AA" 'index($2,n)==1{print $1}'; }

a logcat -G 8M >/dev/null 2>&1
before=$(pids)
a logcat -c >/dev/null 2>&1
echo
echo "Ready. In MotoPlay, start Android Auto on this phone once and wait until it stops."
ask "Then press Enter here. " >/dev/null
raw=$(mktemp); trap 'rm -f "$raw"' EXIT
a logcat -d -v threadtime -b main,system,crash,events 2>/dev/null | tr -d '\r' > "$raw"
all=$(printf '%s\n%s\n%s\n' "$before" "$(pids)" "$(sed -nE "s/.*am_proc_start: \[[0-9]+,([0-9]+),[0-9]+,$AA.*/\1/p" "$raw")" | sort -u | grep . | paste -sd' ')
{
  echo "== phone"; a shell getprop ro.product.model | tr -d '\r'; a shell getprop ro.mi.os.version.incremental | tr -d '\r'
  a shell dumpsys package $AA | tr -d '\r' | grep -m1 versionName
  echo "== started, killed or crashed"
  grep -E "am_(crash|kill|proc_died|proc_start|anr|wtf)|Killing |has died|Force stopping|ExitInfo" "$raw" | grep "$AA" | tail -40
  echo "== crash"
  grep -E "AndroidRuntime|libc  |DEBUG  " "$raw" | awk -v p="$all" 'BEGIN{n=split(p,k," ");for(i=1;i<=n;i++)w[k[i]]=1} w[$3]' | tail -70
  echo "== last warnings and errors"
  awk -v p="$all" 'BEGIN{n=split(p,k," ");for(i=1;i<=n;i++)w[k[i]]=1} w[$3] && $5 ~ /^[WEF]$/' "$raw" | grep -v AndroidRuntime | tail -60
  echo "== pairing with the car"
  grep -E "CDM_|CompanionDevice" "$raw" | tail -20
} | sed -E 's/([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}/[address]/g; s/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[a-z]{2,}/[email]/g' | cut -c1-260 > "$OUT"
echo; cat "$OUT"; echo; echo "Saved as $OUT. Copy everything from '== phone' down and send it."
