#!/usr/bin/env bash
# Throwaway (#701): the Stick evening's adb lines, one command each. Touches only the .pr install.
#
#   stick.sh check                    model, ABIs, free space, and whether the .pr install is this build
#   stick.sh install                  install app-release.apk over the .pr copy (keeps its data), then check
#   stick.sh engine anacrolix         switch engine: libtorrent | anacrolix | anacrolix-readahead
#   stick.sh log N                    start capturing run N's logcat to ~/701-runN.log (Ctrl-C to stop)
#   stick.sh mem N LABEL              append a meminfo reading (home, start, 5min, seek) to ~/701-runN-mem.txt
#   stick.sh open 'magnet:?xt=…'      open the player on a magnet (the spike_magnet hook)
#   stick.sh size                     APK size of both engines' native libraries, per ABI
set -euo pipefail

pkg=uk.neutraltone.settee.pr
apk="$(cd "$(dirname "$0")/../.." && pwd)/app/build/outputs/apk/release/app-release.apk"
prop=debug.settee.torrent

case "${1:-}" in
  check)
    adb shell getprop ro.product.model
    echo "ABIs: $(adb shell getprop ro.product.cpu.abilist)"
    adb shell df -h /data | tail -1
    adb shell dumpsys package "$pkg" | grep -E 'primaryCpuAbi|versionName' | sed 's/^ */  /'
    echo "engine: '$(adb shell getprop "$prop")'"
    installed=$(adb shell "sha1sum \$(pm path $pkg | sed s/package://)" | cut -d' ' -f1)
    local_hash=$(shasum "$apk" | cut -d' ' -f1)
    if [ "$installed" = "$local_hash" ]; then echo "installed .pr is this build ($local_hash)"
    else echo "installed .pr is NOT this build: installed $installed, local $local_hash"; fi
    ;;
  install)
    grep -q "\"applicationId\": \"$pkg\"" "$(dirname "$apk")/output-metadata.json" \
      || { echo "app-release.apk isn't $pkg; not installing"; exit 1; }
    adb install -r "$apk"
    "$0" check
    ;;
  engine)
    case "${2:-}" in libtorrent) value="" ;; anacrolix|anacrolix-readahead) value="$2" ;;
      *) echo "engine: libtorrent | anacrolix | anacrolix-readahead"; exit 2 ;; esac
    adb shell setprop "$prop" "'$value'"
    got=$(adb shell getprop "$prop" | tr -d '\r')
    [ "$got" = "$value" ] || { echo "Fire OS refused the property (got '$got')"; exit 1; }
    adb shell am force-stop "$pkg" # ServiceLocator reads the property once, at start-up
    echo "engine: ${value:-libtorrent}; Settee .pr stopped so the next start picks it up"
    ;;
  log)
    n=${2:?run number}
    adb logcat -c
    echo "capturing to ~/701-run$n.log; Ctrl-C to stop"
    adb logcat -v time -s 'TorrentSpike:*' 'TorrentWindow:*' 'GoLog:*' 'TorrentEngine:*' \
      'AndroidRuntime:E' 'DEBUG:*' 'libc:F' > ~/701-run"$n".log
    ;;
  mem)
    n=${2:?run number}; label=${3:?label: home, start, 5min, seek}
    {
      echo "== $label $(date +%H:%M:%S)"
      adb shell dumpsys meminfo "$pkg" | grep -E '^ *(Native Heap|Other mmap|TOTAL)( |:)' || echo '  (Settee .pr not running)'
    } | tee -a ~/701-run"$n"-mem.txt
    ;;
  open)
    magnet=${2:?magnet link}
    adb shell am start -n "$pkg/app.opentv.MainActivity" --es spike_magnet "\"$magnet\""
    ;;
  size)
    unzip -lv "$apk" | grep -E 'libgojni|libjlibtorrent' | awk '{printf "%-40s uncompressed %6.2f MiB, compressed %6.2f MiB\n", $8, $1/1048576, $3/1048576}'
    ls -l "$apk" | awk '{printf "APK %.2f MiB\n", $5/1048576}'
    ;;
  *)
    sed -n '2,12p' "$0"; exit 2 ;;
esac
