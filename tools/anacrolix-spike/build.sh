#!/usr/bin/env bash
# Throwaway (#701): builds the anacrolix spike into app/libs/anacrolix.aar for both ARM ABIs.
#
# Tags: nosqlite and noboltdb because the spike has its own piece store, nowebtorrent because
# WebTorrent is off and pion/webrtc was 3 MiB of the APK; purego_utp because libutp is C++
# and needs libc++_shared.so, which the APK doesn't carry (dlopen failed on the emulator). -checklinkname=0 because
# github.com/wlynxg/anet links to net.zoneCache, which Go 1.23+ refuses otherwise. API 24, the
# app's minSdk, or the manifest merge refuses the AAR; AnacrolixEngine still refuses below 26.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/../.." && pwd)"

export PATH="$(go env GOPATH)/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.3.13750724}"

mkdir -p "$repo/app/libs"
cd "$here"
gomobile bind \
  -target=android/arm,android/arm64 \
  -androidapi 24 \
  -tags nosqlite,nowebtorrent,noboltdb,purego_utp \
  -ldflags="-w -s -checklinkname=0" \
  -javapkg app.opentv \
  -o "$repo/app/libs/anacrolix.aar" \
  .
unzip -lv "$repo/app/libs/anacrolix.aar" | grep 'jni/'
